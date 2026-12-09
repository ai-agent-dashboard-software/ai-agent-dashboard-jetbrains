package tools.automatis.aiagentdashboard.model

import tools.automatis.aiagentdashboard.harness.Harness

/** What a terminal is doing, as the tool window shows it. */
enum class TerminalState {
    /** A tab that the IDE restored and that has no shell yet. It starts when the user selects the tab. */
    NOT_STARTED,

    /** The shell runs. */
    RUNNING,

    /** The shell has exited, and the tab stays open. */
    EXITED,
}

/** What the AI coding harness of a terminal does, as the icon of the terminal row shows it. */
enum class AgentState {
    /** No harness runs in the terminal. */
    NONE,

    /** A harness runs and there is nothing to show: it waits for the next prompt, or it has no signal that the plugin can observe. */
    IDLE,

    /** The harness works. */
    WORKING,

    /** The harness asks the user a question or for a permission. */
    YOUR_TURN,

    /**
     * The harness is not working and does not ask, and a shell that it started in the background still runs. It is the idle look of
     * such a session, not a wait of the agent: a turn that ends is Finished first, and the shell can be a server that runs for hours.
     */
    EXTERNAL_WAIT,

    /** The harness completed its work and the user has not looked at the terminal since. */
    FINISHED,

    /** The harness stopped because of an error (an API error, a usage limit, no network), and the user has not looked at the terminal since. */
    FAILED,
}

// The states that the row of a collapsed project shows, the most important first. The other states show nothing there.
private val SUMMARY_ORDER =
    arrayOf(AgentState.YOUR_TURN, AgentState.FAILED, AgentState.FINISHED, AgentState.WORKING, AgentState.EXTERNAL_WAIT)

/**
 * The state that the row of a collapsed project shows for its [terminals]: the most important state among them, in the order
 * Your Turn, Failed, Finished, Working, External Wait (the clock of a background shell), and [AgentState.NONE], which shows nothing, when
 * every terminal is Idle or has no harness. Working is above the clock, because a session with a development server shows the
 * clock all the time and must not hide that another agent of the project works. It is the one place of this order. It allocates nothing. With [include] it looks only at the terminals that it accepts, which is how Focus
 * Mode summarises the terminals that it does not list.
 */
internal fun summaryOf(
    terminals: List<TerminalEntry>,
    include: (TerminalEntry) -> Boolean = { true },
): AgentState {
    var rank = SUMMARY_ORDER.size
    for (terminal in terminals) {
        if (!include(terminal)) continue
        val own = SUMMARY_ORDER.indexOf(terminal.agentState)
        if (own in 0 until rank) rank = own
    }
    return SUMMARY_ORDER.getOrElse(rank) { AgentState.NONE }
}

/**
 * One terminal of a project as the project list shows it.
 *
 * @property id identifies the terminal among the live terminals of the IDE session. It does not change while the
 * terminal lives, also when the title changes, when the tab moves to the editor and back, and when a restored tab
 * starts its shell.
 * @property title the label of the terminal tab
 * @property state what the terminal is doing
 * @property harness the AI coding harness that runs in the terminal, or null when there is none or it is not known
 * @property agentState what the harness does, [AgentState.NONE] when there is no harness
 * @property tabName the name that the IDE stores for the tab and gives it again after a restart, which is not the label [title] while a
 * program sets a title of its own, see [tools.automatis.aiagentdashboard.terminal.TerminalHandle.tabName]. It places the terminal for
 * the restore of the agents. It is [title] when nothing says otherwise
 * @property sessionId the session id of the harness, in the shape that its resume command takes (see
 * [tools.automatis.aiagentdashboard.history.SessionIds.forCommand]): for Claude Code the id that its session file says, once that was read;
 * for another harness the id of the session that the plugin resumed in this terminal itself; null otherwise. The plugin stores it, for the
 * restore of the agent after a restart
 * @property tabPosition the place of the tab among the tabs of the tool window, in the order of the tabs, or -1 for a terminal of the editor area, see
 * [tools.automatis.aiagentdashboard.terminal.TerminalHandle.tabPosition]. The places of the agents are counted in this order, which is not
 * the order of the list of terminals and not the order of the rows of the panel
 * @property commandRan whether a command ran in the shell of the terminal and ended, as its shell integration reports, see
 * [tools.automatis.aiagentdashboard.terminal.TerminalHandle.commandRan]. False for a shell that has not reported one. The restore of the
 * agents uses it: an idle shell that ran a command is no longer the tab that a stored record was made for
 * @property conversationStarted whether the harness worked in the session that [sessionId] names, as the tracker saw. Claude Code keeps no
 * transcript before the first message, so the id of a session without a turn cannot be resumed and no record is made for it, see
 * [tools.automatis.aiagentdashboard.model.ProjectAgents]. True for a session that the plugin resumed, which has one. False for a harness that has no id
 * @property resuming the harness id and the session id of the session that the plugin resumed in this terminal, as soon as the command line
 * was sent and also before the agent is seen: the session is in use there, and no other terminal restores it. Null for a terminal in which the
 * plugin resumed nothing
 * @property workedHere whether the agent that runs now was seen at work in this terminal by this run of the plugin. It is a sign that the agent has a
 * session of its own, never a sign that it has none: a plugin that was updated after the agent worked has not seen it. False without an agent and for a
 * new agent in the terminal
 * @property noSessionOfItsOwn whether the stores of the agents show that the agent that runs now has no session of its own: no session of its agent was
 * active in its folder since it began, see [tools.automatis.aiagentdashboard.history.OwnSessions]. False when that is not known, as for an agent whose
 * store is not read, or whose session cannot be told from the ones of another agent of the same kind
 * @property waitingSince the wall time in milliseconds at which the agent began to wait for the user, which is to enter Your Turn or Finished
 * (see [AgentState.YOUR_TURN]), or null when it does not wait or the plugin did not see the wait begin. See
 * [tools.automatis.aiagentdashboard.terminal.TerminalTracker]
 * @property unread whether the user has not looked at the wait of the agent: it is true from the start of a wait (Your Turn, Failed or Finished) until the
 * terminal has the keyboard focus, and false for a terminal that has the focus when its wait starts and for a terminal that does not wait. The row shows the name of an
 * unread terminal in bold. Finished and Failed end when the user looks, and Your Turn stays and is only read. See
 * [tools.automatis.aiagentdashboard.terminal.TerminalTracker]
 * @property statusUnavailable whether the session status of Claude Code, which tells that the agent asks, cannot be read any more although it
 * could be read before: the session file gave no usable status for several reads in a row (see
 * [tools.automatis.aiagentdashboard.agent.SessionMemory.statusUnavailable]). The state that the row shows is then the last one that was
 * confirmed, or the question that the end of a turn falls back to, and the row says so. False for every other agent, for a session that never
 * gave a status, and while the agent works
 */
data class TerminalEntry(
    val id: String,
    val title: String,
    val state: TerminalState,
    val harness: Harness? = null,
    val agentState: AgentState = AgentState.NONE,
    val tabName: String = title,
    val sessionId: String? = null,
    val tabPosition: Int = 0,
    val commandRan: Boolean = false,
    val conversationStarted: Boolean = false,
    val resuming: Pair<String, String>? = null,
    val waitingSince: Long? = null,
    val unread: Boolean = false,
    val workedHere: Boolean = false,
    val noSessionOfItsOwn: Boolean = false,
    val statusUnavailable: Boolean = false,
) {
    /** Whether the terminal is a tab of the Terminal tool window, which is whether it has a place among the tabs. */
    val inToolWindow: Boolean get() = tabPosition >= 0

    /**
     * Whether Focus Mode lists the terminal by its agent, the usual rule: an agent runs in it and does not work. A terminal without a
     * harness is not listed by it, and neither is one whose agent works. A harness that gives no signal, as Antigravity
     * and Gemini CLI, and Kimi Code while its hook is not added, is Idle, which is listed, because the plugin cannot know that it works. The terminal that has the keyboard
     * focus is listed also when this is false, see [RowPresentation.isListed]; the summary of the project, see
     * [ProjectEntry.focusSummary], counts the terminals that this rule does not list, whether they have the focus or not.
     */
    val listedByAgentState: Boolean get() = harness != null && agentState != AgentState.WORKING
}
