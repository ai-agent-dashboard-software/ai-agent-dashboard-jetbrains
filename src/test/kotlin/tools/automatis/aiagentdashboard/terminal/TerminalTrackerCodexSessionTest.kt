package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.agent.TurnOutcome

/**
 * The session id of a Codex terminal, which the read at the end of its turn gives (see [TurnFailureTestCase]): the entry of the terminal carries it, so
 * the restore resumes that session, also when several Codex terminals work in one folder.
 */
class TerminalTrackerCodexSessionTest : TurnFailureTestCase() {
    private val first = "01a2430f-3e42-7d32-88c1-16954df86683"
    private val second = "01a2430f-3e42-7d32-88c1-16954df86684"
    private val third = "01a2430f-3e42-7d32-88c1-16954df86685"

    private fun turnOf(
        terminal: FakeTerminal,
        session: String?,
        failed: Boolean = false,
    ) {
        sessions += session
        turn(terminal, codex, failed)
    }

    // The tracker with one terminal per shell; shells 100, 200 and 300 run Codex.
    private fun terminals(count: Int): List<FakeTerminal> {
        val all = (1..count).map { FakeTerminal("tab$it", shellPid = it * 100L) }
        all.forEach { harnessOfShell[it.shellPidValue()] = codex }
        source.existing(*all.toTypedArray())
        tracker.start()
        runDetection()
        return all
    }

    private fun FakeTerminal.shellPidValue(): Long = shellPid!!

    private fun entryOf(terminal: FakeTerminal) = latest.first { it.id == tracker.idOf(terminal)!! }

    @Test
    fun theThreadOfTheTurnThatEndedIsTheSessionOfTheTerminal() {
        val terminal = terminal(codex)
        assertNull(latest.single().sessionId)

        turnOf(terminal, first)

        assertEquals(first, latest.single().sessionId)
        assertTrue("a thread that had a turn has a conversation to resume", latest.single().conversationStarted)
    }

    @Test
    fun aTurnWhoseThreadIsNotCertainLeavesTheTerminalWithoutAnId() {
        val terminal = terminal(codex)

        turnOf(terminal, null)

        assertNull(latest.single().sessionId)
    }

    @Test
    fun theIdStaysWhenALaterTurnCannotTellItsThread() {
        val terminal = terminal(codex)
        turnOf(terminal, first)

        turnOf(terminal, null)
        turnOf(terminal, null)

        assertEquals(first, latest.single().sessionId)
    }

    @Test
    fun anotherThreadThatTheAgentShowsReplacesTheId() {
        val terminal = terminal(codex)
        turnOf(terminal, first)

        // `/new` inside the same process: the next turn is of another thread.
        turnOf(terminal, second)

        assertEquals(second, latest.single().sessionId)
    }

    @Test
    fun theSessionThatTheFilesNamedIsExactForTheHistory() {
        val terminal = terminal(codex)
        turnOf(terminal, first)

        val history = tracker.historyTerminals().single()

        assertEquals(first, history.sessionId)
        assertTrue(history.sessionExact)
    }

    @Test
    fun aSessionThatTheStoresGuessedIsNotExact() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        tracker.sessionFound(tracker.idOf(terminal)!!, "codex", first)

        val history = tracker.historyTerminals().single()

        assertEquals(first, history.sessionId)
        assertFalse(history.sessionExact)
    }

    @Test
    fun twoTerminalsOfOneFolderEachKeepTheirOwnThread() {
        val (one, two) = terminals(2)

        title(one, working(codex))
        title(two, working(codex))
        sessions += second
        answers += false
        title(two, resting(codex))
        sessions += first
        answers += false
        title(one, resting(codex))

        assertEquals(first, entryOf(one).sessionId)
        assertEquals(second, entryOf(two).sessionId)
    }

    @Test
    fun threeTerminalsOfOneFolderEachKeepTheirOwnThreadAndOneThatCannotTellHasNone() {
        val (one, two, three) = terminals(3)
        for (terminal in listOf(one, two, three)) title(terminal, working(codex))

        for ((terminal, session) in listOf(two to second, three to null, one to first)) {
            sessions += session
            answers += false
            title(terminal, resting(codex))
        }

        assertEquals(first, entryOf(one).sessionId)
        assertEquals(second, entryOf(two).sessionId)
        assertNull("a terminal whose thread is not certain is never given the thread of another", entryOf(three).sessionId)
    }

    @Test
    fun aThreadThatAnotherTerminalHoldsIsNotGivenToTheSecondTerminal() {
        val (one, two) = terminals(2)
        title(one, working(codex))
        sessions += first
        answers += false
        title(one, resting(codex))

        // A read that is wrong about the second terminal names the thread of the first one: it is not taken.
        title(two, working(codex))
        sessions += first
        answers += false
        title(two, resting(codex))

        assertEquals(first, entryOf(one).sessionId)
        assertNull(entryOf(two).sessionId)
    }

    @Test
    fun aThreadThatTheReadFindsAfterItsTimeIsTakenToo() {
        val terminal = terminal(codex)
        turnOf(terminal, null)
        assertNull(latest.single().sessionId)

        lateOutcomes.single()(TurnOutcome(failed = false, sessionId = first))

        assertEquals(first, latest.single().sessionId)
    }

    @Test
    fun theReadIsMadeOnceForATurnWhateverItFinds() {
        val terminal = terminal(codex)

        turnOf(terminal, first)

        assertEquals(1, asked.size)
    }

    @Test
    fun theIdOfAThreadDoesNotChangeTheFailureOfTheTurn() {
        val terminal = terminal(codex)

        turnOf(terminal, first, failed = true)

        assertEquals(first, latest.single().sessionId)
        assertEquals(tools.automatis.aiagentdashboard.model.AgentState.FAILED, stateOf())
    }
}
