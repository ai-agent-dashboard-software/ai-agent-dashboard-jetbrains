package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState

/**
 * The frame of a terminal that the user goes to by a notification flashes: the switch asks for it, see `AiAgentDashboardModel.focusTerminal`, and the notifier only
 * switches, in the task that waits for a modal dialog to close, and makes one switch for each use of a notification.
 */
class WaitingFrameFlashTest {
    private val root = Disposer.newDisposable()
    private val fixture = NotifierFixture().also { Disposer.register(root, it.notifier) }

    @After
    fun end() {
        Disposer.dispose(root)
    }

    private fun alpha(state: AgentState) = project("/work/alpha", "alpha", terminal("t1", state))

    private fun waiting() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))
    }

    @Test
    fun `the action of the balloon makes the switch that asks for the frame`() {
        waiting()

        fixture.alerts.live
            .single()
            .onSwitch()

        assertEquals(listOf(TerminalTarget("/work/alpha", "t1")), fixture.switched)
    }

    @Test
    fun `the click on the system notification makes the switch too, also when the terminal does not wait any more`() {
        waiting()
        fixture.update(alpha(AgentState.WORKING))

        fixture.alerts.systemShown
            .single()
            .onClick()

        assertEquals(1, fixture.switched.size)
    }

    @Test
    fun `a terminal that only notifies, and a notifier that ended, make no switch`() {
        waiting()
        assertEquals(emptyList<TerminalTarget>(), fixture.switched)

        val click =
            fixture.alerts.systemShown
                .single()
                .onClick
        Disposer.dispose(fixture.notifier)
        click()

        assertEquals(emptyList<TerminalTarget>(), fixture.switched)
    }
}
