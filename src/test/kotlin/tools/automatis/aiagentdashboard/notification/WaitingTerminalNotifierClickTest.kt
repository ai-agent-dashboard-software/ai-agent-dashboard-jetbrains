package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.model.newTestModel
import tools.automatis.aiagentdashboard.terminal.TestTerminalService

/** The click on a system notification, wired to a real model, as the service wires it. */
class WaitingTerminalNotifierClickTest : BasePlatformTestCase() {
    private lateinit var model: AiAgentDashboardModel
    private val alerts = FakeAlerts()
    private val raised = mutableListOf<Project>()

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
        model = newTestModel(testRootDisposable)
        model.raiseWindow = { raised += it }
        // The switch runs in place, so that an assertion after the click sees what the real model did. WaitingSwitchModalityTest has the
        // real queue.
        val notifier =
            WaitingTerminalNotifier(
                model.projects,
                model.focusedTerminal,
                alerts,
                FakeBadge(),
                FakeActivity(),
                model::focusTerminal,
                whenNoModalDialog = { _, task -> task() },
            )
        Disposer.register(testRootDisposable, notifier)
        val entry = TerminalEntry("t1", "claude", TerminalState.RUNNING, agentState = AgentState.WORKING)
        model.setTerminals(project, listOf(entry))
        notifier.evaluate(model.projects.value, null)
        model.setTerminals(project, listOf(entry.copy(agentState = AgentState.YOUR_TURN)))
        notifier.evaluate(model.projects.value, null)
    }

    fun testTheClickOfATerminalThatIsNotInTheModelAnyMoreDoesNothingAndDoesNotThrow() {
        assertEquals(1, alerts.systemShown.size)
        model.setTerminals(project, emptyList())

        alerts.systemShown.single().onClick()

        assertTrue("no window is raised for a terminal that is gone", raised.isEmpty())
    }

    fun testTheClickOfATerminalThatIsInTheModelButNotInTheTerminalServiceDoesNothingAndDoesNotThrow() {
        // The model lists the terminal, but the service of the project has no such terminal (it closed, and the list is not republished yet).
        alerts.systemShown.single().onClick()

        assertTrue("the terminal is resolved first, and a closed terminal raises nothing", raised.isEmpty())
    }
}
