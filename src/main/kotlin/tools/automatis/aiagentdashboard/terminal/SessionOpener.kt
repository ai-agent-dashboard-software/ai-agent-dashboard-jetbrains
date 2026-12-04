package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CancellationException
import tools.automatis.aiagentdashboard.history.SessionIds
import tools.automatis.aiagentdashboard.model.AgentCommand
import tools.automatis.aiagentdashboard.model.AgentLaunch
import tools.automatis.aiagentdashboard.model.RestoreCommands
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import java.nio.file.Path

/**
 * Opens an agent in a new tab of the Terminal tool window of the project: a past session that the history lists, or a new session. The tab is
 * in the directory of the session or of the project, and it is named after the title of the session or the name of the agent, with the command of
 * the agent typed in it. It is the flow of [AgentRestorer] for one terminal: the tab is started, the shell has to report a prompt for at most
 * [RestoreTimings.shellIntegration], and then the line is sent, which the terminal refuses unless it is a plain shell at a prompt, see
 * [awaitPromptAndSend]. Nothing is sent on a guess.
 *
 * What reaches the shell is the line of [AgentLaunch]: the bare name of the program of the agent, or the program that the user chose for it,
 * quoted for the shell of the tab, and the arguments of [RestoreCommands], whose only variable part is the id that [SessionIds.forCommand]
 * accepted. The title of the session names the tab and nothing else: it is never part of a command line.
 *
 * When the line of a resume was sent, [resumed] is told which session the terminal resumed, so that the tracker gives the entry of that
 * terminal the session id once the agent runs there, and the restore of the agents after a restart resumes that session by its id.
 *
 * @param launch makes the line from the command, with the program that the user chose
 * @param programRefused called with the id of the harness when nothing was typed because the program that the user chose cannot be used
 * @param notStarted called with the id of the harness when the agent was not started for another reason (no tab, no shell, no verified prompt, a
 * busy terminal), so that the user is told why a tab is empty
 * @param resumed called with the terminal, the id of the harness and the id of the session after the command line was sent
 */
internal class SessionOpener(
    private val project: Project,
    private val source: TerminalSource,
    private val timings: RestoreTimings = RestoreTimings(),
    private val launch: AgentLaunch = AgentLaunch.bare,
    private val programRefused: (harnessId: String) -> Unit = {},
    private val notStarted: (harnessId: String) -> Unit = {},
    private val resumed: (TerminalHandle, String, String) -> Unit = { _, _, _ -> },
) {
    /**
     * Opens the session [sessionId] of [harnessId] in a new tab named [title], in [directory]. Returns whether the command line was sent: false
     * for an id that is not of the shape of the agent, when the IDE gives no tab, when the shell does not start or does not report a prompt in
     * time, when the terminal is not a plain shell that waits for a command, and when the program that the user chose cannot be used. A tab that
     * was opened stays open then, with its shell, and the user can run the command by hand. Call it on the event dispatch thread, in the context
     * of no modal dialog.
     */
    suspend fun open(
        harnessId: String,
        sessionId: String,
        directory: Path,
        title: String,
    ): Boolean {
        val id = SessionIds.forCommand(harnessId, sessionId) ?: return false
        val command = RestoreCommands.resumeCommand(harnessId, id) ?: return false
        val terminal = send(command, directory, title) ?: return false
        resumed(terminal, harnessId, id)
        return true
    }

    /**
     * Opens a new session of [harnessId]: a new tab named [title], in [directory], with the program of the agent started in it. The same
     * checks as in [open] come before anything is sent. Returns whether the line was sent. Call it on the event dispatch thread, in the context of
     * no modal dialog.
     */
    suspend fun openNew(
        harnessId: String,
        directory: Path,
        title: String,
    ): Boolean {
        val command = RestoreCommands.newSession(harnessId) ?: return false
        return send(command, directory, title) != null
    }

    // The terminal in which the line of the command was sent, or null when it was not.
    private suspend fun send(
        command: AgentCommand,
        directory: Path,
        title: String,
    ): TerminalHandle? {
        val harnessId = command.harnessId
        if (project.isDisposed) return null
        // A program that the user chose and that is gone opens no tab at all.
        if (!launch.isUsable(harnessId)) {
            programRefused(harnessId)
            return null
        }
        return try {
            val terminal = source.openTab(directory, title)
            if (terminal == null) {
                notStarted(harnessId)
                return null
            }
            // The IDE starts the shell of a new tab itself: this waits for it, and a shell that runs already is the one to use.
            if (terminal.start(timings.sessionStart) == StartResult.FAILED) {
                notStarted(harnessId)
                return null
            }
            // The line is made after the shell reported its prompt: only then the shell is known, which decides how the path of a program that
            // the user chose is quoted.
            val outcome = terminal.awaitPromptAndSend(timings, { !project.isDisposed }) { launch.line(command, terminal.shellKind) }
            when (outcome) {
                null -> {
                    terminal
                }

                RestoreOutcome.PROGRAM_NOT_USABLE -> {
                    LOG.info("A line of $harnessId was not sent: its program cannot be used in this terminal")
                    programRefused(harnessId)
                    null
                }

                else -> {
                    LOG.info("An agent of $harnessId was not opened: $outcome")
                    notStarted(harnessId)
                    null
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("An agent of $harnessId could not be opened", e)
            notStarted(harnessId)
            null
        }
    }

    private companion object {
        val LOG = logger<SessionOpener>()
    }
}
