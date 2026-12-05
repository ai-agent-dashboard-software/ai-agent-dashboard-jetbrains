package tools.automatis.aiagentdashboard.window

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.beans.PropertyChangeListener

/**
 * Follows the active window of the IDE and tells the frames when the user comes to the window of another project, see [ProjectSwitches]: the blue
 * frame of the terminal that has the focus there flashes. It listens to the `activeWindow` of the focus manager, which every way to another window
 * changes, and it ends with the plugin: the platform disposes the service, and the listener is removed from the focus manager of the JDK, which
 * would otherwise keep the plugin's class loader.
 *
 * Only an existing service is disposed when the plugin is unloaded, so the activity of a project creates this one.
 *
 * @param projectOf the id of the project of a window, or null when the window has none; the tests replace it
 * @param onSwitch what a switch does; the tests replace it
 */
@Service(Service.Level.APP)
internal class ProjectSwitchWatcher(
    private val projectOf: (Window?) -> String? = ::projectIdOf,
    onSwitch: (projectId: String) -> Unit = { service<AiAgentDashboardModel>().frameFlashes.switchedTo(it) },
) : Disposable {
    private val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()

    // A window that is active when the service starts is the one that the user is in: it is no switch.
    private val switches = ProjectSwitches(first = projectOf(focusManager.activeWindow), onSwitch = onSwitch)
    private val listener = PropertyChangeListener { event -> switches.windowActivated(projectOf(event.newValue as? Window)) }

    init {
        focusManager.addPropertyChangeListener(ACTIVE_WINDOW, listener)
    }

    override fun dispose() {
        focusManager.removePropertyChangeListener(ACTIVE_WINDOW, listener)
    }

    private companion object {
        const val ACTIVE_WINDOW = "activeWindow"
    }
}

/**
 * The id of the project of [window], as the model has it: the project of the window or, for a dialog or a floating tool window, of the window that
 * owns it. Null for no window, and for a window that has no project (the welcome screen, a window of another application of the platform).
 */
internal fun projectIdOf(window: Window?): String? {
    var current = window
    while (current != null) {
        val project = ProjectUtil.getProjectForWindow(current)
        if (project != null && !project.isDisposed && !project.isDefault) return AiAgentDashboardModel.idOf(project)
        current = current.owner
    }
    return null
}
