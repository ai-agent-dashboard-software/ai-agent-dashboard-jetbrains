package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.NavigationTestSupport
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry

class SwitchToTerminalActionTest : BasePlatformTestCase() {
    // The registered action has its text from the plugin descriptor, a new instance has none.
    private val action get() = ActionManager.getInstance().getAction("AiAgentDashboard.SwitchToTerminal")

    private fun updated(context: DataContext): Presentation {
        val event = TestActionEvent.createTestEvent(action, context)
        ActionUtil.updateAction(action, event)
        return event.presentation
    }

    private fun contextOf(target: TerminalTarget?) = SimpleDataContext.builder().add(AiAgentDashboardPanel.TARGET_TERMINAL, target).build()

    fun testActionIsRegisteredWithTheTitleCaseText() {
        assertInstanceOf(action, SwitchToTerminalAction::class.java)
        assertEquals("Switch to Terminal", action.templatePresentation.text)
    }

    fun testActionUpdatesInTheBackground() {
        assertEquals(ActionUpdateThread.BGT, action.actionUpdateThread)
    }

    fun testActionIsEnabledAndVisibleForATerminalTarget() {
        val presentation = updated(contextOf(TerminalTarget("/work/alpha", "t1")))

        assertTrue(presentation.isEnabled)
        assertTrue(presentation.isVisible)
        assertEquals("Switch to Terminal", presentation.text)
    }

    fun testActionIsNotAvailableWithoutATerminalTarget() {
        val presentation = updated(contextOf(null))

        assertFalse(presentation.isEnabled)
        assertFalse(presentation.isVisible)
    }

    fun testActionIsNotAvailableForAProjectTarget() {
        val project = ProjectEntry("/work/alpha", "alpha", "/work/alpha")

        val presentation = updated(SimpleDataContext.builder().add(AiAgentDashboardPanel.TARGET_PROJECT, project).build())

        assertFalse(presentation.isEnabled)
        assertFalse(presentation.isVisible)
    }

    fun testActionPerformedSwitchesToTheTerminalOfTheTarget() {
        val tabs = NavigationTestSupport.listProjectWithTwoRestoredTabs(project, testRootDisposable)
        assertEquals(
            "First",
            tabs.toolWindow.contentManager.selectedContent
                ?.displayName,
        )
        val target = TerminalTarget(AiAgentDashboardModel.idOf(project), tabs.second.id)

        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, contextOf(target)))
        // The selection is made by the event queue, in a later turn, see PlatformCall.
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(
            "Second",
            tabs.toolWindow.contentManager.selectedContent
                ?.displayName,
        )
    }

    fun testActionPerformedWithoutATargetDoesNothing() {
        val tabs = NavigationTestSupport.listProjectWithTwoRestoredTabs(project, testRootDisposable)

        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, contextOf(null)))

        assertEquals(
            "First",
            tabs.toolWindow.contentManager.selectedContent
                ?.displayName,
        )
    }
}
