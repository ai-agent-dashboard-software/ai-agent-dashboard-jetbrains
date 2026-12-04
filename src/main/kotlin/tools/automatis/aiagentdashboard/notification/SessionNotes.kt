package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.text.StringUtil
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.withPluginIcon

/** The id of the notification group of the session history in `plugin.xml`. The user's choices for the group (balloon, sticky, log) are stored under it. */
internal const val SESSION_NOTIFICATION_GROUP_ID = "AiAgentDashboard.SessionHistory"

/**
 * What the user is told when a click on a session of the history does not open it: the session runs outside this IDE now, which the menu did not
 * show yet when it was opened. The text is the one that the greyed item shows as its hint. Call it on the event dispatch thread.
 */
internal object SessionNotes {
    /** Tells, in the window of the project, that the session titled [title] runs outside this IDE and is not opened a second time. */
    fun runsOutside(
        projectId: String,
        title: String,
    ) {
        val project =
            ProjectManager.getInstance().openProjects.firstOrNull {
                !it.isDisposed && AiAgentDashboardModel.idOf(
                    it,
                ) == projectId
            }
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup(SESSION_NOTIFICATION_GROUP_ID)
            .createNotification(
                StringUtil.escapeXmlEntities(WaitingTexts.plainName(title)),
                AiAgentDashboardBundle.message("aiAgentDashboard.session.runningOutside"),
                NotificationType.INFORMATION,
            ).withPluginIcon()
            .notify(project)
    }

    /**
     * Tells, in the window of [project], that nothing was typed for the agent [productName] because the program that the user chose for it
     * cannot be used: the file is gone, or its path cannot be written for the shell of the terminal. Call it on the event dispatch thread.
     */
    fun programNotUsable(
        project: Project,
        productName: String,
    ) {
        if (project.isDisposed) return
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup(SESSION_NOTIFICATION_GROUP_ID)
            .createNotification(
                StringUtil.escapeXmlEntities(productName),
                AiAgentDashboardBundle.message("aiAgentDashboard.session.programNotUsable", productName),
                NotificationType.WARNING,
            ).withPluginIcon()
            .notify(project)
    }

    /**
     * Tells, in the window of [project], that the agent [productName] was not started in the tab that was opened for it, or that no tab was
     * opened: the terminal gave no tab, no shell, no verified prompt, or was busy, and nothing was typed. Without it the user sees an empty
     * shell and does not know why. Call it on the event dispatch thread.
     */
    fun notStarted(
        project: Project,
        productName: String,
    ) {
        if (project.isDisposed) return
        NotificationGroupManager
            .getInstance()
            .getNotificationGroup(SESSION_NOTIFICATION_GROUP_ID)
            .createNotification(
                StringUtil.escapeXmlEntities(productName),
                AiAgentDashboardBundle.message("aiAgentDashboard.session.notStarted", productName),
                NotificationType.WARNING,
            ).withPluginIcon()
            .notify(project)
    }
}
