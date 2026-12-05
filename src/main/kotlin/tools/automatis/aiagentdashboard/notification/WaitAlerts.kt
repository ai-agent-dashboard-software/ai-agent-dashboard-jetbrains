package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.ui.SystemNotifications
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.AiAgentDashboardIcons
import tools.automatis.aiagentdashboard.HarnessMarkIcon
import tools.automatis.aiagentdashboard.HarnessMarks
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.storedNameOf
import java.lang.reflect.InvocationTargetException
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask

/** The id of the notification group in `plugin.xml`. The user's choices for the group (balloon, sticky, sound, log) are stored under it. */
internal const val NOTIFICATION_GROUP_ID = "AiAgentDashboard.AgentWaits"

/** The most UTF-16 units of the name of a terminal or of a project that a notification shows. The rest of a long name is replaced by an ellipsis. */
internal const val MAX_NOTIFIED_NAME_LENGTH = 60

/**
 * One terminal that started to wait, as the user is told about it. The names are not cut yet, see [WaitingTexts].
 *
 * @param harness the harness that runs in the terminal, or null when the terminal has none: the texts then say "Agent" and the
 * notification has the icon of the plugin; otherwise they name its product and the icon is its mark
 */
internal data class WaitingAlert(
    val projectName: String,
    val terminalTitle: String,
    val kind: AgentState,
    val harness: Harness? = null,
) {
    /** The product name of the harness, or null. */
    val agentName: String? get() = harness?.productName
}

/** A notification of the IDE that is on the screen or in the log. */
internal fun interface ShownNotification {
    /** Removes the notification from the screen and from the log. Calling it twice is harmless. */
    fun expire()
}

/**
 * What the user is told when a terminal starts to wait: the notification of the IDE and, while the IDE is not the active
 * application, the notification of the system. It is the seam of the notifier, so a test sees the events and no balloon or system
 * notification is made.
 */
internal interface WaitAlerts {
    /** Shows the notification, in the IDE window that the user is in. [onSwitch] is the action "Switch to Terminal". */
    fun showBalloon(
        alert: WaitingAlert,
        onSwitch: () -> Unit,
    ): ShownNotification

    /**
     * Asks the system to show a notification. The platform shows it only while the IDE is not the active application. [onClick] runs on
     * the event dispatch thread when the user clicks the notification. The system keeps the notification and its click for its own time,
     * and the plugin cannot withdraw them, so the click can come for a terminal that does not wait any more. The click stays usable until
     * [releaseSystemClicks]: nothing but the end of the plugin cancels it.
     */
    fun showSystem(
        alert: WaitingAlert,
        onClick: () -> Unit,
    )

    /**
     * Releases the click of every system notification that the platform may still hold, so that after this a click does nothing and the
     * platform keeps no object of the plugin. Called when the plugin ends.
     */
    fun releaseSystemClicks()
}

/**
 * The texts of the notifications. A name is text that a program sets, so it is made safe before it is shown: it is cut by the
 * rule of the stored names (see [storedNameOf]: control characters and broken surrogate pairs are replaced, and the length is
 * bounded), every run of white space becomes one space, so that a line break cannot make a second line, and what is left is cut
 * to [MAX_NOTIFIED_NAME_LENGTH] units, never between the two halves of a surrogate pair, with an ellipsis. The notification of the
 * IDE is HTML, in its title and in its content, so the IDE texts escape the markup of the name; the system notification is plain
 * text and does not.
 */
internal object WaitingTexts {
    private val whiteSpace = Regex("\\s+")

    /** The name as plain text, cut and without line breaks. */
    fun plainName(name: String): String {
        val collapsed = storedNameOf(name).replace(whiteSpace, " ").trim()
        if (collapsed.length <= MAX_NOTIFIED_NAME_LENGTH) return collapsed
        var end = MAX_NOTIFIED_NAME_LENGTH - 1
        if (collapsed[end - 1].isHighSurrogate()) end--
        return collapsed.substring(0, end).trimEnd() + ELLIPSIS
    }

    /** The title as plain text: the name of the project. */
    fun plainTitle(alert: WaitingAlert): String = plainName(alert.projectName)

    /**
     * The content as plain text: the name of the agent, what it does and the name of the terminal. A terminal name that already holds
     * the name of the agent (the title "Antigravity · asks", "✳ Claude Code") is not repeated: the content is then the agent and what it does.
     */
    fun plainContent(alert: WaitingAlert): String = content(alert) { it }

    /** The title as the HTML of a notification of the IDE. */
    fun htmlTitle(alert: WaitingAlert): String = StringUtil.escapeXmlEntities(plainTitle(alert))

    /** The content as the HTML of a notification of the IDE: only the names are escaped, the text around them is ours. */
    fun htmlContent(alert: WaitingAlert): String = content(alert, StringUtil::escapeXmlEntities)

    private fun content(
        alert: WaitingAlert,
        escape: (String) -> String,
    ): String {
        val product = plainName(alert.agentName ?: "")
        val agent = escape(product.ifEmpty { AiAgentDashboardBundle.message("notification.agentWaits.genericAgent") })
        val terminal = plainName(alert.terminalTitle)
        val repeats = terminal.isEmpty() || (product.isNotEmpty() && terminal.contains(product, ignoreCase = true))
        return if (repeats) {
            AiAgentDashboardBundle.message(contentKey(alert.kind, withTerminal = false), agent)
        } else {
            AiAgentDashboardBundle.message(contentKey(alert.kind, withTerminal = true), agent, escape(terminal))
        }
    }

    private fun contentKey(
        kind: AgentState,
        withTerminal: Boolean,
    ): String =
        when (kind) {
            AgentState.YOUR_TURN -> if (withTerminal) "notification.agentWaits.yourTurn" else "notification.agentWaits.yourTurn.agentOnly"
            AgentState.FINISHED -> if (withTerminal) "notification.agentWaits.finished" else "notification.agentWaits.finished.agentOnly"
            AgentState.FAILED -> if (withTerminal) "notification.agentWaits.failed" else "notification.agentWaits.failed.agentOnly"
            else -> throw IllegalArgumentException("$kind is not a state that waits for the user")
        }

    private const val ELLIPSIS = "…"
}

/**
 * The real outputs: a balloon of the IDE from the notification group of the plugin, and a system notification of the platform.
 * Both are called on the event dispatch thread.
 *
 * @param systemNotify shows a system notification with the click callback; the platform's [SystemNotifications]. The tests replace it,
 * so that no system notification is made
 * @param runOnEdt runs the click on the event dispatch thread, at once when the caller is on it. The default is an ordinary task of the
 * queue, which waits for a modal dialog to close, as the switch to a terminal that the click ends with does. The tests run it in place
 */
internal class IdeWaitAlerts(
    private val systemNotify: (name: String, title: String, text: String, onClick: Runnable) -> Unit = ::notifyBySystem,
    private val runOnEdt: (() -> Unit) -> Unit = { runOnEventDispatchThread(ModalityState.nonModal(), it) },
) : WaitAlerts {
    // The callbacks of the system notifications that were given to the platform and can still be held, held weakly: a callback that the
    // platform dropped (it keeps at most 32, and none for a notification that it did not show because the IDE was active) is collected and
    // leaves the set, so the set is bounded by what the platform holds and not by the number of notifications that were asked for. Only
    // the end of the plugin cancels a callback that is still held, and a click on it works until then. The monitor of the notifier guards
    // the set: showSystem and releaseSystemClicks are called only while the notifier holds it.
    private val heldClicks: MutableSet<FutureTask<*>> = Collections.newSetFromMap(WeakHashMap())

    /**
     * Makes the notification of the group with the action "Switch to Terminal", and does not show it. The action does not expire
     * the notification: [onSwitch] decides what happens to it.
     */
    fun createNotification(
        alert: WaitingAlert,
        onSwitch: () -> Unit,
    ): Notification =
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID)
            .createNotification(WaitingTexts.htmlTitle(alert), WaitingTexts.htmlContent(alert), NotificationType.INFORMATION)
            .forPlugin(
                icon = alert.harness?.let { HarnessMarkIcon(HarnessMarks.icon(it)) } ?: AiAgentDashboardIcons.ToolWindow,
                pluginActions = listOf(PluginAction(AiAgentDashboardBundle.message("notification.agentWaits.switch"), onClick = onSwitch)),
            )

    override fun showBalloon(
        alert: WaitingAlert,
        onSwitch: () -> Unit,
    ): ShownNotification {
        val notification = createNotification(alert, onSwitch)
        notification.notify(windowProject())
        return ShownNotification { notification.expire() }
    }

    // The project of the window that the user was in last. The IDE shows the balloon in the window of the project, also when a
    // dialog such as Settings is in front of it, and also while another application is active, so that the balloon is waiting
    // in the right window when the user comes back. A notification without a project would take the window that is active, and
    // none at all while a dialog is in front, or an arbitrary window while another application is active. Without such a window,
    // for example on the welcome screen, the notification belongs to the IDE.
    private fun windowProject(): Project? =
        IdeFocusManager
            .getGlobalInstance()
            .lastFocusedFrame
            ?.project
            ?.takeIf { !it.isDisposed && !it.isDefault }

    // On macOS the platform keeps the callback of a system notification, in a map of at most 32 entries, until any notification of the IDE
    // is clicked, 32 more come, or the IDE closes (MacOsNotifications.myCallbacksByActivationId); no public member removes it. A callback
    // that is an object of this plugin would keep the plugin loaded after an update. So what the platform keeps is a FutureTask of the
    // JDK, and the plugin's code is only the task of that FutureTask: the FutureTask drops its task when it has run or is cancelled, and
    // a cancelled one does nothing when it is run. releaseSystemClicks cancels every FutureTask that the platform may still hold, which
    // is when the plugin ends, so what is left in the platform is an empty JDK object. The platform runs the callback with
    // Application.invokeLater, on the event dispatch thread; runOnEdt only makes that sure.
    override fun showSystem(
        alert: WaitingAlert,
        onClick: () -> Unit,
    ) {
        val callback = FutureTask(Callable { runOnEdt(onClick) })
        heldClicks.add(callback)
        systemNotify(
            AiAgentDashboardBundle.message("notification.group.agentWaits"),
            WaitingTexts.plainTitle(alert),
            WaitingTexts.plainContent(alert),
            callback,
        )
    }

    override fun releaseSystemClicks() {
        var released = 0
        for (callback in heldClicks) {
            callback.cancel(false)
            released++
        }
        heldClicks.clear()
        if (released > 0) LOG.debug("Released $released clicks of system notifications")
    }

    private companion object {
        val LOG = logger<IdeWaitAlerts>()
    }
}

// The notification of the system with a click callback exists from IDE 2026.2 (262), so it is looked up when the plugin runs. In
// 2026.1 the notification has no click callback: the callback is dropped, and a click on the notification does not switch to the terminal.
private val notifyWithClick =
    runCatching {
        SystemNotifications::class.java.getMethod(
            "notify",
            String::class.java,
            String::class.java,
            String::class.java,
            Runnable::class.java,
        )
    }.getOrNull()

private fun notifyBySystem(
    name: String,
    title: String,
    text: String,
    onClick: Runnable,
) {
    val notifications = SystemNotifications.getInstance()
    val withClick = notifyWithClick
    if (withClick != null) {
        try {
            withClick.invoke(notifications, name, title, text, onClick)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    } else {
        notifications.notify(name, title, text)
    }
}
