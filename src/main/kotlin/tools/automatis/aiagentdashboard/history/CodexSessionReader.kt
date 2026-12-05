package tools.automatis.aiagentdashboard.history

import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * Reads the sessions of Codex from its thread database, `state_<n>.sqlite` in `.codex` of [home]. The number grows when Codex changes
 * the format of the file, so the highest one is read; a database whose table or columns differ from what the query names gives no
 * sessions.
 *
 * A thread is a session of the user when its `thread_source` is `user`, or, in a thread of an older Codex that had no such column
 * value, when it is empty and the thread came from the terminal or the editor. The threads of guardian reviews, subagents, automations
 * and hand-offs, those of `codex exec` runs and the archived ones are not sessions that a user would resume. Codex does not keep a
 * marker that tells whether a thread is running now (the lock files also stay for idle threads), so [StoredSession.live] is unknown.
 */
internal class CodexSessionReader(
    private val home: Path,
    private val sqlite: SqliteReader = SqliteReader(),
) : SessionReader {
    override val harnessId = "codex"

    override fun sessions(
        folder: Path,
        limit: Int,
    ): List<StoredSession> {
        val db = database() ?: return emptyList()
        // The text columns are cut in the query: a first message can be a pasted file.
        val rows =
            sqlite.query(
                db,
                """
                SELECT id, substr(name, 1, $TEXT) AS name, substr(title, 1, $TEXT) AS title,
                       substr(first_user_message, 1, $TEXT) AS first_message,
                       COALESCE(updated_at_ms, updated_at * 1000) AS active
                FROM threads
                WHERE cwd = ? AND archived = 0 AND source <> 'exec'
                  AND $USER_THREAD
                ORDER BY active DESC
                LIMIT ?
                """.trimIndent(),
                listOf(folder.toString(), limit * OVERFETCH),
            ) { row ->
                val id = SessionIds.forCommand(harnessId, row.string("id"))
                val title = firstTitle(row.string("name"), row.string("title"), row.string("first_message"))
                val active = row.long("active")
                if (id == null || title == null || active == null) {
                    null
                } else {
                    StoredSession(harnessId, id, title, folder, Instant.ofEpochMilli(active), live = null, pid = null)
                }
            } ?: return emptyList()
        return rows.filterNotNull().sortedByDescending { it.lastActive }.take(limit)
    }

    private fun database(): Path? = newestCodexDatabase(home.resolve(".codex"), "state")

    private companion object {
        const val TEXT = 300

        // Threads that are not sessions of the user are dropped after the query, so some more are asked for.
        const val OVERFETCH = 3
    }
}

/**
 * The condition on the `threads` table that selects the threads of a user: [CodexSessionReader] lists them, and [tools.automatis.aiagentdashboard.codex.CodexTurns]
 * reads the turns of them only. A thread of an older Codex that has no `thread_source` counts when it came from the terminal or the editor.
 */
internal const val USER_THREAD = "(thread_source = 'user' OR (thread_source IS NULL AND source IN ('cli', 'vscode')))"

/**
 * The newest database of a format family in [codex] (`.codex`): `state_5.sqlite` before `state_6.sqlite`, for the [prefix] `state`. The number
 * grows when Codex changes the format of the file.
 */
internal fun newestCodexDatabase(
    codex: Path,
    prefix: String,
): Path? {
    val name = Regex("${Regex.escape(prefix)}_(\\d{1,6})\\.sqlite")
    return try {
        Files.newDirectoryStream(codex, "${prefix}_*.sqlite").use { files ->
            files
                .mapNotNull { file -> name.matchEntire(file.fileName.toString())?.let { it.groupValues[1].toInt() to file } }
                .maxByOrNull { it.first }
                ?.second
        }
    } catch (_: java.io.IOException) {
        null
    }
}
