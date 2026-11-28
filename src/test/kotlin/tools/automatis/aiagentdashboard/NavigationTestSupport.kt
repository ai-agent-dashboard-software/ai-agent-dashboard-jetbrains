package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.content.ContentFactory
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import javax.swing.JLabel

/** What the tests of the navigation share: a project with two terminal tabs. */
object NavigationTestSupport {
    /** The first tab of the project is selected, and [second] is the tab that a navigation selects. */
    class TwoRestoredTabs(
        val toolWindow: ToolWindow,
        val second: TerminalEntry,
    )

    /**
     * Lists [project] in the application's model with two restored tabs of the Terminal tool window, "First" and
     * "Second". The tool window selects the first tab when it gets its contents, so a navigation that selects
     * "Second" proves that it reached the terminal service.
     */
    fun listProjectWithTwoRestoredTabs(
        project: Project,
        disposable: Disposable,
    ): TwoRestoredTabs {
        // The registered terminal service is replaced first: listing the project makes the model start it.
        TestTerminalService.install(project, disposable)
        val manager = ToolWindowManager.getInstance(project)

        @Suppress("DEPRECATION")
        val toolWindow = manager.registerToolWindow("Terminal") {}

        @Suppress("DEPRECATION")
        Disposer.register(disposable) { manager.unregisterToolWindow("Terminal") }
        for (title in listOf("First", "Second")) {
            toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), title, false))
        }
        val model = service<AiAgentDashboardModel>()
        model.projectOpened(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        Disposer.register(disposable) { model.setTerminals(project, emptyList()) }
        val second =
            model.projects.value
                .single { it.id == AiAgentDashboardModel.idOf(project) }
                .terminals
                .single { it.title == "Second" }
        return TwoRestoredTabs(toolWindow, second)
    }
}
