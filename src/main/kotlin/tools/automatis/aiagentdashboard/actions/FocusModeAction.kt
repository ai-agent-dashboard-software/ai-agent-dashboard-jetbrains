package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * Switches Focus Mode of the AI Agent Dashboard panels: with it on, the terminals where an agent works and the terminals
 * without an agent are not listed, and the row of a project shows that something works. It is selected while the mode is on. The
 * choice is the one of [AiAgentDashboardModel.focusMode], so it is the same in every project window. The tool window shows the action in its title,
 * where the tooltip of the button says what the list shows in the current state of the mode; the name of the button stays "Focus Mode".
 */
class FocusModeAction :
    ToggleAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.description = tooltip(isSelected(e))
    }

    override fun isSelected(e: AnActionEvent): Boolean = service<AiAgentDashboardModel>().focusMode.value

    override fun setSelected(
        e: AnActionEvent,
        state: Boolean,
    ) {
        service<AiAgentDashboardModel>().setFocusMode(state)
    }

    companion object {
        /** The tooltip of the button for the state of Focus Mode: what the list shows, and what the button does. */
        internal fun tooltip(focusMode: Boolean): String {
            val key = if (focusMode) "aiAgentDashboard.focusMode.tooltip.on" else "aiAgentDashboard.focusMode.tooltip.off"
            return AiAgentDashboardBundle.message(key)
        }
    }
}
