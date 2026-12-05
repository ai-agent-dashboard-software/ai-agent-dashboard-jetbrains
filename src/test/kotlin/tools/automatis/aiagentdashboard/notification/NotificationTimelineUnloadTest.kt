package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.notification.impl.ApplicationNotificationsModel
import com.intellij.notification.impl.ui.NotificationsPanel
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.registerOrReplaceServiceInstance
import com.intellij.util.ref.GCWatcher
import tools.automatis.aiagentdashboard.hooks.HOOK_NOTIFICATION_GROUP_ID
import tools.automatis.aiagentdashboard.unload.PluginLikeClassLoader
import tools.automatis.aiagentdashboard.unload.ProbeIcon
import tools.automatis.aiagentdashboard.unload.ProbeTask
import javax.swing.Icon

/**
 * Whether the notifications of an old version of the plugin keep its class loader in memory through the timeline of the Notifications tool
 * window, which is what made the IDE advise a restart after an update without a restart (#32). The timeline is a real [NotificationsPanel]
 * that the model of the notifications fills, the old plugin is a class loader of its own ([PluginLikeClassLoader]), and the steps of the unload
 * are those of the platform: the services of the plugin are disposed, then the platform expires all notifications.
 *
 * The platform's `expireAll` only expires the notifications of the timeline and does not remove them, and `remove` of an expired notification
 * takes it out only when it asked for that ([Notification.isRemoveWhenExpired]). So a notification that the plugin made with the group alone
 * stays in the timeline, with its icon and the code of its actions, and holds the loader.
 */
class NotificationTimelineUnloadTest : BasePlatformTestCase() {
    private lateinit var panel: NotificationsPanel
    private lateinit var notifications: PluginNotifications

    override fun setUp() {
        super.setUp()
        panel = NotificationsPanel(project, testRootDisposable)
        ApplicationNotificationsModel.register(project, panel)
        Disposer.register(testRootDisposable) {
            ApplicationNotificationsModel.unregister(project)
            ApplicationNotificationsModel.clearAll(project)
        }
        // The notifications of the plugin are known to a service of its own, which the test ends as the platform ends it at an unload.
        notifications = PluginNotifications()
        project.application.registerOrReplaceServiceInstance(PluginNotifications::class.java, notifications, testRootDisposable)
    }

    private val Any.application get() =
        com.intellij.openapi.application.ApplicationManager
            .getApplication()

    private fun group(id: String) = NotificationGroupManager.getInstance().getNotificationGroup(id)

    // How the old plugin made its notification: [FIX] is what the plugin does now, and [BEFORE] is the group alone, with the icon and the action
    // that the plugin put in, as before the fix. In both the icon and the code of the action are objects of the class loader of that version.
    private enum class Made { BEFORE, FIX }

    private fun notificationOfOldPlugin(
        loader: PluginLikeClassLoader,
        groupId: String,
        made: Made,
        project: Project? = null,
    ): Notification {
        val icon = loader.newInstanceOf(ProbeIcon::class.java as Class<out Icon>)
        val task = loader.newInstanceOf(ProbeTask::class.java as Class<out Runnable>)
        val notification = group(groupId).createNotification("title", "content", NotificationType.INFORMATION)
        return when (made) {
            Made.BEFORE -> notification.setIcon(icon).addAction(NotificationAction.createSimple("act") { task.run() })
            Made.FIX -> notification.forPlugin(project, icon, listOf(PluginAction("act") { task.run() }))
        }
    }

    // The steps of the unload: the services of the plugin are disposed, and then the platform expires every notification that is left.
    private fun unload() {
        Disposer.dispose(notifications)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        ApplicationNotificationsModel.expireAll()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    // A watcher of the loader, made when the notification is shown and no local variable refers to the loader or the notification any more.
    private fun showFor(
        groupId: String,
        made: Made,
        expireByThePlugin: Boolean = false,
        project: Project? = null,
    ): GCWatcher {
        val loader = PluginLikeClassLoader.create()
        val notification = notificationOfOldPlugin(loader, groupId, made, project)
        notification.notify(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertTrue("the timeline shows the notification", panel.getNotifications().contains(notification))
        if (expireByThePlugin) notification.expire()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        return GCWatcher.tracking(loader)
    }

    // The first two tests show the problem: the platform keeps what was shown in the timeline, expired or not, for as long as the tool window lives.
    fun testWithoutTheFixAnExpiredNotificationStaysInTheTimelineAndHoldsTheLoader() {
        val watcher = showFor(NOTIFICATION_GROUP_ID, Made.BEFORE, expireByThePlugin = true)

        unload()

        assertFalse("this is the bug: the expired notification is still in the timeline", watcher.tryCollect(3000))
    }

    fun testWithoutTheFixANotificationThatNobodyExpiresHoldsTheLoaderToo() {
        val watcher = showFor(SESSION_NOTIFICATION_GROUP_ID, Made.BEFORE)

        unload()

        assertFalse(watcher.tryCollect(3000))
    }

    fun testANotificationThatThePluginExpiresIsTakenOutOfTheTimelineAndTheLoaderIsReleased() {
        val watcher = showFor(NOTIFICATION_GROUP_ID, Made.FIX, expireByThePlugin = true)

        unload()

        watcher.ensureCollectedWithinTimeout(30_000)
    }

    fun testANotificationThatNobodyExpiresIsExpiredWhenTheServicesOfThePluginAreDisposedAndIsReleased() {
        // The notes of the session history and of the hooks are never expired by the plugin itself.
        val session = showFor(SESSION_NOTIFICATION_GROUP_ID, Made.FIX, project = project)
        val hooks = showFor(HOOK_NOTIFICATION_GROUP_ID, Made.FIX)

        unload()

        session.ensureCollectedWithinTimeout(30_000)
        hooks.ensureCollectedWithinTimeout(30_000)
        assertTrue(
            "nothing of the plugin is left in the timeline",
            panel.getNotifications().none { it.groupId.startsWith("AiAgentDashboard") },
        )
    }

    fun testTheNotificationsOfAProjectAreExpiredWhenTheProjectClosesAndOthersAreNot() {
        val loader = PluginLikeClassLoader.create()
        val mine = notificationOfOldPlugin(loader, SESSION_NOTIFICATION_GROUP_ID, Made.FIX, project)
        val ofTheIde = notificationOfOldPlugin(loader, HOOK_NOTIFICATION_GROUP_ID, Made.FIX)
        mine.notify(project)
        ofTheIde.notify(null)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        notifications.projectClosed(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertTrue(mine.isExpired)
        assertFalse("a notification of the IDE or of another window stays", ofTheIde.isExpired)
        assertEquals(listOf(ofTheIde), notifications.alive())
    }

    fun testTheHelperChangesNothingElseAboutTheNotification() {
        val plain = group(NOTIFICATION_GROUP_ID).createNotification("t", "c", NotificationType.WARNING)
        val made = group(NOTIFICATION_GROUP_ID).createNotification("t", "c", NotificationType.WARNING).forPlugin()

        assertTrue(made.isRemoveWhenExpired)
        assertFalse(plain.isRemoveWhenExpired)
        assertEquals(plain.groupId, made.groupId)
        assertEquals(plain.type, made.type)
        assertEquals(plain.isImportant, made.isImportant)
        assertFalse(made.isExpired)
    }

    fun testAnotherNotificationIsNotExpiredByTheExpireOfOne() {
        val first = group(NOTIFICATION_GROUP_ID).createNotification("a", "b", NotificationType.INFORMATION).forPlugin()
        val second = group(NOTIFICATION_GROUP_ID).createNotification("c", "d", NotificationType.INFORMATION).forPlugin()
        first.notify(project)
        second.notify(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        first.expire()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertTrue(first.isExpired)
        assertFalse(second.isExpired)
        assertEquals(
            "the expired one left the timeline, the other stays",
            listOf(second),
            panel.getNotifications().filter {
                it === second ||
                    it === first
            },
        )
    }

    fun testANotificationThatIsMadeAfterTheServiceEndedIsExpiredAtOnce() {
        Disposer.dispose(notifications)

        val late = group(NOTIFICATION_GROUP_ID).createNotification("a", "b", NotificationType.INFORMATION).forPlugin()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertTrue(late.isExpired)
    }
}
