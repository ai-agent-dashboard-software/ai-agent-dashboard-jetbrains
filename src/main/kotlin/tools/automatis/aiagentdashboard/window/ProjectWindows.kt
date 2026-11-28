package tools.automatis.aiagentdashboard.window

import com.intellij.openapi.project.Project

/**
 * The IDE windows of the open projects, as far as the project list needs them.
 *
 * Both members are called on the event dispatch thread.
 */
interface ProjectWindows {
    /** Whether the window of the project is minimized in the operating system. False for a project without a window. */
    fun isMinimized(project: Project): Boolean

    /**
     * Calls [listener] whenever a window of the IDE is minimized or restored, until the plugin is unloaded. The call
     * says nothing about which window it was, nor whether a project window was meant.
     */
    fun onChanged(listener: () -> Unit)
}
