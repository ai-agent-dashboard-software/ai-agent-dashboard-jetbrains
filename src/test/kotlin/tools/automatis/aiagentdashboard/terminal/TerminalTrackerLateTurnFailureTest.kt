package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import tools.automatis.aiagentdashboard.model.AgentState
import kotlin.coroutines.cancellation.CancellationException

/**
 * The state of Codex and Grok when the read of their files finds a failure after it gave its answer in time (a busy computer): the answer is not lost
 * while the turn is the one that was read, the terminal has not been seen and no new turn began, see [TurnFailureTestCase].
 */
class TerminalTrackerLateTurnFailureTest : TurnFailureTestCase() {
    @Test
    fun aFailureThatComesAfterFinishedTurnsFinishedIntoFailed() {
        val terminal = terminal(codex)
        turn(terminal, codex, failed = false)
        assertEquals(AgentState.FINISHED, stateOf())

        lates.single()()

        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun theFailedStaysAtTheNextLooksWhileNobodyLooks() {
        val terminal = terminal(codex)
        turn(terminal, codex, failed = false)
        lates.single()()

        runDetection()
        title(terminal, resting(codex))

        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aFailureThatComesBeforeTheFlushHasDecidedIsFailedAndNeverFinishedFirst() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        answers += false
        whileReading = { lates.single()() }

        title(terminal, resting(codex))

        assertEquals(AgentState.FAILED, stateOf())
        assertFalse(published.any { entries -> entries.any { it.agentState == AgentState.FINISHED } })
    }

    @Test
    fun aFailureThatComesWhenTheUserHasLookedIsNotShown() {
        val terminal = terminal(codex)
        turn(terminal, codex, failed = false)
        tracker.focusedTerminalChanged(latest.single().id)
        assertEquals(AgentState.IDLE, stateOf())

        lates.single()()

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aFailureThatComesAfterTheUserLookedAndLeftIsNotShown() {
        val terminal = terminal(codex)
        turn(terminal, codex, failed = false)
        tracker.focusedTerminalChanged(latest.single().id)
        tracker.focusedTerminalChanged(null)

        lates.single()()

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aFailureThatComesWhenAnotherTurnBeganIsNotTheFailureOfThatTurn() {
        val terminal = terminal(codex)
        turn(terminal, codex, failed = false)
        title(terminal, working(codex))

        lates.first()()

        assertEquals(AgentState.WORKING, stateOf())
        answers += false
        title(terminal, resting(codex))
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aFailureOfTheFirstTurnDoesNotMarkTheSecondOneThatHasEnded() {
        val terminal = terminal(codex)
        turn(terminal, codex, failed = false)
        now += 60_000
        turn(terminal, codex, failed = false)

        lates.first()()

        assertEquals(AgentState.FINISHED, stateOf())
        lates.last()()
        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aFailureThatComesAfterTheTerminalClosedChangesNothing() {
        val terminal = terminal(codex)
        turn(terminal, codex, failed = false)

        terminal.close()
        val afterClose = published.size
        lates.single()()

        assertEquals(afterClose, published.size)
    }

    @Test
    fun theWaitOfAFinishedTurnThatTurnsFailedKeepsItsStart() {
        val terminal = terminal(codex)
        now = 10_000
        turn(terminal, codex, failed = false)
        val since = latest.single().waitingSince
        now = 14_000

        lates.single()()

        assertEquals(AgentState.FAILED, stateOf())
        assertEquals(since, latest.single().waitingSince)
    }

    @Test
    fun aLookWhileTheReadIsPendingIsRemembered() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        answers += true
        whileReading = {
            tracker.focusedTerminalChanged(latest.single().id)
            tracker.focusedTerminalChanged(null)
        }

        title(terminal, resting(codex))

        assertEquals("the user looked while the read was pending", AgentState.IDLE, stateOf())
    }

    @Test
    fun aLookWhileTheReadOfAGoodTurnIsPendingIsRemembered() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        answers += false
        whileReading = {
            tracker.focusedTerminalChanged(latest.single().id)
            tracker.focusedTerminalChanged(null)
        }

        title(terminal, resting(codex))

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aChangeOfTheTitleWhileTheReadIsPendingStartsNoSecondRead() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        answers += true
        whileReading = {
            whileReading = {}
            terminal.applicationTitle = "renamed | project"
            runFlush()
        }

        title(terminal, resting(codex))

        assertEquals(1, asked.size)
        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aReadThatIsCancelledLeavesNoRowWorkingForEver() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        answers += true
        var cancelled = false
        whileReading = {
            if (!cancelled) {
                cancelled = true
                throw CancellationException("the flush was cancelled")
            }
        }

        title(terminal, resting(codex))
        assertEquals(AgentState.WORKING, stateOf())
        runFlush()

        assertEquals("a new flush reads it again", 2, asked.size)
        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun aFailureThatTheReadFindsWhenAnotherTurnBeganMeanwhileIsNotShown() {
        val terminal = terminal(codex)
        title(terminal, working(codex))
        answers += true
        whileReading = {
            whileReading = {}
            terminal.applicationTitle = working(codex)
            runFlush()
        }

        title(terminal, resting(codex))

        assertEquals(AgentState.WORKING, stateOf())
    }
}
