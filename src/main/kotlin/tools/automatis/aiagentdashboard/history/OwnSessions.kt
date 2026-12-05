package tools.automatis.aiagentdashboard.history

import java.nio.file.Path

/** What the stores say of the session of an agent that keeps no marker that names it: its [Found] id, or [None] when it has no session of its own. */
internal sealed interface OwnSession {
    data class Found(
        val sessionId: String,
    ) : OwnSession

    data object None : OwnSession
}

/**
 * Tells, from the stores of the agents alone, which session an agent runs in a terminal when no marker names it (the live marker of Kimi Code and of
 * Grok does when it is there; Codex and Antigravity have none), and whether it has a session at all. A session of an agent that was active after the
 * agent began is a session of its own, because a stored session needs a message of the user, and an agent that shows its prompt only writes none. So:
 *
 * - no session of the agent in the folder was active after it began: the agent has no session of its own, [OwnSession.None];
 * - one terminal runs that agent in the folder and a session was active after it began: the newest of them is its session, [OwnSession.Found];
 * - several terminals run that agent in the folder and a session was active after the earliest of them began: which one has it is not told, and the
 *   terminals that have such a session are left without an answer. A terminal that began after the last activity of every session has none.
 *
 * Only a terminal that runs an agent of [HARNESSES], whose id is not known, whose process began at a known time, and whose agent runs in [folder] is
 * answered. A session that another terminal holds, or that the plugin is opening, is not a candidate. The stores can be read as empty by mistake, and
 * the answer is then [OwnSession.None]: a restore that starts the agent fresh does less harm than one that resumes a session that is not its own.
 */
internal object OwnSessions {
    /** The agents whose sessions the history reads and that this rule is for. */
    val HARNESSES = setOf("codex", "antigravity-cli", "kimi-code", "grok")

    // The agents whose live marker names the session that a process runs, which the history follows and this rule does not replace.
    private val MARKED = setOf("kimi-code", "grok")

    // The start of a process is known to the second on some systems, so a session that was active within this time before it can be the session of the agent.
    private const val SLACK_MILLIS = 1_000L

    fun of(
        terminals: List<HistoryTerminal>,
        sessions: Map<String, List<StoredSession>>,
        folder: Path,
        held: Set<Pair<String, String>>,
    ): Map<String, OwnSession> {
        val eligible =
            terminals.filter {
                val harness = it.harnessId
                it.running &&
                    harness != null &&
                    harness in HARNESSES &&
                    it.agentStartedAt != null &&
                    it.agentDirectory == folder
            }
        val answers = LinkedHashMap<String, OwnSession>()
        for ((harness, group) in eligible.groupBy { checkNotNull(it.harnessId) }) {
            val candidates = sessions[harness].orEmpty().filter { (harness to it.sessionId) !in held }
            for (terminal in group) {
                // An agent whose session is known (a marker names it, the plugin resumed it, or its arguments name it) is told of another session only when
                // the agent has no marker, it is the only agent of its kind in the folder, and a session that nobody holds was active after it began: the
                // agent started a new session. Otherwise its session stays, and it is never told that it has none. A session that the files of the agent
                // tied to its process is never replaced by a guess from the stores: another session of the folder can be active in a terminal outside the IDE.
                val known = SessionIds.forCommand(harness, terminal.sessionId) != null
                if (known && (harness in MARKED || group.size != 1 || terminal.sessionExact)) continue
                val started = checkNotNull(terminal.agentStartedAt) - SLACK_MILLIS
                val own = candidates.filter { it.lastActive.toEpochMilli() >= started }.sortedByDescending { it.lastActive }
                when {
                    own.isEmpty() -> if (!known) answers[terminal.id] = OwnSession.None
                    group.size == 1 -> answers[terminal.id] = OwnSession.Found(own.first().sessionId)
                }
            }
        }
        return answers
    }
}
