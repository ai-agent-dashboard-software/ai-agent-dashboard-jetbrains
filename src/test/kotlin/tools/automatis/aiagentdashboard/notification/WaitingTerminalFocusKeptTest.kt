package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import tools.automatis.aiagentdashboard.ColumnsTestCase
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import javax.swing.JPanel

/**
 * Focus Mode keeps a terminal listed while the keyboard focus is in a panel, see [AiAgentDashboardModel.listedForFocus]. The notifier
 * does not follow that: it looks at the terminal that has the keyboard focus, so a terminal that the user came from is not looked at
 * while the user is in the panel, and it notifies when its agent waits, as a terminal in another window does.
 */
internal class WaitingTerminalFocusKeptTest : ColumnsTestCase() {
    private lateinit var fixture: NotifierFixture
    private val terminalView = JPanel()
    private val inThePanel = JPanel().also { it.putClientProperty(AiAgentDashboardModel.PANEL_MARK, true) }
    private val target get() = TerminalTarget(AiAgentDashboardModel.idOf(project), "w")
    private var state = AgentState.WORKING

    override fun setUp() {
        super.setUp()
        fixture = NotifierFixture()
        Disposer.register(testRootDisposable, fixture.notifier)
        model.terminalHeldBy = { component -> target.takeIf { component === terminalView } }
        publish()
    }

    private fun publish() {
        model.setTerminals(project, listOf(TerminalEntry("w", "build", TerminalState.RUNNING, claude, state)))
        settle()
        fixture.notifier.evaluate(model.projects.value, model.focusedTerminal.value)
    }

    private fun focus(component: Component?) {
        model.focusOwnerChanged(component)
        settle()
        fixture.notifier.evaluate(model.projects.value, model.focusedTerminal.value)
    }

    fun testATerminalThatTheUserCameFromAndThatIsListedForTheFocusNotifiesWhenItsAgentWaitsWhileTheUserIsInThePanel() {
        focus(terminalView)
        focus(inThePanel)
        assertEquals("the row is kept", target, model.listedForFocus.value)
        assertNull("the terminal does not have the focus", model.focusedTerminal.value)

        state = AgentState.YOUR_TURN
        publish()

        assertEquals(1, fixture.alerts.balloons.size)
        assertEquals(listOf("1"), fixture.badge.calls)
    }

    fun testATerminalThatHasTheFocusDoesNotNotifyAndStillCounts() {
        focus(terminalView)

        state = AgentState.FINISHED
        publish()

        assertEquals("the terminal has the focus", 0, fixture.alerts.balloons.size)
        assertEquals(listOf("1"), fixture.badge.calls)
    }

    fun testANotificationOfAKeptTerminalGoesWhenTheFocusReturnsToIt() {
        focus(terminalView)
        focus(inThePanel)
        state = AgentState.FINISHED
        publish()
        assertEquals(1, fixture.alerts.live.size)

        focus(terminalView)

        assertEquals("the normal rule: the terminal gets the focus", 0, fixture.alerts.live.size)
    }
}
