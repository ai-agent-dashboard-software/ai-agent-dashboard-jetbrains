package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Key
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.RowPresentation
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.hiddenWaitingCount
import java.awt.BasicStroke
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JComponent

/**
 * The button of the hidden projects in the title of the tool window, before Focus Mode: the plain eye of the platform and the text "Hidden", and, while at least one terminal of a hidden project
 * waits for the user (see [hiddenWaitingCount]), the blue pill of the number of them after the text, see [CountPill]; no pill while nobody waits. The number of the hidden projects is not shown.
 * It is a custom component, [HiddenProjectsButton], which looks as the other buttons of the title and which follows the model, so that it changes when a wait starts or ends, without an action. It is visible
 * only while a project is hidden. A click opens the list of the hidden projects under the button, see [HiddenProjectsPopup]: a click on a
 * project goes to it, see [AiAgentDashboardModel.visitHiddenProject] (the project stays hidden and in the list), and "Unhide All" shows all of them for good. The tooltip is
 * "Hidden projects". The hidden projects are those of [AiAgentDashboardModel.projects], in
 * its order, so every project window shows the same.
 */
class HiddenProjectsAction :
    AnAction(),
    CustomComponentAction,
    DumbAware {
    private val icon = AllIcons.General.InspectionsEye

    init {
        templatePresentation.icon = icon
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val hidden = hiddenProjects()
        e.presentation.isEnabledAndVisible = hidden.isNotEmpty()
        if (hidden.isEmpty()) return
        e.presentation.icon = icon
        e.presentation.text = AiAgentDashboardBundle.message("aiAgentDashboard.hiddenProjects.button")
        e.presentation.description = AiAgentDashboardBundle.message("action.AiAgentDashboard.HiddenProjects.description")
        e.presentation.putClientProperty(WAITING, hiddenWaitingCount(hidden))
    }

    override fun createCustomComponent(
        presentation: Presentation,
        place: String,
    ): JComponent = HiddenProjectsButton(this, presentation, place, ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE)

    override fun updateCustomComponent(
        component: JComponent,
        presentation: Presentation,
    ) {
        (component as? HiddenProjectsButton)?.waiting = presentation.getClientProperty(WAITING) ?: 0
    }

    override fun actionPerformed(e: AnActionEvent) {
        val hidden = hiddenProjects()
        if (hidden.isEmpty()) return
        val model = service<AiAgentDashboardModel>()
        val group =
            HiddenProjectsPopup.group(hidden, open = { model.visitHiddenProject(it) }, showAll = {
                hidden.forEach { project ->
                    model.setHidden(project.id, false)
                }
            })
        openPopup(group, e)
    }

    private fun hiddenProjects(): List<ProjectEntry> = service<AiAgentDashboardModel>().projects.value.filter { it.hidden }

    companion object {
        /** The number of the terminals that wait in the hidden projects, in the presentation of the button. */
        internal val WAITING: Key<Int> = Key.create("aiAgentDashboard.hiddenWaiting")

        /** Opens the popup of the group under the button of [event]. The tests replace it, because no popup opens there. */
        internal var openPopup: (group: DefaultActionGroup, event: AnActionEvent) -> Unit = { group, event ->
            val popup =
                JBPopupFactory
                    .getInstance()
                    .createActionGroupPopup(null, group, event.dataContext, JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true)
            val button = event.inputEvent?.component
            if (button != null) popup.showUnderneathOf(button) else popup.showInBestPositionFor(event.dataContext)
        }
    }
}

/** What the popup of the hidden projects lists. */
internal object HiddenProjectsPopup {
    /**
     * The group of the popup: a grey caption, "Hidden projects · click to open", one item for each of the [hidden] projects, in the order given, with the icon of
     * the project and its name, a separator, and "Unhide All". A click on a project calls [open] with its id, and "Unhide All" calls [showAll]; the popup closes after either.
     */
    fun group(
        hidden: List<ProjectEntry>,
        open: (projectId: String) -> Unit,
        showAll: () -> Unit,
    ): DefaultActionGroup {
        val group = DefaultActionGroup()
        group.add(Separator.create(AiAgentDashboardBundle.message("aiAgentDashboard.hiddenProjects.caption")))
        for (project in hidden) group.add(OpenOneAction(project, open))
        group.add(Separator.create())
        group.add(
            object : DumbAwareAction(AiAgentDashboardBundle.message("aiAgentDashboard.hiddenProjects.showAll")) {
                override fun actionPerformed(e: AnActionEvent) = showAll()
            },
        )
        return group
    }

    // The item of one hidden project: its name is no mnemonic text, a name can hold an underscore or an ampersand.
    private class OpenOneAction(
        private val project: ProjectEntry,
        private val open: (String) -> Unit,
    ) : DumbAwareAction() {
        init {
            templatePresentation.setText(project.name, false)
            templatePresentation.icon = RowPresentation.iconOf(project)
        }

        // The pill with the number of the terminals of the project that wait, at the right end of the row, read from the model each time, and none while nobody waits.
        override fun update(e: AnActionEvent) {
            e.presentation.putClientProperty(ActionUtil.SECONDARY_ICON, WaitingPillIcon(project).takeIf { it.count() > 0 })
        }

        override fun actionPerformed(e: AnActionEvent) = open(project.id)
    }
}
