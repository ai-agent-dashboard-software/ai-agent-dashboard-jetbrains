package tools.automatis.aiagentdashboard.agent

import tools.automatis.aiagentdashboard.codex.CodexTurns
import tools.automatis.aiagentdashboard.grok.GrokTurns
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.nio.file.Path

/**
 * The [TurnFailures] of the agents of this machine: the files of Grok in `.grok` and of Codex in `.codex` of the user's home. The two directories
 * can be named by the properties [GROK_PROPERTY] and [CODEX_PROPERTY], which the tests of the plugin set to directories that do not exist, so that
 * no test reads the files of the person who runs it. The files are read only for a harness that has a reader here: Grok and Codex.
 */
internal object SystemTurnFailures {
    const val GROK_PROPERTY = "aiAgentDashboard.grokDirectory"
    const val CODEX_PROPERTY = "aiAgentDashboard.codexDirectory"

    /** The reader of the directories that the properties name, or of `.grok` and `.codex` in the home of the user. */
    fun create(): TurnFailures {
        val grok = GrokTurns(directory(GROK_PROPERTY, ".grok"))
        val codex = CodexTurns(directory(CODEX_PROPERTY, ".codex"))
        return object : TurnFailures {
            override fun failed(
                harnessId: String,
                process: ProcessId,
                since: Long,
                ended: Long,
            ): Boolean = outcome(harnessId, process, since, ended).failed

            override fun outcome(
                harnessId: String,
                process: ProcessId,
                since: Long,
                ended: Long,
            ): TurnOutcome =
                when (harnessId) {
                    "grok" -> grok.outcome(harnessId, process, since, ended)
                    "codex" -> codex.outcome(harnessId, process, since, ended)
                    else -> TurnOutcome.None
                }
        }
    }

    private fun directory(
        property: String,
        name: String,
    ): Path = System.getProperty(property)?.let { Path.of(it) } ?: Path.of(System.getProperty("user.home"), name)
}
