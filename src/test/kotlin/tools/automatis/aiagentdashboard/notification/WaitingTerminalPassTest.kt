package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import tools.automatis.aiagentdashboard.ColumnsTestCase
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import javax.swing.JPanel
import kotlin.time.Duration.Companion.milliseconds

/**
 * The switch to a terminal moves the keyboard focus, and the focus can pass through the terminals of other agents on its way (issue 150). The
 * notifier follows the focus as the model reports it for the notifications, see [AiAgentDashboardModel.seenTerminal]: only the terminal that
 * the focus rests on loses its notification, and the terminals that it passes through keep theirs.
 */
internal class WaitingTerminalPassTest : ColumnsTestCase() {
    private lateinit var alerts: FakeAlerts
    private val flasher = RecordingFlasher()
    private val views = mapOf("a" to JPanel(), "b" to JPanel(), "c" to JPanel())

    private fun target(id: String) = TerminalTarget(AiAgentDashboardModel.idOf(project), id)

    override fun setUp() {
        super.setUp()
        alerts = FakeAlerts()
        model.seenSettle = SETTLE
        model.terminalHeldBy = { component -> views.entries.firstOrNull { it.value === component }?.let { target(it.key) } }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        // The notifier of the product follows the projects of the model and the seen terminal, and its switch goes to the model.
        val notifier =
            WaitingTerminalNotifier(
                model.projects,
                model.seenTerminal,
                alerts,
                FakeBadge(),
                FakeActivity(),
                { _, _ -> },
                flasher,
                whenNoModalDialog = { _, task -> task() },
            )
        Disposer.register(testRootDisposable, notifier)
        notifier.start(scope)
    }

    private fun publish(state: AgentState) {
        model.setTerminals(
            project,
            views.keys.map { TerminalEntry(it, "agent $it", TerminalState.RUNNING, claude, state) },
        )
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    private fun balloonOf(id: String) = alerts.balloons.single { it.alert.terminalTitle == "agent $id" }

    fun testTheTerminalsThatTheFocusPassesThroughKeepTheirNotifications() {
        publish(AgentState.WORKING)
        publish(AgentState.YOUR_TURN)
        PlatformTestUtil.waitWithEventsDispatching("the notifications of the three agents", { alerts.balloons.size == 3 }, 10)

        // The switch to a: the focus passes through b before it rests on a.
        model.focusOwnerChanged(views.getValue("b"))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        model.focusOwnerChanged(views.getValue("a"))

        PlatformTestUtil.waitWithEventsDispatching(
            "the notification of the terminal that the focus rests on",
            { balloonOf("a").isExpired },
            10,
        )
        assertFalse("the terminal that the focus passed through lost its notification", balloonOf("b").isExpired)
        assertFalse("the other terminal lost its notification", balloonOf("c").isExpired)
        // The flash ends by the same rule as the notification: only the terminal that the focus rests on stops flashing.
        val afterCalls = flasher.events.dropWhile { !it.startsWith("end ") }
        assertTrue("the flash of the terminal that the focus rests on ended: ${flasher.events}", "end a" in afterCalls)
        assertFalse(
            "the flash of a terminal that the focus passed through ended: ${flasher.events}",
            "end b" in afterCalls || "end c" in afterCalls,
        )
    }

    private companion object {
        val SETTLE = 500.milliseconds
    }
}
