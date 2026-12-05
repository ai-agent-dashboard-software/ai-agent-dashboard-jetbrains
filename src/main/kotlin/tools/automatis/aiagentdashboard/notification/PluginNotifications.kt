package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.ui.RowIcon
import com.intellij.util.ui.EmptyIcon
import kotlinx.coroutines.CancellationException
import tools.automatis.aiagentdashboard.AiAgentDashboardIcons
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import javax.swing.Icon

/** An action of a notification of the plugin: [onClick] runs once, when the user uses the action, and [expiring] says that the notification expires with it. */
internal class PluginAction(
    val text: String,
    val expiring: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Makes the notification one that the plugin can let go of at an update without a restart. EVERY notification of the plugin goes through this
 * function (a test of the sources checks it), at the end of the chain that makes it: `group.createNotification(...).forPlugin(...)`.
 *
 * The platform keeps every notification that was shown in the timeline of the Notifications tool window for as long as the tool window lives:
 * the timeline keeps the time label of each of them for ever (`NotificationGroupComponent.myTimeComponents`, which is only added to, in 2026.1 to
 * 2026.3), and the label refers to the component of its notification, which holds the notification, its icon and its action links. Removing the
 * notification from the timeline when it expires does not change that. So whatever of the plugin the notification and its component hold keeps the
 * class loader of the plugin in memory after an update, and the IDE advises a restart. Therefore the function
 * - gives the notification an icon and actions that are objects of the platform, which let go of the plugin when the notification expires,
 *   whoever expires it: the [icon] is held by a platform icon, and each action of [pluginActions] is a [FutureTask] of the JDK, which drops its
 *   code when it has run or is cancelled, and is cancelled at the expire. So an action runs once, which is what a notification action does here: it
 *   expires the notification or is the end of it,
 * - asks the platform to take the notification out of the timeline when it expires ([Notification.setRemoveWhenExpired]), as the platform only
 *   expires the notifications of the timeline when a plugin is unloaded and does not remove them, and
 * - makes [PluginNotifications] know the notification, which expires it when the plugin ends, and when [project] closes.
 *
 * @param project the project whose window shows the notification, or null for a notification of the IDE
 * @param icon the icon of the notification: the icon of the plugin, or another one that the plugin draws
 */
internal fun Notification.forPlugin(
    project: Project? = null,
    icon: Icon = AiAgentDashboardIcons.ToolWindow,
    pluginActions: List<PluginAction> = emptyList(),
): Notification {
    setRemoveWhenExpired(true)
    val holder = RowIcon(1)
    holder.setIcon(icon, 0)
    setIcon(holder)
    val tasks =
        pluginActions.map { action ->
            val task = FutureTask(Callable { guarded(action.onClick) })
            addAction(
                if (action.expiring) {
                    NotificationAction.createSimpleExpiring(
                        action.text,
                        task,
                    )
                } else {
                    NotificationAction.createSimple(action.text, task)
                },
            )
            task
        }
    // The platform keeps the callbacks of a notification, and a FutureTask drops its code when it has run: what is left after the expire is a JDK object.
    whenExpired(
        FutureTask(
            Callable {
                holder.setIcon(EmptyIcon.ICON_16, 0)
                tasks.forEach { it.cancel(false) }
                this.actions.clear()
                setContextHelpAction(null)
            },
        ),
    )
    service<PluginNotifications>().track(this, project)
    return this
}

// An action that fails must not reach the platform as an exception of its task: it is logged, as the platform does for an action of its own.
private fun guarded(onClick: () -> Unit) {
    try {
        onClick()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LOG.warn("The action of a notification failed", e)
    }
}

private val LOG = logger<PluginNotifications>()

/**
 * The notifications of the plugin that can still be on the screen or in the timeline, so that the plugin can expire them when it ends: the
 * platform disposes this service with the plugin, and expiring a notification that asked to be removed takes it out of the timeline. A notification
 * that nobody else refers to is collected, so the set never grows by itself: it holds its notifications weakly.
 *
 * Call it on any thread. Expiring is done on the event dispatch thread when the caller is not on it.
 */
@Service(Service.Level.APP)
internal class PluginNotifications : Disposable {
    // The notifications with the project of their window, which is held weakly too.
    private val live = WeakHashMap<Notification, WeakReference<Project>?>()
    private var ended = false

    /** Remembers [notification] until it is expired. After the end of the plugin it is expired at once. */
    fun track(
        notification: Notification,
        project: Project?,
    ) {
        val late =
            synchronized(this) {
                if (!ended) live[notification] = project?.let(::WeakReference)
                ended
            }
        if (late) expire(listOf(notification))
    }

    /** The notifications that are remembered and not expired, which tests look at. */
    internal fun alive(): List<Notification> = synchronized(this) { live.keys.filterNot { it.isExpired } }

    /** The project closes: the notifications of its window have no window any more and are expired. */
    fun projectClosed(project: Project) {
        val mine =
            synchronized(this) {
                live.entries
                    .filter { (_, ref) -> ref?.get() === project }
                    .map { it.key }
                    .also { gone -> gone.forEach { live.remove(it) } }
            }
        expire(mine)
    }

    override fun dispose() {
        val all =
            synchronized(this) {
                ended = true
                live.keys.toList().also { live.clear() }
            }
        expire(all)
    }

    // An expired notification of the group that asked for it is removed from the timeline by the platform, at the expire. The expire hides the
    // balloon of this notification only. It is made on the event dispatch thread, as the platform's own expire of a notification is.
    private fun expire(notifications: List<Notification>) {
        val toExpire = notifications.filterNot { it.isExpired }
        if (toExpire.isEmpty()) return
        val application = ApplicationManager.getApplication()
        if (application.isDispatchThread) {
            toExpire.forEach { it.expire() }
        } else {
            application.invokeLater { toExpire.forEach { it.expire() } }
        }
    }
}
