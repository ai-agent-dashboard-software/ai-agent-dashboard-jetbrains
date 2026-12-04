package tools.automatis.aiagentdashboard.history

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * Reads the sessions of Grok from `.grok` in [home].
 *
 * Sessions live in `sessions/<folder>/<id>/summary.json`, where `<folder>` is the path of the working directory as JavaScript's
 * `encodeURIComponent` writes it, and the `info.cwd` in the file is checked. The runs without a user (headless, subagent and subagent
 * resume) and the sessions without a chat message are not listed. The title is the one Grok generated, else its summary, else the first
 * message of the user, which is in the first lines of `chat_history.jsonl`.
 *
 * A session runs when `active_sessions.json` has a row for it with a process that is alive and started at the recorded time.
 */
internal class GrokSessionReader(
    private val home: Path,
    private val liveness: ProcessLiveness = ProcessLiveness.SYSTEM,
) : SessionReader {
    override val harnessId = "grok"

    private val grok: Path = home.resolve(".grok")

    override fun sessions(
        folder: Path,
        limit: Int,
    ): List<StoredSession> =
        try {
            read(folder, limit)
        } catch (_: IOException) {
            emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }

    private fun read(
        folder: Path,
        limit: Int,
    ): List<StoredSession> {
        val directory = grok.resolve("sessions").resolve(encodeUriComponent(folder.toString()))
        val sessions = children(directory).take(MAX_SESSIONS).mapNotNull { sessionAt(it, folder) }
        val newest = sessions.sortedByDescending { it.lastActive }.take(limit)
        val runs = running() ?: return newest
        return newest.map { session ->
            val row = runs[session.sessionId]
            val alive = row != null && liveness.isAlive(row.first, row.second)
            session.copy(live = alive, pid = row?.first?.takeIf { alive })
        }
    }

    private fun sessionAt(
        directory: Path,
        folder: Path,
    ): StoredSession? {
        val id = SessionIds.forCommand(harnessId, directory.fileName.toString()) ?: return null
        val summary = parseObject(readBounded(directory.resolve("summary.json"), SUMMARY_SIZE)) ?: return null
        if (!sameFolder(summary.child("info")?.text("cwd"), folder)) return null
        if (summary.text("session_kind") in HIDDEN_KINDS) return null
        if ((summary.integer("num_chat_messages") ?: 1L) <= 0L) return null
        val title =
            firstTitle(summary.text("generated_title"), summary.text("session_summary"))
                ?: oneLineTitle(firstUserMessage(directory.resolve("chat_history.jsonl")))
                ?: return null
        val active = instantOf(summary["last_active_at"]) ?: instantOf(summary["updated_at"]) ?: return null
        return StoredSession(harnessId, id, title, folder, active, live = null, pid = null)
    }

    // The first message that the user typed, in the head of the history of the chat; a line that Grok added itself says why.
    private fun firstUserMessage(file: Path): String? {
        val head =
            try {
                Files.newInputStream(file).use { String(it.readNBytes(HEAD), StandardCharsets.UTF_8) }
            } catch (_: IOException) {
                return null
            }
        // The last line of the head is cut, and is left out.
        val lines = head.lines().let { if (head.length >= HEAD && it.isNotEmpty()) it.dropLast(1) else it }
        for (line in lines) {
            val entry = parseObject(line) ?: continue
            if (entry.text("type") != "user" || entry.has("synthetic_reason")) continue
            val content = entry.get("content")
            val text =
                when {
                    content is JsonArray -> content.firstNotNullOfOrNull { (it as? JsonObject)?.text("text") }
                    content != null && content.isJsonPrimitive && content.asJsonPrimitive.isString -> content.asString
                    else -> null
                }
            if (text != null) return text
        }
        return null
    }

    // The processes that Grok keeps in `active_sessions.json` by session: the process and when it started. Null when the file is missing
    // or in a shape that is not known, and then nothing is known about the running.
    private fun running(): Map<String, Pair<Long, Instant?>>? {
        val text = readBounded(grok.resolve("active_sessions.json"), ACTIVE_SIZE) ?: return null
        val root: JsonElement =
            try {
                JsonParser.parseString(text)
            } catch (_: JsonParseException) {
                return null
            }
        val rows = (root as? JsonArray) ?: (root as? JsonObject)?.get("sessions") as? JsonArray ?: return null
        val runs = HashMap<String, Pair<Long, Instant?>>()
        for (row in rows.mapNotNull { it as? JsonObject }) {
            val id = SessionIds.forCommand(harnessId, row.text("session_id")) ?: continue
            val pid = row.integer("pid") ?: continue
            runs[id] = pid to instantOf(row["pid_start"])
        }
        return runs
    }

    // What `encodeURIComponent` of JavaScript does: every UTF-8 byte but a letter, a digit and `-_.!~*'()` becomes `%` and two capital hex digits.
    private fun encodeUriComponent(text: String): String {
        val out = StringBuilder()
        for (byte in text.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            if (c < 128 &&
                (Character.isLetterOrDigit(c) || c.toChar() in "-_.!~*'()")
            ) {
                out.append(c.toChar())
            } else {
                out.append("%%%02X".format(c))
            }
        }
        return out.toString()
    }

    private companion object {
        const val SUMMARY_SIZE = 1024 * 1024
        const val ACTIVE_SIZE = 256 * 1024
        const val HEAD = 512 * 1024
        const val MAX_SESSIONS = 5000
        val HIDDEN_KINDS = setOf("headless", "subagent", "subagent_resume")
    }
}
