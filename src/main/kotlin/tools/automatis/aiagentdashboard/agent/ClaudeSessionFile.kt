package tools.automatis.aiagentdashboard.agent

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.io.IOException
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.Duration

/** What the field `status` of the session file of Claude Code says about the harness, as far as the plugin needs it. */
enum class SessionStatus {
    /** `waiting`: the harness asks the user a question or asks for a permission. */
    ASKS,

    /** `shell`: a shell that the harness started in the background still runs, whether the harness works or not. */
    SHELL,

    /** Any other string: `busy`, `idle`, and every value that the plugin does not know. The harness does not ask. */
    OTHER,
}

/**
 * What a usable session file of Claude Code says: the [status], and the [sessionId] of the conversation that the process holds, or null
 * when the file has none that is a canonical lower-case UUID, see [canonicalSessionId]. The id is an identifier and holds no text of a
 * conversation.
 */
internal class SessionRead(
    val status: SessionStatus,
    val sessionId: String?,
)

/**
 * The session file that Claude Code keeps for each process it runs: `<pid>.json` in the directory [sessions], which the caller
 * fixes (the plugin passes `.claude/sessions` of the user's home). The file is undocumented. The reader takes from it two fields,
 * `status` and `sessionId`, and no other: the file has other fields, such as a working directory and names, which are never looked at,
 * kept or logged. The `status` tells whether the harness asks (`waiting`), has a background shell that runs (`shell`) or neither (every
 * other string, including the values that the plugin does not know yet); it is not stored and not logged. The `sessionId` is taken
 * only when it is a canonical lower-case UUID, see [canonicalSessionId]; anything else, a value that is not a string, a text of another
 * shape, and a missing field, is no id. The plugin stores the id, for the restore of the agents after a restart of the IDE, and logs
 * nothing of the file.
 *
 * The name of the file is built from the id of the process that the plugin recognised as Claude Code, which is a number, and
 * from nothing else: no title, name or environment value reaches the path. The file is used only when it is a regular file of
 * at most [MAX_SIZE] bytes and not older than its process, because the id of a process that has ended can be used again for
 * another one: such a file belongs to an earlier process. A symbolic link in place of the file is refused, because Claude Code
 * writes a regular file there, and the directory above it is followed as it is, because the user may keep `.claude` anywhere.
 * The size is checked before the file is opened, and the read itself stops one byte after the limit whatever the file is, so
 * a file that grows or is replaced after the check, or a device, is never read in full. A file that is replaced by a named pipe
 * between the check and the open makes the open wait for a writer, which no public API can prevent: the open is not made safe,
 * and the caller bounds what it costs, see [BoundedSessionReader].
 *
 * There is no usable file, and the result is null, when the file is missing, refused, not valid UTF-8 (a malformed byte makes it
 * unusable, wherever it is), not one JSON object followed by nothing, nested deeper than 255 levels, or has no `status` or one that
 * is not a string; when `status` or `sessionId` occurs more than once, the last one counts. Then the row falls back to the state from
 * the title, and no id is known. A well-formed file with a string `status` is usable, whatever the string is, and then its `sessionId`
 * is read as above.
 *
 * It reads a file, so call it off the event dispatch thread.
 */
internal class ClaudeSessionFile(
    private val sessions: Path,
) {
    /** What the file of [process] says, or null when there is no usable file. */
    fun read(process: ProcessId): SessionRead? =
        try {
            val file = sessions.resolve("${process.pid}.json")
            val attributes = Files.readAttributes(file, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            val started = process.startInstant
            val usable =
                attributes.isRegularFile && attributes.size() <= MAX_SIZE &&
                    (started == null || attributes.lastModifiedTime().toInstant() >= started.minus(CLOCK_TOLERANCE))
            if (usable) parse(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS).use { it.readNBytes(MAX_SIZE + 1) }) else null
        } catch (_: IOException) {
            null
        }

    // The document is decoded as UTF-8 with every malformed byte reported, and its top-level object is walked with the strict
    // reader of the platform: only the strings of `status` and `sessionId` are taken, the last of each when there are several, and every
    // other value is skipped without a tree. The document must end after the object. The reader refuses a nesting of more than 255
    // levels. Every refusal is an exception of the decoder or of the reader, and the file is then unusable.
    private fun parse(content: ByteArray): SessionRead? {
        // One byte more than the limit is a file that grew after the check.
        if (content.size > MAX_SIZE) return null
        return try {
            val text =
                Charsets.UTF_8
                    .newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content))
            readOf(JsonReader(StringReader(text.toString())).apply { strictness = Strictness.STRICT })
        } catch (_: IOException) {
            null
        } catch (_: IllegalStateException) {
            null
        }
    }

    // The two fields of the top-level object, and nothing else of it. There is no result without a string `status`.
    private fun readOf(reader: JsonReader): SessionRead? {
        if (reader.peek() != JsonToken.BEGIN_OBJECT) throw IllegalStateException("not an object")
        reader.beginObject()
        var status: String? = null
        var sessionId: String? = null
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "status" -> status = stringOrSkip(reader)
                "sessionId" -> sessionId = stringOrSkip(reader)
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (reader.peek() != JsonToken.END_DOCUMENT) throw IllegalStateException("data after the object")
        val known =
            when (status) {
                null -> return null
                "waiting" -> SessionStatus.ASKS
                "shell" -> SessionStatus.SHELL
                else -> SessionStatus.OTHER
            }
        return SessionRead(known, canonicalSessionId(sessionId))
    }

    // The string of the next value, or null for a value of another type, which is skipped.
    private fun stringOrSkip(reader: JsonReader): String? =
        if (reader.peek() == JsonToken.STRING) {
            reader.nextString()
        } else {
            reader.skipValue()
            null
        }

    companion object {
        /** The size above which a file is not read. A session file is far smaller. */
        const val MAX_SIZE = 64 * 1024

        // The start time of a process is rounded by some systems, and the file is written a moment after the start.
        private val CLOCK_TOLERANCE = Duration.ofSeconds(2)
    }
}
