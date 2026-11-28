package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState

/**
 * The switch to a terminal activates a tool window and moves the keyboard focus, so it never runs in the context of a modal dialog:
 * the notifier schedules it as a task of no modality, with its own wait for the dialog (the default of its parameter). A modal state
 * is entered with the platform's own bookkeeping, as a dialog does, with no window.
 */
class WaitingSwitchModalityTest : BasePlatformTestCase() {
    private val alerts = FakeAlerts()
    private val switched = mutableListOf<TerminalTarget>()
    private val modalEntity = Any()
    private lateinit var notifier: WaitingTerminalNotifier

    override fun setUp() {
        super.setUp()
        notifier =
            WaitingTerminalNotifier(
                MutableStateFlow(emptyList()),
                MutableStateFlow(null),
                alerts,
                FakeBadge(),
                FakeActivity(),
                { projectId, terminalId -> switched += TerminalTarget(projectId, terminalId) },
            ).also { Disposer.register(testRootDisposable, it) }
        notifier.evaluate(listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.WORKING))), null)
        notifier.evaluate(listOf(project("/work/alpha", "alpha", terminal("t1", AgentState.YOUR_TURN))), null)
    }

    private fun pump() = repeat(5) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

    private fun settle(done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!done() && System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(5)
        }
        assertTrue("the switch did not run", done())
    }

    private fun whileModal(body: () -> Unit) {
        LaterInvocator.enterModal(modalEntity)
        try {
            body()
        } finally {
            LaterInvocator.leaveModal(modalEntity)
        }
    }

    fun testAClickWhileAModalDialogIsOpenSwitchesWhenTheDialogCloses() {
        whileModal {
            alerts.systemShown.single().onClick()
            pump()
            assertTrue("the switch does not run in the context of a dialog", switched.isEmpty())
            assertTrue("the notification of the terminal is expired at once", alerts.balloons.single().isExpired)
        }

        settle { switched.size == 1 }
        pump()
        assertEquals(listOf(TerminalTarget("/work/alpha", "t1")), switched)
    }

    fun testTheActionOfTheBalloonWhileAModalDialogIsOpenSwitchesWhenTheDialogCloses() {
        whileModal {
            alerts.balloons.single().onSwitch()
            pump()
            assertTrue(switched.isEmpty())
        }

        settle { switched.size == 1 }
    }

    fun testASwitchThatWaitsForTheDialogIsDroppedWhenTheNotifierEndsMeanwhile() {
        whileModal {
            alerts.systemShown.single().onClick()
            Disposer.dispose(notifier)
        }
        pump()

        assertTrue(switched.isEmpty())
    }

    fun testAClickWhenNoDialogIsOpenSwitchesAtTheNextTurnOfTheQueue() {
        alerts.systemShown.single().onClick()

        settle { switched.size == 1 }
    }
}
