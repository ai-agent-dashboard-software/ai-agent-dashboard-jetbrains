package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.TitleSignal
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.kimi.KimiSignals
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/** The state of Kimi Code as the tracker publishes it from the signals of the hooks. The tests drive the polls and the flushes by hand. */
class TerminalTrackerKimiTest {
    private val kimi = Harness("kimi-code", "Kimi Code")
    private val codex = Harness("codex", "Codex")

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private val hookPolls = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()

    // What the hooks say, by the process id of Kimi Code; the id of the process of shell n is n + 1.
    private val signals = mutableMapOf<Long, TitleSignal>()
    private var version = 0L

    private val hooks =
        object : KimiSignals {
            override fun refresh(): Long = version

            override fun signalOf(pid: Long): TitleSignal? = signals[pid]
        }

    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell ->
                    HarnessReading(harnessOfShell[shell]?.let { HarnessMatch(it, ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1))) })
                }
            },
            sessionStatus = { processes -> processes.map { ReadResult(0, null) } },
            kimi = hooks,
            pollKimi = { task -> Task(task).also { hookPolls += it } },
        )

    private val latest get() = published.last()

    private fun stateOf(index: Int = 0) = latest[index].agentState

    private fun terminal(
        harness: Harness?,
        shell: Long = 100,
    ): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = shell)
        harnessOfShell[shell] = harness
        source.existing(terminal)
        tracker.start()
        detections.filterNot { it.cancelled }.single().task()
        return terminal
    }

    private fun said(
        signal: TitleSignal?,
        pid: Long = 101,
    ) {
        if (signal == null) signals.remove(pid) else signals[pid] = signal
        version++
        hookPolls.filterNot { it.cancelled }.single().task()
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    @Test
    fun kimiWithoutAHookIsIdle() {
        terminal(kimi)

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun kimiWorksAsksAndFinishesByItsHooks() {
        terminal(kimi)

        said(TitleSignal.WORKING)
        assertEquals(AgentState.WORKING, stateOf())

        said(TitleSignal.ASKS)
        assertEquals(AgentState.YOUR_TURN, stateOf())

        said(TitleSignal.WORKING)
        assertEquals(AgentState.WORKING, stateOf())

        said(TitleSignal.OTHER)
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aTurnThatEndsWithAnErrorIsFailedUntilItWorksAgain() {
        terminal(kimi)

        said(TitleSignal.WORKING)
        said(TitleSignal.FAILED)
        assertEquals(AgentState.FAILED, stateOf())

        said(TitleSignal.FAILED)
        assertEquals(AgentState.FAILED, stateOf())

        said(TitleSignal.WORKING)
        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun aFailedTurnBecomesIdleWhenTheTerminalGetsTheFocusAndStaysSoWhileTheSignalStays() {
        terminal(kimi)
        said(TitleSignal.WORKING)
        said(TitleSignal.FAILED)

        tracker.focusedTerminalChanged(latest.single().id)
        assertEquals(AgentState.IDLE, stateOf())

        tracker.focusedTerminalChanged(null)
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aTurnThatEndsWithAnErrorWhileTheTerminalHasTheFocusIsNotFailed() {
        terminal(kimi)
        tracker.focusedTerminalChanged(latest.single().id)

        said(TitleSignal.WORKING)
        said(TitleSignal.FAILED)

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aFailedRowStaysWhenTheHooksSayRestAndGoesWhenTheTerminalGetsTheFocus() {
        terminal(kimi)
        said(TitleSignal.WORKING)
        said(TitleSignal.FAILED)

        said(TitleSignal.OTHER)
        assertEquals(AgentState.FAILED, stateOf())

        tracker.focusedTerminalChanged(latest.single().id)
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aTurnThatEndsWhileTheTerminalHasTheFocusIsNotFinished() {
        terminal(kimi)
        tracker.focusedTerminalChanged(latest.single().id)

        said(TitleSignal.WORKING)
        said(TitleSignal.OTHER)

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun theSignalOfAnotherProcessIsNotTheSignalOfTheTerminal() {
        terminal(kimi)

        said(TitleSignal.WORKING, pid = 999)

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun theTitleOfKimiChangesNothingWhileTheHooksSpeak() {
        val terminal = terminal(kimi)
        said(TitleSignal.WORKING)

        terminal.applicationTitle = "plain title"

        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun theHooksArePolledOnlyWhileTheTerminalRunsKimi() {
        terminal(codex)
        assertEquals(0, hookPolls.size)

        harnessOfShell[100] = kimi
        detections.filterNot { it.cancelled }.single().task()
        assertEquals(1, hookPolls.filterNot { it.cancelled }.size)

        harnessOfShell[100] = null
        detections.filterNot { it.cancelled }.single().task()
        assertTrue(hookPolls.all { it.cancelled })
    }

    @Test
    fun aPollThatFindsNothingNewPublishesNothing() {
        terminal(kimi)
        val before = published.size

        hookPolls.filterNot { it.cancelled }.single().task()

        assertEquals(before, published.size)
        assertEquals(0, flushes.filterNot { it.cancelled }.size)
    }

    @Test
    fun kimiThatReplacesAnotherHarnessIsFollowedByItsHooksAtOnce() {
        val terminal = terminal(codex)
        terminal.applicationTitle = "⠋ thread"
        harnessOfShell[100] = kimi
        detections.filterNot { it.cancelled }.single().task()

        said(TitleSignal.WORKING)

        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun theHooksAreNotPolledAfterTheTrackerIsDisposed() {
        terminal(kimi)

        tracker.dispose()

        assertTrue(hookPolls.all { it.cancelled })
    }

    private class Task(
        body: suspend () -> Unit,
    ) : AutoCloseable {
        val task: () -> Unit = { InlineTasks.run(body) }

        var cancelled = false
            private set

        override fun close() {
            cancelled = true
        }
    }
}
