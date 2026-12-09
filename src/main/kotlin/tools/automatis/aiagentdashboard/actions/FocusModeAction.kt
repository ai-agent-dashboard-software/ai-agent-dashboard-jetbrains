package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * Switches Focus Mode of the AI Agent Dashboard panels: with it on, the terminals where an agent works and the terminals
 * without an agent are not listed, and the row of a project shows that something works. The button of the title is the button "Show All Terminals": the console icon of the
 * platform, plain, as the action is positive. It is the inverse of the mode, which is on at the start, so that no button of the title looks pressed in the default
 * state: it is selected, pressed, while the mode is off, which is while all terminals are listed. The stored choice is the one of [AiAgentDashboardModel.focusMode], so it is the same
 * in every project window. The tooltip of the button says what the list shows in the current state of the mode. The id of the action is still `AiAgentDashboard.FocusMode`.
 */
class FocusModeAction :
    ToggleAction(),
    DumbAware {
    init {
        templatePresentation.icon = AllIcons.Nodes.Console
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.description = tooltip(focusMode = !isSelected(e))
    }

    // Selected means all terminals are listed: Focus Mode is off.
    override fun isSelected(e: AnActionEvent): Boolean = !service<AiAgentDashboardModel>().focusMode.value

    override fun setSelected(
        e: AnActionEvent,
        state: Boolean,
    ) {
        service<AiAgentDashboardModel>().setFocusMode(!state)
    }

    companion object {
        /** The tooltip of the button for the state of Focus Mode: what the list shows, and what the button does. */
        internal fun tooltip(focusMode: Boolean): String {
            val key = if (focusMode) "aiAgentDashboard.focusMode.tooltip.on" else "aiAgentDashboard.focusMode.tooltip.off"
            return AiAgentDashboardBundle.message(key)
        }
    }
}
