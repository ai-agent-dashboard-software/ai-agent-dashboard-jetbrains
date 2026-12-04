package tools.automatis.aiagentdashboard.history

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/** One row of a query of [SqliteReader]: the values by the name of the column. A value of another type than asked gives null. */
internal class Row(
    private val values: JsonObject,
) {
    fun string(column: String): String? =
        values
            .get(column)
            ?.takeUnless { it is JsonNull }
            ?.let { it as? JsonPrimitive }
            ?.let { if (it.isString || it.isNumber) it.asString else null }

    fun long(column: String): Long? =
        values
            .get(column)
            ?.takeUnless { it is JsonNull }
            ?.let { it as? JsonPrimitive }
            ?.takeIf { it.isNumber }
            ?.let { runCatching { it.asBigDecimal.toLong() }.getOrNull() }
}

/**
 * Reads a SQLite database of an agent, read-only, through the system `sqlite3` program.
 *
 * The platform has its own SQLite (`org.jetbrains.sqlite`), but all of it is internal API: the Plugin Verifier fails on it
 * (INTERNAL_API_USAGES) and Marketplace rejects such a plugin. A JDBC driver with native libraries is not wanted either (size, dynamic
 * unload). The program ships with macOS and most Linux systems; where it is missing, [query] gives null and the agent is left out.
 *
 * Nothing reaches a shell: the program is started with a fixed argument list, the database is named by a `file:` URI, and the statement
 * goes through its standard input with the values already written as SQL literals.
 *
 * The database is opened with `mode=ro`, which reads the write-ahead log and so sees what the agent wrote a moment ago, and never
 * checkpoints or deletes it. A database in WAL mode that no agent holds open has no `-shm` file, and a read-only connection cannot create
 * one; the second try then opens it with `immutable=1`, which is right because nobody is writing to it.
 *
 * @param executable the `sqlite3` program, or null when there is none
 * @param timeout how long one query may run before the program is killed
 */
internal class SqliteReader(
    private val executable: Path? = locate(),
    private val timeout: Duration = Duration.ofSeconds(3),
) {
    /**
     * Runs [sql] on the database [db], which must be a file, and maps every row with [row]. Each `?` of [sql] is replaced by the next of
     * [args], a [String] or an integer, written as an SQL literal; so `?` must not occur in [sql] for any other purpose. Gives null when
     * the program or the file is missing, an argument cannot be written safely, the statement fails or runs too long, or the answer is too
     * large; an empty list means that the query ran and found nothing.
     */
    fun <T> query(
        db: Path,
        sql: String,
        args: List<Any>,
        row: (Row) -> T,
    ): List<T>? {
        val program = executable ?: return null
        if (!Files.isRegularFile(db)) return null
        val statement = bind(sql, args) ?: return null
        val absolute = db.toAbsolutePath()
        val answer =
            run(program, uri(absolute, "mode=ro"), statement)
                ?: run(program, uri(absolute, "mode=ro&immutable=1"), statement)
                ?: return null
        return try {
            rowsOf(answer).map { row(Row(it)) }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun run(
        program: Path,
        uri: String,
        statement: String,
    ): String? {
        val command = listOf(program.toString(), "-readonly", "-batch", "-json", "-cmd", ".timeout $BUSY_MILLIS", uri)
        val process =
            try {
                ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            } catch (_: IOException) {
                return null
            }
        var output: ByteArray? = null
        val reader =
            Thread {
                output =
                    try {
                        process.inputStream.use { it.readNBytes(MAX_ANSWER + 1) }
                    } catch (_: IOException) {
                        null
                    }
            }.apply {
                isDaemon = true
                name = "ai-agent-dashboard-sqlite-reader"
                start()
            }
        try {
            process.outputStream.use { it.write(statement.toByteArray(Charsets.UTF_8)) }
        } catch (_: IOException) {
            // The program ended before it read the statement; its exit code tells why.
        }
        val finished =
            try {
                process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                process.destroyForcibly()
                Thread.currentThread().interrupt()
                return null
            }
        if (!finished) {
            process.destroyForcibly()
            return null
        }
        reader.join(timeout.toMillis())
        val bytes = output ?: return null
        if (process.exitValue() != 0 || bytes.size > MAX_ANSWER) return null
        return String(bytes, Charsets.UTF_8)
    }

    // The answer of the program is one JSON array per statement: none for a query without rows, and one for one with rows.
    private fun rowsOf(answer: String): List<JsonObject> {
        if (answer.isBlank()) return emptyList()
        val parsed: JsonElement =
            try {
                JsonParser.parseString(answer)
            } catch (e: JsonParseException) {
                throw IllegalStateException("not JSON", e)
            }
        val array = parsed as? JsonArray ?: throw IllegalStateException("not an array")
        return array.map { it as? JsonObject ?: throw IllegalStateException("not an object") }
    }

    private fun bind(
        sql: String,
        args: List<Any>,
    ): String? {
        val parts = sql.split('?')
        if (parts.size - 1 != args.size) return null
        val text = StringBuilder(parts[0])
        for ((index, arg) in args.withIndex()) {
            val literal =
                when (arg) {
                    is Int, is Long -> arg.toString()
                    is String -> if ('\u0000' in arg) return null else "'" + arg.replace("'", "''") + "'"
                    else -> return null
                }
            text.append(literal).append(parts[index + 1])
        }
        return text.append(";\n").toString()
    }

    companion object {
        private const val MAX_ANSWER = 16 * 1024 * 1024
        private const val BUSY_MILLIS = 1500
        private val KNOWN_PLACES = listOf("/usr/bin/sqlite3", "/opt/homebrew/bin/sqlite3", "/usr/local/bin/sqlite3")

        /** The `sqlite3` program of this system, or null when there is none at a known place. */
        fun locate(): Path? = KNOWN_PLACES.map { Path.of(it) }.firstOrNull { Files.isExecutable(it) }

        // A `file:` URI with the path percent-encoded, so that a `?` or `#` in a folder name stays part of the path.
        private fun uri(
            db: Path,
            options: String,
        ): String = "file:" + URI(null, null, db.toString(), null).rawPath + "?" + options
    }
}
