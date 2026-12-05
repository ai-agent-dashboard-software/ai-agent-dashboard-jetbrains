package tools.automatis.aiagentdashboard.history

/**
 * The id of the session that an agent was started to resume, read from its arguments: the plugin did it itself in a restore or from the menu, or the user
 * did it by hand (`claude --resume <id>`, `codex resume <id>`, `agy --conversation <id>`, `kimi -S <id>`, `grok -r <id>`). Only the word of the agent that
 * names the session counts, and only an id of the shape that the agent uses, see [SessionIds.forCommand]; any other text, as a prompt, is never an id.
 * It keeps nothing of the arguments.
 */
internal object SessionArgs {
    // The words of each agent that are followed by the id of the session to resume. An argument that is such a word and an equal sign and the id counts too.
    private val words =
        mapOf(
            "claude-code" to setOf("--resume", "-r"),
            "codex" to setOf("resume"),
            "antigravity-cli" to setOf("--conversation", "--resume", "-r"),
            "kimi-code" to setOf("-S", "--session"),
            "grok" to setOf("-r", "--resume"),
        )

    fun idOf(
        harnessId: String,
        commandLine: String,
    ): String? = idOf(harnessId, commandLine.trim().split(WHITESPACE).filter { it.isNotEmpty() })

    fun idOf(
        harnessId: String,
        arguments: List<String>,
    ): String? {
        val flags = words[harnessId] ?: return null
        for ((index, argument) in arguments.withIndex()) {
            val value =
                when {
                    argument in flags -> arguments.getOrNull(index + 1)

                    argument.contains(
                        '=',
                    ) && argument.substringBefore('=') in flags && argument.startsWith("-") -> argument.substringAfter('=')

                    else -> null
                }
            SessionIds.forCommand(harnessId, value)?.let { return it }
        }
        return null
    }

    private val WHITESPACE = Regex("\\s+")
}
