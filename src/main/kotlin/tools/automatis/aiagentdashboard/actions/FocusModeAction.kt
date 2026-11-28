package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * Switches Focus Mode of the AI Agent Dashboard panels: with it on, the terminals where an agent works and the terminals
 * without an agent are not listed, and the row of a project shows that something works. It is selected while the mode is on. The
 * choice is the one of [AiAgentDashboardModel.focusMode], so it is the same in every project window. The tool window shows the action in its title.
 */
class FocusModeAction :
    ToggleAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun isSelected(e: AnActionEvent): Boolean = service<AiAgentDashboardModel>().focusMode.value

    override fun setSelected(
        e: AnActionEvent,
        state: Boolean,
    ) {
        service<AiAgentDashboardModel>().setFocusMode(state)
    }
}
