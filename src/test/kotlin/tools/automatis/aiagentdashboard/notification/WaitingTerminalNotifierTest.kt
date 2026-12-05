package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry

/** Which terminals notify, when the notifications go, and the count: the logic of the notifier, with no real output. */
class WaitingTerminalNotifierTest {
    // Every notifier of a test is a child of this, and ends with the test, also when the test fails.
    private val root = Disposer.newDisposable()
    private val fixture = newFixture()
    private val alerts get() = fixture.alerts
    private val badge get() = fixture.badge

    private fun newFixture() = NotifierFixture().also { Disposer.register(root, it.notifier) }

    @After
    fun disposeTheNotifiers() {
        Disposer.dispose(root)
    }

    private val waitingStates = listOf(AgentState.YOUR_TURN, AgentState.FINISHED, AgentState.FAILED)
    private val otherStates = listOf(AgentState.NONE, AgentState.IDLE, AgentState.WORKING, AgentState.EXTERNAL_WAIT)

    private fun alpha(
        vararg states: AgentState,
        hidden: Boolean = false,
    ) = project(
        "/work/alpha",
        "alpha",
        *states
            .mapIndexed {
                index,
                state,
                ->
                terminal("t${index + 1}", state)
            }.toTypedArray(),
        hidden = hidden,
    )

    private val alphaFirst = TerminalTarget("/work/alpha", "t1")

    // A terminal that the plugin sees in a state, and then in another one.
    private fun transition(
        from: AgentState,
        to: AgentState,
    ) {
        fixture.update(alpha(from))
        fixture.update(alpha(to))
    }

    @Test
    fun theAlertCarriesTheProductNameOfTheHarnessOfTheTerminal() {
        val kimi = Harness("kimi-code", "Kimi Code")
        val withHarness = { state: AgentState ->
            project("/work/alpha", "alpha", terminal("t1", state).copy(harness = kimi))
        }
        fixture.update(withHarness(AgentState.WORKING))
        fixture.update(withHarness(AgentState.FINISHED))

        assertEquals(
            "Kimi Code",
            alerts.balloons
                .single()
                .alert.agentName,
        )
        assertEquals("Kimi Code", alerts.systems.single().agentName)
    }

    @Test
    fun everyStateThatWaitsNotifiesOnceWhenTheAgentEntersItFromWorkOrRest() {
        for (target in waitingStates) {
            for (source in listOf(AgentState.IDLE, AgentState.WORKING, AgentState.EXTERNAL_WAIT)) {
                val each = newFixture()
                each.update(alpha(source))
                each.update(alpha(target))
                each.update(alpha(target))

                assertEquals("$source to $target", 1, each.alerts.balloons.size)
                assertEquals("$source to $target", 1, each.alerts.systems.size)
                assertEquals(
                    WaitingAlert("alpha", "tab t1", target),
                    each.alerts.balloons
                        .single()
                        .alert,
                )
                assertEquals(listOf("1"), each.badge.calls)
            }
        }
    }

    @Test
    fun theStatesThatDoNotWaitNeverNotifyAndNeverCount() {
        val states = otherStates
        for (from in states) {
            for (to in states) {
                fixture.update(alpha(from))
                fixture.update(alpha(to))
            }
        }

        assertTrue(alerts.balloons.isEmpty())
        assertTrue(alerts.systems.isEmpty())
        assertTrue(badge.calls.isEmpty())
    }

    @Test
    fun theTerminalsThatWaitWhenThePluginStartsAreCountedAndNeverNotify() {
        fixture.update(
            alpha(AgentState.YOUR_TURN, AgentState.FINISHED, AgentState.IDLE),
            project("/work/beta", "beta", terminal("t9", AgentState.YOUR_TURN)),
        )

        assertTrue(alerts.balloons.isEmpty())
        assertTrue(alerts.systems.isEmpty())
        assertEquals(listOf("3"), badge.calls)
    }

    @Test
    fun aProjectThatOpensWithWaitingTerminalsDoesNotNotifyAndTheTerminalsCount() {
        fixture.update(alpha(AgentState.IDLE))

        fixture.update(alpha(AgentState.IDLE), project("/work/beta", "beta", terminal("t9", AgentState.YOUR_TURN)))

        assertTrue(alerts.balloons.isEmpty())
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aTerminalThatAppearsAlreadyWaitingDoesNotNotify() {
        fixture.update(alpha(AgentState.IDLE))

        fixture.update(alpha(AgentState.IDLE, AgentState.YOUR_TURN))

        assertTrue(alerts.balloons.isEmpty())
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun anAgentThatIsFirstFoundWaitingCountsAndDoesNotNotify() {
        for (target in waitingStates) {
            val each = newFixture()
            each.update(alpha(AgentState.NONE))
            each.update(alpha(target))

            assertTrue("$target", each.alerts.balloons.isEmpty())
            assertTrue("$target", each.alerts.systems.isEmpty())
            assertEquals("$target", listOf("1"), each.badge.calls)
        }
    }

    @Test
    fun theNotificationNamesTheProjectAndTheTerminal() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.FINISHED))

        val alert = alerts.balloons.single().alert
        assertEquals("alpha", alert.projectName)
        assertEquals("tab t1", alert.terminalTitle)
        assertEquals(AgentState.FINISHED, alert.kind)
        assertEquals(alert, alerts.systems.single())
    }

    @Test
    fun theNotificationGoesWhenTheTerminalLeavesTheWaitingSet() {
        for (target in waitingStates) {
            for (next in otherStates) {
                val each = newFixture()
                each.update(alpha(AgentState.WORKING))
                each.update(alpha(target))
                assertEquals("$target to $next", 1, each.alerts.live.size)

                each.update(alpha(next))

                assertTrue("$target to $next", each.alerts.live.isEmpty())
                assertEquals("$target to $next", listOf("1", null), each.badge.calls)
            }
        }
    }

    @Test
    fun aNotificationThatWasExpiredIsExpiredOnce() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.IDLE))
        fixture.update(alpha(AgentState.WORKING))

        assertEquals(1, alerts.balloons.single().expireCalls)
    }

    @Test
    fun aTerminalThatWaitsAgainNotifiesAgain() {
        transition(AgentState.WORKING, AgentState.FINISHED)
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.FINISHED))

        assertEquals(2, alerts.balloons.size)
        assertEquals(1, alerts.live.size)
    }

    @Test
    fun aTerminalThatChangesFromFinishedToYourTurnWhileItWaitsGetsItsNotificationReplaced() {
        transition(AgentState.WORKING, AgentState.FINISHED)

        fixture.update(alpha(AgentState.YOUR_TURN))

        assertEquals(2, alerts.balloons.size)
        assertTrue(alerts.balloons[0].isExpired)
        assertEquals(
            AgentState.YOUR_TURN,
            alerts.live
                .single()
                .alert.kind,
        )
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aTerminalThatChangesFromYourTurnToFinishedWhileItWaitsGetsItsNotificationReplaced() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)

        fixture.update(alpha(AgentState.FINISHED))

        assertEquals(2, alerts.balloons.size)
        assertTrue(alerts.balloons[0].isExpired)
        assertEquals(
            AgentState.FINISHED,
            alerts.live
                .single()
                .alert.kind,
        )
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aTerminalThatHasTheKeyboardFocusDoesNotNotifyAndIsCounted() {
        fixture.update(alpha(AgentState.WORKING), focus = alphaFirst)

        fixture.update(alpha(AgentState.YOUR_TURN), focus = alphaFirst)

        assertTrue(alerts.balloons.isEmpty())
        assertTrue(alerts.systems.isEmpty())
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aTerminalThatWaitedWhileFocusedDoesNotNotifyWhenTheFocusLeaves() {
        fixture.update(alpha(AgentState.WORKING), focus = alphaFirst)
        fixture.update(alpha(AgentState.YOUR_TURN), focus = alphaFirst)

        fixture.update(alpha(AgentState.YOUR_TURN), focus = null)

        assertTrue(alerts.balloons.isEmpty())
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun theNotificationOfATerminalGoesWhenItGetsTheFocusAndStillCounts() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)

        fixture.update(alpha(AgentState.YOUR_TURN), focus = alphaFirst)
        assertTrue(alerts.live.isEmpty())
        assertEquals(listOf("1"), badge.calls)

        fixture.update(alpha(AgentState.YOUR_TURN), focus = null)
        assertEquals(1, alerts.balloons.size)
    }

    @Test
    fun anotherTerminalThatHasTheFocusDoesNotHoldBackTheNotification() {
        fixture.update(alpha(AgentState.WORKING, AgentState.IDLE), focus = TerminalTarget("/work/alpha", "t2"))

        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.IDLE), focus = TerminalTarget("/work/alpha", "t2"))

        assertEquals(1, alerts.balloons.size)
    }

    @Test
    fun aHiddenProjectIsSilentAndNotCounted() {
        fixture.update(alpha(AgentState.WORKING, hidden = true))

        fixture.update(alpha(AgentState.YOUR_TURN, hidden = true))
        fixture.update(alpha(AgentState.FINISHED, hidden = true))

        assertTrue(alerts.balloons.isEmpty())
        assertTrue(alerts.systems.isEmpty())
        assertTrue(badge.calls.isEmpty())
    }

    @Test
    fun aProjectThatBecomesHiddenExpiresItsNotificationsAndLeavesTheCount() {
        fixture.update(alpha(AgentState.WORKING, AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FINISHED))
        assertEquals(2, alerts.live.size)
        assertEquals(listOf("2"), badge.calls)

        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FINISHED, hidden = true))

        assertTrue(alerts.live.isEmpty())
        assertEquals(listOf("2", null), badge.calls)
    }

    @Test
    fun aProjectThatIsShownAgainCountsItsWaitingTerminalsAndDoesNotNotifyForThem() {
        fixture.update(alpha(AgentState.WORKING, hidden = true))
        fixture.update(alpha(AgentState.YOUR_TURN, hidden = true))

        fixture.update(alpha(AgentState.YOUR_TURN, hidden = false))

        assertTrue(alerts.balloons.isEmpty())
        assertEquals(listOf("1"), badge.calls)
    }

    // The table of a hidden project: a wait that begins while it is hidden is neither announced nor counted; it
    // counts when the project is shown and the terminal still waits, and does not notify then, because the user could not see the terminal
    // get there, whatever state it had while the project was hidden; a wait that begins after the project is shown notifies; a notification
    // that is shown when the project is hidden is expired and the terminal leaves the count.
    @Test
    fun aTerminalThatWasWorkingInAHiddenProjectAndWaitsWhenTheProjectIsShownCountsAndDoesNotNotify() {
        fixture.update(alpha(AgentState.WORKING, hidden = true))

        fixture.update(alpha(AgentState.YOUR_TURN, hidden = false))

        assertTrue(alerts.balloons.isEmpty())
        assertTrue(alerts.systems.isEmpty())
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aTerminalThatWasWorkingInAHiddenProjectAndFinishesWhenTheProjectIsShownCountsAndDoesNotNotify() {
        fixture.update(alpha(AgentState.WORKING, hidden = true))

        fixture.update(alpha(AgentState.FINISHED, hidden = false))

        assertTrue(alerts.balloons.isEmpty())
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aWaitThatBeginsAfterTheProjectIsShownNotifies() {
        fixture.update(alpha(AgentState.WORKING, hidden = true))
        fixture.update(alpha(AgentState.YOUR_TURN, hidden = false))
        fixture.update(alpha(AgentState.WORKING, hidden = false))
        assertTrue(alerts.balloons.isEmpty())

        fixture.update(alpha(AgentState.YOUR_TURN, hidden = false))

        assertEquals(1, alerts.balloons.size)
        assertEquals(1, alerts.systems.size)
        assertEquals(listOf("1", null, "1"), badge.calls)
    }

    @Test
    fun aTerminalThatWaitsWhileItsProjectIsHiddenAndIsStillWaitingWhenTheProjectIsShownDoesNotNotify() {
        fixture.update(alpha(AgentState.WORKING, hidden = true))
        fixture.update(alpha(AgentState.FINISHED, hidden = true))
        assertTrue(badge.calls.isEmpty())

        fixture.update(alpha(AgentState.FINISHED, hidden = false))

        assertTrue(alerts.balloons.isEmpty())
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aProjectThatIsHiddenAndShownAgainWhileItsTerminalWaitsKeepsNoStaleNotification() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))
        assertEquals(1, alerts.live.size)

        fixture.update(alpha(AgentState.YOUR_TURN, hidden = true))
        assertTrue("hiding expires the notification", alerts.live.isEmpty())
        fixture.update(alpha(AgentState.YOUR_TURN, hidden = false))

        assertTrue("it does not come back", alerts.live.isEmpty())
        assertEquals(1, alerts.balloons.size)
        assertEquals(listOf("1", null, "1"), badge.calls)
    }

    // A collapsed project is not hidden: its terminals are in the model and its row shows what waits, so it notifies and counts.
    @Test
    fun aCollapsedProjectStillNotifiesAndCounts() {
        fun collapsed(state: AgentState) =
            ProjectEntry("/work/alpha", "alpha", "/work/alpha", listOf(terminal("t1", state)), minimized = true)
        fixture.update(collapsed(AgentState.WORKING))

        fixture.update(collapsed(AgentState.YOUR_TURN))

        assertEquals(1, alerts.balloons.size)
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aHiddenProjectDoesNotHideTheTerminalsOfAnotherProject() {
        fixture.update(alpha(AgentState.WORKING, hidden = true), project("/work/beta", "beta", terminal("t1", AgentState.WORKING)))

        fixture.update(alpha(AgentState.YOUR_TURN, hidden = true), project("/work/beta", "beta", terminal("t1", AgentState.YOUR_TURN)))

        assertEquals(
            "beta",
            alerts.balloons
                .single()
                .alert.projectName,
        )
        assertEquals(listOf("1"), badge.calls)
    }

    @Test
    fun aTerminalThatClosesExpiresItsNotificationAndLeavesTheCount() {
        fixture.update(alpha(AgentState.WORKING, AgentState.IDLE))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.IDLE))

        fixture.update(alpha(AgentState.IDLE))

        assertTrue(alerts.live.isEmpty())
        assertEquals(listOf("1", null), badge.calls)
    }

    @Test
    fun aProjectThatClosesExpiresTheNotificationsOfItsTerminalsAndLeavesTheCount() {
        fixture.update(alpha(AgentState.WORKING), project("/work/beta", "beta", terminal("t1", AgentState.WORKING)))
        fixture.update(alpha(AgentState.YOUR_TURN), project("/work/beta", "beta", terminal("t1", AgentState.FINISHED)))
        assertEquals(2, alerts.live.size)

        fixture.update(project("/work/beta", "beta", terminal("t1", AgentState.FINISHED)))

        assertEquals(
            "beta",
            alerts.live
                .single()
                .alert.projectName,
        )
        assertEquals(listOf("2", "1"), badge.calls)
    }

    @Test
    fun theActionSwitchesToTheTerminalAndExpiresTheNotification() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)

        alerts.balloons.single().onSwitch()

        assertEquals(listOf(alphaFirst), fixture.switched)
        assertTrue(alerts.balloons.single().isExpired)
        assertEquals("the terminal still waits, so it still counts", listOf("1"), badge.calls)
    }

    @Test
    fun aTerminalThatWasSwitchedToDoesNotNotifyAgainWhileItKeepsWaiting() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        alerts.balloons.single().onSwitch()

        fixture.update(alpha(AgentState.YOUR_TURN))

        assertEquals(1, alerts.balloons.size)
    }

    @Test
    fun theActionDoesNothingWhenTheTerminalIsGone() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        val balloon = alerts.balloons.single()
        fixture.update(alpha(AgentState.WORKING))

        balloon.onSwitch()

        assertTrue(fixture.switched.isEmpty())
    }

    @Test
    fun theActionOfAnotherTerminalSwitchesToItsOwnTerminal() {
        fixture.update(alpha(AgentState.WORKING, AgentState.WORKING))
        fixture.update(alpha(AgentState.WORKING, AgentState.YOUR_TURN))

        alerts.balloons.single().onSwitch()

        assertEquals(listOf(TerminalTarget("/work/alpha", "t2")), fixture.switched)
    }

    @Test
    fun aSnapshotThatChangesNothingMakesNoCall() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        val balloons = alerts.balloons.size
        val calls = badge.calls.size

        repeat(3) { fixture.update(alpha(AgentState.YOUR_TURN)) }

        assertEquals(balloons, alerts.balloons.size)
        assertEquals(1, alerts.systems.size)
        assertEquals(calls, badge.calls.size)
    }

    @Test
    fun aChangeThatLeavesTheWaitingSetAsItIsMakesNoCall() {
        fixture.update(alpha(AgentState.WORKING, AgentState.YOUR_TURN, AgentState.IDLE))
        val calls = badge.calls.size

        fixture.update(alpha(AgentState.IDLE, AgentState.YOUR_TURN, AgentState.WORKING))

        assertEquals(calls, badge.calls.size)
        assertTrue(alerts.balloons.isEmpty())
    }

    @Test
    fun theCountFollowsEverySnapshot() {
        fixture.update(alpha(AgentState.WORKING, AgentState.WORKING, AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.WORKING, AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FINISHED, AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FINISHED, AgentState.FINISHED))
        fixture.update(alpha(AgentState.IDLE, AgentState.FINISHED, AgentState.FINISHED))
        fixture.update(alpha(AgentState.IDLE, AgentState.IDLE, AgentState.IDLE))

        assertEquals(listOf("1", "2", "3", "2", null), badge.calls)
    }

    @Test
    fun theBadgeIsSetAgainWhenTheIdeBecomesActiveAndTheCountIsNotZero() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)

        fixture.activity.activate()

        assertEquals(listOf("1", "1"), badge.calls)
    }

    @Test
    fun noBadgeIsSetWhenTheIdeBecomesActiveAndNothingWaits() {
        fixture.update(alpha(AgentState.IDLE))

        fixture.activity.activate()

        assertTrue(badge.calls.isEmpty())
    }

    @Test
    fun theBadgeIsClearedWhenTheNotifierIsDisposed() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)

        Disposer.dispose(fixture.notifier)

        assertEquals(listOf("1", null), badge.calls)
    }

    @Test
    fun everyNotificationIsExpiredWhenTheNotifierIsDisposed() {
        fixture.update(alpha(AgentState.WORKING, AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FINISHED))

        Disposer.dispose(fixture.notifier)

        assertTrue(alerts.live.isEmpty())
        assertEquals(2, alerts.balloons.size)
    }

    @Test
    fun aBadgeThatWasNeverSetIsNotClearedWhenTheNotifierIsDisposed() {
        fixture.update(alpha(AgentState.IDLE))

        Disposer.dispose(fixture.notifier)

        assertTrue(badge.calls.isEmpty())
    }

    @Test
    fun aBadgeThatWasClearedIsNotClearedAgainWhenTheNotifierIsDisposed() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        fixture.update(alpha(AgentState.WORKING))

        Disposer.dispose(fixture.notifier)

        assertEquals(listOf("1", null), badge.calls)
    }

    @Test
    fun nothingHappensAfterTheNotifierIsDisposed() {
        fixture.update(alpha(AgentState.WORKING))
        Disposer.dispose(fixture.notifier)

        fixture.update(alpha(AgentState.YOUR_TURN))
        fixture.activity.activate()
        fixture.notifier.dispose()

        assertTrue(alerts.balloons.isEmpty())
        assertTrue(badge.calls.isEmpty())
        assertFalse("the listener of the activity is gone", fixture.activity.hasListener)
    }

    @Test
    fun aNotifierThatIsDisposedDoesNotListenToTheActivityAnyMore() {
        val late = FakeActivity()
        val notifier = WaitingTerminalNotifier(fixture.projects, fixture.focused, alerts, badge, late, { _, _ -> })
        Disposer.dispose(notifier)

        notifier.listenToActivity()

        assertFalse(late.hasListener)
    }

    @Test
    fun anOutputThatFailsDoesNotStopTheNextNotifications() {
        fixture.update(alpha(AgentState.WORKING, AgentState.WORKING))
        alerts.failOnBalloon = true

        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.WORKING))
        alerts.failOnBalloon = false
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FINISHED))

        assertEquals(listOf(AgentState.FINISHED), alerts.balloons.map { it.alert.kind })
        assertEquals(listOf("1", "2"), badge.calls)
    }

    @Test
    fun theBadgeShowsWhileATerminalWaitsWhateverTheStateOfTheIde() {
        fixture.update(alpha(AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN))

        assertEquals("the notifier does not ask whether the IDE is active", listOf("1"), badge.calls)
    }

    @Test
    fun aClickOnTheSystemNotificationSwitchesToTheTerminalAndExpiresItsBalloon() {
        fixture.update(alpha(AgentState.WORKING, AgentState.WORKING))
        fixture.update(alpha(AgentState.WORKING, AgentState.FINISHED))

        alerts.systemShown.single().onClick()

        assertEquals(listOf(TerminalTarget("/work/alpha", "t2")), fixture.switched)
        assertTrue(alerts.balloons.single().isExpired)
        assertEquals("the terminal still waits, so it still counts", listOf("1"), badge.calls)
    }

    @Test
    fun aClickOnTheSystemNotificationOfATerminalThatDoesNotWaitAnyMoreStillGoesThere() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        fixture.update(alpha(AgentState.WORKING))

        alerts.systemShown.single().onClick()

        assertEquals(listOf(alphaFirst), fixture.switched)
    }

    @Test
    fun aClickOnTheStaleSystemNotificationAfterAChangeOfTheKindGoesToTheTerminalAndKeepsTheNewBalloon() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        fixture.update(alpha(AgentState.FINISHED))
        assertEquals("the system keeps the first notification, the plugin cannot withdraw it", 2, alerts.systemShown.size)
        assertEquals("nothing released the clicks", 0, alerts.releaseCalls)

        alerts.systemShown[0].onClick()

        assertEquals(listOf(alphaFirst), fixture.switched)
        assertTrue("the click expires the notification of the terminal", alerts.live.isEmpty())
    }

    @Test
    fun aClickOnTheSystemNotificationOfAClosedTerminalIsLeftToTheModelAndDoesNotThrow() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        fixture.update(project("/work/alpha", "alpha"))

        alerts.systemShown.single().onClick()

        assertEquals("the model finds no terminal and does nothing", listOf(alphaFirst), fixture.switched)
    }

    @Test
    fun aClickOnTheSystemNotificationAfterTheNotifierIsDisposedDoesNothing() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        val click = alerts.systemShown.single()

        Disposer.dispose(fixture.notifier)
        click.onClick()

        assertTrue("nothing reaches the model", fixture.switched.isEmpty())
    }

    @Test
    fun theClicksOfTheSystemNotificationsAreReleasedOnceWhenTheNotifierIsDisposed() {
        fixture.update(alpha(AgentState.WORKING, AgentState.WORKING))
        fixture.update(alpha(AgentState.YOUR_TURN, AgentState.FINISHED))
        assertEquals(0, alerts.releaseCalls)

        Disposer.dispose(fixture.notifier)
        fixture.notifier.dispose()

        assertEquals(2, alerts.systemShown.size)
        assertEquals(1, alerts.releaseCalls)
    }

    @Test
    fun theClickOfAnOldSystemNotificationStillSwitchesAfterManyMoreNotificationsCame() {
        transition(AgentState.WORKING, AgentState.YOUR_TURN)
        repeat(40) {
            fixture.update(alpha(AgentState.WORKING))
            fixture.update(alpha(AgentState.YOUR_TURN))
        }
        assertEquals(41, alerts.systemShown.size)

        alerts.systemShown.first().onClick()

        assertEquals("only the end of the notifier releases a click", 0, alerts.releaseCalls)
        assertEquals(listOf(alphaFirst), fixture.switched)
    }
}
