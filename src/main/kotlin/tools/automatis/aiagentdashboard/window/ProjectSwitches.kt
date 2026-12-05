package tools.automatis.aiagentdashboard.window

/**
 * Tells when the user comes to the window of another project than the one that was active last, whatever the way: a click on the window, a keyboard
 * shortcut, the window or project tabs of macOS, a click on a terminal of another project in the list, a notification.
 *
 * It is told which project the window that became active belongs to ([windowActivated]), and it is a switch when this project is not the project of
 * the last window that had a project. A window that has no project, and the end of every active window (another application is active), change
 * nothing: project A, another application, project A again is no switch, and project A, another application, project B is one. A dialog or a floating
 * tool window of a project belongs to that project, so it is no switch either. The first window is no switch.
 *
 * Call it on the event dispatch thread.
 *
 * @param first the project of the window that is active now, when it is known at the start
 * @param onSwitch called with the id of the project that the user came to
 */
internal class ProjectSwitches(
    first: String? = null,
    private val onSwitch: (projectId: String) -> Unit,
) {
    private var last: String? = first

    /** The window that became active belongs to the project [projectId], or to none when it is null. */
    fun windowActivated(projectId: String?) {
        if (projectId == null) return
        val before = last
        last = projectId
        if (before != null && before != projectId) onSwitch(projectId)
    }
}
