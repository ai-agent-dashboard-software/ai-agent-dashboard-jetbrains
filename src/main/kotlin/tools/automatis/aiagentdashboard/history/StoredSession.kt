package tools.automatis.aiagentdashboard.history

import java.nio.file.Path
import java.time.Instant

/**
 * One past or running session of an agent, as the agent's own store records it. The plugin reads it, read-only, to list the sessions of
 * the folder of a project; it keeps no copy of the conversation.
 *
 * @property harnessId the id of the harness (`Harness.id`), for example `claude-code`
 * @property sessionId the id that the agent's resume takes, already checked by [SessionIds.forCommand]
 * @property title one line, at most [MAX_TITLE_LENGTH] characters: the title the agent stored, or the start of the first message
 * @property directory the real path of the working directory of the session
 * @property lastActive when the session was last active
 * @property live true when the agent's live marker names the session and its process is alive, false when the agent keeps live markers
 * and none names it, null when the plugin cannot tell
 * @property pid the process of a live session, when the live marker names one
 */
internal data class StoredSession(
    val harnessId: String,
    val sessionId: String,
    val title: String,
    val directory: Path,
    val lastActive: Instant,
    val live: Boolean?,
    val pid: Long?,
)

/** The longest title of a session in the menu. */
internal const val MAX_TITLE_LENGTH = 80

/**
 * Reads the sessions of one agent from the agent's own store. A store that is missing, cannot be read or has an unknown shape gives no
 * sessions; a reader never throws to its caller and never writes to the store. Call it off the event dispatch thread.
 */
internal interface SessionReader {
    /** The id of the harness whose sessions this reader reads. */
    val harnessId: String

    /** The sessions whose working directory is [folder] (a real path), newest first, at most [limit]. */
    fun sessions(
        folder: Path,
        limit: Int,
    ): List<StoredSession>
}
