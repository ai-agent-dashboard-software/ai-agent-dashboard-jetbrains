package tools.automatis.aiagentdashboard.history

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/**
 * Reads the sessions of Claude Code from `.claude` in [home].
 *
 * The list comes from `history.jsonl`, which holds one line per prompt of the user with the folder and the session of the prompt; the
 * sessions of a folder are the ones whose prompts name that folder. That file is large (12 MB on a busy machine), so a line is parsed
 * only when its project is the folder. A session can be resumed when its transcript exists in `projects`; the folder name there is the
 * path with every character that is not a letter or a digit replaced by `-`, which is lossy, so the history decides which folder a
 * session belongs to, the folder name only finds the transcript, and the working directory that the transcript records must be the folder. Prompts of runs without a session (print and SDK runs) are no
 * sessions and are ignored.
 *
 * The title is what the user gave with the rename, else the title that Claude made, both of which are lines spread through the
 * transcript (the last one wins), so the tail of the transcript, at most [TAIL] bytes, is searched; else it is the first prompt.
 *
 * A session runs when `sessions/<pid>.json` names it and that process is alive; the file records when the process started, which tells
 * a process of that pid that the system started later apart.
 */
internal class ClaudeSessionReader(
    private val home: Path,
    private val liveness: ProcessLiveness = ProcessLiveness.SYSTEM,
) : SessionReader {
    override val harnessId = "claude-code"

    private val claude: Path = home.resolve(".claude")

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

    private class Prompts(
        var first: Long,
        var last: Long,
        var firstText: String?,
    )

    private fun read(
        folder: Path,
        limit: Int,
    ): List<StoredSession> {
        val prompts = promptsOf(folder)
        if (prompts.isEmpty()) return emptyList()
        val runs = running()
        val sessions = ArrayList<StoredSession>()
        for ((id, session) in prompts.entries.sortedByDescending { it.value.last }) {
            if (sessions.size >= limit) break
            val transcript = transcriptOf(folder, id) ?: continue
            val title = firstTitle(titleIn(transcript), session.firstText) ?: continue
            val active = maxOf(session.last, modified(transcript))
            val pid = runs?.get(id)?.takeIf { it.alive }?.pid
            sessions +=
                StoredSession(
                    harnessId,
                    id,
                    title,
                    folder,
                    Instant.ofEpochMilli(active),
                    live = if (runs == null) null else pid != null,
                    pid = pid,
                )
        }
        return sessions.sortedByDescending { it.lastActive }
    }

    // The prompts of the folder by session. A line is parsed only when its project is the folder: the project is cut out of the line with
    // a plain search (an unescaped `"project":"` cannot occur in the text of a prompt, which is escaped), and every distinct project is
    // compared once.
    private fun promptsOf(folder: Path): Map<String, Prompts> {
        val history = claude.resolve("history.jsonl")
        if (!Files.isRegularFile(history)) return emptyMap()
        val sameFolder = HashMap<String, Boolean>()
        val found = HashMap<String, Prompts>()
        BufferedReader(InputStreamReader(Files.newInputStream(history), StandardCharsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                val start = line.indexOf(PROJECT_KEY).takeIf { it >= 0 }?.plus(PROJECT_KEY.length) ?: continue
                val end = line.indexOf('"', start).takeIf { it >= 0 } ?: continue
                val plain = line.substring(start, end)
                // A name with an escape is rare; the line is then parsed to read it.
                var entry = if ('\\' in plain) parseLine(line) else null
                val project = if ('\\' in plain) entry?.text("project") else plain
                if (project == null || !sameFolder.getOrPut(project) { sameFolder(project, folder) }) continue
                if (entry == null) entry = parseLine(line)
                if (entry == null) continue
                val id = SessionIds.forCommand(harnessId, entry.text("sessionId")) ?: continue
                val at = entry.integer("timestamp") ?: continue
                val text = entry.text("display")
                val known = found[id]
                if (known == null) {
                    found[id] = Prompts(at, at, text)
                } else {
                    if (at > known.last) known.last = at
                    if (at < known.first) {
                        known.first = at
                        known.firstText = text
                    }
                }
            }
        }
        return found
    }

    private fun parseLine(line: String) =
        try {
            JsonParser.parseString(line) as? JsonObject
        } catch (_: JsonParseException) {
            null
        }

    // The transcript that `claude --resume` finds for a session that runs in the folder: the one in the folder of the transcripts that the
    // path gives, else, as a long path gets a shortened name, in any other folder of the transcripts. A transcript counts only when the working
    // directory that it records is the folder: the encoding of the name is lossy (`my.project` and `my-project` share it), and a session of
    // another directory cannot be resumed from this one. A transcript of the own folder that records no directory in its head is taken, as
    // nothing says that it is of another one; one in another folder needs the proof.
    private fun transcriptOf(
        folder: Path,
        id: String,
    ): Path? {
        val projects = claude.resolve("projects")
        val own = projects.resolve(encode(folder)).resolve("$id.jsonl")
        if (Files.isRegularFile(own) && recordsFolder(own, folder, orNothing = true)) return own
        return children(projects)
            .asSequence()
            .take(MAX_PROJECT_FOLDERS)
            .map { it.resolve("$id.jsonl") }
            .firstOrNull { Files.isRegularFile(it) && recordsFolder(it, folder, orNothing = false) }
    }

    // Whether the transcript records the folder as its working directory: the first `cwd` in its head. A head without one is [orNothing].
    private fun recordsFolder(
        transcript: Path,
        folder: Path,
        orNothing: Boolean,
    ): Boolean {
        val head = readHead(transcript, HEAD) ?: return false
        for (line in head.lineSequence()) {
            if (!line.contains("\"cwd\"")) continue
            val cwd = parseLine(line)?.text("cwd") ?: continue
            return sameFolder(cwd, folder)
        }
        return orNothing
    }

    private fun encode(folder: Path): String = folder.toString().replace(NOT_ALPHANUMERIC, "-")

    private fun modified(transcript: Path): Long =
        try {
            Files.getLastModifiedTime(transcript).toMillis()
        } catch (_: IOException) {
            0L
        }

    private fun titleIn(transcript: Path): String? {
        val tail = readTail(transcript, TAIL) ?: return null
        var custom: String? = null
        var generated: String? = null
        for (line in tail.lineSequence()) {
            val isCustom = line.contains("\"custom-title\"")
            if (!isCustom && !line.contains("\"ai-title\"")) continue
            val entry = parseLine(line) ?: continue
            if (isCustom && entry.text("type") == "custom-title") {
                oneLineTitle(entry.text("customTitle"))?.let { custom = it }
            } else if (entry.text("type") == "ai-title") {
                oneLineTitle(entry.text("aiTitle"))?.let { generated = it }
            }
        }
        return custom ?: generated
    }

    private class Run(
        val pid: Long,
        val alive: Boolean,
    )

    // The processes that Claude Code runs, by session, or null when the directory of the files does not exist: then nothing is known.
    private fun running(): Map<String, Run>? {
        val directory = claude.resolve("sessions")
        if (!Files.isDirectory(directory)) return null
        val runs = HashMap<String, Run>()
        for (file in children(directory).filter { it.fileName.toString().endsWith(".json") }.take(MAX_MARKERS)) {
            val marker = parseObject(readBounded(file, MARKER_SIZE)) ?: continue
            val id = SessionIds.forCommand(harnessId, marker.text("sessionId")) ?: continue
            val pid = marker.integer("pid") ?: continue
            // A start that cannot be read leaves only the pid to check.
            val starts = startsOf(marker.text("procStart"))
            val alive = if (starts.isEmpty()) liveness.isAlive(pid, null) else starts.any { liveness.isAlive(pid, it) }
            val known = runs[id]
            if (known == null || (alive && !known.alive)) runs[id] = Run(pid, alive)
        }
        return runs
    }

    // The start of the process as the file writes it, "Thu Dec  3 03:20:39 2026". It is in UTC in the files of Claude Code 2.1 (checked
    // against the start of the process), but it is the form of `ps`, which writes the local time, so both readings are tried.
    private fun startsOf(text: String?): List<Instant> =
        try {
            text
                ?.trim()
                ?.replace(Regex("\\s+"), " ")
                ?.let { LocalDateTime.parse(it, PROCESS_START) }
                ?.let { listOf(it.toInstant(ZoneOffset.UTC), it.atZone(ZoneId.systemDefault()).toInstant()).distinct() }
                ?: emptyList()
        } catch (_: DateTimeParseException) {
            emptyList()
        }

    private companion object {
        const val TAIL = 256 * 1024
        const val HEAD = 256 * 1024
        const val MARKER_SIZE = 64 * 1024
        const val MAX_MARKERS = 1000
        const val MAX_PROJECT_FOLDERS = 500
        val NOT_ALPHANUMERIC = Regex("[^A-Za-z0-9]")
        const val PROJECT_KEY = "\"project\":\""
        val PROCESS_START: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss yyyy", Locale.ENGLISH)
    }
}
