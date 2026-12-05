package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.AgyTitles
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agy.AgyQuestionSignals
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * The state of Antigravity when its hook says that a turn ended with an error. The line of the hook comes before the title says idle, so the
 * tests let it arrive while the title says work. The tests drive the polls, the titles and the flushes by hand.
 */
class TerminalTrackerAgyFailureTest {
    private val agy = Harness("antigravity-cli", "Antigravity")
    private val codex = Harness("codex", "Codex")

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private val hookPolls = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()

    // The failed turns that the files of the hook hold for each process id; the id of the process of shell n is n + 1.
    private val failures = mutableMapOf<Long, Int>()
    private var version = 0L

    private val hook =
        object : AgyQuestionSignals {
            override fun refresh(): Long = version

            override fun isAsking(pid: Long) = false

            override fun clear(pid: Long) = Unit

            override fun failures(pid: Long): Int = failures[pid] ?: 0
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
            agy = hook,
            pollAgy = { task -> Task(task).also { hookPolls += it } },
        )

    private val latest get() = published.last()

    private fun stateOf() = latest[0].agentState

    private fun terminal(harness: Harness? = agy): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        harnessOfShell[100] = harness
        source.existing(terminal)
        tracker.start()
        detections.filterNot { it.cancelled }.single().task()
        return terminal
    }

    private fun flush() {
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    private fun title(
        terminal: FakeTerminal,
        title: String,
    ) {
        terminal.applicationTitle = title
        flush()
    }

    // The hook wrote the line of a failed turn of the process, and the next poll of the files found it.
    private fun failureLine(pid: Long = 101) {
        failures[pid] = (failures[pid] ?: 0) + 1
        version++
        hookPolls.filterNot { it.cancelled }.single().task()
        flush()
    }

    // The line comes while the title still says work, 0.6 s or more before it says idle.
    private fun failedTurn(terminal: FakeTerminal) {
        title(terminal, AgyTitles.WORKING)
        failureLine()
        title(terminal, AgyTitles.IDLE)
    }

    private fun goodTurn(terminal: FakeTerminal) {
        title(terminal, AgyTitles.WORKING)
        title(terminal, AgyTitles.IDLE)
    }

    @Test
    fun aTurnWithTheLineOfTheHookIsFailedAndNeverFinishedFirst() {
        val terminal = terminal()

        failedTurn(terminal)

        assertEquals(AgentState.FAILED, stateOf())
        assertFalse(published.any { entries -> entries.any { it.agentState == AgentState.FINISHED } })
    }

    @Test
    fun aTurnWithoutTheLineIsFinishedAsBefore() {
        val terminal = terminal()

        goodTurn(terminal)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun theLineThatTheFlushesOfTheWorkingTitleSeeIsNotTakenAsSeen() {
        val terminal = terminal()
        title(terminal, AgyTitles.WORKING)

        failureLine()
        failureLine(pid = 999)
        title(terminal, AgyTitles.WORKING)
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, AgyTitles.IDLE)
        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun theFailureIsUsedOnceAndTheNextGoodTurnIsFinished() {
        val terminal = terminal()
        failedTurn(terminal)

        goodTurn(terminal)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aTurnThatWasInterruptedNeverInheritsAnEarlierFailure() {
        val terminal = terminal()
        failedTurn(terminal)
        assertEquals(AgentState.FAILED, stateOf())

        // An interrupted turn has no Stop of the hook: the title goes from work to idle with no line.
        goodTurn(terminal)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aTurnThatWasInterruptedAfterAFailureThatNobodySawIsNotFailed() {
        val terminal = terminal()
        tracker.focusedTerminalChanged(latest[0].id)
        failedTurn(terminal)
        assertEquals("the user was looking", AgentState.IDLE, stateOf())
        tracker.focusedTerminalChanged(null)

        goodTurn(terminal)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aFailureThatWasNeverSeenAtRestIsDroppedWhenTheNextTurnStarts() {
        val terminal = terminal()
        title(terminal, AgyTitles.WORKING)
        failureLine()
        // The title never said idle before the next turn: the next work takes the count as it is.
        title(terminal, AgyTitles.ASKS)
        title(terminal, AgyTitles.WORKING)

        title(terminal, AgyTitles.IDLE)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun twoFailedTurnsInARowAreFailedTwice() {
        val terminal = terminal()
        failedTurn(terminal)

        failedTurn(terminal)

        assertEquals(AgentState.FAILED, stateOf())
        goodTurn(terminal)
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aFailedRowStaysWhileTheAgentRestsAndGoesWhenTheTerminalGetsTheFocus() {
        val terminal = terminal()
        failedTurn(terminal)

        detections.filterNot { it.cancelled }.single().task()
        flush()
        assertEquals(AgentState.FAILED, stateOf())

        tracker.focusedTerminalChanged(latest[0].id)
        assertEquals(AgentState.IDLE, stateOf())

        tracker.focusedTerminalChanged(null)
        flush()
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aTurnThatFailsWhileTheTerminalHasTheFocusIsNotShown() {
        val terminal = terminal()
        tracker.focusedTerminalChanged(latest[0].id)

        failedTurn(terminal)

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aLineThatComesAfterTheFlushTurnsFinishedIntoFailedAtTheNextLook() {
        val terminal = terminal()
        goodTurn(terminal)
        assertEquals(AgentState.FINISHED, stateOf())

        failureLine()

        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aFailureOfAnotherProcessIsNotOfTheTerminal() {
        val terminal = terminal()
        title(terminal, AgyTitles.WORKING)
        failureLine(pid = 555)

        title(terminal, AgyTitles.IDLE)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aCountThatFellBecauseTheFileWasDeletedIsTheNewCountToCompareWith() {
        val terminal = terminal()
        failedTurn(terminal)
        goodTurn(terminal)
        failures.clear()
        version++

        failedTurn(terminal)

        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aFailureAfterANewProcessReplacedTheOldOneIsOfTheNewOneOnly() {
        val terminal = terminal()
        failedTurn(terminal)
        harnessOfShell[100] = codex
        detections.filterNot { it.cancelled }.single().task()
        harnessOfShell[100] = agy
        detections.filterNot { it.cancelled }.single().task()

        goodTurn(terminal)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aHarnessThatIsNotAntigravityIsNeverFailedByItsLines() {
        val terminal = terminal(codex)
        failures[101] = 1

        terminal.applicationTitle = "⠋ work"
        flush()
        terminal.applicationTitle = "idle"
        flush()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun withoutTheHookTheTurnIsFinishedAsBefore() {
        val plain =
            TerminalTracker(
                source = source,
                publish = { published += it },
                schedule = { task -> Task(task).also { flushes += it } },
                poll = { task -> Task(task).also { detections += it } },
                harnessesOf = { pids ->
                    pids.associateWith { HarnessReading(HarnessMatch(agy, ProcessId(101, Instant.ofEpochSecond(101)))) }
                },
                sessionStatus = { processes -> processes.map { ReadResult(0, null) } },
            )
        val terminal = FakeTerminal("tab", shellPid = 100)
        source.existing(terminal)
        plain.start()
        detections.filterNot { it.cancelled }.last().task()

        terminal.applicationTitle = AgyTitles.WORKING
        flush()
        terminal.applicationTitle = AgyTitles.IDLE
        flush()

        assertEquals(AgentState.FINISHED, published.last()[0].agentState)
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
