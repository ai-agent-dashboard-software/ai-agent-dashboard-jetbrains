package tools.automatis.aiagentdashboard.history

import java.nio.file.Path
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Reads the conversations of Antigravity (`agy`) from `conversation_summaries.db` in `.gemini/antigravity-cli` of [home]. A conversation
 * belongs to a folder when its workspace list is exactly that one folder as a `file://` URI, written with the letters beyond ASCII as they
 * are or percent-encoded. The conversations that a conversation started (subagents and the like) have a parent or a nesting depth, and one
 * with neither a title nor a preview has no user message; none of them is listed. The store has no verified marker for a running
 * conversation, so [StoredSession.live] is unknown.
 */
internal class AgySessionReader(
    private val home: Path,
    private val sqlite: SqliteReader = SqliteReader(),
) : SessionReader {
    override val harnessId = "antigravity-cli"

    override fun sessions(
        folder: Path,
        limit: Int,
    ): List<StoredSession> {
        val db = home.resolve(".gemini").resolve("antigravity-cli").resolve("conversation_summaries.db")
        val rows =
            sqlite.query(
                db,
                """
                SELECT conversation_id, substr(title, 1, $TEXT) AS title, substr(preview, 1, $TEXT) AS preview, last_modified_time
                FROM conversation_summaries
                WHERE workspace_uris IN (?, ?) AND COALESCE(parent_conversation_id, '') = '' AND COALESCE(nesting_depth, 0) = 0
                  AND (COALESCE(title, '') <> '' OR COALESCE(preview, '') <> '')
                ORDER BY last_modified_time DESC
                LIMIT ?
                """.trimIndent(),
                workspaceUris(folder) + (limit * OVERFETCH),
            ) { row ->
                val id = SessionIds.forCommand(harnessId, row.string("conversation_id"))
                val title = firstTitle(row.string("title"), row.string("preview"))
                val active = instantOf(row.string("last_modified_time"))
                if (id == null || title == null || active == null) {
                    null
                } else {
                    StoredSession(harnessId, id, title, folder, active, live = null, pid = null)
                }
            } ?: return emptyList()
        // The time is text of varying length, so the order of the query is only a hint.
        return rows.filterNotNull().sortedByDescending { it.lastActive }.take(limit)
    }

    // The store writes "2026-12-02 22:47:01.684676+00:00": local ISO time with a space, and an offset.
    private fun instantOf(text: String?): Instant? =
        try {
            text?.let { OffsetDateTime.parse(it.trim().replaceFirst(' ', 'T')).toInstant() }
        } catch (_: DateTimeParseException) {
            null
        }

    // The list of workspaces as the store writes it: a JSON array of one `file://` URI, the path percent-encoded. A space is written as %20
    // (checked on a real store). No real store had a path with letters beyond ASCII, so both spellings are asked for, as two values for one
    // folder: the letters as they are, and their UTF-8 bytes percent-encoded. They are the same text for a path that has only ASCII.
    private fun workspaceUris(folder: Path): List<String> {
        val uri = java.net.URI(null, null, folder.toString(), null)
        return listOf(uri.rawPath, uri.toASCIIString()).map { "[\"file://$it\"]" }
    }

    private companion object {
        const val TEXT = 300

        // The order of the query is only a hint, and a row can still be dropped after it, so some more are asked for.
        const val OVERFETCH = 3
    }
}
