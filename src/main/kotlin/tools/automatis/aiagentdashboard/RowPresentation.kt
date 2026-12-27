package tools.automatis.aiagentdashboard

import com.intellij.icons.AllIcons
import com.intellij.ide.ProjectWindowCustomizerService
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import tools.automatis.aiagentdashboard.actions.SessionAge
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.notification.waitsForUser
import java.time.Instant
import javax.swing.Icon

/** What a row of the panel shows. */
internal object RowPresentation {
    private val LOG = logger<RowPresentation>()

    // The platform has no constant for the name of the current project when it is minimized.
    private val BOLD_ITALIC_ATTRIBUTES =
        SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD or SimpleTextAttributes.STYLE_ITALIC, null)

    @Volatile
    private var projectIconFailureLogged = false

    /**
     * Fills [row] with a project row: the icon, the name (bold for the project of the window, italic and followed by the
     * grey text `minimized` for a minimized visible project, which a narrow column shows in its compact form), the location
     * hint that [sameNames], the projects of the same part of the panel, ask for, and the grey [count] when there is one. With [hiddenVisit], the row of a hidden
     * project that the user visits, the name is grey.
     */
    fun customizeProject(
        row: SimpleColoredComponent,
        entry: ProjectEntry,
        currentProjectId: String,
        sameNames: List<ProjectEntry>,
        count: String?,
        hiddenVisit: Boolean = false,
    ) {
        row.icon = iconOf(entry)
        val minimized = entry.minimized && !entry.hidden
        val current = entry.id == currentProjectId
        val nameAttributes =
            when {
                // A hidden project that is visited has the grey text of an inactive row.
                hiddenVisit -> SimpleTextAttributes.GRAYED_ATTRIBUTES

                current && minimized -> BOLD_ITALIC_ATTRIBUTES

                current -> SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES

                minimized -> SimpleTextAttributes.REGULAR_ITALIC_ATTRIBUTES

                else -> SimpleTextAttributes.REGULAR_ATTRIBUTES
            }
        row.append(entry.name, nameAttributes)
        ProjectNodePresentation.locationHint(entry, sameNames)?.let { row.append(" $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
        if (minimized) {
            row.append(
                " ${AiAgentDashboardBundle.message("aiAgentDashboard.minimized")}",
                SimpleTextAttributes.GRAYED_ATTRIBUTES,
                CompactText(" ${AiAgentDashboardBundle.message("aiAgentDashboard.minimized.compact")}"),
            )
        }
        count?.let { row.append(" $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
    }

    /**
     * The state that the row of [entry] shows after its name and its grey number: with [focusMode] on, the summary of the terminals
     * that the usual rule of the mode does not list, see [ProjectEntry.focusSummary], whatever the focus is, whatever the collapsed state is; otherwise the summary of its
     * terminals while the project is [collapsed], and [AgentState.NONE], which shows nothing, while it is not. Always
     * [AgentState.NONE] for a hidden project.
     */
    fun projectSummary(
        entry: ProjectEntry,
        collapsed: Boolean,
        focusMode: Boolean,
    ): AgentState =
        when {
            entry.hidden -> AgentState.NONE
            focusMode -> entry.focusSummary
            collapsed -> entry.agentSummary
            else -> AgentState.NONE
        }

    /**
     * Whether Focus Mode lists [terminal] of the project with the id [projectId]: the usual rule, see
     * [TerminalEntry.listedByAgentState], or the terminal is the one that the keyboard focus keeps listed, whatever its agent does,
     * and whether it has an agent or not; [focused] is that terminal, or null, see [AiAgentDashboardModel.listedForFocus]: the
     * terminal that has the keyboard focus, and that stays while the focus is in a panel, so that a press on its row does not remove
     * the row. The terminal that the user renames in this window, [renaming], is listed too, whatever its state and wherever the focus
     * is, until the rename ends: the state of a terminal can change while the field is open, and then no other reason lists it. It is
     * the one place that decides it, for the columns and for the click on a project row. It allocates nothing.
     */
    fun isListed(
        projectId: String,
        terminal: TerminalEntry,
        focused: TerminalTarget?,
        renaming: TerminalTarget? = null,
    ): Boolean =
        terminal.listedByAgentState ||
            focused?.matches(projectId, terminal.id) == true ||
            renaming?.matches(projectId, terminal.id) == true

    /**
     * The terminal that a click on the row of [entry] switches to, or null for a project without a terminal: a terminal in the state that
     * the row shows while the project is collapsed, see [ProjectEntry.agentSummary], when that state waits for the user ([waitsForUser]): Asks before Failed before Finished. Among several in that
     * state it is the one that has waited the longest (the oldest [TerminalEntry.waitingSince], a start that is unknown counts as the oldest, and the first of the terminals wins a tie); when no agent waits, the
     * first terminal that the project lists in Focus Mode (see [isListed] with [focused]), or the first terminal that it has when the mode lists none or is off. The one place of the choice:
     * the click on a project row of the columns and the visit of a hidden project from the popup use it.
     */
    fun clickTarget(
        entry: ProjectEntry,
        focusMode: Boolean,
        focused: TerminalTarget?,
    ): TerminalEntry? =
        entry.terminals
            .filter { it.agentState == entry.agentSummary && it.agentState.waitsForUser() }
            .minByOrNull { it.waitingSince ?: Long.MIN_VALUE }
            // Without Focus Mode every terminal is listed, and the first one is the target: no scan for the listed one.
            ?: (if (focusMode) entry.terminals.firstOrNull { isListed(entry.id, it, focused) } else null)
            ?: entry.terminals.firstOrNull()

    /**
     * The terminals of [entry] that a panel lists, in the order of the user: with [focusMode] on those that [isListed] for the
     * [focused] terminal and the [renaming] one, otherwise all of them.
     */
    fun shownTerminals(
        entry: ProjectEntry,
        focusMode: Boolean,
        focused: TerminalTarget?,
        renaming: TerminalTarget? = null,
    ): List<TerminalEntry> = if (focusMode) entry.terminals.filter { isListed(entry.id, it, focused, renaming) } else entry.terminals

    /**
     * The grey text after the name of a project: the number of all its terminals when the project is [collapsed], and none
     * otherwise. A hidden project and a project without terminals have none.
     */
    fun projectCount(
        entry: ProjectEntry,
        collapsed: Boolean,
    ): String? = if (collapsed && !entry.hidden && entry.terminals.isNotEmpty()) entry.terminals.size.toString() else null

    /**
     * Fills [row] with the header row of the Queue block: the name of the block in bold. The number of the waiting terminals is no text of the row: the row
     * paints it as a badge after the name, see [tools.automatis.aiagentdashboard.ColumnRow.badgeBounds].
     */
    fun customizeQueue(row: SimpleColoredComponent) {
        row.append(AiAgentDashboardBundle.message("aiAgentDashboard.queue"), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
    }

    /**
     * Fills [row] with a terminal row: the icon that shows what the agent in the terminal does, and the name of the tab (grey unless
     * the shell runs). [icon] is the row icon of the caller, which follows the state of the agent itself, see
     * [AiAgentDashboardIcons.terminal]. The harness is not text of the row: the caller
     * paints its mark, see [HarnessMarks], and the accessible description of the row is the name of the harness, which the mark does
     * not give to a screen reader. A row of the Queue block gets its [project], whose name follows the name of the tab, after the icon of the project, in the plain text of a project row.
     */
    fun customizeTerminal(
        row: SimpleColoredComponent,
        entry: TerminalEntry,
        icon: Icon,
        project: ProjectEntry? = null,
    ) {
        row.icon = icon
        val running = entry.state == TerminalState.RUNNING
        // The name of a terminal whose wait the user has not looked at is bold, in the font of the row, so the fit of the text measures it bold too.
        val attributes =
            when {
                running && entry.unread -> SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES
                running -> SimpleTextAttributes.REGULAR_ATTRIBUTES
                entry.unread -> SimpleTextAttributes.GRAYED_BOLD_ATTRIBUTES
                else -> SimpleTextAttributes.GRAYED_ATTRIBUTES
            }
        row.append(entry.title, attributes)
        // The row of the Queue block says where the terminal is: the name of the project, in the colour and the weight of the row of a project, after the icon of the
        // project that the row paints between the two names.
        project?.let { row.append(it.name, SimpleTextAttributes.REGULAR_ATTRIBUTES) }
        val unavailable = statusUnavailableText(entry)
        if (unavailable != null) {
            // The grey word of a warning: the name of the terminal keeps its room first; the full form is shown when it fits beside the
            // whole name, else the compact one, else none (the tooltip has the full text).
            row.append(
                " $unavailable",
                SimpleTextAttributes.GRAYED_ATTRIBUTES,
                CompactText(
                    " ${AiAgentDashboardBundle.message("aiAgentDashboard.terminal.statusUnavailable.compact")}",
                    yieldsToName = true,
                ),
            )
        }
        row.accessibleContext.accessibleDescription = unavailable ?: entry.harness?.productName
    }

    /**
     * The warning of a terminal whose agent asks by a status that cannot be read any more, `Claude Code status unavailable`, or null when
     * the terminal has none, see [TerminalEntry.statusUnavailable]. The row keeps the state that it shows, so the warning is the only
     * difference between a status that is confirmed and one that is kept.
     */
    fun statusUnavailableText(entry: TerminalEntry): String? {
        val harness = entry.harness ?: return null
        if (!entry.statusUnavailable || entry.state != TerminalState.RUNNING) return null
        return AiAgentDashboardBundle.message("aiAgentDashboard.terminal.statusUnavailable", harness.productName)
    }

    /**
     * The attributes that the name of a terminal [row] is painted with, those of its first fragment: [customizeTerminal] gives the
     * grey of a terminal that is not running and the platform gives the foreground of a selected row, and the name is painted with
     * the colour of these attributes, or with the foreground of the row where they have none. The row reads the colour of the
     * mark of the harness from the colour of these attributes, as it paints the name with them, so it cannot differ from the colour of the name.
     * The platform gives the attributes of a fragment only through an iterator, which is one object, so the row calls this only when
     * the preferred grey of the mark is not enough, see [HarnessMarks.inkOn].
     */
    fun nameAttributes(row: SimpleColoredComponent): SimpleTextAttributes? {
        val fragments = row.iterator()
        if (!fragments.hasNext()) return null
        fragments.next()
        return fragments.textAttributes
    }

    /**
     * Whether the row of a terminal that stays must be measured and filled again when [old] becomes [new]: it shows the name of
     * the tab, the grey of a terminal without a shell, the bold of a terminal whose wait is unread, the mark of the harness and the tooltip. The icon that shows the state of the
     * agent has the same size in every state, so a change of the state alone is not a change of the row, and the caller paints
     * the icon again.
     */
    fun terminalRowChanged(
        old: TerminalEntry,
        new: TerminalEntry,
    ): Boolean =
        old.title != new.title || old.state != new.state || old.harness != new.harness ||
            old.statusUnavailable != new.statusUnavailable || old.unread != new.unread

    /**
     * How long the agent of [entry] has waited for the user at [now], or null: the agent does not wait, the plugin did not see the wait
     * begin, or the wait is not a second old yet. The text by the age of the wait:
     * - 1 to 59 seconds: the whole seconds, `1s` to `59s`;
     * - from a minute on the format of the session menu: `1m`, `12m`, `2h`, `1d`, `3w`, see [SessionAge]. The `now` of the menu is never
     *   shown here: a wait that is not a second old shows nothing.
     */
    fun waitingTime(
        entry: TerminalEntry,
        now: Long,
    ): String? {
        val since = entry.waitingSince ?: return null
        if (entry.harness == null || !entry.agentState.waitsForUser()) return null
        val elapsed = now - since
        if (elapsed >= MINUTE_MILLIS) return SessionAge.of(Instant.ofEpochMilli(since), Instant.ofEpochMilli(now))
        if (elapsed < SECOND_MILLIS) return null
        return AiAgentDashboardBundle.message("aiAgentDashboard.wait.seconds", elapsed / SECOND_MILLIS)
    }

    private const val SECOND_MILLIS = 1_000L
    private const val MINUTE_MILLIS = 60_000L

    /**
     * The tooltip of a terminal row: the full name of its harness, and why the row is grey when it is, in the form
     * `Claude Code · Exited`. A running terminal without a harness has none. An agent that waits for the user has its state, `Claude Code · Asks`,
     * `Claude Code · Stopped with an error` or `Claude Code · Finished`, and with [now] also how long ago it began, `Claude Code · Asked 12m ago`
     * (see [waitingTime]), also when the row has no room for the time; without it the text is the one that does not change with the clock.
     * A terminal whose status is unavailable, see [statusUnavailableText], says it in place of the name of the harness and does not say that the
     * agent asks, because the plugin cannot know it: `Claude Code status unavailable · Waiting 12m`.
     */
    fun terminalToolTip(
        entry: TerminalEntry,
        now: Long? = null,
    ): String? {
        val unavailable = statusUnavailableText(entry)
        val state =
            when (entry.state) {
                TerminalState.RUNNING -> {
                    val time = now?.let { waitingTime(entry, it) }
                    when {
                        entry.harness == null -> null
                        unavailable != null -> time?.let { AiAgentDashboardBundle.message("aiAgentDashboard.terminal.waiting", it) }
                        else -> waitText(entry.agentState, time)
                    }
                }

                TerminalState.NOT_STARTED -> {
                    AiAgentDashboardBundle.message("aiAgentDashboard.terminal.notStarted")
                }

                TerminalState.EXITED -> {
                    AiAgentDashboardBundle.message("aiAgentDashboard.terminal.exited")
                }
            }
        // The warning names the harness itself, so it takes the place of the name: `Claude Code status unavailable · Waiting 12m`.
        val harness = unavailable ?: entry.harness?.productName ?: return state
        if (state == null) return harness
        return AiAgentDashboardBundle.message("aiAgentDashboard.terminal.harnessAndState", harness, state)
    }

    // What the tooltip says of an agent in [state], with how long ago it began when [time] is not null, or null for a state that does not wait for
    // the user. The one place that gives a state its texts; a test asks it for every state of [waitsForUser].
    private fun waitText(
        state: AgentState,
        time: String?,
    ): String? {
        val (plain, ago) =
            when (state) {
                AgentState.YOUR_TURN -> "aiAgentDashboard.terminal.asks" to "aiAgentDashboard.terminal.asksAgo"
                AgentState.FAILED -> "aiAgentDashboard.terminal.failed" to "aiAgentDashboard.terminal.failedAgo"
                AgentState.FINISHED -> "aiAgentDashboard.terminal.finished" to "aiAgentDashboard.terminal.finishedAgo"
                else -> return null
            }
        return if (time == null) AiAgentDashboardBundle.message(plain) else AiAgentDashboardBundle.message(ago, time)
    }

    /**
     * Whether the row of a project that stays must be repainted when [old] becomes [new]: a field that the row shows
     * changed, or the location hint changed because the projects with the same name changed, from [oldPart] to [newPart].
     * The terminals are rows of their own and are not compared: the number after the name is the business of the caller.
     */
    fun projectRowChanged(
        old: ProjectEntry,
        new: ProjectEntry,
        oldPart: List<ProjectEntry>,
        newPart: List<ProjectEntry>,
    ): Boolean =
        old.copy(terminals = new.terminals) != new ||
            ProjectNodePresentation.locationHint(new, oldPart) != ProjectNodePresentation.locationHint(new, newPart)

    /**
     * The icon of the project in the main toolbar and in Recent Projects, or the default project icon when the
     * project is not open any more.
     */
    internal fun iconOf(entry: ProjectEntry): Icon {
        val project =
            ProjectManager
                .getInstance()
                .openProjects
                .firstOrNull { !it.isDisposed && AiAgentDashboardModel.idOf(it) == entry.id }
                ?: return AllIcons.Nodes.IdeaProject
        return projectIconOf(project)
    }

    // ProjectWindowCustomizerService is a class of a platform implementation module, not of a public API. If a
    // later IDE moves or changes it, this call throws LinkageError (NoClassDefFoundError, NoSuchMethodError)
    // on every paint of a row. Fall back to the default project icon, and log only the first failure.
    private fun projectIconOf(project: Project): Icon =
        try {
            ProjectWindowCustomizerService.getInstance().getProjectIcon(project)
        } catch (e: LinkageError) {
            if (!projectIconFailureLogged) {
                projectIconFailureLogged = true
                LOG.warn("The project icon is not available in this IDE, using the default project icon", e)
            }
            AllIcons.Nodes.IdeaProject
        }
}
