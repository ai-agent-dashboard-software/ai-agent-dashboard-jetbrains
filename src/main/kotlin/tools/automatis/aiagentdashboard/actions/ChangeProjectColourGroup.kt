package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.ProjectColourWatcher
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * The submenu "Change Project Color" of the IDE, which its main toolbar has in the menu of the project, in the context menu of a project row: the group of the IDE
 * itself, taken by its id, so the texts, the translations, the icons of the project and "(Current)" are the IDE's own. The group reads the project that it
 * changes from the event, so the popup of a project row gives it the project of the row, see [tools.automatis.aiagentdashboard.RowPointerBehaviour.popupDataContextOf].
 *
 * It shows, whatever the option "Highlight the current project with its color" says, because the icon of the project keeps its colour in the panel also with the option off,
 * for a project row (not for a terminal, not in the Queue), and only when the project of the event is the open project of that row with a path, so that
 * it never changes the project of the window instead. An IDE without the group shows nothing, and no error. The group tells [ProjectColourWatcher] to look at the
 * choices of the menu.
 *
 * @param groupId the id of the group of the IDE; the tests give another
 */
class ChangeProjectColourGroup(
    private val groupId: String = PLATFORM_GROUP,
) : ActionGroup(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun getChildren(e: AnActionEvent?): Array<AnAction> {
        val target = e?.getData(AiAgentDashboardPanel.TARGET_PROJECT) ?: return AnAction.EMPTY_ARRAY
        val project = e.project ?: return AnAction.EMPTY_ARRAY
        if (project.isDisposed || project.basePath == null || AiAgentDashboardModel.idOf(project) != target.id) return AnAction.EMPTY_ARRAY
        val group = ActionManager.getInstance().getAction(groupId) ?: return AnAction.EMPTY_ARRAY
        // The watcher listens to the actions of the IDE once, from the first menu that shows the group.
        service<ProjectColourWatcher>()
        return arrayOf(group)
    }

    companion object {
        /** The id of the group of the IDE, in `PlatformActions.xml`, which is the same in the IDEs from 2026.1. */
        const val PLATFORM_GROUP = "ChangeProjectColorActionGroup"
    }
}
