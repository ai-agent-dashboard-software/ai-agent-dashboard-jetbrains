package tools.automatis.aiagentdashboard.model

import tools.automatis.aiagentdashboard.agent.AgentTitle
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import tools.automatis.aiagentdashboard.history.SessionIds

/**
 * The commands that start an agent, resume a session of it and continue its latest session. They are a fixed table: the only text that comes
 * from outside and reaches a shell is the session id of an agent, after [SessionIds.forCommand] checked it for that agent (a UUID, in lower
 * case, and for Kimi Code `session_` and a UUID), and the path of the program that the user chose for an agent, which [AgentLaunch] types
 * only when it is an absolute path of an executable file without a control character, and quoted for the shell of the terminal, see
 * [tools.automatis.aiagentdashboard.harness.ProgramPath]. So a line is the program (the bare name of the agent, or that path) and one of
 * the strings of the table, or the resume arguments of an agent and its checked id. No name, title, argument or stored text is part of a line.
 */
internal object RestoreCommands {
    // What an agent takes in front of the id of a session to resume it. Gemini CLI has none: it resumes no session by an id.
    private val resumeByHarness =
        mapOf(
            AgentTitle.CLAUDE_CODE to "--resume ",
            "codex" to "resume ",
            "kimi-code" to "-S ",
            "grok" to "-r ",
            "antigravity-cli" to "--conversation ",
        )

    // The arguments of each harness that continue the latest session of the directory in which the shell runs.
    private val continueLatest =
        mapOf(
            AgentTitle.CLAUDE_CODE to "--continue",
            "codex" to "resume --last",
            "gemini-cli" to "--resume",
            "antigravity-cli" to "--continue",
            "kimi-code" to "--continue",
            "grok" to "-c",
        )

    private fun known(harnessId: String) = harnessCatalogue.any { it.harness.id == harnessId }

    /** The command that starts a new session of the harness in the directory of the shell, or null for a harness that the catalogue does not know. */
    fun newSession(harnessId: String): AgentCommand? = if (known(harnessId)) AgentCommand(harnessId, "") else null

    /**
     * The command that resumes the session with [sessionId] of the harness, or null: for a harness that cannot resume by an id, and for an
     * id that is not of the shape that the harness uses, see [SessionIds.forCommand]. An id in upper case is made lower case.
     */
    fun resumeCommand(
        harnessId: String,
        sessionId: String?,
    ): AgentCommand? {
        val prefix = resumeByHarness[harnessId] ?: return null
        return SessionIds.forCommand(harnessId, sessionId)?.let { AgentCommand(harnessId, prefix + it) }
    }

    /** The command that continues the latest session of the directory, or null for a harness that has none. */
    fun continueCommand(harnessId: String): AgentCommand? = continueLatest[harnessId]?.let { AgentCommand(harnessId, it) }

    /** The line of [resumeCommand] with the bare name of the program. */
    fun resume(
        harnessId: String,
        sessionId: String?,
    ): String? = resumeCommand(harnessId, sessionId)?.bareLine

    /** The line of [continueCommand] with the bare name of the program. */
    fun continueLatest(harnessId: String): String? = continueCommand(harnessId)?.bareLine
}

/** Why a terminal is not restored, or what became of it. */
enum class RestoreOutcome {
    /** The command line was sent, and the agent was found running in that terminal. */
    RESTORED,

    /** The terminal is one of several of the project whose agents are of one harness: each would continue the same session. */
    SEVERAL_TERMINALS,

    /** The harness has no command that restores a session. */
    NOT_SUPPORTED,

    /** The tab did not start its shell in time. */
    DID_NOT_START,

    /** The shell integration did not report a prompt in time, so nothing was sent: the user can run the command by hand. */
    PROMPT_NOT_VERIFIED,

    /** The program that the user chose for the harness cannot be used (the file is gone, or its path cannot be written safely for the shell of the tab), so nothing was sent. */
    PROGRAM_NOT_USABLE,

    /**
     * The step continues the latest session of the folder, and an agent of the harness runs in the project, or is being opened there now: the
     * latest session can be the one that runs, and a session is never resumed twice. Nothing was started, and the record is kept.
     */
    AGENT_RUNNING,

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
 * @property commandLine the line with the bare name of the program, or null when the terminal is not restored; then [skip] says why. It
 * says what is restored and is the line that a person can run by hand: the line that is sent is made from [command], see [AgentLaunch.line]
 * @property skip why the terminal is not restored, or null when it is
 * @property ideStarted whether the terminal is the tab that the IDE started itself when it restored the tabs, the only tab whose shell the
 * restore may find running already: the restore itself starts every other tab, and refuses one that was started meanwhile
 * @property recordName the name of the tab that the record stored, which a tab that the IDE restored without a name is given again, or null
 * @property sessionId the session that the command line resumes by its id, in the shape that [SessionIds.forCommand] takes, or null when the
 * line continues the latest session or the terminal is not restored. The restore tells the tracker that the terminal resumed it
 * @property command what is sent, from which the line of the terminal is made with the program that the user chose, or null for a step that
 * sends [commandLine] as it is
 * @property freshStart whether the step starts the agent anew, because it had no session of its own: it continues no session, whatever else runs
 */
data class RestoreStep(
    val terminalId: String,
    val title: String,
    val harness: Harness,
    val commandLine: String?,
    val skip: RestoreOutcome?,
    val ideStarted: Boolean,
    val recordName: String? = null,
    val sessionId: String? = null,
    val command: AgentCommand? = null,
    val freshStart: Boolean = false,
)

/**
 * What became of one step of a restore.
 *
 * @property byHand the line that the user can run by hand when nothing was typed: the line of the step with the program that the user chose
 * for the agent, written for the shell of the tab when the shell was known; the line with the bare name of the program, which is the line of the
 * step, for a result that no turn of the restore made; null when the line cannot be written
 */
data class RestoreResult(
    val step: RestoreStep,
    val outcome: RestoreOutcome,
    val byHand: String? = step.commandLine,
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
 * The steps for the matched terminals, in their order. An agent with a session id resumes it. An agent that had no session of its own
 * ([AgentRecord.fresh]) starts anew, as a new session of its harness does. Every other terminal continues the latest session of the
 * directory of its shell, only when it is the only matched terminal of its harness that has no fresh record, because two terminals would
 * both open the same session; otherwise it is not restored. A harness without a command is not restored.
 */
internal fun planRestore(matched: List<MatchedAgent>): List<RestoreStep> {
    // A fresh agent opens no session that another one could open, so it does not count against the others of its harness.
    val perHarness = matched.filterNot { it.record.fresh }.groupingBy { it.record.harnessId }.eachCount()
    return matched.mapNotNull { agent ->
        val harness = harnessCatalogue.firstOrNull { it.harness.id == agent.record.harnessId }?.harness ?: return@mapNotNull null
        val resume = RestoreCommands.resumeCommand(harness.id, agent.record.sessionId)
        val latest = RestoreCommands.continueCommand(harness.id)
        val start = RestoreCommands.newSession(harness.id)

        fun step(
            command: AgentCommand?,
            skip: RestoreOutcome?,
            freshStart: Boolean = false,
        ) = RestoreStep(
            agent.terminalId,
            agent.title,
            harness,
            command?.bareLine,
            skip,
            agent.ideStarted,
            agent.record.name.takeIf { agent.byPosition },
            if (resume != null && command === resume) SessionIds.forCommand(harness.id, agent.record.sessionId) else null,
            command,
            freshStart,
        )
        when {
            resume != null -> step(resume, null)

            // The agent had no session of its own: the latest session of the folder is not its session, so it starts anew.
            agent.record.fresh && start != null -> step(start, null, freshStart = true)

            latest == null -> step(null, RestoreOutcome.NOT_SUPPORTED)

            perHarness.getValue(harness.id) == 1 -> step(latest, null)

            else -> step(null, RestoreOutcome.SEVERAL_TERMINALS)
        }
    }
}

/**
 * The ids of the harnesses of the steps that continue the latest session of the folder by guess: they have no id and are not fresh starts, because the
 * plugin could not tell whether the agent had a session of its own. The log names them.
 */
internal fun guessedContinues(steps: List<RestoreStep>): List<String> =
    steps.filter { it.command != null && it.sessionId == null && !it.freshStart }.map { it.harness.id }
