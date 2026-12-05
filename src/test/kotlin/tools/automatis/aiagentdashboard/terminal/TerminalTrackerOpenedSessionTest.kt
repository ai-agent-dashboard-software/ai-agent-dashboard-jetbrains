package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import tools.automatis.aiagentdashboard.history.HistoryTerminal
import tools.automatis.aiagentdashboard.model.AgentRecord
import tools.automatis.aiagentdashboard.model.ProjectAgents
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * The session that the plugin resumed in a terminal, as the tracker gives it to the entry of that terminal: only to the agent of the harness
 * that it was resumed in, and only to the first agent that is seen there. The tests drive the detection passes by hand.
 */
class TerminalTrackerOpenedSessionTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val grok = Harness("grok", "Grok")
    private val first = "11111111-1111-1111-1111-111111111111"
    private val second = "22222222-2222-2222-2222-222222222222"

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val detections = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()
    private val processVersion = mutableMapOf<Long, Long>()
    private val fileSays = mutableMapOf<Long, Pair<SessionStatus, String?>>()

    private var followed = 0

    private val tracker =
        TerminalTracker(
            source = source,
            followSessions = { followed++ },
            publish = { published += it },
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
        )

    private fun processOf(shell: Long) = ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1 + (processVersion[shell] ?: 0)))

    private val latest get() = published.last().single()

    private fun runDetection() = detections.filterNot { it.cancelled }.single().task()

    private fun terminal(harness: Harness? = null): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        harnessOfShell[100] = harness
        source.existing(terminal)
        tracker.start()
        return terminal
    }

    @Test
    fun theSessionThatWasResumedIsTheSessionOfTheEntryOnceTheAgentRuns() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "codex", first)

        assertNull("no agent runs yet", latest.sessionId)

        harnessOfShell[100] = codex
        runDetection()

        assertEquals(first, latest.sessionId)
        assertTrue("the session has a conversation to resume", latest.conversationStarted)
        assertEquals("codex" to first, tracker.openedSession(latest.id))
    }

    @Test
    fun anAgentOfAnotherHarnessGetsNoSessionAndTheSessionIsLost() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "codex", first)

        harnessOfShell[100] = grok
        runDetection()

        assertNull(latest.sessionId)
        assertFalse(latest.conversationStarted)
        assertNull(tracker.openedSession(latest.id))
        harnessOfShell[100] = codex
        runDetection()
        assertNull("the session was not resumed by this agent", latest.sessionId)
    }

    @Test
    fun theSessionIsGoneWithTheAgentThatResumedIt() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "codex", first)
        harnessOfShell[100] = codex
        runDetection()

        harnessOfShell[100] = null
        runDetection()
        assertNull(tracker.openedSession(latest.id))

        harnessOfShell[100] = codex
        runDetection()
        assertNull("an agent that the user starts later is not the one that resumed the session", latest.sessionId)
    }

    @Test
    fun aProcessThatReplacesTheAgentDoesNotTakeItsSession() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "codex", first)
        harnessOfShell[100] = codex
        runDetection()

        processVersion[100] = 1
        runDetection()

        assertNull(latest.sessionId)
    }

    @Test
    fun theSessionOfTheSessionFileOfClaudeCodeWinsOverTheOneThatWasResumed() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "claude-code", first)
        harnessOfShell[100] = claude

        runDetection()
        assertEquals("the session file has not been read yet: the session that was resumed", first, latest.sessionId)

        fileSays[101] = SessionStatus.OTHER to second
        runDetection()
        assertEquals(second, latest.sessionId)
    }

    @Test
    fun aResumeThatNoAgentAnswersIsForgottenAndTheAgentThatTheUserStartsLaterIsNotTakenForIt() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "codex", first)

        // The command was not found, or the agent said that it found no conversation and ended before a pass saw it.
        repeat(3) { runDetection() }

        assertNull(tracker.openedSession(latest.id))
        assertNull("the session does not run there", tracker.historyTerminals().single().sessionId)
        harnessOfShell[100] = codex
        runDetection()
        assertNull("an agent that the user starts later is not the one that resumed the session", latest.sessionId)
        assertFalse(latest.conversationStarted)
    }

    @Test
    fun aResumeIsKeptWhileTheAgentHasNotHadTimeToStart() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "codex", first)

        repeat(2) { runDetection() }
        assertEquals("codex" to first, tracker.openedSession(latest.id))
        harnessOfShell[100] = codex
        runDetection()

        assertEquals(first, latest.sessionId)
    }

    @Test
    fun theSessionIsKnownBeforeTheAgentIsSeen() {
        val terminal = terminal()

        tracker.sessionOpened(terminal, "codex", first)
        runDetection()

        assertEquals("codex" to first, latest.resuming)
        assertNull("no agent runs yet", latest.sessionId)
    }

    @Test
    fun theSessionOfAnEmptySessionThatTheFileNamesAfterClearIsNoConversation() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "claude-code", first)
        harnessOfShell[100] = claude
        runDetection()

        fileSays[101] = SessionStatus.OTHER to second
        runDetection()

        assertEquals(second, latest.sessionId)
        assertFalse("a session without a turn cannot be resumed, whatever was resumed before it", latest.conversationStarted)
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(latest))
        assertEquals(emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun aSessionThatTheHistoryFoundDoesNotMakeTheEmptySessionOfTheFileAConversation() {
        terminal(claude)
        runDetection()
        fileSays[101] = SessionStatus.OTHER to second
        runDetection()

        tracker.sessionFound(latest.id, "claude-code", first)

        assertEquals(second, latest.sessionId)
        assertFalse(latest.conversationStarted)
    }

    @Test
    fun theSessionThatWasResumedIsAConversationWhenTheFileNamesIt() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "claude-code", first)
        harnessOfShell[100] = claude
        fileSays[101] = SessionStatus.OTHER to first

        runDetection()

        assertEquals(first, latest.sessionId)
        assertTrue(latest.conversationStarted)
    }

    @Test
    fun aSessionIsClaimedForOneOpeningAtATime() {
        terminal()

        assertTrue(tracker.claimSession("codex", first))
        assertFalse("the same session chosen again while the first tab waits", tracker.claimSession("codex", first))
        assertTrue("another session is another opening", tracker.claimSession("codex", second))
        assertEquals(setOf("codex" to first, "codex" to second), tracker.claimedSessions())

        tracker.releaseSession("codex", first)

        assertEquals(setOf("codex" to second), tracker.claimedSessions())
        assertTrue(tracker.claimSession("codex", first))
    }

    @Test
    fun aSessionThatRunsInATerminalCannotBeClaimed() {
        val terminal = terminal()
        tracker.sessionOpened(terminal, "codex", first)

        assertFalse("a terminal resumed it", tracker.claimSession("codex", first))
        assertTrue(tracker.claimSession("codex", second))
    }

    @Test
    fun aSessionThatTheSessionFileOfClaudeCodeNamesCannotBeClaimed() {
        terminal(claude)
        runDetection()
        fileSays[101] = SessionStatus.OTHER to second
        runDetection()

        assertFalse(tracker.claimSession("claude-code", second))
        assertTrue(tracker.claimSession("claude-code", first))
    }

    // Kimi Code and Grok keep a live marker that names the session that the process runs now, which changes with /new and a switch of the
    // session. The history reads it, and it reads it when it is asked to: the tracker asks after each pass that sees such an agent.
    @Test
    fun theHistoryIsAskedToFollowTheSessionAfterEachPassThatSeesKimiCodeOrGrok() {
        terminal(grok)

        runDetection()
        runDetection()
        assertEquals(2, followed)

        harnessOfShell[100] = Harness("kimi-code", "Kimi Code")
        runDetection()
        assertEquals(3, followed)
    }

    @Test
    fun theHistoryIsNotAskedToFollowTheSessionOfAgentsWhoseSessionTheTrackerReadsOrOfNoAgent() {
        terminal(claude)
        runDetection()
        harnessOfShell[100] = null
        runDetection()

        assertEquals(0, followed)
    }

    @Test
    fun theHistoryIsAskedToFollowTheSessionOfCodexAndAntigravityFromTheirStores() {
        terminal(claude)
        runDetection()
        harnessOfShell[100] = codex
        runDetection()

        assertEquals(1, followed)
    }

    @Test
    fun aTerminalThatIsNotTrackedTakesNoSession() {
        terminal()

        tracker.sessionOpened(FakeTerminal("other"), "codex", first)

        assertNull(tracker.openedSession("unknown"))
        assertNull(latest.sessionId)
    }

    @Test
    fun testRecordGetsIdFoundByPid() {
        terminal(grok)
        runDetection()

        tracker.sessionFound(latest.id, "grok", first)

        assertEquals(first, latest.sessionId)
        assertTrue("the history found it, so it has a conversation", latest.conversationStarted)
        // The stored record of the terminal then resumes this session by its id.
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(latest))
        assertEquals(listOf(AgentRecord("tab", 0, "grok", first)), agents.records)

        tracker.sessionFound(latest.id, "grok", second)
        assertEquals("the session that the agent runs now", second, latest.sessionId)
    }

    @Test
    fun aSessionFoundForAnotherHarnessThanTheTerminalRunsIsIgnored() {
        terminal(grok)
        runDetection()

        tracker.sessionFound(latest.id, "codex", first)
        tracker.sessionFound("unknown", "grok", first)

        assertNull(latest.sessionId)
    }

    @Test
    fun aSessionFoundIsGoneWithTheAgent() {
        terminal(grok)
        runDetection()
        tracker.sessionFound(latest.id, "grok", first)

        harnessOfShell[100] = null
        runDetection()
        harnessOfShell[100] = grok
        runDetection()

        assertNull(latest.sessionId)
    }

    @Test
    fun testTheTerminalsAsTheHistoryNeedsThem() {
        val terminal = terminal(claude)
        runDetection()
        fileSays[101] = SessionStatus.OTHER to first
        runDetection()
        tracker.sessionOpened(terminal, "claude-code", second)

        val seen = tracker.historyTerminals().single()

        // The process of the agent began when the fake system says, and no directory is asked for an agent whose session the tracker knows.
        assertEquals(HistoryTerminal(latest.id, true, 100, "claude-code", first, Instant.ofEpochSecond(101).toEpochMilli()), seen)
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
