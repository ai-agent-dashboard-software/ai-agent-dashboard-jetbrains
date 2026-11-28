package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel

/**
 * Renames the terminal that the context menu of the AI Agent Dashboard panel was opened on, in place, in its row: it starts the
 * edit of the panel, see [tools.automatis.aiagentdashboard.RowRenaming]. The terminal is the data of
 * [AiAgentDashboardPanel.TARGET_TERMINAL], and the panel gives the edit of its window as data too, so the action is not visible
 * for a project row, for the Hidden group, or anywhere outside the panel. It is not enabled for a terminal that has no view yet, a
 * restored tab that is not started, which has no title to rename.
 *
 * The action has no shortcut. The platform's own rename of a terminal tab has none either, and the general Rename (Shift+F6)
 * acts on a selected element, while no row of the panel is ever selected with the keyboard: the context menu acts on the row under
 * the pointer.
 */
class RenameTerminalAction : DumbAwareAction() {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val target = e.getData(AiAgentDashboardPanel.TARGET_TERMINAL)
        val renaming = e.getData(AiAgentDashboardPanel.RENAMING)
        e.presentation.isVisible = target != null && renaming != null
        e.presentation.isEnabled = target != null && renaming != null && renaming.canStart(target)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val target = e.getData(AiAgentDashboardPanel.TARGET_TERMINAL) ?: return
        e.getData(AiAgentDashboardPanel.RENAMING)?.start(target)
    }
}
