package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import tools.automatis.aiagentdashboard.model.RestoreResult
import tools.automatis.aiagentdashboard.model.RestoreStep
import kotlin.time.Duration

/**
 * What the restore asks the model about a step, each time at the moment it needs the answer, because a restore suspends and what was true
 * when it began may not be true when a turn comes.
 */
internal interface RestoreGuard {
    /** Whether the step is still on offer: its record is bound to its terminal, and the tab is not started or is the one that the IDE started. */
    fun mayStart(step: RestoreStep): Boolean

    /** The restore starts the tab of the step: its record is kept for this turn, until [release]. */
    fun hold(step: RestoreStep)

    /** Whether the record of the step is bound to its terminal still, asked immediately before a line is typed. */
    fun mayType(step: RestoreStep): Boolean

    /** The turn of the step is over, because it was skipped or because its agent was waited for: its record is no longer kept for the restore. */
    fun release(step: RestoreStep)

    /**
     * The line of the step was sent and its agent did not come back in that terminal: the record is of no use, so it is dropped, also when the
     * terminal is the tab that the IDE started itself. Nothing is offered for it again, and it is not stored for the next start.
     */
    fun forget(step: RestoreStep)
}

/**
 * Restores the agents of the steps of one project. It is the sequence of the restore, free of IDE types: it works on [TerminalSource] and
 * [TerminalHandle], so a test drives it with fakes. Call it on the event dispatch thread, in the context of no modal dialog.
 *
 * The terminals are restored one after another, in the order of the steps, and each in four moves, each decided when it is made and not
 * before. [RestoreGuard.mayStart] says that the step is still on offer, and then the record is held for this turn; the tab is started
 * without the keyboard focus, and a tab that runs already is taken only when it is the tab that the IDE started itself, see
 * [RestoreStep.ideStarted]; the shell has to report a prompt, for at most [RestoreTimings.shellIntegration]; and then the
 * command line of the step is sent, which the terminal refuses unless [RestoreGuard.mayType] says that the record is bound to it still (the
 * waits may have changed that, for example when the tab moved to the editor), it is a tab of the tool window, and it is a plain shell that
 * reports a prompt and runs nothing. All of that is asked again after the last suspension and before the line is typed, see
 * [TerminalHandle.send]. A shell that does not report a prompt is left alone, and the result says so. What is sent is
 * the command line of the step and nothing else: the restorer builds no text.
 *
 * What was sent is not yet a restored agent. Right after a line was sent, a wait of its own begins for the tracker to find the agent of the
 * step in that terminal, for at most [RestoreTimings.harnessFound], while the turns of the later terminals go on; it does not wait for them
 * and they do not wait for it, and the results are gathered in the order of the steps. Only a found agent is [RestoreOutcome.RESTORED];
 * otherwise it is [RestoreOutcome.SENT_NOT_FOUND]. The record is kept until that wait is over, and then [RestoreGuard.forget] drops it when no
 * agent was found: the command ran and the agent did not come back, so the record would be offered at every start. Every other outcome
 * keeps it, because nothing was sent or the user can still retry: the skipped steps, a tab that did not start, a prompt that was not
 * verified, a tab that was used meanwhile or is busy, and a failure of the IDE, after which it is not known whether the line was sent.
 *
 * The turns are in [TerminalSource.restoring], which shows the tool window without the keyboard focus and selects the tab that was selected
 * before when they are over, also when the restore is cancelled.
 *
 * @param harnessFound whether the agent of the step runs in its terminal, waiting for it at most for the duration
 */
internal class AgentRestorer(
    private val source: TerminalSource,
    private val timings: RestoreTimings = RestoreTimings(),
    private val guard: RestoreGuard,
    private val harnessFound: suspend (RestoreStep, Duration) -> Boolean,
) {
    /** A step and the terminal it is for, or null when the terminal is not there any more. */
    class Target(
        val step: RestoreStep,
        val terminal: TerminalHandle?,
    )

    /** Restores the targets in order and returns the result of each, in the same order. A cancellation ends the restore at once. */
    suspend fun restore(targets: List<Target>): List<RestoreResult> =
        coroutineScope {
            val results = source.restoring { targets.map { turnOf(it, this@coroutineScope) } }
            results.awaitAll()
        }

    // The result of the terminal: at once for a terminal that was skipped, and after its own wait for the agent for one that was sent a line.
    private suspend fun turnOf(
        target: Target,
        scope: CoroutineScope,
    ): Deferred<RestoreResult> {
        val step = target.step
        val outcome = outcomeOfTurn(target)
        if (outcome != null) {
            guard.release(step)
            return CompletableDeferred(RestoreResult(step, outcome))
        }
        return scope.async {
            try {
                if (harnessFound(step, timings.harnessFound)) {
                    RestoreResult(step, RestoreOutcome.RESTORED)
                } else {
                    guard.forget(step)
                    RestoreResult(step, RestoreOutcome.SENT_NOT_FOUND)
                }
            } finally {
                guard.release(step)
            }
        }
    }

    // What came of the turn of the terminal, or null when the line was sent and the agent is to be waited for. A terminal that the IDE fails
    // on does not stop the others: it is a result of its own. A cancellation goes on.
    private suspend fun outcomeOfTurn(target: Target): RestoreOutcome? {
        target.step.skip?.let { return it }
        val commandLine = target.step.commandLine ?: return RestoreOutcome.NOT_SUPPORTED
        val terminal = target.terminal ?: return RestoreOutcome.DID_NOT_START
        return try {
            if (guard.mayStart(target.step)) startedAndAtPrompt(target, terminal, commandLine) else RestoreOutcome.USED_MEANWHILE
        } catch (e: CancellationException) {
            guard.release(target.step)
            throw e
        } catch (e: Exception) {
            LOG.warn("The restore of an agent failed", e)
            RestoreOutcome.FAILED
        }
    }

    private suspend fun startedAndAtPrompt(
        target: Target,
        terminal: TerminalHandle,
        commandLine: String,
    ): RestoreOutcome? {
        guard.hold(target.step)
        when (terminal.start(timings.sessionStart)) {
            StartResult.FAILED -> return RestoreOutcome.DID_NOT_START

            // A shell that runs already was started by somebody else: only the tab that the IDE started is the tab of this record.
            StartResult.WAS_RUNNING -> if (!target.step.ideStarted) return RestoreOutcome.USED_MEANWHILE

            StartResult.STARTED -> Unit
        }
        // A tab that the IDE restored without a name takes the name that the record stored, so that the tab is not left "Unnamed".
        target.step.recordName?.let { if (terminal.tabName.isEmpty()) terminal.rename(it) }
        if (!terminal.awaitPrompt(timings.shellIntegration)) return RestoreOutcome.PROMPT_NOT_VERIFIED
        // The waits above suspended, and so does the check for a running child inside the send: the tab can have moved, or have been closed, and
        // then it is no tab of this record. The terminal asks the guard again, with its own checks, right before it types.
        if (terminal.send(commandLine) { guard.mayType(target.step) }) return null
        return if (guard.mayType(target.step)) RestoreOutcome.BUSY else RestoreOutcome.USED_MEANWHILE
    }

    private companion object {
        val LOG = logger<AgentRestorer>()
    }
}
