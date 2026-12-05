package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.Notification
import com.intellij.notification.NotificationDisplayType
import com.intellij.notification.impl.ApplicationNotificationsModel
import com.intellij.notification.impl.NotificationSettings
import com.intellij.notification.impl.NotificationsConfigurationImpl
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.RowIcon
import com.intellij.util.ref.GCWatcher
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.unload.PluginLikeClassLoader
import tools.automatis.aiagentdashboard.unload.ProbeIcon
import tools.automatis.aiagentdashboard.unload.ProbeTask
import javax.swing.Icon

/**
 * Whether a notification of an old version of the plugin keeps its class loader in memory after an update without a restart. A balloon, a line
 * of the log and the tree of disposables of the project hold the notification, and the notification holds its icon and the code of its actions,
 * which are objects of the plugin. The test plays the old version with a class loader of its own, see [PluginLikeClassLoader].
 *
 * At the end of an unload the platform expires every notification that is in the log (`ApplicationNotificationsModel.expireAll`, called from the
 * clean-up of the caches), and the notifiers of the plugin expire theirs when they are disposed. The first test does the first, the others the second.
 */
class NotificationUnloadTest : BasePlatformTestCase() {
    private val settings get() = NotificationsConfigurationImpl.getInstanceImpl()

    override fun tearDown() {
        try {
            settings.changeSettings(NotificationSettings(NOTIFICATION_GROUP_ID, NotificationDisplayType.STICKY_BALLOON, true, false, false))
        } finally {
            super.tearDown()
        }
    }

    fun testAnUnexpiredNotificationThatIsInTheLogIsReleasedWhenThePlatformExpiresAllNotificationsAtTheUnload() {
        val watcher = watchNotificationOfOldPlugin(expire = false)

        assertFalse("a notification that nobody expires holds its icon and its action", watcher.tryCollect(2000))

        ApplicationNotificationsModel.expireAll()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        watcher.ensureCollectedWithinTimeout(30_000)
    }

    // The notifiers of the plugin expire their notifications when they are disposed, which the platform does with the services before it expires
    // the others, and whatever the user chose for the log of the group.
    fun testANotificationThatThePluginExpiresIsReleasedAtOnce() {
        val watcher = watchNotificationOfOldPlugin(expire = true)

        watcher.ensureCollectedWithinTimeout(30_000)
    }

    fun testANotificationThatIsNotInTheLogAndThatThePluginExpiresIsReleasedAtOnce() {
        settings.changeSettings(NotificationSettings(NOTIFICATION_GROUP_ID, NotificationDisplayType.STICKY_BALLOON, false, false, false))
        val watcher = watchNotificationOfOldPlugin(expire = true)

        watcher.ensureCollectedWithinTimeout(30_000)
    }

    // The class loader is reachable only from the notification: from its icon and from the code of its action.
    private fun watchNotificationOfOldPlugin(expire: Boolean): GCWatcher {
        val loader = PluginLikeClassLoader.create()
        val icon = loader.newInstanceOf(ProbeIcon::class.java as Class<out Icon>)
        val task = loader.newInstanceOf(ProbeTask::class.java as Class<out Runnable>)
        val alert = WaitingAlert("alpha", "tab", AgentState.YOUR_TURN)
        val notification: Notification =
            IdeWaitAlerts().createNotification(alert) { task.run() }.also {
                // The notification of the old plugin also holds an icon of that plugin.
                (it.icon as RowIcon).setIcon(icon, 0)
            }
        notification.notify(project)
        if (expire) notification.expire()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        return GCWatcher.tracking(loader)
    }
}
