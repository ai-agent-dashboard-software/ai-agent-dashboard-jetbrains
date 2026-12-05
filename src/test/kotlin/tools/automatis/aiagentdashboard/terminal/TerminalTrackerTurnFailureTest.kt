package tools.automatis.aiagentdashboard.terminal

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState

/** The state of Grok when its file says that the turn failed, see [TurnFailureTestCase]. */
class TerminalTrackerTurnFailureTest : TurnFailureTestCase() {
    @Test
    fun aGrokTurnThatTheFileSaysFailedIsFailedAndNeverFinishedFirst() {
        val terminal = terminal(grok)

        turn(terminal, grok, failed = true)

        assertEquals(AgentState.FAILED, stateOf())
        assertFalse(published.any { entries -> entries.any { it.agentState == AgentState.FINISHED } })
    }

    @Test
    fun aGrokTurnThatTheFileSaysDidNotFailIsFinishedAsBefore() {
        val terminal = terminal(grok)

        turn(terminal, grok, failed = false)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun theReadIsOneForTheTurnAndIsMadeInTheFlushAfterTheDelay() {
        val terminal = terminal(grok)
        title(terminal, working(grok))
        now += 5_000

        terminal.applicationTitle = resting(grok)
        assertEquals("the end waits for the file", AgentState.WORKING, stateOf())
        assertTrue("the file is not read at the title", asked.isEmpty())
        runFlush()

        assertEquals(1, asked.size)
        assertEquals("grok", asked.single().harnessId)
        assertEquals(process(100), asked.single().process)
        assertEquals("the work began at the first title of work", 1_000_000L, asked.single().since)
        assertEquals(AgentState.FINISHED, stateOf())
        runFlush()
        runDetection()
        assertEquals("a look that decides nothing reads nothing", 1, asked.size)
    }

    @Test
    fun theWorkBeginsAtTheFirstTitleOfWorkAndNotAtTheSpinnerThatFollows() {
        val terminal = terminal(grok)
        title(terminal, working(grok))
        now += 3_000
        title(terminal, "⠹ - Responding - session - grok")
        now += 3_000

        terminal.applicationTitle = resting(grok)
        runFlush()

        assertEquals(1_000_000L, asked.single().since)
    }

    @Test
    fun aTurnThatAsksIsNotReadAndIsNotAFailure() {
        val terminal = terminal(grok)
        title(terminal, working(grok))

        title(terminal, "⠙ - Waiting for answers: which colour?… - session - grok")

        assertEquals(AgentState.YOUR_TURN, stateOf())
        assertTrue(asked.isEmpty())
    }

    @Test
    fun aFailedRowStaysWhileTheAgentRestsAndGoesWhenTheTerminalGetsTheFocus() {
        val terminal = terminal(grok)
        turn(terminal, grok, failed = true)

        runDetection()
        assertEquals(AgentState.FAILED, stateOf())

        tracker.focusedTerminalChanged(latest.single().id)
        assertEquals(AgentState.IDLE, stateOf())

        tracker.focusedTerminalChanged(null)
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aTurnThatFailsWhileTheTerminalHasTheFocusIsNotShown() {
        val terminal = terminal(grok)
        tracker.focusedTerminalChanged(latest.single().id)

        turn(terminal, grok, failed = true)
        assertEquals(AgentState.IDLE, stateOf())

        tracker.focusedTerminalChanged(null)
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun theFailureIsOnlyOfTheTurnThatItEndedAndTheNextGoodTurnIsFinished() {
        val terminal = terminal(grok)
        turn(terminal, grok, failed = true)

        turn(terminal, grok, failed = false)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun twoFailedTurnsInARowAreFailedTwice() {
        val terminal = terminal(grok)
        turn(terminal, grok, failed = true)

        turn(terminal, grok, failed = true)

        assertEquals(AgentState.FAILED, stateOf())
        assertEquals(2, asked.size)
    }

    @Test
    fun aTitleOfWorkBeforeTheFlushDropsTheEndAndTheLateAnswerOfTheReadIsNotOfTheNextTurn() {
        val terminal = terminal(grok)
        title(terminal, working(grok))
        answers += true
        terminal.applicationTitle = resting(grok)
        // While the file is read, the next turn begins: it is Working, and the answer of the read is not its answer.
        whileReading = { terminal.applicationTitle = working(grok) }
        runFlush()
        whileReading = {}
        assertEquals(AgentState.WORKING, stateOf())

        answers += false
        title(terminal, resting(grok))

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aReadThatIsNotDoneInTimeLeavesTheTurnAsItWasBefore() {
        // The bounded reader of the service answers false when it gives up, see BoundedTurnReaderTest.
        val terminal = terminal(grok)

        turn(terminal, grok, failed = false)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    private fun neverAsked(harness: Harness) {
        val terminal = terminal(harness)

        title(terminal, "$spinner title")
        title(terminal, "title")

        assertTrue(harness.id, asked.isEmpty())
    }

    @Test
    fun claudeCodeIsNeverAskedAboutTheFilesOfGrokAndCodex() = neverAsked(Harness("claude-code", "Claude Code"))

    @Test
    fun kimiCodeIsNeverAskedAboutTheFilesOfGrokAndCodex() = neverAsked(Harness("kimi-code", "Kimi Code"))

    @Test
    fun antigravityIsNeverAskedAboutTheFilesOfGrokAndCodex() = neverAsked(Harness("antigravity-cli", "Antigravity"))

    @Test
    fun aDetectionPassBeforeTheFlushDoesNotDecideTheEndWithoutTheRead() {
        val terminal = terminal(grok)
        title(terminal, working(grok))
        terminal.applicationTitle = resting(grok)
        answers += true

        runDetection()

        assertEquals(AgentState.WORKING, stateOf())
        assertTrue(asked.isEmpty())
        runFlush()
        assertEquals(AgentState.FAILED, stateOf())
    }

    @Test
    fun theReadsOfTwoTerminalsThatEndTogetherAreOfTheirOwnProcesses() {
        val first = FakeTerminal("one", shellPid = 100)
        val second = FakeTerminal("two", shellPid = 200)
        harnessOfShell[100] = grok
        harnessOfShell[200] = grok
        source.existing(first)
        source.existing(second)
        tracker.start()
        runDetection()
        title(first, working(grok))
        title(second, working(grok))
        answers += true
        answers += false

        first.applicationTitle = resting(grok)
        second.applicationTitle = resting(grok)
        runFlush()

        assertEquals(setOf(process(100), process(200)), asked.map { it.process }.toSet())
        assertEquals(2, asked.size)
    }

    @Test
    fun theReadIsMadeWhileTheLockIsNotHeld() {
        val terminal = terminal(grok)
        title(terminal, working(grok))
        val gate = CompletableDeferred<Unit>()
        var lockFree = false
        whileReading = {
            // The tracker answers a question while it waits for the file: it does not hold its lock.
            lockFree = tracker.terminal("unknown") == null
            gate.complete(Unit)
        }

        title(terminal, resting(grok))

        assertTrue(lockFree)
        assertTrue(gate.isCompleted)
    }
}
