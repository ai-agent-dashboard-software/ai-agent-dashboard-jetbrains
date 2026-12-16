package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.util.Disposer
import com.intellij.ui.NewUI
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.StateFlow
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Point
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import javax.swing.JPanel

/** The terminal of a row, as plain ids: an action reads it on a background thread, where a row component must not be touched. */
data class TerminalTarget(
    val projectId: String,
    val terminalId: String,
) {
    /** Whether the target is the terminal with [terminalId] of the project with [projectId]. It allocates nothing. */
    fun matches(
        projectId: String,
        terminalId: String,
    ): Boolean = this.projectId == projectId && this.terminalId == terminalId
}

/**
 * Content of the AI Agent Dashboard tool window: the open projects in the columns of a [AiAgentDashboardColumns]
 * component, the same in every project window. The columns are the only layout: a narrow panel has one column and a wide panel
 * has several, see the component for the rules of the rows, the order, the collapsed state, Focus Mode, the drag and drop and the
 * highlight of the pointer. The panel holds the component in a scroll pane that scrolls only vertically, see [ProjectsScrollPane], tells it
 * when the width of the pane changes, and gives the platform the data that the actions of the tool window read. While the Queue has a column
 * of its own the projects scroll in the pane and the Queue scrolls on its own in its column, see [AiAgentDashboardColumns.placeQueue].
 *
 * No row is selected by the mouse, by the keyboard or by code. The context menu of a project row acts on that project, which the
 * panel gives to the actions under [TARGET_PROJECT]; the context menu of a terminal row acts on that terminal, under
 * [TARGET_TERMINAL]. The header of the Queue and empty space have no context menu. The panel gives the platform a menu point for the
 * context-menu key that no row contains, so that key opens nothing.
 *
 * The user renames a terminal from the context menu of its row, Rename, which puts a text field over the name of the row and moves
 * the keyboard focus into it, see [RowRenaming]; [renaming] holds the edit of this window and the columns are its [RenameSite].
 *
 * The one-time message of [AiAgentDashboardOnboarding] stands above the columns, outside the scroll pane, in the full width of the panel.
 *
 * In the new UI a line separates the title of the tool window from the columns.
 *
 * @param dashboardModel the model that keeps the expansion state shared by all panels
 * @param currentProjectId the id of the project of the window that shows this panel; its name is bold
 * @param parentDisposable ends the listeners and the coroutines of the panel and of its columns when it is disposed
 * @param projects the projects to show, those of the model by default
 * @param navigateToTerminal switches to the terminal with the given project id and terminal id, the model's by default
 * @param navigateToProject brings the window of the project with the given id to the front, the model's by default
 * @param nameToEdit the name that renaming a terminal starts from, or null when the terminal cannot be renamed, the model's by default
 * @param renameTerminal gives a terminal a user-defined name, the model's by default
 * @param projectColour the colour of the icon of the project of the window, which tints the card of its block, see [PanelTint]; null for no
 * tint, which is the default
 */
class AiAgentDashboardPanel(
    dashboardModel: AiAgentDashboardModel,
    currentProjectId: String,
    parentDisposable: Disposable,
    projects: StateFlow<List<ProjectEntry>> = dashboardModel.projects,
    navigateToTerminal: (projectId: String, terminalId: String) -> Unit = dashboardModel::focusTerminal,
    navigateToProject: (projectId: String) -> Unit = dashboardModel::focusProject,
    nameToEdit: (TerminalTarget) -> String? = dashboardModel::nameToEdit,
    renameTerminal: (TerminalTarget, String) -> Unit = dashboardModel::renameTerminal,
    projectColour: () -> Color? = { null },
) : JPanel(BorderLayout()),
    UiDataProvider {
    /** The rename that the user makes in this window. The columns show its field, and its target lists a row in Focus Mode. */
    internal val renaming: RowRenaming =
        RowRenaming(projects, { columns }, nameToEdit, renameTerminal, parentDisposable)

    /** The columns, the only layout of the panel. */
    internal val columns: AiAgentDashboardColumns =
        AiAgentDashboardColumns(
            currentProjectId,
            dashboardModel,
            projects,
            navigateToTerminal,
            navigateToProject,
            dashboardModel::moveProject,
            dashboardModel::moveTerminal,
            parentDisposable,
            renaming.target,
        )

    /** The one-time message above the columns, which is not part of the scrolling list. */
    internal val onboarding: AiAgentDashboardOnboarding = AiAgentDashboardOnboarding(dashboardModel, parentDisposable)

    init {
        // The model finds out that the keyboard focus is inside a panel by looking up from the focus owner for this mark.
        putClientProperty(AiAgentDashboardModel.PANEL_MARK, true)
        Disposer.register(parentDisposable) { putClientProperty(AiAgentDashboardModel.PANEL_MARK, null) }
        // The new UI draws no line under the title of a tool window that has no tabs and no toolbar, which this one has not,
        // and the classic UI draws one itself. The view below the title is the columns.
        if (NewUI.isEnabled()) border = JBUI.Borders.customLineTop(JBUI.CurrentTheme.ToolWindow.headerBorderBackground())
        val scrollPane = ProjectsScrollPane(columns)
        // The number of the columns follows the width of the scroll pane, and a change of that width does not always
        // change the width of the view, so the view is asked to lay itself out again. Laying out does not resize the
        // scroll pane, so this cannot repeat.
        scrollPane.addComponentListener(
            object : ComponentAdapter() {
                override fun componentResized(event: ComponentEvent) = columns.revalidate()
            },
        )
        add(onboarding, BorderLayout.NORTH)
        add(scrollPane, BorderLayout.CENTER)
        PanelTint(parentDisposable, this, projectColour) { tint -> columns.cardTint = tint }.start()
    }

    override fun uiDataSnapshot(sink: DataSink) {
        // A point above the first row of the columns, where the platform sends the popup request of the context-menu key.
        // Each request gets its own point, so a consumer that converts it in place does not change the next one.
        sink[PlatformDataKeys.CONTEXT_MENU_POINT] = Point(0, -1)
        sink[RENAMING] = renaming
    }

    companion object {
        /** The project that the context menu was opened on. The actions of the context menu read it. */
        val TARGET_PROJECT = DataKey.create<ProjectEntry>("AiAgentDashboard.TargetProject")

        /** The terminal that the context menu was opened on. The actions of the context menu read it. */
        val TARGET_TERMINAL = DataKey.create<TerminalTarget>("AiAgentDashboard.TargetTerminal")

        /** What the opening of the menu of a project tells the panel, see [ProjectMenuState]. */
        internal val PROJECT_MENU_STATE = DataKey.create<ProjectMenuState>("AiAgentDashboard.ProjectMenuState")

        /** The rename of the window of the panel, which the Rename action of the context menu starts. */
        internal val RENAMING = DataKey.create<RowRenaming>("AiAgentDashboard.Renaming")
    }
}
