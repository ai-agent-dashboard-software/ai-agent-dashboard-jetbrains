package tools.automatis.aiagentdashboard.agy

/**
 * The conversation that each Antigravity process of one terminal shell runs now, as the title script of the plugin reports it (see
 * [AgyEvent.Conversation]): Antigravity gives its title command the id of the conversation with every state, and the script writes a line when the
 * id of a process is a new one. The last line of a process counts, so a conversation that the user switched to is the one that runs. A line names the
 * parent of the script and the processes above it, as for a question, and the Antigravity that the terminal runs is among them.
 *
 * Only the id and the time of the line are kept, never any text of the conversation. At most [MAX_PROCESSES] process ids are kept: the oldest are forgotten.
 */
internal class AgyConversations {
    /** The id of a conversation and the time of the line in seconds, or null when the line has no time. */
    data class Seen(
        val id: String,
        val time: Long?,
    )

    // In the order of the first line of each process id.
    private val last = LinkedHashMap<Long, Seen>()

    /** What the lines say, to tell a change of it. */
    val snapshot: Map<Long, Seen> get() = LinkedHashMap(last)

    fun accept(line: AgyHookLine) {
        if (line.event != AgyEvent.Conversation) return
        val id = line.callId ?: return
        for (pid in line.processes) last[pid] = Seen(id, line.time)
        while (last.size > MAX_PROCESSES) last.remove(last.keys.first())
    }

    /** The last conversation that the process [pid] reported. */
    fun of(pid: Long): Seen? = last[pid]

    fun reset() = last.clear()

    private companion object {
        const val MAX_PROCESSES = 64
    }
}
