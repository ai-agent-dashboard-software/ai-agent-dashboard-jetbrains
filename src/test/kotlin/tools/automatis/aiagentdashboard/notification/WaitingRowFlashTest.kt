package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState

/** When the notifier tells the rows to flash: exactly when it notifies, and it ends the flash when the terminal does not wait or is seen. */
class WaitingRowFlashTest {
    private val root = Disposer.newDisposable()
    private val flasher = RecordingFlasher()
    private val fixture = NotifierFixture(flasher).also { Disposer.register(root, it.notifier) }
    private val first = TerminalTarget("/work/alpha", "t1")

    @After
    fun end() {
        Disposer.dispose(root)
    }

    private fun alpha(
        first: AgentState,
        second: AgentState? = null,
        hidden: Boolean = false,
    ) = project(
        "/work/alpha",
        "alpha",
        *listOfNotNull(terminal("t1", first), second?.let { terminal("t2", it) }).toTypedArray(),
        hidden = hidden,
    )

    @Test
    fun `a terminal that the plugin sees start to wait flashes once`() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))
        fixture.update(alpha(AgentState.YOUR_TURN))

        assertEquals(listOf("call t1 YOUR_TURN"), flasher.events)
    }

    @Test
    fun `a terminal that only counts does not flash`() {
        // The first snapshot, a terminal that is first seen waiting, a terminal that had no agent and a terminal that has the focus.
        fixture.update(alpha(AgentState.YOUR_TURN))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FAILED))
        fixture.update(alpha(AgentState.NONE))
        fixture.update(alpha(AgentState.FINISHED))
        fixture.update(alpha(AgentState.WORKING), focus = first)
        fixture.update(alpha(AgentState.YOUR_TURN), focus = first)

        assertEquals(emptyList<String>(), flasher.events.filter { it.startsWith("call") })
    }

    @Test
    fun `the flash is the call of the notification, whatever the balloon does`() {
        fixture.alerts.failOnBalloon = true
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.FAILED))

        assertEquals(listOf("call t1 FAILED"), flasher.events)
    }

    @Test
    fun `a terminal that changes from one waiting state to another is called again with the new state`() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))
        fixture.update(alpha(AgentState.FAILED))

        assertEquals(listOf("call t1 YOUR_TURN", "call t1 FAILED"), flasher.events)
    }

    @Test
    fun `the flash ends when the terminal leaves the waiting set`() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))

        fixture.update(alpha(AgentState.WORKING))

        assertEquals(listOf("call t1 YOUR_TURN", "end t1"), flasher.events)
    }

    @Test
    fun `the flash ends when the project is hidden or the terminal closes`() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))
        fixture.update(alpha(AgentState.YOUR_TURN, hidden = true))
        assertEquals(listOf("call t1 YOUR_TURN", "end t1"), flasher.events)

        flasher.events.clear()
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))
        fixture.update(project("/work/alpha", "alpha"))
        assertEquals(listOf("call t1 YOUR_TURN", "end t1"), flasher.events)
    }

    @Test
    fun `the flash ends when the user goes to the terminal, though it still waits`() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))

        fixture.update(alpha(AgentState.YOUR_TURN), focus = first)

        assertEquals(listOf("call t1 YOUR_TURN", "end t1"), flasher.events)
    }

    @Test
    fun `the activation of the IDE reaches the rows`() {
        fixture.activity.activate()

        assertEquals(listOf("activated"), flasher.events)
    }

    @Test
    fun `the flashes end with the notifier`() {
        fixture.update(alpha(AgentState.WORKING, AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FINISHED))
        flasher.events.clear()

        Disposer.dispose(fixture.notifier)

        assertEquals(listOf("end t1", "end t2"), flasher.events)
    }
}
