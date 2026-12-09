package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * Whether the tracker publishes that the session status of Claude Code is unavailable: three reads in a row without a usable status,
 * after a usable one. The tests drive the detection passes and the flushes by hand, and nothing runs on a thread.
 */
class TerminalTrackerStatusUnavailableTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val working = "◐ Claude Code"
    private val resting = "✳ Claude Code"

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val detections = mutableListOf<Task>()
    private val flushes = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()
    private val processVersion = mutableMapOf<Long, Long>()

    // What the session file of a process says. A process that is not in the map has no usable file.
    private val fileSays = mutableMapOf<Long, SessionStatus>()
    private var reads = 0

    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell -> HarnessReading(harnessOfShell[shell]?.let { HarnessMatch(it, processOf(shell)) }) }
            },
            sessionStatus = { processes ->
                processes.map { process ->
                    reads++
                    ReadResult(ReadMarkers.next(), fileSays[process.pid])
                }
            },
        )

    private fun processOf(shell: Long) = ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1 + (processVersion[shell] ?: 0)))

    private val latest get() = published.last().single()

    private fun runDetection() = detections.filterNot { it.cancelled }.single().task()

    private fun runFlush() {
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    private fun terminal(harness: Harness?): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        harnessOfShell[100] = harness
        source.existing(terminal)
        tracker.start()
        return terminal
    }

    private fun title(
        terminal: FakeTerminal,
        title: String,
    ) {
        terminal.applicationTitle = title
        runFlush()
    }

    private fun unreadable(passes: Int) {
        fileSays.remove(101L)
        repeat(passes) { runDetection() }
    }

    @Test
    fun threeReadsInARowWithoutAStatusAfterAConfirmedOneShowTheWarningAndKeepAsks() {
        terminal(claude)
        fileSays[101] = SessionStatus.ASKS
        runDetection()
        assertEquals(AgentState.YOUR_TURN, latest.agentState)
        assertFalse(latest.statusUnavailable)

        unreadable(2)
        assertFalse("two failed reads are not yet a warning", latest.statusUnavailable)

        unreadable(1)
        assertTrue(latest.statusUnavailable)
        assertEquals("the existing fallback stays", AgentState.YOUR_TURN, latest.agentState)
    }

    @Test
    fun aUsableStatusClearsTheWarning() {
        terminal(claude)
        fileSays[101] = SessionStatus.ASKS
        runDetection()
        unreadable(4)
        assertTrue(latest.statusUnavailable)

        fileSays[101] = SessionStatus.OTHER
        runDetection()

        assertFalse(latest.statusUnavailable)
        assertEquals(AgentState.IDLE, latest.agentState)
    }

    @Test
    fun aSessionThatNeverGaveAUsableStatusGetsNoWarning() {
        terminal(claude)

        unreadable(6)

        assertFalse(latest.statusUnavailable)
    }

    @Test
    fun aFileThatIsUnreadableOnceInAWhileGetsNoWarning() {
        terminal(claude)
        fileSays[101] = SessionStatus.OTHER
        runDetection()

        repeat(5) {
            unreadable(2)
            fileSays[101] = SessionStatus.OTHER
            runDetection()
        }

        assertFalse(latest.statusUnavailable)
    }

    @Test
    fun aTurnThatEndsWithoutAUsableStatusShowsAsksAndTheWarningAfterTheNextFailedReads() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.OTHER
        runDetection()
        title(terminal, working)
        fileSays.remove(101L)

        title(terminal, resting)
        runFlush()
        assertEquals("the end of a turn without a status is a question", AgentState.YOUR_TURN, latest.agentState)
        assertFalse("one failed read is not a warning", latest.statusUnavailable)

        unreadable(2)

        assertTrue(latest.statusUnavailable)
        assertEquals(AgentState.YOUR_TURN, latest.agentState)
    }

    @Test
    fun theWarningIsNotShownWhileTheAgentWorks() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.OTHER
        runDetection()
        unreadable(3)
        assertTrue(latest.statusUnavailable)

        title(terminal, working)

        assertEquals(AgentState.WORKING, latest.agentState)
        assertFalse(latest.statusUnavailable)
    }

    @Test
    fun aNewProcessStartsWithoutTheWarning() {
        terminal(claude)
        fileSays[101] = SessionStatus.OTHER
        runDetection()
        unreadable(3)
        assertTrue(latest.statusUnavailable)

        processVersion[100] = 1
        runDetection()

        assertFalse(latest.statusUnavailable)
    }

    @Test
    fun anotherAgentHasNoSessionFileAndNoWarning() {
        terminal(codex)

        repeat(5) { runDetection() }

        assertFalse(latest.statusUnavailable)
        assertEquals(0, reads)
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
