package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tools.automatis.aiagentdashboard.history.SessionIds
import tools.automatis.aiagentdashboard.model.AgentCommand
import tools.automatis.aiagentdashboard.model.AgentLaunch
import tools.automatis.aiagentdashboard.model.RestoreCommands
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import java.nio.file.Files
import java.nio.file.InvalidPathException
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
 * The same agents can be started in a terminal that exists already, see [openHere] and [openNewHere]: the line is typed into that terminal when it
 * is a plain shell that waits at an empty prompt, and in the right directory for a past session, and nothing else is typed into it, ever.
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

    /**
     * Resumes the session [sessionId] of [harnessId] in [terminal], which is the terminal of the user and not a new tab: the line is typed there
     * when the terminal is at its prompt with nothing typed, and its shell is in [directory], the folder of the session, because an agent finds
     * its session from that folder only. Returns [SessionPlace.SENT] when it was typed, and then [resumed] is told and the terminal takes the
     * keyboard focus; [SessionPlace.FALLBACK] when the terminal is not at such a prompt (it runs a program, something is typed, its directory is
     * another or not known, or it is gone), so that the caller opens a new tab; and [SessionPlace.REFUSED] when nothing may be started, with the
     * user told when the program of the agent cannot be used. Call it on the event dispatch thread, in the context of no modal dialog.
     */
    suspend fun openHere(
        terminal: TerminalHandle,
        harnessId: String,
        sessionId: String,
        directory: Path,
    ): SessionPlace {
        val id = SessionIds.forCommand(harnessId, sessionId) ?: return SessionPlace.REFUSED
        val command = RestoreCommands.resumeCommand(harnessId, id) ?: return SessionPlace.REFUSED
        val place = sendHere(terminal, command, directory)
        if (place == SessionPlace.SENT) resumed(terminal, harnessId, id)
        return place
    }

    /**
     * Starts a new session of [harnessId] in [terminal], in the directory where its shell is, under the same conditions as [openHere], except
     * for the directory, which is the one of the terminal. Returns what [openHere] returns.
     */
    suspend fun openNewHere(
        terminal: TerminalHandle,
        harnessId: String,
    ): SessionPlace {
        val command = RestoreCommands.newSession(harnessId) ?: return SessionPlace.REFUSED
        return sendHere(terminal, command, null)
    }

    // Types the line into the terminal when it is at an empty prompt, in [directory] when that is asked. Everything is decided at this moment:
    // the terminal asks again, in the turn in which it types, whether it is a plain shell at a prompt and whether something is typed there.
    private suspend fun sendHere(
        terminal: TerminalHandle,
        command: AgentCommand,
        directory: Path?,
    ): SessionPlace {
        val harnessId = command.harnessId
        if (project.isDisposed) return SessionPlace.REFUSED
        if (!launch.isUsable(harnessId)) {
            programRefused(harnessId)
            return SessionPlace.REFUSED
        }
        if (!terminal.atPrompt) return SessionPlace.FALLBACK
        if (directory != null && !DirectoryMatch.same(terminal.currentDirectory, directory)) return SessionPlace.FALLBACK
        return try {
            val line = launch.line(command, terminal.shellKind)
            if (line == null) {
                programRefused(harnessId)
                SessionPlace.REFUSED
            } else if (terminal.sendToEmptyPrompt(line) { !project.isDisposed }) {
                terminal.focus()
                SessionPlace.SENT
            } else {
                SessionPlace.FALLBACK
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("An agent of $harnessId could not be started in a terminal", e)
            notStarted(harnessId)
            SessionPlace.REFUSED
        }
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

/** What became of the start of an agent in a terminal that exists already, see [SessionOpener.openHere]. */
internal enum class SessionPlace {
    /** The line was typed into the terminal, which has the keyboard focus now. */
    SENT,

    /** The terminal cannot take the line now, and nothing was typed: the agent is to be opened in a new tab. */
    FALLBACK,

    /** Nothing was typed and no tab is to be opened: the session is not valid, is claimed already, or its program cannot be used. */
    REFUSED,
}

/** Whether the directory that a shell reports is the folder of a session. */
internal object DirectoryMatch {
    /**
     * Whether [reported], the text that the shell integration of a terminal gave, names the same folder as [expected]. False for a text that is
     * not known, empty, or no absolute path of this machine (a shell in WSL or a container reports a path of its own), and for another folder.
     * A folder that is spelled differently (a link, another case of the letters) is compared on the file system, off the calling thread.
     */
    suspend fun same(
        reported: String?,
        expected: Path,
    ): Boolean {
        if (reported.isNullOrBlank()) return false
        val actual =
            try {
                Path.of(reported)
            } catch (_: InvalidPathException) {
                return false
            }
        if (!actual.isAbsolute) return false
        if (actual.normalize() == expected.normalize()) return true
        return withContext(Dispatchers.IO) {
            try {
                Files.isSameFile(actual, expected)
            } catch (_: java.io.IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
        }
    }
}
