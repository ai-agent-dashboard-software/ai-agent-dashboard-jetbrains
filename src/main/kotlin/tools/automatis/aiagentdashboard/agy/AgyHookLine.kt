package tools.automatis.aiagentdashboard.agy

/** The events of Antigravity that the hook script of the plugin reports, by the names that Antigravity gives them. */
internal enum class AgyEvent {
    PreToolUse,
    PostToolUse,

    /** A turn ended with an error: the hook `Stop` with the termination reason `ERROR`, which the script reports and no other end of a turn. */
    StopFailure,

    /**
     * The conversation that this Antigravity runs, as its title script reports it: the id is in the field of the tool call. It is written by the title
     * script, not by the hook, and only when the conversation of the process changes (it is new, or it was switched).
     */
    Conversation,
}

/**
 * One line of a state file, which the hook script writes for one event: `<process ids> <event> <tool call id> <time>`, the four fields
 * separated by one space, a dash for a field that is not there. This is all that the script copies from the payload of an event, and the parse
 * takes nothing else: the script does not copy the question, the prompt, the text of an error or the arguments of a tool, and the parse accepts
 * only the fixed forms of a number, an event name and an id, so a line that anybody else writes into the file cannot carry more. A line of an
 * event that is not in [AgyEvent] is no line: a reader of an older version of the plugin ignores the lines of a newer script that way.
 *
 * @property processes the process ids of the parent of the script and of the processes above it, nearest first: the Antigravity that runs
 * the hook is one of them, and so is the shell of the terminal
 * @property callId the id of the tool call, which a pair of events of one call share; a dash for [AgyEvent.StopFailure], which has none, and the id of the conversation for [AgyEvent.Conversation]
 * @property time the time of the event in seconds
 */
internal data class AgyHookLine(
    val processes: List<Long>,
    val event: AgyEvent,
    val callId: String?,
    val time: Long?,
) {
    companion object {
        private val EVENTS = AgyEvent.entries.associateBy { it.name }
        private val NUMBER = Regex("[0-9]{1,15}")
        private val ID = Regex("[A-Za-z0-9_.:-]{1,64}")
        private const val MAX_PROCESSES = 7
        private const val FIELDS = 4
        private const val NONE = "-"

        /** The line [text], or null when it is not in the format of the script. */
        fun parse(text: String): AgyHookLine? {
            val fields = text.split(' ')
            if (fields.size != FIELDS) return null
            val processes = fields[0].split(',')
            if (processes.size > MAX_PROCESSES || !processes.all(NUMBER::matches)) return null
            val event = EVENTS[fields[1]] ?: return null
            val callId =
                when {
                    fields[2] == NONE -> null
                    ID.matches(fields[2]) -> fields[2]
                    else -> return null
                }
            val time =
                when {
                    fields[3] == NONE -> null
                    NUMBER.matches(fields[3]) -> fields[3].toLong()
                    else -> return null
                }
            return AgyHookLine(processes.map { it.toLong() }, event, callId, time)
        }
    }
}
