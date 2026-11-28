package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import java.awt.EventQueue

/** The notifier as the service wires it: it follows the flows of the model on the event dispatch thread, and ends with its disposable. */
class WaitingTerminalNotifierFlowTest : BasePlatformTestCase() {
    private val alerts = FakeAlerts()
    private val badge = FakeBadge()
    private val activity = FakeActivity()
    private val projects = MutableStateFlow<List<ProjectEntry>>(emptyList())
    private val focused = MutableStateFlow<TerminalTarget?>(null)
    private lateinit var notifier: WaitingTerminalNotifier
    private lateinit var scope: CoroutineScope

    override fun setUp() {
        super.setUp()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        notifier =
            WaitingTerminalNotifier(projects, focused, alerts, badge, activity, { _, _ -> }).also {
                Disposer.register(testRootDisposable, it)
            }
        notifier.start(scope)
        // The collection starts on the event dispatch thread, and a snapshot that comes before it is the baseline. The test runs on
        // that thread, so after each change of a flow the queue is dispatched, which runs the collector once for that value.
        settle { projects.subscriptionCount.value == 1 && focused.subscriptionCount.value == 1 }
    }

    override fun tearDown() {
        try {
            scope.cancel()
        } finally {
            super.tearDown()
        }
    }

    private fun settle(done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!done() && System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(5)
        }
        assertTrue("the notifier did not settle", done())
    }

    fun testTheNotifierFollowsTheModelOnTheEventDispatchThread() {
        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.WORKING)))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.YOUR_TURN)))

        settle { alerts.balloons.isNotEmpty() && badge.calls == listOf("1") }
        assertEquals(1, alerts.balloons.size)
    }

    fun testTheFirstSnapshotOfTheModelIsTheBaselineAndTheFocusIsFollowed() {
        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.YOUR_TURN)))
        settle { badge.calls == listOf("1") }
        assertTrue(alerts.balloons.isEmpty())

        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.WORKING)))
        settle { badge.calls == listOf("1", null) }
        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.YOUR_TURN)))
        settle { alerts.balloons.size == 1 }

        focused.value = TerminalTarget("/work/alpha", "t1")
        settle { alerts.live.isEmpty() }
    }

    // The collection of the snapshots has any modality. With the modality of the scope (not modal) it would wait for the dialog to close,
    // and a wait that ends before that would never be announced, because the flow keeps only the last snapshot.
    fun testAWaitThatStartsWhileAModalDialogIsOpenIsAnnouncedAndCountedAtOnce() {
        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.WORKING)))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        val modal = Any()

        LaterInvocator.enterModal(modal)
        try {
            projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.YOUR_TURN)))

            settle { alerts.balloons.size == 1 && alerts.systems.size == 1 && badge.calls == listOf("1") }
            projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.WORKING)))
            settle { alerts.live.isEmpty() && badge.calls == listOf("1", null) }
        } finally {
            LaterInvocator.leaveModal(modal)
        }
    }

    fun testTheOutputsAreCalledOnTheEventDispatchThread() {
        val onEdt = mutableListOf<Boolean>()
        val own = FakeAlerts()
        val ownNotifier =
            WaitingTerminalNotifier(
                projects,
                focused,
                object : WaitAlerts {
                    override fun showBalloon(
                        alert: WaitingAlert,
                        onSwitch: () -> Unit,
                    ): ShownNotification {
                        onEdt += EventQueue.isDispatchThread()
                        return own.showBalloon(alert, onSwitch)
                    }

                    override fun showSystem(
                        alert: WaitingAlert,
                        onClick: () -> Unit,
                    ) {
                        onEdt += EventQueue.isDispatchThread()
                        own.showSystem(alert, onClick)
                    }

                    override fun releaseSystemClicks() = own.releaseSystemClicks()
                },
                DockBadge { onEdt += EventQueue.isDispatchThread() },
                FakeActivity(),
                { _, _ -> },
            ).also { Disposer.register(testRootDisposable, it) }
        ownNotifier.start(scope)
        settle { projects.subscriptionCount.value == 2 }
        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.WORKING)))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.YOUR_TURN)))

        settle { onEdt.size == 3 }
        assertEquals(listOf(true, true, true), onEdt)
    }

    fun testNothingIsFollowedAfterTheDisposal() {
        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.WORKING)))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        Disposer.dispose(notifier)
        projects.value = listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.YOUR_TURN)))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertTrue(alerts.balloons.isEmpty())
        assertTrue(badge.calls.isEmpty())
        assertFalse(activity.hasListener)
    }
}
