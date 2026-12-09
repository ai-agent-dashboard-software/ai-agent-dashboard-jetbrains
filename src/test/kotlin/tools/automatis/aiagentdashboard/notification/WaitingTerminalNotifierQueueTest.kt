package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState

/**
 * What the Queue block does to the notifications of a terminal that starts to wait: with the IDE active no balloon, no system notification and the
 * sound of the Queue; with another application active no balloon but the system notification and the sound of the Queue; out of sight everything as without the Queue.
 */
class WaitingTerminalNotifierQueueTest {
    private val root = Disposer.newDisposable()
    private var sight = QueueSight.IDE_ACTIVE
    private val flasher = RecordingFlasher()
    private var sounds = 0
    private val fixture =
        NotifierFixture(flasher = flasher, queueInView = { sight }, suppressedSound = { sounds++ })
            .also { Disposer.register(root, it.notifier) }

    @After
    fun disposeTheNotifier() {
        Disposer.dispose(root)
    }

    private fun alpha(state: AgentState) = project("/work/alpha", "alpha", terminal("t1", state))

    private val target = TerminalTarget("/work/alpha", "t1")

    private fun startToWait(on: NotifierFixture = fixture) {
        on.update(alpha(AgentState.WORKING))
        on.update(alpha(AgentState.YOUR_TURN))
    }

    @Test
    fun withTheIdeActiveThereIsNoBalloonAndNoSystemNotificationButTheFlashTheCountAndTheSound() {
        startToWait()

        assertEquals(emptyList<FakeAlerts.Balloon>(), fixture.alerts.balloons)
        assertEquals(emptyList<WaitingAlert>(), fixture.alerts.systems)
        assertEquals(listOf("call t1 YOUR_TURN"), flasher.events)
        assertEquals(listOf<String?>("1"), fixture.badge.calls)
        assertEquals(1, sounds)
    }

    @Test
    fun withAnotherApplicationActiveThereIsNoBalloonButTheSystemNotificationAndTheSoundOfTheQueueOnce() {
        sight = QueueSight.IDE_IN_BACKGROUND

        startToWait()

        assertEquals("no balloon over the panel", emptyList<FakeAlerts.Balloon>(), fixture.alerts.balloons)
        assertEquals(1, fixture.alerts.systems.size)
        assertEquals(
            AgentState.YOUR_TURN,
            fixture.alerts.systems
                .single()
                .kind,
        )
        assertEquals("the system notification can be silent: the sound of the IDE goes with it, once", 1, sounds)
        assertEquals(listOf("call t1 YOUR_TURN"), flasher.events)
        assertEquals(listOf<String?>("1"), fixture.badge.calls)
    }

    @Test
    fun theClickOnTheSystemNotificationWithoutABalloonSwitchesToTheTerminalAndNeedsNoNotificationToExpire() {
        sight = QueueSight.IDE_IN_BACKGROUND
        startToWait()

        fixture.alerts.systemShown
            .single()
            .onClick()

        assertEquals(listOf(target), fixture.switched)
        // The terminal stops waiting: nothing is left that could expire, and nothing fails.
        fixture.update(alpha(AgentState.WORKING))
        assertTrue(fixture.alerts.live.isEmpty())
        // A click that comes late still switches, as it does for a balloon.
        fixture.alerts.systemShown
            .single()
            .onClick()
        assertEquals(listOf(target, target), fixture.switched)
    }

    @Test
    fun outOfSightTheTerminalGivesItsBalloonAndItsSystemNotificationAsWithoutTheQueue() {
        sight = QueueSight.OUT_OF_SIGHT

        startToWait()

        assertEquals(1, fixture.alerts.balloons.size)
        assertEquals(1, fixture.alerts.systems.size)
        assertEquals("the IDE plays its own sound for the balloon", 0, sounds)
        assertEquals(listOf("call t1 YOUR_TURN"), flasher.events)
    }

    @Test
    fun theDecisionIsTakenForEachTerminalThatStartsToWait() {
        startToWait()
        sight = QueueSight.OUT_OF_SIGHT
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.FINISHED))

        assertEquals("only the second wait gives a balloon", 1, fixture.alerts.balloons.size)
        assertEquals(
            AgentState.FINISHED,
            fixture.alerts.balloons
                .single()
                .alert.kind,
        )
        assertTrue(fixture.alerts.live.isNotEmpty())
        fixture.update(alpha(AgentState.WORKING))
        assertTrue("the balloon goes when the terminal stops waiting, as always", fixture.alerts.live.isEmpty())
    }

    @Test
    fun aQueueThatFailsToAnswerDoesNotKeepTheUserUninformed() {
        val failing = NotifierFixture(queueInView = { error("the window is gone") }).also { Disposer.register(root, it.notifier) }

        startToWait(failing)

        assertEquals(1, failing.alerts.balloons.size)
        assertEquals(1, failing.alerts.systems.size)
    }

    @Test
    fun theSoundIsPlayedOnceForATerminalWhoseBalloonTheQueueHoldsBack() {
        startToWait()
        assertEquals(1, sounds)

        // The same wait seen again is no new wait.
        fixture.update(alpha(AgentState.YOUR_TURN))
        assertEquals(1, sounds)
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.FINISHED))
        assertEquals("a new wait gives its own sound", 2, sounds)
    }

    @Test
    fun noSoundAndNoSystemNotificationForATerminalThatDoesNotNotify() {
        sight = QueueSight.IDE_IN_BACKGROUND
        // The first snapshot, a terminal that had no agent, and a terminal that has the keyboard focus only count.
        fixture.update(alpha(AgentState.YOUR_TURN))
        fixture.update(project("/work/beta", "beta", terminal("b1", AgentState.NONE)), alpha(AgentState.YOUR_TURN))
        fixture.update(project("/work/beta", "beta", terminal("b1", AgentState.YOUR_TURN)), alpha(AgentState.YOUR_TURN))
        fixture.update(alpha(AgentState.WORKING), focus = target)
        fixture.update(alpha(AgentState.FINISHED), focus = target)

        assertEquals(0, sounds)
        assertEquals(emptyList<WaitingAlert>(), fixture.alerts.systems)
    }

    @Test
    fun aSoundThatFailsDoesNotStopTheFlashOrTheCount() {
        val failing =
            NotifierFixture(flasher = flasher, queueInView = { QueueSight.IDE_ACTIVE }, suppressedSound = { error("no audio") })
                .also { Disposer.register(root, it.notifier) }

        startToWait(failing)

        assertEquals(listOf<String?>("1"), failing.badge.calls)
        assertTrue(flasher.events.contains("call t1 YOUR_TURN"))
    }
}
