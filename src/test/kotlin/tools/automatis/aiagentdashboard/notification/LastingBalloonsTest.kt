package tools.automatis.aiagentdashboard.notification

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.Notification
import com.intellij.notification.NotificationDisplayType
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.Notifications
import com.intellij.notification.NotificationsConfiguration
import com.intellij.notification.impl.NotificationSettings
import com.intellij.notification.impl.NotificationsConfigurationImpl
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.ui.popup.Balloon
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.hooks.HOOK_NOTIFICATION_GROUP_ID
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import tools.automatis.aiagentdashboard.model.RestoreReport
import tools.automatis.aiagentdashboard.model.RestoreResult
import tools.automatis.aiagentdashboard.model.RestoreStep
import java.lang.reflect.Proxy

/**
 * The balloons that wait for the user stay until the user acts, the other balloons of the plugin close by themselves, and the groups carry the
 * name of the plugin in the notification settings of the IDE.
 */
class LastingBalloonsTest : BasePlatformTestCase() {
    private val configuration get() = NotificationsConfiguration.getNotificationsConfiguration()
    private val properties get() = PropertiesComponent.getInstance()

    // What the user chose in the settings of the IDE: the type of the balloon, the log, and "Play sound". Equal to the default of the group, it is not saved.
    private fun save(
        id: String,
        type: NotificationDisplayType,
        shouldLog: Boolean = true,
        playSound: Boolean = false,
    ) = NotificationsConfigurationImpl.getInstanceImpl().changeSettings(NotificationSettings(id, type, shouldLog, false, playSound))

    override fun tearDown() {
        try {
            for (id in STICKY_GROUP_IDS) {
                save(id, NotificationDisplayType.STICKY_BALLOON)
                properties.unsetValue(StickyBalloonDefaults.migratedKey(id))
            }
            save(SESSION_NOTIFICATION_GROUP_ID, NotificationDisplayType.BALLOON)
            save(HOOK_NOTIFICATION_GROUP_ID, NotificationDisplayType.BALLOON)
        } finally {
            super.tearDown()
        }
    }

    private fun group(id: String) = NotificationGroupManager.getInstance().getNotificationGroup(id)

    fun testTheGroupsOfTheBalloonsThatWaitForTheUserAreSticky() {
        assertEquals(listOf(NOTIFICATION_GROUP_ID, RESTORE_NOTIFICATION_GROUP_ID), STICKY_GROUP_IDS)
        for (id in STICKY_GROUP_IDS) {
            assertEquals(id, NotificationDisplayType.STICKY_BALLOON, group(id).displayType)
            assertTrue(id, group(id).isLogByDefault)
            assertFalse(id, group(id).isHideFromSettings)
        }
    }

    fun testTheGroupsOfTheShortNotesAreOrdinaryBalloons() {
        for (id in listOf(HOOK_NOTIFICATION_GROUP_ID, SESSION_NOTIFICATION_GROUP_ID)) {
            assertEquals(id, NotificationDisplayType.BALLOON, group(id).displayType)
            assertTrue(id, group(id).isLogByDefault)
        }
    }

    fun testTheGroupIdsStaySoThatSavedSettingsStay() {
        assertEquals("AiAgentDashboard.AgentWaits", NOTIFICATION_GROUP_ID)
        assertEquals("AiAgentDashboard.RestoreAgents", RESTORE_NOTIFICATION_GROUP_ID)
        assertEquals("AiAgentDashboard.SessionHistory", SESSION_NOTIFICATION_GROUP_ID)
        assertEquals("AiAgentDashboard.AgentHooks", HOOK_NOTIFICATION_GROUP_ID)
    }

    fun testEveryGroupIsNamedWithTheNameOfThePlugin() {
        val names =
            mapOf(
                "notification.group.agentWaits" to "AI Agent Dashboard: agents that ask, finish or fail",
                "notification.group.restoreAgents" to "AI Agent Dashboard: session restore",
                "notification.group.sessionHistory" to "AI Agent Dashboard: session history",
                "notification.group.agentHooks" to "AI Agent Dashboard: agent hooks",
            )
        for ((key, name) in names) assertEquals(key, name, AiAgentDashboardBundle.message(key))

        val declared =
            Regex("""<notificationGroup id="([^"]+)"[^>]*?key="([^"]+)"""", RegexOption.DOT_MATCHES_ALL)
                .findAll(javaClass.getResource("/META-INF/plugin.xml")!!.readText())
                .associate { it.groupValues[1] to it.groupValues[2] }
        assertEquals(
            mapOf(
                NOTIFICATION_GROUP_ID to "notification.group.agentWaits",
                RESTORE_NOTIFICATION_GROUP_ID to "notification.group.restoreAgents",
                SESSION_NOTIFICATION_GROUP_ID to "notification.group.sessionHistory",
                HOOK_NOTIFICATION_GROUP_ID to "notification.group.agentHooks",
            ),
            declared,
        )
    }

    fun testASavedGroupThatKeepsTheOldBalloonTypeBecomesStickyOnceAndKeepsItsOtherChoices() {
        save(NOTIFICATION_GROUP_ID, NotificationDisplayType.BALLOON, shouldLog = false, playSound = true)

        StickyBalloonDefaults.migrate(configuration, properties)

        assertEquals(NotificationDisplayType.STICKY_BALLOON, configuration.getDisplayType(NOTIFICATION_GROUP_ID))
        val saved = NotificationsConfigurationImpl.getSettings(NOTIFICATION_GROUP_ID)
        assertFalse("the log choice is kept", saved.isShouldLog)
        assertTrue("the sound choice is kept", saved.isPlaySound)
    }

    fun testTheChoiceOfTheUserThatIsNotTheOldDefaultIsKept() {
        save(NOTIFICATION_GROUP_ID, NotificationDisplayType.NONE)
        save(RESTORE_NOTIFICATION_GROUP_ID, NotificationDisplayType.TOOL_WINDOW)

        StickyBalloonDefaults.migrate(configuration, properties)

        assertEquals(NotificationDisplayType.NONE, configuration.getDisplayType(NOTIFICATION_GROUP_ID))
        assertEquals(NotificationDisplayType.TOOL_WINDOW, configuration.getDisplayType(RESTORE_NOTIFICATION_GROUP_ID))
    }

    fun testAGroupWithoutSavedSettingsHasTheStickyDefaultAndNothingIsSaved() {
        StickyBalloonDefaults.migrate(configuration, properties)

        for (id in STICKY_GROUP_IDS) assertEquals(id, NotificationDisplayType.STICKY_BALLOON, configuration.getDisplayType(id))
    }

    fun testAnOrdinaryBalloonThatTheUserChoosesAfterTheMigrationIsNotChangedAgain() {
        StickyBalloonDefaults.migrate(configuration, properties)
        save(NOTIFICATION_GROUP_ID, NotificationDisplayType.BALLOON)

        StickyBalloonDefaults.migrate(configuration, properties)

        assertEquals(NotificationDisplayType.BALLOON, configuration.getDisplayType(NOTIFICATION_GROUP_ID))
    }

    fun testTheMigrationOfOneGroupDoesNotTouchTheNotesOfTheOtherGroups() {
        save(SESSION_NOTIFICATION_GROUP_ID, NotificationDisplayType.BALLOON, playSound = true)
        save(HOOK_NOTIFICATION_GROUP_ID, NotificationDisplayType.BALLOON, shouldLog = false)

        StickyBalloonDefaults.migrate(configuration, properties)

        assertEquals(NotificationDisplayType.BALLOON, configuration.getDisplayType(SESSION_NOTIFICATION_GROUP_ID))
        assertEquals(NotificationDisplayType.BALLOON, configuration.getDisplayType(HOOK_NOTIFICATION_GROUP_ID))
    }

    private class Recorder {
        val calls = mutableListOf<String>()

        fun balloon(): Balloon =
            Proxy.newProxyInstance(Balloon::class.java.classLoader, arrayOf(Balloon::class.java)) { _, method, args ->
                when (method.name) {
                    "isDisposed" -> false
                    "hide" -> calls += "hide(${args?.firstOrNull() ?: ""})"
                    "setAnimationEnabled" -> calls += "animation(${args!![0]})"
                    else -> null
                }
            } as Balloon
    }

    private fun postedBy(action: () -> Unit): List<Notification> {
        val posted = mutableListOf<Notification>()
        ApplicationManager
            .getApplication()
            .messageBus
            .connect(testRootDisposable)
            .subscribe(
                Notifications.TOPIC,
                object : Notifications {
                    override fun notify(notification: Notification) {
                        posted += notification
                    }
                },
            )
        action()
        return posted
    }

    private val step = RestoreStep("id", "t", Harness("codex", "Codex"), null, null, ideStarted = false)

    fun testTheResultOfTheRestoreClosesItsBalloonByItselfAfterTheTimeOfAShortNote() {
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        val alerts = IdeRestoreAlerts { delay, task -> scheduled += delay to task }

        val posted =
            postedBy {
                alerts.showResult(RestoreReport("none", "alpha", listOf(RestoreResult(step, RestoreOutcome.RESTORED))))
            }

        assertEquals(1, posted.size)
        assertEquals(listOf(RESULT_BALLOON_MILLIS), scheduled.map { it.first })
        assertEquals(10_000L, RESULT_BALLOON_MILLIS)
        val recorder = Recorder()
        val balloon = recorder.balloon()
        posted.single().setBalloon(balloon)

        scheduled.single().second()

        // A fade-out, not a close by the user: the entry of the log stays.
        assertEquals(listOf("animation(true)", "hide(true)"), recorder.calls)
        assertFalse(posted.single().isExpired)
    }

    fun testTheClosingOfTheResultDoesNothingWhenItsBalloonIsGoneAlready() {
        val scheduled = mutableListOf<() -> Unit>()
        val alerts = IdeRestoreAlerts { _, task -> scheduled += task }
        val posted = postedBy { alerts.showResult(RestoreReport("none", "alpha", listOf(RestoreResult(step, RestoreOutcome.RESTORED)))) }

        scheduled.single()()

        assertNull(posted.single().balloon)
        assertFalse(posted.single().isExpired)
    }

    fun testTheOfferToRestoreIsNeverClosedByTheTimer() {
        val scheduled = mutableListOf<() -> Unit>()
        val alerts = IdeRestoreAlerts { _, task -> scheduled += task }

        val posted = postedBy { alerts.showOffer("none", "alpha", 2) {} }

        assertEquals(1, posted.size)
        assertTrue("the offer has no timer of the plugin", scheduled.isEmpty())
    }
}
