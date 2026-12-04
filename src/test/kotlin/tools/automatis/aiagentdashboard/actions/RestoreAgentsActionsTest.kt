package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.components.service
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentRecord
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.NamedProject
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.model.newTestModel
import tools.automatis.aiagentdashboard.terminal.TestTerminalService

/** The two actions of the context menu of the panel that restore agents: where they are visible, and what they do. */
class RestoreAgentsActionsTest : BasePlatformTestCase() {
    private val manager get() = ActionManager.getInstance()
    private val restoreAgents get() = manager.getAction("AiAgentDashboard.RestoreAgents")
    private val restoreAgent get() = manager.getAction("AiAgentDashboard.RestoreAgent")
    private val first = "11111111-1111-1111-1111-111111111111"
    private val codex = Harness("codex", "Codex")

    private fun updated(
        action: com.intellij.openapi.actionSystem.AnAction,
        context: DataContext,
    ): Presentation {
        val event = TestActionEvent.createTestEvent(action, context)
        ActionUtil.updateAction(action, event)
        return event.presentation
    }

    private fun contextOf(target: ProjectEntry?) = SimpleDataContext.builder().add(AiAgentDashboardPanel.TARGET_PROJECT, target).build()

    private fun contextOf(target: TerminalTarget?) = SimpleDataContext.builder().add(AiAgentDashboardPanel.TARGET_TERMINAL, target).build()

    // The model of the application, because the actions use it: the project has one agent that can be restored, and two of one harness that cannot.
    private fun modelWithAnOffer(): AiAgentDashboardModel {
        TestTerminalService.install(project, testRootDisposable)
        val model = newTestModelOfTheApplication()
        val id = AiAgentDashboardModel.idOf(project)
        service<AiAgentDashboardExpansionState>().setAgentRecords(
            id,
            listOf(
                AgentRecord("one", 0, "claude-code", first),
                AgentRecord("two", 0, "codex", null),
                AgentRecord("four", 0, "codex", null),
            ),
        )
        model.projectClosed(project)
        model.projectOpened(project)
        model.setTerminals(
            project,
            listOf(
                TerminalEntry("t1", "one", TerminalState.NOT_STARTED),
                TerminalEntry("t2", "two", TerminalState.NOT_STARTED),
                TerminalEntry("t3", "three", TerminalState.RUNNING, codex, AgentState.IDLE),
                TerminalEntry("t4", "four", TerminalState.NOT_STARTED),
            ),
        )
        model.tabsListed(id, null)
        return model
    }

    private fun newTestModelOfTheApplication(): AiAgentDashboardModel {
        val model = service<AiAgentDashboardModel>()
        com.intellij.openapi.util.Disposer.register(testRootDisposable) {
            model.setTerminals(project, emptyList())
            service<AiAgentDashboardExpansionState>().loadState(AiAgentDashboardExpansionState.State())
        }
        return model
    }

    fun testTheActionsAreRegisteredWithTheirTextsAndUpdateInTheBackground() {
        assertInstanceOf(restoreAgents, RestoreAgentsAction::class.java)
        assertInstanceOf(restoreAgent, RestoreAgentAction::class.java)
        assertEquals("Restore Previous Sessions", restoreAgents.templatePresentation.text)
        assertEquals("Restore Previous Session", restoreAgent.templatePresentation.text)
        assertEquals(ActionUpdateThread.BGT, restoreAgents.actionUpdateThread)
        assertEquals(ActionUpdateThread.BGT, restoreAgent.actionUpdateThread)
    }

    fun testTheActionsAreInTheContextMenuOfARow() {
        val popup = manager.getAction("AiAgentDashboard.TreePopup") as com.intellij.openapi.actionSystem.ActionGroup
        val children = popup.getChildren(null).map { manager.getId(it) }

        // Restore All, in the first part of the menu of a project, does the work of Restore Agents there.
        assertFalse("AiAgentDashboard.RestoreAgents" in children)
        assertTrue("AiAgentDashboard.RestoreAgent" in children)
    }

    fun testNeitherActionIsAvailableWithoutATargetOrWithAnotherKindOfTarget() {
        for (action in listOf(restoreAgents, restoreAgent)) {
            for (context in listOf(contextOf(null as ProjectEntry?), contextOf(null as TerminalTarget?))) {
                val presentation = updated(action, context)

                assertFalse(presentation.isEnabled)
                assertFalse(presentation.isVisible)
            }
        }
        assertFalse(updated(restoreAgents, contextOf(TerminalTarget("/work/alpha", "t1"))).isVisible)
        assertFalse(updated(restoreAgent, contextOf(ProjectEntry("/work/alpha", "alpha", "/work/alpha"))).isVisible)
    }

    fun testRestoreAgentsIsVisibleOnlyForAProjectThatHasSomethingToRestore() {
        modelWithAnOffer()
        val id = AiAgentDashboardModel.idOf(project)

        assertTrue(updated(restoreAgents, contextOf(ProjectEntry(id, "this", id))).isVisible)
        assertTrue(updated(restoreAgents, contextOf(ProjectEntry(id, "this", id))).isEnabled)
        assertFalse(
            "another project has nothing",
            updated(restoreAgents, contextOf(ProjectEntry("/work/other", "other", "/work/other"))).isVisible,
        )
    }

    fun testRestoreAgentIsVisibleOnlyForANotStartedTerminalThatHasARecord() {
        modelWithAnOffer()
        val id = AiAgentDashboardModel.idOf(project)

        assertTrue(updated(restoreAgent, contextOf(TerminalTarget(id, "t1"))).isVisible)
        assertTrue(
            "a terminal that is not restored is told why in the result",
            updated(restoreAgent, contextOf(TerminalTarget(id, "t2"))).isVisible,
        )
        assertFalse("a terminal that runs", updated(restoreAgent, contextOf(TerminalTarget(id, "t3"))).isVisible)
        assertFalse(updated(restoreAgent, contextOf(TerminalTarget("/work/other", "t1"))).isVisible)
    }

    fun testNothingIsVisibleWhenTheTabsWereNotListed() {
        val model = service<AiAgentDashboardModel>()
        TestTerminalService.install(project, testRootDisposable)
        val id = AiAgentDashboardModel.idOf(project)
        service<AiAgentDashboardExpansionState>().setAgentRecords(id, listOf(AgentRecord("one", 0, "claude-code", first)))
        newTestModelOfTheApplication()
        model.projectClosed(project)
        model.projectOpened(project)
        model.setTerminals(project, listOf(TerminalEntry("t1", "one", TerminalState.NOT_STARTED)))

        assertFalse(updated(restoreAgents, contextOf(ProjectEntry(id, "this", id))).isVisible)
        assertFalse(updated(restoreAgent, contextOf(TerminalTarget(id, "t1"))).isVisible)
    }
}
