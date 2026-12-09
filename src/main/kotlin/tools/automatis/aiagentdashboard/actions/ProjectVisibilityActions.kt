package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry

/**
 * Hides or shows for good the project that the context menu of the AI Agent Dashboard was opened on. A hidden project has no block in the columns; the title of
 * the tool window lists the hidden projects, see [HiddenProjectsAction], and the block of one that the user visits stands in the columns while the visit lasts,
 * with "Unhide Project" in its menu in place of "Hide Project". The project is the data of [AiAgentDashboardPanel.TARGET_PROJECT]. The action applies to a project
 * whose [ProjectEntry.hidden] is not [hide], and it is neither enabled nor visible without such a project.
 *
 * @param hide true to hide a project that is not hidden, false to show a hidden one that is visited
 */
abstract class ProjectVisibilityAction(
    private val hide: Boolean,
) : AnAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = targetOf(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val target = targetOf(e) ?: return
        service<AiAgentDashboardModel>().setHidden(target.id, hide)
    }

    private fun targetOf(e: AnActionEvent): ProjectEntry? = e.getData(AiAgentDashboardPanel.TARGET_PROJECT)?.takeIf { it.hidden != hide }
}

class HideProjectAction : ProjectVisibilityAction(hide = true)

class ShowProjectAction : ProjectVisibilityAction(hide = false)
