package tools.automatis.aiagentdashboard.grok

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import tools.automatis.aiagentdashboard.agent.TurnFailures
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.history.SessionIds
import tools.automatis.aiagentdashboard.history.encodeUriComponent
import tools.automatis.aiagentdashboard.history.instantOf
import tools.automatis.aiagentdashboard.history.integer
import tools.automatis.aiagentdashboard.history.parseObject
import tools.automatis.aiagentdashboard.history.readBounded
import tools.automatis.aiagentdashboard.history.readTail
import tools.automatis.aiagentdashboard.history.text
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * Tells from the files of Grok in [grok] (`.grok` of the user's home) whether the last turn of a Grok process ended with an error. Grok writes a
 * record `turn_ended` with an `outcome` (`completed`, `cancelled` or `error`) to the `events.jsonl` of the session, about 70 ms before it
 * sets the title of the terminal to rest; an error comes after the retries of Grok, and an interrupt or a normal end never gives `error`.
 *
 * The process is tied to its session by `active_sessions.json`: the row of the process id (and, when both sides know it, of the start time of the
 * process, which tells it from a process that had the id before) names the session id and the folder, and the file is
 * `sessions/<folder as encodeURIComponent writes it>/<session id>/events.jsonl`. The session is certain only when the rows of the process
 * name exactly one id of the shape of a Grok session; otherwise nothing is known.
 *
 * The files hold the whole conversation, so the reader takes the end of `events.jsonl` (the last [TAIL] bytes) and, of the records of the
 * types `turn_started` and `turn_ended`, only the type, the `outcome` and the time `ts`. The turn that has just ended is the last
 * `turn_ended` after the last `turn_started`, and it counts when it is dated not before the time that the caller gives, so an older failure
 * never marks a later turn, and a turn that was cancelled before its end was written (Grok writes none then) is no failure. Nothing of the
 * files is kept or logged. The caller must not call it on the event dispatch thread.
 */
internal class GrokTurns(
    private val grok: Path,
) : TurnFailures {
    override fun failed(
        harnessId: String,
        process: ProcessId,
        since: Long,
        ended: Long,
    ): Boolean =
        try {
            val events = eventsOf(process)
            events != null && Files.isRegularFile(events) && failedAfter(readTail(events, TAIL), since)
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false
        }

    // The events file of the session that the process runs, or null when it is not certain which it is.
    private fun eventsOf(process: ProcessId): Path? {
        val text = readBounded(grok.resolve("active_sessions.json"), ACTIVE_SIZE) ?: return null
        val root: JsonElement =
            try {
                JsonParser.parseString(text)
            } catch (_: JsonParseException) {
                return null
            }
        val rows = (root as? JsonArray) ?: (root as? JsonObject)?.get("sessions") as? JsonArray ?: return null
        val own =
            rows
                .mapNotNull { it as? JsonObject }
                .filter { it.integer("pid") == process.pid && startMatches(it, process) }
                .mapNotNull { row -> SessionIds.forCommand("grok", row.text("session_id"))?.let { it to row.text("cwd") } }
                .distinct()
        val (id, folder) = own.singleOrNull() ?: return null
        if (folder.isNullOrEmpty()) return null
        return grok
            .resolve("sessions")
            .resolve(encodeUriComponent(folder))
            .resolve(id)
            .resolve("events.jsonl")
    }

    // The start of the process is compared when both sides tell it: the id of a process that has ended can come back for another one.
    private fun startMatches(
        row: JsonObject,
        process: ProcessId,
    ): Boolean {
        val marked = instantOf(row["pid_start"]) ?: return true
        val started = process.startInstant ?: return true
        return Duration.between(marked, started).abs() <= START_TOLERANCE
    }

    // Whether the turn that ended last in [tail] ended with an error, at [since] or later.
    private fun failedAfter(
        tail: String?,
        since: Long,
    ): Boolean {
        var ended: JsonObject? = null
        for (line in tail.orEmpty().lineSequence()) {
            if (!line.contains(STARTED) && !line.contains(ENDED)) continue
            val record = parseObject(line) ?: continue
            when (record.text("type")) {
                "turn_started" -> ended = null
                "turn_ended" -> ended = record
            }
        }
        val end = ended ?: return false
        val at = instantOf(end["ts"]) ?: return false
        return end.text("outcome") == "error" && at.toEpochMilli() >= since - TurnFailures.WINDOW_BEFORE_MILLIS
    }

    private companion object {
        const val TAIL = 256 * 1024
        const val ACTIVE_SIZE = 256 * 1024
        const val STARTED = "\"turn_started\""
        const val ENDED = "\"turn_ended\""

        // The systems round the start time of a process.
        val START_TOLERANCE: Duration = Duration.ofSeconds(2)
    }
}
