package tools.automatis.aiagentdashboard

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.impl.content.ToolWindowContentUi
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

const val AI_AGENT_DASHBOARD_TOOL_WINDOW_ID = "AI Agent Dashboard"

class AiAgentDashboardToolWindowFactory :
    ToolWindowFactory,
    DumbAware {
    override fun createToolWindowContent(
        project: Project,
        toolWindow: ToolWindow,
    ) {
        // The title of the tool window shows the icon before the name. The platform draws the icon only in the label of a
        // content, so the content carries the name and the icon, without a tab background, and the platform's own title
        // text is hidden: the name would appear twice otherwise.
        toolWindow.component.putClientProperty(ToolWindowContentUi.HIDE_ID_LABEL, "true")
        // The new UI shows the buttons of the title only while the pointer is over the title or the tool window is active. The buttons
        // here show the state of the toggles, so this tool window keeps them visible, without the global setting of the user.
        toolWindow.component.putClientProperty(ToolWindowContentUi.DONT_HIDE_TOOLBAR_IN_HEADER, true)
        // The name of the content is the text of the header (ContentLayout.updateIdLabel, the platform's own text, is hidden above).
        // A build that is not a release adds its version after the name. The stripe title, the tool window id and the tooltip of the
        // stripe button keep the plain name: the platform reads them from the registration, not from the content.
        val title = AiAgentDashboardBuildLabel.headerTitle(toolWindow.stripeTitle)
        val content = ContentFactory.getInstance().createContent(null, title, false)
        content.icon = AiAgentDashboardIcons.ToolWindow
        content.putUserData(ToolWindow.SHOW_CONTENT_ICON, true)
        content.putUserData(Content.SIMPLIFIED_TAB_RENDERING_KEY, true)
        val panel =
            AiAgentDashboardPanel(service<AiAgentDashboardModel>(), AiAgentDashboardModel.entryOf(project).id, content, projectColour = {
                ProjectIconColour.of(project)
            })
        content.component = panel
        // Activating the tool window puts the focus in the columns.
        content.setPreferredFocusableComponent(panel.columns)
        content.isCloseable = false
        toolWindow.contentManager.addContent(content)
        // The hidden projects (while there are some), Focus Mode and the quick settings sit in the title, after the platform's own buttons: a row of its own would cost height. The gear
        // is ours and has the tooltip "Settings"; the menu with the three dots is the platform's menu of the tool window.
        val actions = ActionManager.getInstance()
        toolWindow.setTitleActions(
            listOf(
                actions.getAction("AiAgentDashboard.HiddenProjects"),
                actions.getAction("AiAgentDashboard.ShowQueue"),
                actions.getAction("AiAgentDashboard.FocusMode"),
                actions.getAction("AiAgentDashboard.PlaySound"),
                actions.getAction("AiAgentDashboard.QuickSettings"),
            ),
        )
    }
}
