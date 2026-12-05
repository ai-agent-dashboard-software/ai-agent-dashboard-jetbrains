package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import tools.automatis.aiagentdashboard.model.AgentLaunch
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

    /**
     * Whether the step may continue the latest session of its folder (it has no session id): false while an agent of its harness runs in the
     * project or is being opened there, because the latest session can be the one that runs, and a session is never resumed twice. Asked at the
     * turn of the step, before its tab is held or started.
     */
    fun mayContinueLatest(step: RestoreStep): Boolean = true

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
 * A step that resumes a session by its id (see [RestoreStep.sessionId]) is a resume like the one that the history menu makes, and the
 * restore treats it so. The session is claimed for the turn of the terminal, from before the tab is started until the line was sent and
 * [resumed] was told, so that no other way of opening the same session, and no other step, resumes it at the same moment; a session that is
 * claimed already is [RestoreOutcome.USED_MEANWHILE]. [resumed] tells the tracker which session the terminal resumed, so that the history and the
 * stored record know it also for the agents that keep no session file of their own.
 *
 * @param harnessFound whether the agent of the step runs in its terminal, waiting for it at most for the duration
 * @param claim takes the session of the step for the turn, and returns false when it is in use or claimed; it is asked for a step with a session
 * @param unclaim gives the session of the step back when the turn of the terminal has sent its line or has ended without it
 * @param resumed the line of a step with a session was sent in the terminal
 * @param launch makes the line of a step with a command, with the program that the user chose for the agent quoted for the shell of the tab;
 * when it makes none, nothing is sent and the result is [RestoreOutcome.PROGRAM_NOT_USABLE]
 */
internal class AgentRestorer(
    private val source: TerminalSource,
    private val timings: RestoreTimings = RestoreTimings(),
    private val guard: RestoreGuard,
    private val harnessFound: suspend (RestoreStep, Duration) -> Boolean,
    private val claim: (RestoreStep) -> Boolean = { true },
    private val unclaim: (RestoreStep) -> Unit = {},
    private val resumed: (TerminalHandle, RestoreStep) -> Unit = { _, _ -> },
    private val launch: AgentLaunch = AgentLaunch.bare,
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

    // How a turn of a terminal ended: the outcome, and the line that the user can run by hand when the turn made one (a turn that did not
    // reach the shell of the tab makes none, and the result then has the line of the step).
    private class Ended(
        val outcome: RestoreOutcome,
        val madeByHand: Boolean = false,
        val byHand: String? = null,
    ) {
        fun resultOf(step: RestoreStep) = if (madeByHand) RestoreResult(step, outcome, byHand) else RestoreResult(step, outcome)
    }

    // The result of the terminal: at once for a terminal that was skipped, and after its own wait for the agent for one that was sent a line.
    private suspend fun turnOf(
        target: Target,
        scope: CoroutineScope,
    ): Deferred<RestoreResult> {
        val step = target.step
        val ended = outcomeOfTurn(target)
        if (ended != null) {
            guard.release(step)
            return CompletableDeferred(ended.resultOf(step))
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
    private suspend fun outcomeOfTurn(target: Target): Ended? {
        val step = target.step
        step.skip?.let { return Ended(it) }
        val commandLine = step.commandLine ?: return Ended(RestoreOutcome.NOT_SUPPORTED)
        val terminal = target.terminal ?: return Ended(RestoreOutcome.DID_NOT_START)
        return try {
            when {
                !guard.mayStart(step) -> Ended(RestoreOutcome.USED_MEANWHILE)

                // Before anything is held or started: the latest session can be one that runs, and a program that cannot be used is no reason
                // to start a tab, which would lose the record of the agent.
                step.command != null && step.sessionId == null && !step.freshStart &&
                    !guard.mayContinueLatest(
                        step,
                    )
                -> Ended(RestoreOutcome.AGENT_RUNNING)

                step.command != null && !launch.isUsable(step.harness.id) -> Ended(RestoreOutcome.PROGRAM_NOT_USABLE)

                step.sessionId != null && !claim(step) -> Ended(RestoreOutcome.USED_MEANWHILE)

                else -> startedAndAtPromptClaimed(target, terminal, commandLine)
            }
        } catch (e: CancellationException) {
            guard.release(step)
            throw e
        } catch (e: Exception) {
            LOG.warn("The restore of an agent failed", e)
            Ended(RestoreOutcome.FAILED)
        }
    }

    // The session of the step is claimed here, and it is given back when the line was sent and the tracker was told, or when nothing was sent.
    private suspend fun startedAndAtPromptClaimed(
        target: Target,
        terminal: TerminalHandle,
        commandLine: String,
    ): Ended? =
        try {
            startedAndAtPrompt(target, terminal, commandLine).also {
                if (it == null &&
                    target.step.sessionId != null
                ) {
                    resumed(terminal, target.step)
                }
            }
        } finally {
            if (target.step.sessionId != null) unclaim(target.step)
        }

    private suspend fun startedAndAtPrompt(
        target: Target,
        terminal: TerminalHandle,
        commandLine: String,
    ): Ended? {
        val step = target.step

        // What the user can run by hand when nothing is typed: for the shell of the tab as far as it is known now.
        fun notTyped(outcome: RestoreOutcome) =
            Ended(
                outcome,
                madeByHand = true,
                byHand =
                    step.command?.let { launch.line(it, terminal.shellKind) } ?: commandLine.takeIf { step.command == null },
            )
        guard.hold(step)
        when (terminal.start(timings.sessionStart)) {
            StartResult.FAILED -> return notTyped(RestoreOutcome.DID_NOT_START)

            // A shell that runs already was started by somebody else: only the tab that the IDE started is the tab of this record.
            StartResult.WAS_RUNNING -> if (!step.ideStarted) return notTyped(RestoreOutcome.USED_MEANWHILE)

            StartResult.STARTED -> Unit
        }
        // A tab that the IDE restored without a name takes the name that the record stored, so that the tab is not left "Unnamed".
        step.recordName?.let { if (terminal.tabName.isEmpty()) terminal.rename(it) }
        // The waits above suspended, and so does the check for a running child inside the send: the tab can have moved, or have been closed, and
        // then it is no tab of this record. The terminal asks the guard again, with its own checks, right before it types. The line is made
        // after the prompt was reported, because the shell of the tab is known only then: a step without a command sends its line as it is.
        val outcome =
            terminal.awaitPromptAndSend(timings, { guard.mayType(step) }) {
                step.command?.let { launch.line(it, terminal.shellKind) } ?: commandLine.takeIf { step.command == null }
            }
        if (outcome == RestoreOutcome.PROGRAM_NOT_USABLE) {
            LOG.info("The line of a ${step.harness.id} agent was not sent: its program cannot be used in this terminal")
        }
        return outcome?.let(::notTyped)
    }

    private companion object {
        val LOG = logger<AgentRestorer>()
    }
}

/**
 * The last two moves of a restore, shared with [SessionOpener]: waits for the shell of the started terminal to report a prompt, for at most
 * [RestoreTimings.shellIntegration], then makes the line with [lineAfterPrompt] (the shell of the terminal is known only now, and the line
 * depends on it), and sends it, which the terminal refuses unless [mayType] says so and it is a plain shell at a prompt, see
 * [TerminalHandle.send]. Returns null when the line was sent, and otherwise why it was not: no verified prompt, no line
 * ([RestoreOutcome.PROGRAM_NOT_USABLE]), a terminal that is busy, or one that is not the terminal of the caller any more.
 */
internal suspend fun TerminalHandle.awaitPromptAndSend(
    timings: RestoreTimings,
    mayType: () -> Boolean,
    lineAfterPrompt: () -> String?,
): RestoreOutcome? {
    if (!awaitPrompt(timings.shellIntegration)) return RestoreOutcome.PROMPT_NOT_VERIFIED
    val commandLine = lineAfterPrompt() ?: return RestoreOutcome.PROGRAM_NOT_USABLE
    if (send(commandLine, mayType)) return null
    return if (mayType()) RestoreOutcome.BUSY else RestoreOutcome.USED_MEANWHILE
}
