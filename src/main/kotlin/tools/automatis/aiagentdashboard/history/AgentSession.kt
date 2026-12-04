package tools.automatis.aiagentdashboard.history

import java.nio.file.Path
import java.time.Instant

/** Whether a session runs now, as the history of a project tells it. */
internal enum class Running {
    /** The agent's own live markers say that no process runs it. The session can be opened. */
    NO,

    /** A terminal of this IDE holds it: a click goes to that terminal. */
    HERE,

    /** The agent's live marker names a live process that no terminal of this IDE holds: the session cannot be opened a second time. */
    OUTSIDE,

    /** The plugin cannot tell, because the agent keeps no live marker that can be trusted. The session can be opened. */
    UNKNOWN,
}

/**
 * One session in the menu of a project.
 *
 * @property harnessId the id of the harness (`Harness.id`)
 * @property sessionId the id that the resume of the agent takes, see [SessionIds.forCommand]
 * @property title one line, at most [MAX_TITLE_LENGTH] characters
 * @property directory the real path of the working directory of the session, where its tab is opened
 * @property lastActive when the session was last active
 * @property running whether the session runs now
 * @property terminalId the id of the terminal of this IDE that holds the session, when [running] is [Running.HERE]; null otherwise
 * @property closedAt when the tab that ran the session was closed in this run of the IDE, in milliseconds, or null; it orders Recently Closed
 */
internal data class AgentSession(
    val harnessId: String,
    val sessionId: String,
    val title: String,
    val directory: Path,
    val lastActive: Instant,
    val running: Running,
    val terminalId: String?,
    val closedAt: Long? = null,
) {
    /** Whether a click can open the session in a new terminal: it does not run, or the plugin cannot tell. */
    val openable: Boolean get() = running == Running.NO || running == Running.UNKNOWN
}

/**
 * What the menu of a project shows of its history.
 *
 * @property newest the sessions of all agents that were started and then closed, at most [NEWEST]: first the ones whose tab was closed in this
 * run of the IDE, the one that was closed last first, and then the others, newest first by their last activity; a session that runs here or
 * outside is not among them, nor, for an agent without a live marker, the session that a terminal most likely runs, see [SessionHistory]; the
 * submenu of an agent has all of them
 * @property byAgent for each agent that has sessions in the folder, at most [PER_AGENT] of them, newest first, with their running state; the
 * agents are in the order of the harness catalogue
 * @property loading true for the view of a history that has not looked at the stores yet, which is not the same as a project that has no
 * session: the menu says that the sessions are loading
 * @property elsewhere true for a project whose folder or whose shells are not of this machine (WSL, a container, a network share): it has no
 * history, and a session started here would not run where the project is, so the menu offers neither
 */
internal data class HistoryView(
    val newest: List<AgentSession>,
    val byAgent: Map<String, List<AgentSession>>,
    val loading: Boolean = false,
    val elsewhere: Boolean = false,
) {
    /** The sessions of [newest] whose tab was closed in this run of the IDE, the one that was closed last first. */
    val closedHere: List<AgentSession> get() = newest.filter { it.closedAt != null }

    /** Whether the menu has nothing to list. */
    val isEmpty: Boolean get() = byAgent.isEmpty()

    companion object {
        /** The most sessions at the top of the menu. */
        const val NEWEST = 3

        /** The most sessions in the submenu of an agent. */
        const val PER_AGENT = 20

        /** A project without history. */
        val EMPTY = HistoryView(emptyList(), emptyMap())

        /** A project that is not of this machine, see [elsewhere]. */
        val ELSEWHERE = HistoryView(emptyList(), emptyMap(), elsewhere = true)

        /** What a history has before its first look: no session known yet, see [loading]. */
        val LOADING = HistoryView(emptyList(), emptyMap(), loading = true)
    }
}
