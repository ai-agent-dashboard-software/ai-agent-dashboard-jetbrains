package tools.automatis.aiagentdashboard.kimi

/** The events of Kimi Code that the hook script of the plugin reports, by the names that Kimi Code gives them. */
internal enum class KimiEvent {
    TurnStarted,
    Stop,
    StopFailure,
    Interrupt,
    PermissionRequest,
    PermissionResult,
    PreToolUse,
    PostToolUse,
    PostToolUseFailure,
    SubagentStart,
    SubagentStop,
    SessionEnd,
}

/**
 * One line of a state file, which the hook script writes for one event: `<parent pid> <event> <turn> <tool>`, the four fields separated by
 * one space, a dash for a field that the event does not have. This is all that the script copies from the payload of an event, and the
 * parse takes nothing else: the script does not copy the prompt, the command or the output of a tool, and the parse accepts only the
 * fixed forms of a number, an event name and a tool name, so a line that anybody else writes into the file cannot carry more.
 *
 * @property parentPid the process id of the parent of the script: the process that Kimi Code started the hook with, which is Kimi Code
 * itself or, for a shell that stays between them, a child of it
 * @property turn the number of the turn, for the events that have one
 * @property tool the name of the tool, for the events of a tool call
 */
internal data class KimiHookLine(
    val parentPid: Long,
    val event: KimiEvent,
    val turn: Long?,
    val tool: String?,
) {
    companion object {
        private val EVENTS = KimiEvent.entries.associateBy { it.name }
        private val NUMBER = Regex("[0-9]{1,15}")
        private val TOOL = Regex("[A-Za-z0-9_.:-]{1,64}")

        /** The line [text], or null when it is not in the format of the script. */
        fun parse(text: String): KimiHookLine? {
            val fields = text.split(' ')
            if (fields.size != FIELDS) return null
            val pid = fields[0].takeIf(NUMBER::matches)?.toLong() ?: return null
            val event = EVENTS[fields[1]] ?: return null
            val turn =
                when {
                    fields[2] == NONE -> null
                    NUMBER.matches(fields[2]) -> fields[2].toLong()
                    else -> return null
                }
            val tool =
                when {
                    fields[3] == NONE -> null
                    TOOL.matches(fields[3]) -> fields[3]
                    else -> return null
                }
            return KimiHookLine(pid, event, turn, tool)
        }

        private const val FIELDS = 4
        private const val NONE = "-"
    }
}
