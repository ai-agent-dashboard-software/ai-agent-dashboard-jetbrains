package tools.automatis.aiagentdashboard.model

import tools.automatis.aiagentdashboard.agent.AgentTitle
import tools.automatis.aiagentdashboard.agent.canonicalSessionId
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.harnessCatalogue

/**
 * The command lines that restore an agent. They are a fixed table: the only text that comes from outside and reaches a shell is the
 * session id of Claude Code, and only after [canonicalSessionId] checked it, so a command line is one of the strings below, or
 * `claude --resume ` and a canonical lower-case UUID. No name, title, path, argument or stored text is part of a command line.
 */
internal object RestoreCommands {
    private const val RESUME = "claude --resume "

    // The command of each harness that continues the latest session of the directory in which the shell runs. Amp has none: it is not
    // restored.
    private val continueLatest =
        mapOf(
            AgentTitle.CLAUDE_CODE to "claude --continue",
            "codex" to "codex resume --last",
            "gemini-cli" to "gemini --resume",
            "antigravity-cli" to "agy --continue",
            "kimi-code" to "kimi --continue",
            "grok" to "grok -c",
        )

    /** The command that resumes the session with [sessionId] of the harness, or null: only Claude Code has one, and only for a valid id. */
    fun resume(
        harnessId: String,
        sessionId: String?,
    ): String? = canonicalSessionId(sessionId)?.takeIf { harnessId == AgentTitle.CLAUDE_CODE }?.let { RESUME + it }

    /** The command that continues the latest session of the directory, or null for a harness that has none. */
    fun continueLatest(harnessId: String): String? = continueLatest[harnessId]
}

/** Why a terminal is not restored, or what became of it. */
enum class RestoreOutcome {
    /** The command line was sent, and the agent was found running in that terminal. */
    RESTORED,

    /** The terminal is one of several of the project whose agents are of one harness: each would continue the same session. */
    SEVERAL_TERMINALS,

    /** The harness has no command that restores a session, as Amp. */
    NOT_SUPPORTED,

    /** The tab did not start its shell in time. */
    DID_NOT_START,

    /** The shell integration did not report a prompt in time, so nothing was sent: the user can run the command by hand. */
    PROMPT_NOT_VERIFIED,

    /** The tab was started or used meanwhile, by the user, after the restore had been asked for: it is not the tab that the record is for. */
    USED_MEANWHILE,

    /** The terminal was not a shell that waits for a command: something ran in it, or it was not a plain shell. */
    BUSY,

    /** The command line was sent, and the agent was not found running in that terminal in time. It may start later, or not. */
    SENT_NOT_FOUND,

    /** The IDE failed while the terminal was restored, and it is not known whether the line was sent. */
    FAILED,
}

/**
 * What the restore does with one terminal that has a record and is not started.
 *
 * @property terminalId the id of the terminal in the model
 * @property title the label of the tab, for the text of the result
 * @property harness the harness of the record
 * @property commandLine the line to send, or null when the terminal is not restored; then [skip] says why
 * @property skip why the terminal is not restored, or null when it is
 * @property ideStarted whether the terminal is the tab that the IDE started itself when it restored the tabs, the only tab whose shell the
 * restore may find running already: the restore itself starts every other tab, and refuses one that was started meanwhile
 * @property recordName the name of the tab that the record stored, which a tab that the IDE restored without a name is given again, or null
 */
data class RestoreStep(
    val terminalId: String,
    val title: String,
    val harness: Harness,
    val commandLine: String?,
    val skip: RestoreOutcome?,
    val ideStarted: Boolean,
    val recordName: String? = null,
)

/** What became of one step of a restore. */
data class RestoreResult(
    val step: RestoreStep,
    val outcome: RestoreOutcome,
)

/** What a restore of the agents of one project made: a result for each step, in the order of the steps. */
data class RestoreReport(
    val projectId: String,
    val projectName: String,
    val results: List<RestoreResult>,
)

/** A record that matches a terminal of the project that is not started. */
internal class MatchedAgent(
    val terminalId: String,
    val title: String,
    val record: AgentRecord,
    val ideStarted: Boolean,
    val byPosition: Boolean = false,
)

/**
 * The steps for the matched terminals, in their order. Claude Code with a session id resumes it. Every other terminal continues the
 * latest session of the directory of its shell, only when it is the only matched terminal of its harness, because two terminals would
 * both open the same session; otherwise it is not restored. A harness without a command is not restored.
 */
internal fun planRestore(matched: List<MatchedAgent>): List<RestoreStep> {
    val perHarness = matched.groupingBy { it.record.harnessId }.eachCount()
    return matched.mapNotNull { agent ->
        val harness = harnessCatalogue.firstOrNull { it.harness.id == agent.record.harnessId }?.harness ?: return@mapNotNull null
        val resume = RestoreCommands.resume(harness.id, agent.record.sessionId)
        val latest = RestoreCommands.continueLatest(harness.id)

        fun step(
            commandLine: String?,
            skip: RestoreOutcome?,
        ) = RestoreStep(
            agent.terminalId,
            agent.title,
            harness,
            commandLine,
            skip,
            agent.ideStarted,
            agent.record.name.takeIf { agent.byPosition },
        )
        when {
            resume != null -> step(resume, null)
            latest == null -> step(null, RestoreOutcome.NOT_SUPPORTED)
            perHarness.getValue(harness.id) == 1 -> step(latest, null)
            else -> step(null, RestoreOutcome.SEVERAL_TERMINALS)
        }
    }
}
