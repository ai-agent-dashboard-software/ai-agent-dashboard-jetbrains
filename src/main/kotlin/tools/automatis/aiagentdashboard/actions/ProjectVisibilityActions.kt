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
 * Moves the project that the context menu of the AI Agent Dashboard was opened on between the list and the
 * Hidden group. The project is the data of [AiAgentDashboardPanel.TARGET_PROJECT]. The action applies to a project
 * whose [ProjectEntry.hidden] is not [hide], and it is neither enabled nor visible without such a project.
 *
 * @param hide true to hide a visible project, false to show a hidden one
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
