package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import java.awt.GraphicsEnvironment
import java.awt.Taskbar

/** The number on the icon of the IDE in the Dock, as text. The seam of the notifier, so a test sees the calls and no real Dock is touched. */
internal fun interface DockBadge {
    /** Sets the text of the badge, or removes the badge when [text] is null. It never throws, also where the system has no such badge. */
    fun set(text: String?)
}

/** The badge of the taskbar of the Java runtime, as far as the badge needs it. The seam of [TaskbarDockBadge]. */
internal interface TaskbarFeature {
    /** Whether the system has a text badge on the icon of the application. False in a headless runtime and on systems without one. */
    fun supportsBadge(): Boolean

    fun setBadge(text: String?)
}

/** The taskbar of the Java runtime. Only macOS has a text badge on the icon of the application; elsewhere [supportsBadge] is false. */
internal object JdkTaskbar : TaskbarFeature {
    override fun supportsBadge(): Boolean =
        !GraphicsEnvironment.isHeadless() && Taskbar.isTaskbarSupported() &&
            Taskbar.getTaskbar().isSupported(Taskbar.Feature.ICON_BADGE_TEXT)

    override fun setBadge(text: String?) {
        Taskbar.getTaskbar().setIconBadge(text)
    }
}

/**
 * Sets the badge on the event dispatch thread, as the taskbar needs, and does nothing where the system has no text badge. A
 * failure of the taskbar is logged at debug level and never reaches the caller: a badge is not worth a failure of the notifier.
 *
 * @param runOnEdt runs the task on the event dispatch thread, at once when the caller is on it; the tests run it in place. The default
 * runs it in any modality, so that the number is set while a modal dialog is open
 */
internal class TaskbarDockBadge(
    private val taskbar: TaskbarFeature = JdkTaskbar,
    private val runOnEdt: (() -> Unit) -> Unit = { runOnEventDispatchThread(ModalityState.any(), it) },
) : DockBadge {
    override fun set(text: String?) {
        runOnEdt {
            try {
                if (taskbar.supportsBadge()) taskbar.setBadge(text)
            } catch (e: Exception) {
                LOG.debug("The badge of the Dock icon was not set", e)
            }
        }
    }

    private companion object {
        val LOG = logger<TaskbarDockBadge>()
    }
}
