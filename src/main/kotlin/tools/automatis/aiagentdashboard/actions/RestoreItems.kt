package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.HarnessMarkIcon
import tools.automatis.aiagentdashboard.HarnessMarks
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * "Restore All" in the part of the menu of a project that lists what can be restored: restores every agent of the project that can be restored,
 * each in its own tab, see [AiAgentDashboardModel.restoreAgents]. The menu makes it, only when two agents or more can be restored, each time
 * it opens, and does not register it.
 *
 * @param projectId the id of the project whose menu lists the agents
 * @param restore restores the agents of the project, the model's by default
 */
internal class RestoreAllAction(
    private val projectId: String,
    private val restore: (projectId: String) -> Unit = { service<AiAgentDashboardModel>().restoreAgents(it) },
) : AnAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.setText(AiAgentDashboardBundle.message("aiAgentDashboard.session.restoreAll"), false)
        e.presentation.description = AiAgentDashboardBundle.message("aiAgentDashboard.session.restoreAll.description")
        e.presentation.isEnabledAndVisible = true
    }

    override fun actionPerformed(e: AnActionEvent) = restore(projectId)
}

/**
 * One agent that can be restored, in the part of the menu of a project that lists them: restores it in its own tab, as the menu of its terminal
 * does, see [AiAgentDashboardModel.restoreAgent]. The text is the title of the session, or the label of the tab when the history does not have
 * the session, and the agent. It is made by the menu each time it opens, and is not registered.
 *
 * @param title the title of the session, or the label of the tab; the text of a file or of a tab, so no letter of it is a mnemonic
 * @param restore restores the agent of the terminal, the model's by default
 */
internal class RestoreAgentItem(
    private val target: TerminalTarget,
    private val harness: Harness,
    private val title: String,
    private val restore: (TerminalTarget) -> Unit = { service<AiAgentDashboardModel>().restoreAgent(it) },
) : AnAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.setText(
            AiAgentDashboardBundle.message("aiAgentDashboard.session.restoreItem", title, SessionAge.shortName(harness)),
            false,
        )
        e.presentation.description = AiAgentDashboardBundle.message("aiAgentDashboard.session.restoreItem.description")
        e.presentation.icon = HarnessMarkIcon(HarnessMarks.icon(harness))
        e.presentation.isEnabledAndVisible = true
    }

    override fun actionPerformed(e: AnActionEvent) = restore(target)
}
