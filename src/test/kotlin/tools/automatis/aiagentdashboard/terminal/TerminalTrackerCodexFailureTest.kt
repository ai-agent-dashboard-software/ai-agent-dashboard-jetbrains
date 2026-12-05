package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.model.AgentState

/** The state of Codex when its file says that the turn failed, see [TurnFailureTestCase]. */
class TerminalTrackerCodexFailureTest : TurnFailureTestCase() {
    @Test
    fun aTurnThatTheFileSaysFailedIsFailedAndNeverFinishedFirst() {
        val terminal = terminal(codex)

        turn(terminal, codex, failed = true)

        assertEquals(AgentState.FAILED, stateOf())
        assertFalse(published.any { entries -> entries.any { it.agentState == AgentState.FINISHED } })
    }

    @Test
    fun aTurnThatTheFileSaysDidNotFailIsFinishedAsBefore() {
        val terminal = terminal(codex)

        turn(terminal, codex, failed = false)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun theWorkBeginsAtTheFirstTitleOfWorkAndNotAtTheSpinnerThatFollows() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        now += 3_000
        title(terminal, "⠹ thread | project")
        now += 3_000

        terminal.applicationTitle = resting(codex)
        runFlush()

        assertEquals("codex", asked.single().harnessId)
        assertEquals(1_000_000L, asked.single().since)
    }

    @Test
    fun theReadGetsTheMomentsAtWhichTheTitleLeftRestAndReturnedToIt() {
        val terminal = terminal(codex)
        now = 5_000
        title(terminal, working(codex))
        now = 9_000
        title(terminal, "⠹ thread | project")
        now = 12_000

        terminal.applicationTitle = resting(codex)
        now = 12_400
        runFlush()

        assertEquals(5_000L, asked.single().since)
        assertEquals("the moment of the title, not of the flush", 12_000L, asked.single().ended)
    }

    @Test
    fun aQuestionInTheMiddleOfTheTurnDoesNotBeginAnotherTurn() {
        val terminal = terminal(codex)
        now = 5_000
        title(terminal, working(codex))
        now = 6_000
        title(terminal, "[ ! ] Action Required | thread | project")
        now = 20_000
        title(terminal, working(codex))
        now = 30_000

        terminal.applicationTitle = resting(codex)
        runFlush()

        assertEquals("the turn began with the first work", 5_000L, asked.single().since)
        assertEquals(30_000L, asked.single().ended)
    }

    @Test
    fun aTurnThatAsksIsNotReadAndIsNotAFailure() {
        val terminal = terminal(codex)
        title(terminal, working(codex))

        title(terminal, "[ ! ] Action Required | thread | project")

        assertEquals(AgentState.YOUR_TURN, stateOf())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun aFailedTurnThatTheUserSawIsNotShownAndTheNextGoodTurnIsFinished() {
        val terminal = terminal(codex)
        tracker.focusedTerminalChanged(latest.single().id)
        turn(terminal, codex, failed = true)
        assertEquals(AgentState.IDLE, stateOf())

        tracker.focusedTerminalChanged(null)
        turn(terminal, codex, failed = false)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aGrokThatReplacesCodexInTheSameTerminalStartsFromNothing() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        harnessOfShell[100] = grok
        runDetection()
        answers += true

        title(terminal, resting(grok))

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aTurnThatBeganWithAQuestionIsStillDecidedAtItsEnd() {
        val terminal = terminal(codex)
        title(terminal, "[ ! ] Action Required | thread | project")
        now = 7_000
        title(terminal, working(codex))
        now = 9_000
        answers += true

        title(terminal, resting(codex))

        assertEquals(7_000L, asked.single().since)
        assertEquals(AgentState.FAILED, stateOf())
    }
}
