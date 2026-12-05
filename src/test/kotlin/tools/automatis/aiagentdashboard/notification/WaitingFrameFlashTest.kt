package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState

/** When the notifier asks the blue frame to flash: for the switch that a notification starts, before the switch, and for nothing else. */
class WaitingFrameFlashTest {
    private val root = Disposer.newDisposable()
    private val log = mutableListOf<String>()
    private val fixture =
        NotifierFixture(frameFlasher = RecordingFrameFlasher(log)).also { Disposer.register(root, it.notifier) }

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
    fun `the action of the balloon asks for the flash of the frame`() {
        waiting()

        fixture.alerts.live
            .single()
            .onSwitch()

        assertEquals(listOf("frame t1"), log)
        assertEquals(listOf(TerminalTarget("/work/alpha", "t1")), fixture.switched)
    }

    @Test
    fun `the click on the system notification asks for it too, also when the terminal does not wait any more`() {
        waiting()
        fixture.update(alpha(AgentState.WORKING))

        fixture.alerts.systemShown
            .single()
            .onClick()

        assertEquals(listOf("frame t1"), log)
        assertEquals(1, fixture.switched.size)
    }

    @Test
    fun `the request comes before the switch`() {
        val order = mutableListOf<String>()
        val local = Disposer.newDisposable(root, "local")
        val alerts = FakeAlerts()
        val notifier =
            WaitingTerminalNotifier(
                fixture.projects,
                fixture.focused,
                alerts,
                FakeBadge(),
                FakeActivity(),
                { _, _ -> order += "switch" },
                RowFlasher.None,
                object : FrameFlasher {
                    override fun opened(target: TerminalTarget) {
                        order += "frame"
                    }
                },
                { _, task -> task() },
            )
        Disposer.register(local, notifier)
        notifier.evaluate(listOf(alpha(AgentState.WORKING)), null)
        notifier.evaluate(listOf(alpha(AgentState.YOUR_TURN)), null)

        alerts.live.single().onSwitch()

        assertEquals(listOf("frame", "switch"), order)
    }

    @Test
    fun `a terminal that only notifies, and a notifier that ended, ask for nothing`() {
        waiting()
        assertEquals(emptyList<String>(), log)

        val click =
            fixture.alerts.systemShown
                .single()
                .onClick
        Disposer.dispose(fixture.notifier)
        click()

        assertEquals(emptyList<String>(), log)
    }

    @Test
    fun `a request that fails does not stop the switch`() {
        val local = Disposer.newDisposable(root, "failing")
        val alerts = FakeAlerts()
        val switched = mutableListOf<String>()
        val notifier =
            WaitingTerminalNotifier(
                fixture.projects,
                fixture.focused,
                alerts,
                FakeBadge(),
                FakeActivity(),
                { _, terminalId -> switched += terminalId },
                RowFlasher.None,
                object : FrameFlasher {
                    override fun opened(target: TerminalTarget) = throw IllegalStateException("no frame")
                },
                { _, task -> task() },
            )
        Disposer.register(local, notifier)
        notifier.evaluate(listOf(alpha(AgentState.WORKING)), null)
        notifier.evaluate(listOf(alpha(AgentState.YOUR_TURN)), null)

        alerts.live.single().onSwitch()

        assertEquals(listOf("t1"), switched)
    }
}
