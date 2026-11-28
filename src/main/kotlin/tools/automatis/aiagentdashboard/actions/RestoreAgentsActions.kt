package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * Restores the agents of the project that the context menu of the AI Agent Dashboard panel was opened on, after an IDE restart: the
 * tabs that the IDE restored and has not started are started one after another, and the command of each agent is typed in its shell. The
 * project is the data of [AiAgentDashboardPanel.TARGET_PROJECT]. The action is visible only for a project that has something to
 * restore, see [AiAgentDashboardModel.restorable], and nothing is restored without it.
 */
class RestoreAgentsAction :
    AnAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.getData(AiAgentDashboardPanel.TARGET_PROJECT)
        val steps = project?.let { service<AiAgentDashboardModel>().restorable.value[it.id] }.orEmpty()
        e.presentation.isEnabledAndVisible = steps.any { it.commandLine != null }
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.getData(AiAgentDashboardPanel.TARGET_PROJECT) ?: return
        service<AiAgentDashboardModel>().restoreAgents(project.id)
    }
}

/**
 * Restores the agent of the terminal that the context menu of the AI Agent Dashboard panel was opened on, as [RestoreAgentsAction]
 * does for a project. The terminal is the data of [AiAgentDashboardPanel.TARGET_TERMINAL]. The action is visible only for a terminal that
 * the restore can act on: it is not started and has a record of an agent. It says in its result why a terminal that has no command is not
 * restored, as when several terminals of the project run the same harness.
 */
class RestoreAgentAction :
    AnAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val target = e.getData(AiAgentDashboardPanel.TARGET_TERMINAL)
        val steps = target?.let { service<AiAgentDashboardModel>().restorable.value[it.projectId] }.orEmpty()
        e.presentation.isEnabledAndVisible = target != null && steps.any { it.terminalId == target.terminalId }
    }

    override fun actionPerformed(e: AnActionEvent) {
        val target = e.getData(AiAgentDashboardPanel.TARGET_TERMINAL) ?: return
        service<AiAgentDashboardModel>().restoreAgent(target)
    }
}
