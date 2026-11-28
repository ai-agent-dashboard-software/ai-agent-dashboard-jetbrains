package tools.automatis.aiagentdashboard.window

import com.intellij.openapi.project.Project

/**
 * The windows of the projects for a test: no real window exists in a headless test, so the test says which project
 * has a minimized window and when a window changed. Call it on the event dispatch thread, as the platform does.
 */
class TestProjectWindows : ProjectWindows {
    private val minimized = mutableSetOf<Project>()
    private val listeners = mutableListOf<() -> Unit>()

    override fun isMinimized(project: Project): Boolean = project in minimized

    override fun onChanged(listener: () -> Unit) {
        listeners.add(listener)
    }

    /** Minimizes the window of the project, and reports it as the platform does. */
    fun minimize(project: Project) {
        minimized.add(project)
        reportChange()
    }

    /** Restores the window of the project, and reports it as the platform does. */
    fun restore(project: Project) {
        minimized.remove(project)
        reportChange()
    }

    /** Reports a change of a window that does not change what [isMinimized] says. */
    fun reportChange() {
        listeners.toList().forEach { it() }
    }
}
