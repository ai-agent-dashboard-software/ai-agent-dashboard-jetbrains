package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.AiAgentDashboardCoroutineScope
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * The first item of the submenu of an installed agent: starts a new session of that agent in a new terminal tab of the project, in the folder of
 * the project, see [AiAgentDashboardModel.openNewSession], with the window of its project brought to the front. It is made by the menu each time
 * it opens, and is not registered.
 *
 * @param projectId the id of the project whose menu lists the agent
 * @param harnessId the id of the harness of the agent
 * @param open starts the session in the project, the model's by default
 * @param launch runs the opening on the event dispatch thread, in the context of no modal dialog
 */
internal class NewSessionAction(
    private val projectId: String,
    private val harnessId: String,
    private val open: suspend (projectId: String, harnessId: String) -> Boolean = { project, harness ->
        service<AiAgentDashboardModel>().openNewSession(project, harness)
    },
    private val launch: (block: suspend () -> Unit) -> Unit = { block ->
        service<AiAgentDashboardCoroutineScope>().scope.launch(Dispatchers.EDT + ModalityState.nonModal().asContextElement()) { block() }
    },
) : AnAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.setText(AiAgentDashboardBundle.message("aiAgentDashboard.session.new"), false)
        e.presentation.description = AiAgentDashboardBundle.message("aiAgentDashboard.session.new.description")
        e.presentation.icon = AllIcons.General.Add
        e.presentation.isEnabledAndVisible = true
    }

    override fun actionPerformed(e: AnActionEvent) {
        launch { open(projectId, harnessId) }
    }
}
