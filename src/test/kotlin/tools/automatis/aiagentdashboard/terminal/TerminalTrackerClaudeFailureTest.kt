package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.claude.ClaudeFailureSignals
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * The state of Claude Code when its hook says that the turn failed. The hook line comes a moment after the session file says idle, so the
 * tests let it arrive between the title and the flush, and the tracker must read it in that flush. The tests drive the titles, the flushes and the
 * detection passes by hand.
 */
class TerminalTrackerClaudeFailureTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val working = "◐ Claude Code"
    private val resting = "✳ Claude Code"

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private var harnessOfShell: Long? = 100
    private var processVersion = 0L

    // What the session file of each process says, and the lines of the hook: the failures that are in the files, and those that the
    // next reading of the files brings.
    private val fileSays = mutableMapOf<Long, SessionStatus>()
    private val failures = mutableMapOf<Long, Int>()
    private val arriving = mutableMapOf<Long, Int>()
    private var readings = 0

    private val hook =
        object : ClaudeFailureSignals {
            override fun refresh() {
                readings++
                arriving.forEach { (pid, count) -> failures[pid] = (failures[pid] ?: 0) + count }
                arriving.clear()
            }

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
                    HarnessReading(harnessOfShell?.let { HarnessMatch(claude, process(shell)) })
                }
            },
            sessionStatus = { processes -> processes.map { ReadResult(ReadMarkers.next(), fileSays[it.pid]) } },
            claudeHooks = hook,
        )

    // The process of the harness of shell n is n + 1; a process that replaces it has another id.
    private fun process(shell: Long) = ProcessId(shell + 1 + 10 * processVersion, Instant.ofEpochSecond(shell + 1 + processVersion))

    private val latest get() = published.last()

    private fun stateOf() = latest.single().agentState

    private fun terminal(): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        fileSays[101] = SessionStatus.OTHER
        source.existing(terminal)
        tracker.start()
        runDetection()
        return terminal
    }

    private fun runDetection() = detections.filterNot { it.cancelled }.single().task()

    private fun runFlush() {
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    private fun title(
        terminal: FakeTerminal,
        title: String,
    ) {
        terminal.applicationTitle = title
        runFlush()
    }

    // The title leaves the mark of work, the first flush notes the end, and the hook line, which comes a moment after the session file says
    // idle, arrives before the flush that decides it.
    private fun endsWithFailure(
        terminal: FakeTerminal,
        pid: Long = 101,
    ) {
        title(terminal, resting)
        arriving[pid] = 1
        runFlush()
    }

    private fun failedTurn(
        terminal: FakeTerminal,
        pid: Long = 101,
    ) {
        title(terminal, working)
        endsWithFailure(terminal, pid)
    }

    private fun goodTurn(terminal: FakeTerminal) {
        title(terminal, working)
        title(terminal, resting)
        runFlush()
    }

    @Test
    fun aTurnWithTheLineOfTheHookIsFailedAndNeverFinishedFirst() {
        val terminal = terminal()

        failedTurn(terminal)

        assertEquals(AgentState.FAILED, stateOf())
        assertFalse(published.any { entries -> entries.any { it.agentState == AgentState.FINISHED } })
    }

    @Test
    fun theLineIsReadInTheFlushThatDecidesTheEnd() {
        val terminal = terminal()
        title(terminal, working)
        val before = readings

        title(terminal, resting)
        arriving[101] = 1
        assertEquals("the end waits for the file", AgentState.WORKING, stateOf())
        assertEquals("the files are not read before the flush that decides", before, readings)
        runFlush()

        assertEquals(before + 1, readings)
        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aTurnWithoutTheLineIsFinishedAsBefore() {
        val terminal = terminal()

        goodTurn(terminal)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun theFailureIsOnlyOfTheTurnThatItEndedAndTheNextGoodTurnIsFinished() {
        val terminal = terminal()
        failedTurn(terminal)

        title(terminal, working)
        assertEquals(AgentState.WORKING, stateOf())
        title(terminal, resting)
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun twoFailedTurnsInARowAreFailedTwice() {
        val terminal = terminal()
        failedTurn(terminal)
        title(terminal, working)

        endsWithFailure(terminal)

        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aFailedRowStaysWhileTheAgentRestsAndGoesWhenTheTerminalGetsTheFocus() {
        val terminal = terminal()
        failedTurn(terminal)

        runDetection()
        assertEquals(AgentState.FAILED, stateOf())

        tracker.focusedTerminalChanged(latest.single().id)
        assertEquals(AgentState.IDLE, stateOf())

        tracker.focusedTerminalChanged(null)
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aTurnThatFailsWhileTheTerminalHasTheFocusIsNotShownAndItsLineIsSpent() {
        val terminal = terminal()
        tracker.focusedTerminalChanged(latest.single().id)

        failedTurn(terminal)
        assertEquals(AgentState.IDLE, stateOf())

        tracker.focusedTerminalChanged(null)
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aLineThatComesAfterTheFlushTurnsFinishedIntoFailedAtTheNextLook() {
        val terminal = terminal()
        title(terminal, working)
        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.FINISHED, stateOf())

        arriving[101] = 1
        runDetection()

        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aLineOfAnEarlierTurnThatCameLateIsNotTheFailureOfTheNextTurn() {
        val terminal = terminal()
        title(terminal, working)
        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.FINISHED, stateOf())

        // The hook of the first turn writes its line on a busy computer, after the flush and before the next turn begins.
        arriving[101] = 1
        title(terminal, working)
        title(terminal, resting)
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun theCountAtTheStartOfWorkIsReadInTheBackgroundAndNotInTheLookThatSeesTheTitle() {
        val terminal = terminal()
        val before = readings

        terminal.applicationTitle = working

        assertEquals("the title is observed with no file read", before, readings)
        runFlush()
        assertEquals(before + 1, readings)
    }

    @Test
    fun aFailedTurnAfterAGoodOneIsFailed() {
        val terminal = terminal()
        goodTurn(terminal)

        failedTurn(terminal)

        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aFailureOfAnEarlierProcessIsNotOfTheNextOneThatCanFailOnItsOwn() {
        val terminal = terminal()
        failedTurn(terminal)
        // The Claude Code process is replaced by another, which has no failure.
        processVersion++
        fileSays[111] = SessionStatus.OTHER
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())

        title(terminal, working)
        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.FINISHED, stateOf())

        failedTurn(terminal, pid = 111)

        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aClaudeThatAsksIsYourTurnWhateverTheHookSays() {
        val terminal = terminal()
        title(terminal, working)
        fileSays[101] = SessionStatus.ASKS
        endsWithFailure(terminal)

        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aFailedTurnWithABackgroundShellIsFailedWhileTheUserHasNotLooked() {
        val terminal = terminal()
        fileSays[101] = SessionStatus.SHELL

        failedTurn(terminal)

        assertEquals(AgentState.FAILED, stateOf())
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
