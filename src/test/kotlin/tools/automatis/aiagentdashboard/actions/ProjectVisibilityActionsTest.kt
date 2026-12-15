package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.model.AiAgentDashboardHiddenProjects
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.terminal.TestTerminalService

class ProjectVisibilityActionsTest : BasePlatformTestCase() {
    private val alpha = ProjectEntry("/work/alpha", "alpha", "/work/alpha")
    private val beta = ProjectEntry("/work/beta", "beta", "/work/beta")
    private val hiddenGamma = ProjectEntry("/work/gamma", "gamma", "/work/gamma", hidden = true)

    // The registered actions have their texts from the plugin descriptor, a new instance has none.
    private val hide get() = ActionManager.getInstance().getAction("AiAgentDashboard.HideProject")
    private val show get() = ActionManager.getInstance().getAction("AiAgentDashboard.ShowProject")
    private val hiddenProjects get() = service<AiAgentDashboardHiddenProjects>()

    override fun setUp() {
        super.setUp()
        // The actions use the application's model, which starts the terminal service of the open project.
        TestTerminalService.install(project, testRootDisposable)
        val ids = listOf(alpha, beta, hiddenGamma).map { it.id }
        Disposer.register(testRootDisposable) { ids.forEach { hiddenProjects.setHidden(it, false) } }
    }

    private fun updated(
        action: AnAction,
        target: ProjectEntry?,
    ): Presentation {
        val context = SimpleDataContext.builder().add(AiAgentDashboardPanel.TARGET_PROJECT, target).build()
        val event = TestActionEvent.createTestEvent(action, context)
        action.update(event)
        return event.presentation
    }

    private fun perform(
        action: AnAction,
        target: ProjectEntry,
    ) {
        val context = SimpleDataContext.builder().add(AiAgentDashboardPanel.TARGET_PROJECT, target).build()
        action.actionPerformed(TestActionEvent.createTestEvent(action, context))
    }

    private fun assertShown(
        presentation: Presentation,
        text: String,
    ) {
        assertTrue(presentation.isEnabled)
        assertTrue(presentation.isVisible)
        assertEquals(text, presentation.text)
    }

    private fun assertUnavailable(presentation: Presentation) {
        assertFalse(presentation.isEnabled)
        assertFalse(presentation.isVisible)
    }

    fun testAVisibleProjectEnablesOnlyHideProject() {
        assertShown(updated(hide, alpha), "Hide Project")
        assertUnavailable(updated(show, alpha))
    }

    // The row of a hidden project exists only while the user visits it, and its menu offers Unhide Project in place of Hide Project.
    fun testAHiddenProjectThatIsVisitedEnablesOnlyShowProject() {
        assertShown(updated(show, hiddenGamma), "Unhide Project")
        assertUnavailable(updated(hide, hiddenGamma))
    }

    fun testWithoutATargetNeitherActionIsEnabledOrVisible() {
        assertUnavailable(updated(hide, null))
        assertUnavailable(updated(show, null))
    }

    fun testShowProjectShowsForGoodExactlyTheTargetProject() {
        hiddenProjects.setHidden(hiddenGamma.id, true)
        hiddenProjects.setHidden(alpha.id, true)

        perform(show, hiddenGamma)

        assertFalse(hiddenProjects.isHidden(hiddenGamma.id))
        assertTrue("another hidden project stays hidden", hiddenProjects.isHidden(alpha.id))
    }

    fun testHideProjectHidesExactlyTheTargetProject() {
        perform(hide, alpha)

        assertTrue(hiddenProjects.isHidden(alpha.id))
        assertFalse(hiddenProjects.isHidden(beta.id))
        assertFalse(hiddenProjects.isHidden(hiddenGamma.id))
    }

    fun testBothActionsUpdateInTheBackground() {
        assertEquals(ActionUpdateThread.BGT, hide.actionUpdateThread)
        assertEquals(ActionUpdateThread.BGT, show.actionUpdateThread)
    }

    fun testTheActionsAndThePopupGroupAreRegisteredInThePluginDescriptor() {
        val manager = ActionManager.getInstance()

        assertInstanceOf(manager.getAction("AiAgentDashboard.HideProject"), HideProjectAction::class.java)
        assertInstanceOf(manager.getAction("AiAgentDashboard.ShowProject"), ShowProjectAction::class.java)
        val group = manager.getAction("AiAgentDashboard.TreePopup") as ActionGroup
        assertEquals(
            listOf(
                "AiAgentDashboard.SessionHistory",
                "AiAgentDashboard.SwitchToTerminal",
                "AiAgentDashboard.RenameTerminal",
                "AiAgentDashboard.RestoreAgent",
                "AiAgentDashboard.ChangeProjectColour",
                "AiAgentDashboard.HideProject",
                "AiAgentDashboard.ShowProject",
            ),
            group.getChildren(null).map { manager.getId(it) },
        )
        assertEquals("Hide Project", manager.getAction("AiAgentDashboard.HideProject").templatePresentation.text)
        assertEquals("Unhide Project", manager.getAction("AiAgentDashboard.ShowProject").templatePresentation.text)
    }
}
