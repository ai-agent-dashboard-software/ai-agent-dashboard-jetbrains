package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.HarnessMarkIcon
import tools.automatis.aiagentdashboard.HarnessMarks
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import tools.automatis.aiagentdashboard.history.HistoryView
import tools.automatis.aiagentdashboard.history.SessionHistory
import tools.automatis.aiagentdashboard.model.AgentPrograms
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.RestoreStep

/**
 * The sessions and the agents of the project that the context menu of the AI Agent Dashboard panel was opened on, at the top of that menu: what
 * was closed recently, then one submenu for each agent, and then the other items of the menu. A separator with a title is above
 * each part. The group has no child, and shows nothing, not even a separator, for a menu of a terminal, for a project that is not open, for a
 * project that is not of this machine (its shells run in WSL or a container, so neither its history nor a session started here would be
 * right, see [HistoryView.elsewhere]), and for a project without an installed agent and without a session in its folder. The project is the data
 * of [AiAgentDashboardPanel.TARGET_PROJECT].
 *
 * The part Recently Closed lists, while the project has agents that can be restored (see [AiAgentDashboardModel.restorable]), first the sessions
 * whose tab was closed in this run of the IDE (at most three, the one that was closed last first, see [HistoryView.closedHere]), then a plain
 * separator, and then Restore All, when there are two or more, and one item for each agent, without a limit; the text of an item is the title of
 * its session when the history has it, or else the label of its tab. A session that is also a step to restore is listed there only. The agents
 * do not wait for the history, and the sessions are those of the last look. Without such an agent it lists the newest sessions that were started
 * and then closed, see [HistoryView.newest], the ones that were closed in this run first, and, while the history has not looked yet, the grey
 * item that says so. A project with neither has no such part.
 *
 * The part Agents lists every installed agent, see [AgentPrograms.knownInstalled], and also an agent that has sessions in the project but was
 * not found, in the order of the catalogue. The submenu of an installed agent starts with [NewSessionAction], and goes on, after a separator,
 * with the newest sessions of that agent when it has any; an agent that was not found has its sessions and no New Session.
 *
 * The menu never waits: not for the stores of the agents, it lists what [SessionHistory.current] has, which the hover over the row of the project
 * and the opening of the menu keep up to date, see [SessionHistory.refresh]; and not for the search for the programs of the agents. The
 * submenus are the popup groups of the platform.
 *
 * What is not known yet is a grey item [LoadingSessionsAction]. A history that has not made its first look yet, on a machine that has the stores of
 * an agent, shows it under the first title instead of the sessions, and in the submenu of each installed agent after New Session. A menu that
 * opens before the first search for the agents ended has only the title Agents with that item. The platform builds the items of a menu once, when
 * it opens, and gives no public way to change them while it is open, so the panel opens the menu again when the first look and the first search
 * have ended, see [AiAgentDashboardPanel.PROJECT_MENU_STATE].
 *
 * @param installed the agents that are installed, or null while that is not known; the application's for the menu
 * @param restorable the steps of the restore of the project with the given id that have a command line; the model's for the menu
 * @param historyOf the history of the project with the given id, or null when the project is not open; the model's for the menu
 */
class SessionHistoryGroup internal constructor(
    private val installed: () -> List<Harness>?,
    private val restorable: (projectId: String) -> List<RestoreStep>,
    private val historyOf: (projectId: String) -> SessionHistory?,
) : ActionGroup(),
    DumbAware {
    constructor() : this(
        { service<AgentPrograms>().knownInstalled() },
        { id ->
            service<AiAgentDashboardModel>()
                .restorable.value[id]
                .orEmpty()
                .filter { it.commandLine != null }
        },
        { service<AiAgentDashboardModel>().sessionHistoryOf(it) },
    )

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val started = ProjectMenuTiming.updateStarted()
        val view = viewOf(e)
        val projectId = e.getData(AiAgentDashboardPanel.TARGET_PROJECT)?.id
        e.presentation.isEnabledAndVisible = view != null && projectId != null && contentOf(projectId, view).isNotEmpty()
        ProjectMenuTiming.updateDone(started, view?.loading == true)
    }

    override fun getChildren(e: AnActionEvent?): Array<AnAction> {
        val project = e?.getData(AiAgentDashboardPanel.TARGET_PROJECT) ?: return AnAction.EMPTY_ARRAY
        val view = viewOf(e) ?: return AnAction.EMPTY_ARRAY
        val content = contentOf(project.id, view)
        // Something is not known yet, at the top or in a submenu: the menu opens at once, with a place for it that says so, and it is opened
        // again when it is known.
        if (content.any(::says)) e.getData(AiAgentDashboardPanel.PROJECT_MENU_STATE)?.loadingShown = true
        return content.toTypedArray()
    }

    // The items of the group, top to bottom, or none when the menu has nothing of the group to show.
    private fun contentOf(
        projectId: String,
        view: HistoryView,
    ): List<AnAction> {
        if (view.elsewhere) return emptyList()
        val agents = installed()
        val items = mutableListOf<AnAction>()
        val closed = closedItems(projectId, view)
        if (closed.isNotEmpty()) {
            items += titled("closed")
            items += closed
        }
        val menus = agentMenus(projectId, view, agents)
        if (menus.isNotEmpty()) {
            items += titled("agents")
            items += menus
        }
        // The title of the items of the menu that follow this group.
        if (items.isNotEmpty()) items += titled("project")
        return items
    }

    // The items of the first part: what can be restored, or else the sessions that were closed. What can be restored is known without the history.
    private fun closedItems(
        projectId: String,
        view: HistoryView,
    ): List<AnAction> {
        val steps = restorable(projectId)
        if (steps.isEmpty()) {
            return when {
                view.loading -> listOf(LoadingSessionsAction)
                else -> view.newest.map { OpenSessionAction(projectId, it, withAgent = true) }
            }
        }
        val items = mutableListOf<AnAction>()
        // The sessions that were closed in this run of the IDE come first, but not one that is a step to restore: that one is listed there.
        val closedHere =
            view.closedHere.filter { session ->
                steps.none { it.harness.id == session.harnessId && it.sessionId.equals(session.sessionId, ignoreCase = true) }
            }
        if (closedHere.isNotEmpty()) {
            items += closedHere.map { OpenSessionAction(projectId, it, withAgent = true) }
            items += Separator.create()
        }
        if (steps.size >= 2) items += RestoreAllAction(projectId)
        for (step in steps) {
            val session =
                step.sessionId?.let { id ->
                    view.byAgent[step.harness.id].orEmpty().firstOrNull { it.sessionId.equals(id, ignoreCase = true) }
                }
            items += RestoreAgentItem(TerminalTarget(projectId, step.terminalId), step.harness, session?.title ?: step.title)
        }
        return items
    }

    // Whether the item, or an item of the submenu that it is, says that something is not known yet.
    private fun says(item: AnAction): Boolean =
        item === LoadingSessionsAction || (item is DefaultActionGroup && item.childActionsOrStubs.any(::says))

    private fun titled(part: String): Separator = Separator.create(AiAgentDashboardBundle.message("aiAgentDashboard.session.part.$part"))

    // The view of the project of the menu, or null for none. A history that has not looked yet on a machine without the stores of any agent
    // has nothing to wait for, so its view is the empty one.
    private fun viewOf(e: AnActionEvent): HistoryView? {
        val history = e.getData(AiAgentDashboardPanel.TARGET_PROJECT)?.let { historyOf(it.id) } ?: return null
        val view = history.current()
        return if (view.loading && !history.hasStores()) HistoryView.EMPTY else view
    }

    // The submenus of the agents: the installed ones and the ones that have sessions, in the order of the catalogue. The agents are not known
    // yet (null): a place that says so, and not a guess. The history is still loading and no agent is installed: nothing yet, and the menu is
    // opened again with the sessions of the agents that were not found.
    private fun agentMenus(
        projectId: String,
        view: HistoryView,
        installed: List<Harness>?,
    ): List<AnAction> {
        if (installed == null) return listOf(LoadingSessionsAction)
        val installedIds = installed.map { it.id }.toSet()
        return harnessCatalogue
            .map { it.harness }
            .filter { it.id in installedIds || view.byAgent[it.id].orEmpty().isNotEmpty() }
            .map { agentMenu(projectId, it, it.id in installedIds, view) }
    }

    // The submenu of an agent: its name and mark, New Session when it is installed, and its sessions with their running state.
    private fun agentMenu(
        projectId: String,
        harness: Harness,
        isInstalled: Boolean,
        view: HistoryView,
    ): AnAction {
        val sessions = view.byAgent[harness.id].orEmpty()
        val menu = DefaultActionGroup(harness.productName, true)
        menu.templatePresentation.setText(harness.productName, false)
        menu.templatePresentation.icon = HarnessMarkIcon(HarnessMarks.icon(harness))
        if (isInstalled) menu.add(NewSessionAction(projectId, harness.id))
        val past: List<AnAction> =
            when {
                view.loading -> listOf(LoadingSessionsAction)
                else -> sessions.map { OpenSessionAction(projectId, it, withAgent = false) }
            }
        if (isInstalled && past.isNotEmpty()) menu.addSeparator()
        menu.addAll(past)
        return menu
    }
}

/** The item in the place of the sessions while the history has not looked at the stores yet: a grey text that does nothing. */
internal object LoadingSessionsAction : AnAction(), DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.setText(AiAgentDashboardBundle.message("aiAgentDashboard.session.loading"), false)
        e.presentation.isEnabled = false
    }

    override fun actionPerformed(e: AnActionEvent) = Unit
}
