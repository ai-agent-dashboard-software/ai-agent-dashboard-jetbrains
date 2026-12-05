package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import java.time.Instant

class AgentStateMachineTest {
    private val machine = AgentStateMachine()
    private val process = ProcessId(10, Instant.ofEpochSecond(10))
    private val working = AgentObservation.WORKING
    private val asking = AgentObservation.ASKS
    private val resting = AgentObservation.RESTING
    private val shell = AgentObservation.SHELL
    private val failed = AgentObservation.FAILED

    private fun look(
        observation: AgentObservation?,
        focused: Boolean = false,
        process: ProcessId? = this.process,
    ) = machine.update(process, observation, focused)

    @Test
    fun aTerminalWithoutAHarnessHasNoState() {
        assertEquals(AgentState.NONE, look(working, process = null))
        assertEquals(AgentState.NONE, machine.state)
    }

    @Test
    fun aHarnessThatIsSeenForTheFirstTimeAndDoesNotWorkIsIdleNotFinished() {
        assertEquals(AgentState.IDLE, look(resting))
        assertEquals(AgentState.IDLE, look(resting))
    }

    @Test
    fun aHarnessThatIsSeenForTheFirstTimeAndAsksIsInYourTurn() {
        assertEquals(AgentState.YOUR_TURN, look(asking))
    }

    @Test
    fun aHarnessThatIsSeenForTheFirstTimeAndWorksIsWorking() {
        assertEquals(AgentState.WORKING, look(working))
    }

    @Test
    fun theStateOfAProcessIsKnownOnlyToTheLookThatSawIt() {
        look(working)

        assertEquals(AgentState.WORKING, machine.stateFor(process))
        assertEquals(AgentState.NONE, machine.stateFor(ProcessId(11, Instant.ofEpochSecond(11))))
        assertEquals(AgentState.NONE, machine.stateFor(null))
    }

    @Test
    fun aHarnessWithoutASignalIsIdleWhateverHappens() {
        assertEquals(AgentState.IDLE, look(null))
        assertEquals(AgentState.IDLE, look(null, focused = true))
    }

    @Test
    fun whenWorkEndsInATerminalThatIsNotFocusedTheStateIsFinishedAndItStays() {
        look(working)

        assertEquals(AgentState.FINISHED, look(resting))
        assertEquals(AgentState.FINISHED, look(resting))
    }

    @Test
    fun whenWorkEndsInTheFocusedTerminalTheStateIsIdleAtOnce() {
        look(working, focused = true)

        assertEquals(AgentState.IDLE, look(resting, focused = true))
    }

    @Test
    fun finishedBecomesIdleWhenTheTerminalGetsTheFocusAndStaysIdleWhenTheFocusLeaves() {
        look(working)
        look(resting)

        assertEquals(AgentState.IDLE, look(resting, focused = true))
        assertEquals(AgentState.IDLE, look(resting, focused = false))
    }

    @Test
    fun finishedStaysWhileSomeOtherTerminalHasTheFocus() {
        look(working)
        look(resting)

        assertEquals(AgentState.FINISHED, look(resting, focused = false))
    }

    @Test
    fun yourTurnStaysUntilTheHarnessWorksAgainWhateverTheFocusIs() {
        look(working)

        assertEquals(AgentState.YOUR_TURN, look(asking))
        assertEquals(AgentState.YOUR_TURN, look(asking, focused = true))
        assertEquals(AgentState.YOUR_TURN, look(asking, focused = false))
        assertEquals(AgentState.WORKING, look(working))
    }

    @Test
    fun whenTheHarnessStopsAskingWithoutWorkingTheUserHasAnsweredAndTheStateIsIdle() {
        look(asking)

        assertEquals(AgentState.IDLE, look(resting))
    }

    @Test
    fun yourTurnThatEndsInTheFocusedTerminalIsIdleToo() {
        look(asking, focused = true)

        assertEquals(AgentState.IDLE, look(resting, focused = true))
    }

    @Test
    fun aHarnessThatWorksAgainLeavesFinished() {
        look(working)
        look(resting)

        assertEquals(AgentState.WORKING, look(working))
        assertEquals(AgentState.FINISHED, look(resting))
    }

    @Test
    fun theHarnessExitsAndTheRowHasNoStateAndStartsFromIdleForTheNextOne() {
        look(working)
        look(resting)

        assertEquals(AgentState.NONE, look(resting, process = null))
        assertEquals(AgentState.IDLE, look(resting))
    }

    // A background shell is the idle look: it takes the place of Idle, and a turn that ends is Finished first.
    @Test
    fun aTurnThatEndsWhileAShellRunsIsFinishedFirstWhenTheTerminalHasNoFocus() {
        look(working)

        assertEquals(AgentState.FINISHED, look(shell))
        assertEquals(AgentState.FINISHED, look(shell))
    }

    @Test
    fun finishedWithAShellBecomesTheClockWhenTheTerminalGetsTheFocusAndStaysItWhenTheFocusLeaves() {
        look(working)
        look(shell)

        assertEquals(AgentState.EXTERNAL_WAIT, look(shell, focused = true))
        assertEquals(AgentState.EXTERNAL_WAIT, look(shell, focused = false))
    }

    @Test
    fun finishedWithoutAShellBecomesIdleWhenTheTerminalGetsTheFocus() {
        look(working)
        look(resting)

        assertEquals(AgentState.IDLE, look(resting, focused = true))
    }

    @Test
    fun aTurnThatEndsInTheFocusedTerminalShowsTheClockAtOnceWhileAShellRuns() {
        look(working, focused = true)

        assertEquals(AgentState.EXTERNAL_WAIT, look(shell, focused = true))
    }

    @Test
    fun aTurnThatEndsInTheFocusedTerminalIsIdleWithoutAShell() {
        look(working, focused = true)

        assertEquals(AgentState.IDLE, look(resting, focused = true))
    }

    @Test
    fun aHarnessThatIsSeenForTheFirstTimeWhileAShellRunsShowsTheClockAndNotFinished() {
        assertEquals(AgentState.EXTERNAL_WAIT, look(shell))
        assertEquals(AgentState.EXTERNAL_WAIT, look(shell, focused = true))
    }

    @Test
    fun idleBecomesTheClockWhenAShellStartsWithoutWorkAndTheClockBecomesIdleWhenItEnds() {
        look(resting)

        assertEquals(AgentState.EXTERNAL_WAIT, look(shell))
        assertEquals(AgentState.IDLE, look(resting))
    }

    @Test
    fun whenTheShellEndsAndNothingFollowsTheClockBecomesIdleAndNotFinished() {
        look(shell)
        look(shell, focused = true)

        assertEquals(AgentState.IDLE, look(resting, focused = true))
        look(shell)
        assertEquals(AgentState.IDLE, look(resting))
    }

    @Test
    fun aFinishedThatTheUserHasNotSeenStaysFinishedWhateverTheShellDoes() {
        look(working)
        look(shell)

        assertEquals(AgentState.FINISHED, look(resting))
        assertEquals(AgentState.FINISHED, look(shell))
        assertEquals(AgentState.FINISHED, look(resting))
    }

    @Test
    fun theClockGoesBackToWorkWhenTheAgentWorksAndTheEndOfThatTurnIsFinishedAgain() {
        look(shell)

        assertEquals(AgentState.WORKING, look(working))
        assertEquals(AgentState.FINISHED, look(shell))
    }

    @Test
    fun theClockBecomesYourTurnWhenTheHarnessAsksAndTheFocusDoesNotClearIt() {
        look(shell)

        assertEquals(AgentState.YOUR_TURN, look(asking))
        assertEquals(AgentState.YOUR_TURN, look(asking, focused = true))
    }

    @Test
    fun yourTurnBecomesTheClockWhenTheQuestionGoesAndAShellRunsAndIdleWhenNoShellRuns() {
        look(asking)
        assertEquals(AgentState.EXTERNAL_WAIT, look(shell))

        look(asking)
        assertEquals(AgentState.IDLE, look(resting))
    }

    @Test
    fun whenTheHarnessExitsWhileTheClockShowsTheRowHasNoStateAndTheNextHarnessStartsFromTheIdleLook() {
        look(shell)

        assertEquals(AgentState.NONE, look(shell, process = null))
        assertEquals(AgentState.IDLE, look(resting))
    }

    @Test
    fun aHarnessThatReplacesOneThatWasFinishedWithAShellStartsFromTheIdleLookAndNotFromFinished() {
        look(working)
        look(shell)

        assertEquals(AgentState.EXTERNAL_WAIT, look(shell, process = ProcessId(11, Instant.ofEpochSecond(11))))
        assertEquals(AgentState.IDLE, look(resting, process = ProcessId(12, Instant.ofEpochSecond(12))))
    }

    @Test
    fun aHarnessWithoutASignalNeverWaitsForAShell() {
        assertEquals(AgentState.IDLE, look(null))
    }

    @Test
    fun aHarnessThatReplacesAnotherInTheTerminalStartsFromIdleAndNotFromFinished() {
        look(working)
        look(resting)
        val other = ProcessId(11, Instant.ofEpochSecond(11))

        assertEquals(AgentState.IDLE, look(resting, process = other))
    }

    @Test
    fun aHarnessThatReplacesAnotherAndWorksIsWorking() {
        look(resting)

        assertEquals(AgentState.WORKING, look(working, process = ProcessId(11, Instant.ofEpochSecond(11))))
    }

    @Test
    fun theSameIdWithAnotherStartTimeIsAnotherProcess() {
        look(working)
        look(resting)

        assertEquals(AgentState.IDLE, look(resting, process = ProcessId(10, Instant.ofEpochSecond(99))))
    }

    @Test
    fun aHarnessWithoutASignalThatIsReplacedByOneWithASignalStartsFromIdle() {
        look(null)

        assertEquals(AgentState.IDLE, look(resting, process = ProcessId(11, null)))
    }

    // Failed is the Finished of a turn that ended with an error: the same look at the focus, the same stay while the terminal has none.
    @Test
    fun whenWorkEndsWithAnErrorInATerminalThatIsNotFocusedTheStateIsFailedAndItStays() {
        look(working)

        assertEquals(AgentState.FAILED, look(failed))
        assertEquals(AgentState.FAILED, look(failed))
    }

    @Test
    fun whenWorkEndsWithAnErrorInTheFocusedTerminalTheStateIsIdleAtOnce() {
        look(working, focused = true)

        assertEquals(AgentState.IDLE, look(failed, focused = true))
    }

    @Test
    fun failedBecomesIdleWhenTheTerminalGetsTheFocusAndStaysIdleWhenTheFocusLeavesWhileTheSignalStays() {
        look(working)
        look(failed)

        assertEquals(AgentState.IDLE, look(failed, focused = true))
        assertEquals(AgentState.IDLE, look(failed, focused = false))
        assertEquals(AgentState.IDLE, look(resting))
    }

    @Test
    fun failedStaysWhileTheHarnessRestsAndTheTerminalHasNoFocus() {
        look(working)
        look(failed)

        assertEquals(AgentState.FAILED, look(resting))
        assertEquals(AgentState.FAILED, look(shell))
        assertEquals(AgentState.FAILED, look(resting))
    }

    @Test
    fun failedBecomesIdleWhenTheTerminalGetsTheFocusWhileTheHarnessRests() {
        look(working)
        look(failed)

        assertEquals(AgentState.IDLE, look(resting, focused = true))
        assertEquals(AgentState.IDLE, look(resting))
    }

    @Test
    fun workAndAQuestionReplaceFailed() {
        look(working)
        look(failed)
        assertEquals(AgentState.WORKING, look(working))

        look(failed)
        assertEquals(AgentState.YOUR_TURN, look(asking))
    }

    @Test
    fun aFailureAfterAQuestionOrAnUnseenFinishIsFailed() {
        look(asking)
        assertEquals(AgentState.FAILED, look(failed))

        look(working)
        look(resting)
        assertEquals(AgentState.FINISHED, look(resting))
        assertEquals(AgentState.FAILED, look(failed))
    }

    @Test
    fun aFailureThatTheHarnessStillSignalsAfterTheUserLookedIsTheIdleLook() {
        look(resting)
        assertEquals(AgentState.IDLE, look(failed))

        look(shell)
        assertEquals(AgentState.IDLE, look(failed))
    }

    @Test
    fun aFailureThatIsSeenForTheFirstTimeIsTheIdleLook() {
        assertEquals(AgentState.IDLE, look(failed))
    }

    @Test
    fun aHarnessThatReplacesOneThatFailedStartsFromIdleAndNotFromFailed() {
        look(working)
        look(failed)

        assertEquals(AgentState.IDLE, look(resting, process = ProcessId(11, Instant.ofEpochSecond(11))))
    }
}
