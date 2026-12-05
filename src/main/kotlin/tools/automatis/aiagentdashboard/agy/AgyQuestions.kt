package tools.automatis.aiagentdashboard.agy

/**
 * The questions that Antigravity has asked the user with its question tool and that are not answered yet, as the events of the hook say,
 * for the Antigravity processes of one terminal shell.
 *
 * A question is open from the event before the tool until the event after it of the same tool call. A call without an id is paired with the
 * oldest open question. The events of a call that has no open question are ignored. Which process asks is the one among the process ids of
 * the line that the terminal tracker knows as the Antigravity of the terminal, see [asks], so a question of an Antigravity that was killed in
 * the middle of it is no question of the one that follows.
 */
internal class AgyQuestions {
    data class Open(
        val callId: String?,
        val processes: Set<Long>,
    )

    private val open = ArrayList<Open>()

    /** The open questions, to tell a change of them. */
    val snapshot: List<Open> get() = open.toList()

    val isEmpty: Boolean get() = open.isEmpty()

    fun accept(line: AgyHookLine) {
        when (line.event) {
            AgyEvent.PreToolUse -> {
                if (open.size < MAX_OPEN) open += Open(line.callId, line.processes.toSet())
            }

            AgyEvent.PostToolUse -> {
                val index = if (line.callId == null) 0 else indexOfCall(line.callId)
                if (index in open.indices) open.removeAt(index)
            }

            // The end of a turn with an error and the id of a conversation are no part of a question; see AgyFailures and AgyConversations.
            AgyEvent.StopFailure, AgyEvent.Conversation -> {
                Unit
            }
        }
    }

    // The question of the call, or else the oldest one that has no id.
    private fun indexOfCall(callId: String): Int =
        open.indexOfFirst { it.callId == callId }.takeIf { it >= 0 } ?: open.indexOfFirst { it.callId == null }

    /** Whether the Antigravity process [pid] has an open question. */
    fun asks(pid: Long): Boolean = open.any { pid in it.processes }

    /** Drops the open questions of the process [pid]: its turn is known to have ended. */
    fun clear(pid: Long) {
        open.removeAll { pid in it.processes }
    }

    fun reset() = open.clear()

    private companion object {
        const val MAX_OPEN = 16
    }
}
