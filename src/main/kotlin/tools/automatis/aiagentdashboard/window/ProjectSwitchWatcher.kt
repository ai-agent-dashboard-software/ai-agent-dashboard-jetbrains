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
 * A window of a project that has just been opened can become active before the platform knows its project: the event then finds no project and tells
 * nothing, and the window stays active, so no later event comes. The activity of the project calls [recheck] when the project has opened, which looks at the active window again,
 * so a project that opens while the user visits a hidden project ends the visit whatever the order of the two events is.
 *
 * @param projectOf the id of the project of a window, or null when the window has none; the tests replace it
 * @param activeProject the id of the project of the active window now, which [recheck] reads; the tests replace it
 * @param onSwitch what a switch does; the tests replace it
 */
@Service(Service.Level.APP)
internal class ProjectSwitchWatcher(
    private val projectOf: (Window?) -> String? = ::projectIdOf,
    private val activeProject: () -> String? = { projectOf(KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow) },
    onSwitch: (projectId: String) -> Unit = {
        val model = service<AiAgentDashboardModel>()
        model.frameFlashes.switchedTo(it)
        // The window of another project ends the visit of a hidden project, and the window of a hidden project starts its visit.
        model.projectWindowActivated(it)
    },
) : Disposable {
    private val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()

    // A window that is active when the service starts is the one that the user is in: it is no switch.
    private val switches = ProjectSwitches(first = projectOf(focusManager.activeWindow), onSwitch = onSwitch)
    private val listener = PropertyChangeListener { event -> switches.windowActivated(projectOf(event.newValue as? Window)) }

    init {
        focusManager.addPropertyChangeListener(ACTIVE_WINDOW, listener)
    }

    /** The id of the project of the active window now, or null when there is none. Call it on the event dispatch thread. */
    fun activeProjectId(): String? = activeProject()

    /** Looks at the active window again: the switch to a project that the window did not have at its activation is found now. Call it on the event dispatch thread. */
    fun recheck() = switches.windowActivated(activeProject())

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
