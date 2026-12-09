package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.Toggleable
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

class FocusModeActionTest : BasePlatformTestCase() {
    // The registered action has its text and icon from the plugin descriptor, a new instance has none.
    private val action get() = ActionManager.getInstance().getAction("AiAgentDashboard.FocusMode")
    private val model get() = service<AiAgentDashboardModel>()

    override fun tearDown() {
        try {
            // The mode that the product starts with.
            model.setFocusMode(true)
        } finally {
            super.tearDown()
        }
    }

    private fun updated(): Presentation {
        val event = TestActionEvent.createTestEvent(action, SimpleDataContext.EMPTY_CONTEXT)
        ActionUtil.updateAction(action, event)
        return event.presentation
    }

    // The action is registered with a text, so Find Action lists it. It keeps its id; its text is the one of the inverted button.
    fun testActionIsRegisteredWithTheTitleCaseTextAndADescription() {
        assertInstanceOf(action, FocusModeAction::class.java)
        assertEquals("Show All Terminals", action.templatePresentation.text)
        assertEquals("Show all terminals, or only the agents that wait for you (Focus Mode)", action.templatePresentation.description)
    }

    // The tooltip of the button of the title says what the list shows now, in the wording of the onboarding message; the name stays the same.
    fun testTheTooltipSaysWhatTheListShowsInEachState() {
        val on = "Only agents that wait for you are shown. Turn Focus Mode off to see all terminals."
        val off = "All terminals are shown. Turn Focus Mode on to see only agents that wait for you."
        model.setFocusMode(true)
        val whileOn = updated()
        assertEquals(on, whileOn.description)
        assertEquals("Show All Terminals", whileOn.text)

        model.setFocusMode(false)
        val whileOff = updated()
        assertEquals(off, whileOff.description)
        assertEquals("Show All Terminals", whileOff.text)
    }

    // The action is positive, "Show All Terminals", so its icon is the plain console icon of the platform: no slash, which over the focus frame read as an arrow.
    fun testTheIconIsThePlainConsoleIconOfThePlatform() {
        assertSame(AllIcons.Nodes.Console, action.templatePresentation.icon)
    }

    // The mode is on for a fresh install: no stored value means on, and the button is not pressed.
    fun testAFreshInstallHasTheModeOnAndTheButtonNotPressed() {
        assertTrue(AiAgentDashboardExpansionState.State().focusMode)
        assertTrue(model.focusMode.value)
        assertFalse(Toggleable.isSelected(updated()))
    }

    fun testActionUpdatesInTheBackgroundAndWorksWhileIndexing() {
        assertEquals(ActionUpdateThread.BGT, action.actionUpdateThread)
        assertInstanceOf(action, DumbAware::class.java)
    }

    // The button is the inverse of the mode: it is pressed while the mode is off, which is while all terminals are listed.
    fun testActionIsSelectedWhileTheModeIsOffAndNotWhileItIsOn() {
        model.setFocusMode(false)
        val presentation = updated()
        assertTrue(presentation.isEnabledAndVisible)
        assertTrue(Toggleable.isSelected(presentation))

        model.setFocusMode(true)

        assertFalse(Toggleable.isSelected(updated()))
    }

    fun testPerformingTheActionSwitchesTheModeBackAndForth() {
        model.setFocusMode(true)

        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, SimpleDataContext.EMPTY_CONTEXT))
        assertFalse(model.focusMode.value)
        assertTrue(Toggleable.isSelected(updated()))

        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, SimpleDataContext.EMPTY_CONTEXT))
        assertTrue(model.focusMode.value)
        assertFalse(Toggleable.isSelected(updated()))
    }

    // The Agents Only filter was removed: its action is not registered, so Find Action does not list it.
    fun testTheActionOfTheRemovedAgentsOnlyFilterIsNotRegistered() {
        assertNull(ActionManager.getInstance().getAction("AiAgentDashboard.AgentsOnly"))
        assertEquals(
            emptyList<String>(),
            ActionManager.getInstance().getActionIdList("AiAgentDashboard.").filter { it.contains("AgentsOnly") },
        )
    }

    fun testTheActionIsNotInTheContextMenuOfARow() {
        val popup = ActionManager.getInstance().getAction("AiAgentDashboard.TreePopup") as ActionGroup

        assertTrue(popup.getChildren(null).none { it === action })
    }
}
