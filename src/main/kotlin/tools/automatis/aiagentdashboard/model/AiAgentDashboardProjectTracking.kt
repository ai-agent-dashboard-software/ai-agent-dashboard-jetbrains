package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectCloseListener
import com.intellij.openapi.startup.ProjectActivity
import tools.automatis.aiagentdashboard.IconCacheRelease
import tools.automatis.aiagentdashboard.hooks.HookOfferService
import tools.automatis.aiagentdashboard.notification.PluginNotifications
import tools.automatis.aiagentdashboard.notification.RestoreAgentsNotifications
import tools.automatis.aiagentdashboard.notification.WaitingTerminalNotifications
import tools.automatis.aiagentdashboard.window.PanelWindowSync
import tools.automatis.aiagentdashboard.window.ProjectSwitchWatcher

/**
 * Lists a project in the model once the project has opened. The model also follows the terminals of the project
 * from then on. The model lists the projects that are open when it is created as well, so this activity is not the
 * only way a project gets listed. It also starts the notifications for waiting terminals and the offer to restore agents, which follow
 * the model, and puts the project under the sync of the panel across the project windows.
 */
class AiAgentDashboardProjectActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        service<AiAgentDashboardModel>().projectOpened(project)
        // The notifications follow the model from the first project on, whether a tool window is shown or not.
        service<WaitingTerminalNotifications>()
        service<RestoreAgentsNotifications>()
        service<HookOfferService>()
        service<PanelWindowSync>().projectOpened(project)
        // Only an existing service is disposed when the plugin is unloaded.
        service<IconCacheRelease>()
        // The switch to the window of another project makes the blue frame of the focused terminal flash.
        val watcher = service<ProjectSwitchWatcher>()
        // The window of a project that has just opened may have become active before it had its project: look at the active window again, on the event dispatch thread.
        ApplicationManager.getApplication().invokeLater {
            watcher.recheck()
            // The window that is active when its project opens is no switch, so nothing else tells the model that the user is in it: a hidden project that the user is in is a visit.
            val id = AiAgentDashboardModel.idOf(project)
            if (watcher.activeProjectId() == id) service<AiAgentDashboardModel>().projectWindowActivated(id)
        }
    }
}

/**
 * Freezes the records of the agents of a project when its closing starts, and removes the project from the model after it has closed.
 *
 * The freeze is [ProjectCloseListener.projectClosing]. The platform calls it from the one place where the closing of a project cannot be
 * stopped any more, which is after the veto of the listeners that ask whether the project can close, after the save of the settings
 * (which can still ask the user to cancel, when it cannot save), and before the scope of the project is cancelled and the project is
 * disposed, which is when the terminal sessions and their processes end. [ProjectCloseListener.projectClosingBeforeSave] comes earlier,
 * but the closing can still be called off after it. When the IDE exits, the platform closes every project this way, so the processes of
 * a project end after its own `projectClosing`.
 */
class AiAgentDashboardProjectCloseListener : ProjectCloseListener {
    override fun projectClosing(project: Project) {
        service<AiAgentDashboardModel>().projectClosing(project)
        // The panel disappears with the project, which is not the user hiding it.
        service<PanelWindowSync>().projectClosing(project)
    }

    override fun projectClosed(project: Project) {
        service<AiAgentDashboardModel>().projectClosed(project)
        service<PanelWindowSync>().projectClosed(project)
        // The notifications of the window of the project have no window any more.
        service<PluginNotifications>().projectClosed(project)
    }
}
