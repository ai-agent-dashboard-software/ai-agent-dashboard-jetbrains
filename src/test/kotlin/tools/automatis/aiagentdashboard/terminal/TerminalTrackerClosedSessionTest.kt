package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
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
import tools.automatis.aiagentdashboard.history.ClosedSession
import java.time.Instant

/**
 * The sessions whose tab was closed, as the tracker remembers them for the history: the session that the plugin knew the agent of the tab ran,
 * the process of the agent, and the time of the closing. The tests drive the detection passes by hand.
 */
class TerminalTrackerClosedSessionTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val first = "11111111-1111-1111-1111-111111111111"
    private val second = "22222222-2222-2222-2222-222222222222"

    private val source = FakeTerminalSource()
    private val detections = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()
    private val fileSays = mutableMapOf<Long, Pair<SessionStatus, String?>>()
    private var followed = 0
    private var now = 1_000L

    private val tracker =
        TerminalTracker(
            source = source,
            followSessions = { followed++ },
            publish = {},
            schedule = { task -> Task(task) },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell -> HarnessReading(harnessOfShell[shell]?.let { HarnessMatch(it, processOf(shell)) }) }
            },
            sessionStatus = { processes ->
                processes.map { process ->
                    val said = fileSays[process.pid]
                    ReadResult(ReadMarkers.next(), said?.first, said?.second)
                }
            },
            clock = { now },
        )

    private fun processOf(shell: Long) = ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1))

    private fun runDetection() = detections.filterNot { it.cancelled }.single().task()

    private fun terminal(
        shell: Long,
        harness: Harness?,
    ): FakeTerminal {
        val terminal = FakeTerminal("tab $shell", shellPid = shell)
        harnessOfShell[shell] = harness
        source.existing(terminal)
        return terminal
    }

    private fun runningClaude(
        vararg shells: Long,
        session: (Long) -> String,
    ): List<FakeTerminal> {
        val terminals = shells.map { terminal(it, claude) }
        tracker.start()
        shells.forEach { fileSays[it + 1] = SessionStatus.OTHER to session(it) }
        runDetection()
        return terminals
    }

    @Test
    fun theSessionOfAClaudeCodeTabThatClosesIsKeptWithTheProcessOfTheAgentAndTheShell() {
        val (tab) = runningClaude(100) { first }

        tab.close()

        assertEquals(listOf(ClosedSession("claude-code", first, 101, 100, 1_000)), tracker.closedSessions())
    }

    @Test
    fun theSessionIsKnownAlsoWhenTheShellWasAlreadyGoneAtTheClose() {
        val (tab) = runningClaude(100) { first }

        // The shell that cannot end loses its process id before the tab closes, and a pass clears the harness of such a terminal.
        tab.exit()
        runDetection()
        tab.close()

        assertEquals(listOf(ClosedSession("claude-code", first, 101, 100, 1_000)), tracker.closedSessions())
    }

    @Test
    fun aSessionThatThePluginResumedIsKeptBeforeTheAgentIsSeen() {
        val tab = terminal(100, null)
        tracker.start()
        tracker.sessionOpened(tab, "codex", first)

        tab.close()

        assertEquals(listOf(ClosedSession("codex", first, null, 100, 1_000)), tracker.closedSessions())
    }

    @Test
    fun aSessionThatThePluginResumedIsKeptWithTheAgentThatRuns() {
        val tab = terminal(100, null)
        tracker.start()
        tracker.sessionOpened(tab, "codex", first)
        harnessOfShell[100] = codex
        runDetection()

        tab.close()

        assertEquals(listOf(ClosedSession("codex", first, 101, 100, 1_000)), tracker.closedSessions())
    }

    @Test
    fun aTabWhoseAgentEndedBeforeItClosedLeavesNoRecord() {
        val (tab) = runningClaude(100) { first }
        harnessOfShell[100] = null
        runDetection()

        tab.close()

        assertEquals(emptyList<ClosedSession>(), tracker.closedSessions())
    }

    @Test
    fun aTabWithoutASessionLeavesNoRecord() {
        val tab = terminal(100, codex)
        tracker.start()
        runDetection()

        tab.close()

        assertEquals("Codex runs there, but the plugin does not know its session", emptyList<ClosedSession>(), tracker.closedSessions())
    }

    @Test
    fun aTabThatMovesToTheEditorAndBackIsNotClosed() {
        val (tab) = runningClaude(100) { first }
        val before = followed

        tab.tabPosition = -1
        runDetection()
        tab.tabPosition = 0
        runDetection()

        assertEquals(emptyList<ClosedSession>(), tracker.closedSessions())
        assertEquals("no look is asked for", before, followed)
        assertTrue("the terminal is still tracked", tracker.idOf(tab) != null)
    }

    @Test
    fun theSessionsAreKeptInTheOrderOfTheClosingEvenWhenTheClockStands() {
        val (one, two) = runningClaude(100, 200) { if (it == 100L) first else second }

        two.close()
        one.close()

        assertEquals(listOf(second, first), tracker.closedSessions().map { it.sessionId })
        assertTrue("the times differ although the clock did not move", tracker.closedSessions().let { it[0].closedAt < it[1].closedAt })
    }

    @Test
    fun aLookIsAskedForWhenATabClosesAlsoWhenItHadNoSession() {
        val tab = terminal(100, null)
        tracker.start()
        val before = followed

        tab.close()

        assertEquals(before + 1, followed)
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
