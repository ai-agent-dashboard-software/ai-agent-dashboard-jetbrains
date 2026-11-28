package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * Brings the window of the project to the front and focuses the terminal that the context menu of the AI Agent
 * Dashboard was opened on. The terminal is the data of [AiAgentDashboardPanel.TARGET_TERMINAL] (a [TerminalTarget]),
 * and the action is neither enabled nor visible without one.
 */
class SwitchToTerminalAction :
    AnAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.getData(AiAgentDashboardPanel.TARGET_TERMINAL) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val target = e.getData(AiAgentDashboardPanel.TARGET_TERMINAL) ?: return
        service<AiAgentDashboardModel>().focusTerminal(target.projectId, target.terminalId)
    }
}
