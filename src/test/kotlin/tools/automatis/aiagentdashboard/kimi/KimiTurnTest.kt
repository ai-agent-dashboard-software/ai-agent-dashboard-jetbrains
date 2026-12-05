package tools.automatis.aiagentdashboard.kimi

import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.agent.TitleSignal

class KimiTurnTest {
    private val turn = KimiTurn()

    private fun event(
        event: KimiEvent,
        number: Long? = null,
        tool: String? = null,
    ) {
        turn.accept(KimiHookLine(1, event, number, tool))
    }

    private fun assertSignal(expected: TitleSignal) = assertEquals(expected, turn.signal)

    @Test
    fun nothingHappenedIsRest() {
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun aTurnWorksUntilStop() {
        event(KimiEvent.TurnStarted, 1)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.Stop, 1)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun interruptEndsATurnToo() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.Interrupt, 1)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun aTurnThatEndsWithAFailureIsFailedUntilTheNextTurnStarts() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.StopFailure, 1)
        assertSignal(TitleSignal.FAILED)
        event(KimiEvent.TurnStarted, 2)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.Stop, 2)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun interruptAndTheEndOfTheSessionTakeAFailureAway() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.StopFailure, 1)
        event(KimiEvent.Interrupt, 1)
        assertSignal(TitleSignal.OTHER)

        event(KimiEvent.TurnStarted, 2)
        event(KimiEvent.StopFailure, 2)
        event(KimiEvent.SessionEnd)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun aFailedTurnStaysFailedWhateverLateEventsComeAfterIt() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.StopFailure, 1)
        event(KimiEvent.Stop, 1)
        event(KimiEvent.PostToolUse, tool = "AskUserQuestion")
        event(KimiEvent.PermissionRequest, 1)
        event(KimiEvent.SubagentStop)
        assertSignal(TitleSignal.FAILED)
    }

    @Test
    fun aFailureThatComesAfterTheEndOfTheTurnIsIgnored() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.Stop, 1)
        event(KimiEvent.StopFailure, 1)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun theFailureOfAnEarlierTurnDoesNotEndALaterOne() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.Stop, 1)
        event(KimiEvent.TurnStarted, 2)
        event(KimiEvent.StopFailure, 1)
        assertSignal(TitleSignal.WORKING)
    }

    @Test
    fun aFailureThatEndsAQuestionIsFailed() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.PermissionRequest, 1)
        event(KimiEvent.StopFailure, 1)
        assertSignal(TitleSignal.FAILED)
    }

    @Test
    fun theFailureOfASubagentDoesNotEndTheTurnOfTheAgent() {
        event(KimiEvent.TurnStarted, 3)
        event(KimiEvent.SubagentStart)
        event(KimiEvent.StopFailure, 3)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.SubagentStop)
        event(KimiEvent.StopFailure, 3)
        assertSignal(TitleSignal.FAILED)
    }

    @Test
    fun aPermissionAsksFromTheRequestToTheResult() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.PermissionRequest, 1)
        assertSignal(TitleSignal.ASKS)
        event(KimiEvent.PermissionResult, 1)
        assertSignal(TitleSignal.WORKING)
    }

    @Test
    fun theQuestionAndPlanToolsAskFromBeforeToAfterTheCall() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.PreToolUse, tool = "AskUserQuestion")
        assertSignal(TitleSignal.ASKS)
        event(KimiEvent.PostToolUse, tool = "AskUserQuestion")
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.PreToolUse, tool = "ExitPlanMode")
        assertSignal(TitleSignal.ASKS)
        event(KimiEvent.PostToolUseFailure, tool = "ExitPlanMode")
        assertSignal(TitleSignal.WORKING)
    }

    @Test
    fun anotherToolDoesNotAsk() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.PreToolUse, tool = "Bash")
        assertSignal(TitleSignal.WORKING)
    }

    @Test
    fun aTurnThatEndsWhileAskingEndsTheQuestionToo() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.PermissionRequest, 1)
        event(KimiEvent.Interrupt, 1)
        assertSignal(TitleSignal.OTHER)
        event(KimiEvent.TurnStarted, 2)
        assertSignal(TitleSignal.WORKING)
    }

    @Test
    fun aLateToolEventOfAnEndedTurnIsIgnored() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.Stop, 1)
        event(KimiEvent.PostToolUse, tool = "AskUserQuestion")
        event(KimiEvent.PermissionRequest, 1)
        event(KimiEvent.PreToolUse, tool = "AskUserQuestion")
        assertSignal(TitleSignal.OTHER)
        event(KimiEvent.TurnStarted, 2)
        assertSignal(TitleSignal.WORKING)
    }

    @Test
    fun theStopOfAnEarlierTurnDoesNotEndALaterOne() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.Stop, 1)
        event(KimiEvent.TurnStarted, 2)
        event(KimiEvent.Stop, 1)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.Stop, 2)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun theTurnAndStopOfASubagentDoNotEndTheTurnOfTheAgent() {
        event(KimiEvent.TurnStarted, 3)
        event(KimiEvent.SubagentStart)
        event(KimiEvent.TurnStarted, 3)
        event(KimiEvent.Stop, 3)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.SubagentStop)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.Stop, 3)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun twoSubagentsAreCounted() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.SubagentStart)
        event(KimiEvent.SubagentStart)
        event(KimiEvent.SubagentStop)
        event(KimiEvent.Stop, 1)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.SubagentStop)
        event(KimiEvent.Stop, 1)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun interruptEndsTheTurnAlsoWhileSubagentsRun() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.SubagentStart)
        event(KimiEvent.Interrupt, 1)
        assertSignal(TitleSignal.OTHER)
        event(KimiEvent.TurnStarted, 2)
        event(KimiEvent.Stop, 2)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun aSubagentStartThatComesWhileNoTurnIsOpenDoesNotSwallowTheNextTurn() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.Stop, 1)
        event(KimiEvent.SubagentStart)

        event(KimiEvent.TurnStarted, 2)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.Stop, 2)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun aSubagentStartBeforeAnyTurnIsIgnored() {
        event(KimiEvent.SubagentStart)
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.Stop, 1)

        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun aSubagentStopWithoutAStartIsIgnored() {
        event(KimiEvent.SubagentStop)
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.Stop, 1)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun theEndOfTheSessionEndsEverything() {
        event(KimiEvent.TurnStarted, 1)
        event(KimiEvent.PermissionRequest, 1)
        event(KimiEvent.SubagentStart)
        event(KimiEvent.SessionEnd)
        assertSignal(TitleSignal.OTHER)
    }

    @Test
    fun aTurnWithoutANumberStillWorks() {
        event(KimiEvent.TurnStarted)
        assertSignal(TitleSignal.WORKING)
        event(KimiEvent.Stop)
        assertSignal(TitleSignal.OTHER)
    }
}
