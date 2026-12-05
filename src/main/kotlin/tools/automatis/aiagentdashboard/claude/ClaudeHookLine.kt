package tools.automatis.aiagentdashboard.claude

/**
 * One line of a state file, which the hook script writes for one failed turn: `<parent pid> StopFailure`. This is all that the script copies
 * from the payload of the event, and the parse takes nothing else, so a line that anybody else writes into the file cannot carry more.
 *
 * @property pid the process id of the parent of the script: the process that Claude Code started the hook with, which is Claude Code itself
 */
internal data class ClaudeHookLine(
    val pid: Long,
) {
    companion object {
        private val LINE = Regex("([0-9]{1,15}) StopFailure")

        /** The line [text], or null when it is not in the format of the script. */
        fun parse(text: String): ClaudeHookLine? = LINE.matchEntire(text)?.let { ClaudeHookLine(it.groupValues[1].toLong()) }
    }
}
