package tools.automatis.aiagentdashboard.history

import tools.automatis.aiagentdashboard.agent.canonicalSessionId
import java.util.Locale

/**
 * The one rule for a session id that goes into a command line. The ids come from the stores of the agents, which the plugin does not
 * control, so only an id of the exact shape that the agent uses is taken, and nothing else of the stored text can reach a shell.
 */
internal object SessionIds {
    private const val KIMI_PREFIX = "session_"

    /**
     * The id of the session of [harnessId] for its resume command, or null when [raw] is not of the shape of that agent: a UUID, made
     * lower case, for Claude Code, Codex, Grok and Antigravity; `session_` and a UUID for Kimi Code. Gemini CLI resumes no session by id.
     */
    fun forCommand(
        harnessId: String,
        raw: String?,
    ): String? {
        if (raw == null) return null
        return when (harnessId) {
            "claude-code", "codex", "grok", "antigravity-cli" -> {
                uuid(raw)
            }

            "kimi-code" -> {
                raw
                    .takeIf { it.startsWith(KIMI_PREFIX) }
                    ?.let { uuid(it.removePrefix(KIMI_PREFIX)) }
                    ?.let { KIMI_PREFIX + it }
            }

            else -> {
                null
            }
        }
    }

    private fun uuid(text: String): String? = canonicalSessionId(text.lowercase(Locale.ROOT))
}
