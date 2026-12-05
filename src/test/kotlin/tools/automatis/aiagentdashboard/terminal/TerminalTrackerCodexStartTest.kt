package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.model.AgentState

/**
 * The spinner that Codex shows while it starts (it loads its servers and, after `codex resume`, its thread) is no work: no turn runs. The row must not
 * be Working (Focus Mode hides it then), and its end must not be a Finished row with a notification. A real turn is Working and then Finished.
 */
class TerminalTrackerCodexStartTest : TurnFailureTestCase() {
    private fun startedCodex(): FakeTerminal {
        processStartedAt = now - 500
        return terminal(codex)
    }

    private fun neverWorkingOrFinished() =
        assertFalse(
            published.any { entries -> entries.any { it.agentState == AgentState.WORKING || it.agentState == AgentState.FINISHED } },
        )

    @Test
    fun theStartSpinnerOfACodexThatBeganJustNowIsNoWork() {
        val terminal = startedCodex()

        title(terminal, working(codex))
        now += 1_200
        title(terminal, "⠹ thread | project")

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun theEndOfTheStartSpinnerIsNoFinishedRowAndNoRead() {
        val terminal = startedCodex()

        title(terminal, working(codex))
        now += 1_200
        title(terminal, resting(codex))
        now += 400
        runFlush()

        neverWorkingOrFinished()
        assertEquals(AgentState.IDLE, stateOf())
        assertTrue("no turn ended, so no file is read", asked.isEmpty())
    }

    @Test
    fun aRealTurnAfterTheStartSpinnerIsWorkingAtOnceAndThenFinished() {
        val terminal = startedCodex()
        title(terminal, working(codex))
        now += 1_200
        title(terminal, resting(codex))
        now += 20_000

        title(terminal, working(codex))
        assertEquals(AgentState.WORKING, stateOf())
        now += 5_000
        answers += false
        title(terminal, resting(codex))

        assertEquals(AgentState.FINISHED, stateOf())
        assertEquals(1, asked.size)
    }

    @Test
    fun aPromptThatWasGivenAtTheStartMakesTheSpinnerWorkWhenItGoesOnBeyondTheStart() {
        val terminal = startedCodex()
        title(terminal, working(codex))
        assertEquals(AgentState.IDLE, stateOf())

        now += 9_000
        title(terminal, "⠹ thread | project")
        assertEquals(AgentState.WORKING, stateOf())
        now += 5_000
        answers += false
        title(terminal, resting(codex))

        assertEquals(AgentState.FINISHED, stateOf())
        assertEquals(
            "the turn began with the spinner, not when the spinner was taken for work",
            1_000_000L - 500 + 500,
            asked.single().since,
        )
    }

    @Test
    fun aCodexThatBeganLongAgoWorksAtOnce() {
        val terminal = terminal(codex)

        title(terminal, working(codex))

        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun aSpinnerThatComesLongAfterTheStartIsWork() {
        val terminal = startedCodex()
        now += 60_000

        title(terminal, working(codex))

        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun theSpinnerOfAnotherAgentThatBeganJustNowIsWork() {
        processStartedAt = now - 500
        val terminal = terminal(grok)

        title(terminal, working(grok))

        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun aSecondStartSpinnerAfterTheFirstIsWorkAndNoMoreHeld() {
        val terminal = startedCodex()
        title(terminal, working(codex))
        now += 1_200
        title(terminal, resting(codex))

        title(terminal, working(codex))

        assertEquals(AgentState.WORKING, stateOf())
    }
}
