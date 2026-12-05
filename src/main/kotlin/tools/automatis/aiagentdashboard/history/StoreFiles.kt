package tools.automatis.aiagentdashboard.history

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

// Helpers of the readers that read the files of an agent: every read is bounded, and every problem is a null, never an exception.

/** The text of the file, or null when it is not a regular file, larger than [max] bytes, or cannot be read. */
internal fun readBounded(
    file: Path,
    max: Int,
): String? =
    try {
        if (!Files.isRegularFile(file) || Files.size(file) > max) {
            null
        } else {
            String(Files.newInputStream(file).use { it.readNBytes(max + 1) }, StandardCharsets.UTF_8).takeIf { it.length <= max }
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

/** The first [max] bytes of the file, up to the last whole line in them when the file is longer, or null when it cannot be read. */
internal fun readHead(
    file: Path,
    max: Int,
): String? =
    try {
        val bytes = Files.newInputStream(file).use { it.readNBytes(max + 1) }
        val text = String(bytes, 0, minOf(bytes.size, max), StandardCharsets.UTF_8)
        if (bytes.size <= max) text else text.substringBeforeLast('\n', "")
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

/** The last [max] bytes of the file, from the start of the first whole line in them, or null when it cannot be read. */
internal fun readTail(
    file: Path,
    max: Int,
): String? =
    try {
        FileChannel.open(file, StandardOpenOption.READ).use { channel ->
            val size = channel.size()
            val start = maxOf(0L, size - max)
            val bytes = java.nio.ByteBuffer.allocate((size - start).toInt())
            while (bytes.hasRemaining() && channel.read(bytes, start + bytes.position()) > 0) {
                // Reads on until the buffer is full.
            }
            val text = String(bytes.array(), 0, bytes.position(), StandardCharsets.UTF_8)
            if (start == 0L) text else text.substringAfter('\n', "")
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

/** The JSON object in [text], or null when it is anything else. */
internal fun parseObject(text: String?): JsonObject? =
    try {
        text?.let { JsonParser.parseString(it) as? JsonObject }
    } catch (_: JsonParseException) {
        null
    }

/** The string in [name], or null for a missing field and a value of another type. */
internal fun JsonObject.text(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.asString

/** The integer in [name], or null for a missing field and a value of another type. */
internal fun JsonObject.integer(name: String): Long? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isNumber }?.let { runCatching { it.asBigDecimal.toLong() }.getOrNull() }

/** The child object [name], or null. */
internal fun JsonObject.child(name: String): JsonObject? = get(name) as? JsonObject

/**
 * A moment as an agent writes it: a number of milliseconds (or, below 100 billion, of seconds, and from 100 trillion on, of microseconds)
 * since 1970, or ISO text with an offset. Anything else is null.
 */
internal fun instantOf(value: JsonElement?): Instant? {
    val primitive = value as? JsonPrimitive ?: return null
    return when {
        primitive.isNumber -> {
            val number = runCatching { primitive.asBigDecimal.toLong() }.getOrNull() ?: return null
            if (number < 0) {
                null
            } else if (number < SECONDS_BELOW) {
                Instant.ofEpochSecond(number)
            } else if (number < MILLIS_BELOW) {
                Instant.ofEpochMilli(number)
            } else {
                Instant.EPOCH.plus(number, ChronoUnit.MICROS)
            }
        }

        primitive.isString -> {
            try {
                OffsetDateTime.parse(primitive.asString.trim()).toInstant()
            } catch (_: DateTimeParseException) {
                null
            }
        }

        else -> {
            null
        }
    }
}

/** The real path of [text], or null when it is no path or does not exist. */
internal fun realPathOf(text: String?): Path? =
    try {
        text?.takeIf { it.isNotEmpty() }?.let { Path.of(it).toRealPath() }
    } catch (_: IOException) {
        null
    } catch (_: java.nio.file.InvalidPathException) {
        null
    }

/** Whether [text] names the folder [folder], which is a real path: the stored path may reach it through a link. */
internal fun sameFolder(
    text: String?,
    folder: Path,
): Boolean = text == folder.toString() || realPathOf(text) == folder

/** The files and directories in [directory], or nothing when it cannot be listed. */
internal fun children(directory: Path): List<Path> =
    try {
        Files.newDirectoryStream(directory).use { it.toList() }
    } catch (_: IOException) {
        emptyList()
    }

private const val SECONDS_BELOW = 100_000_000_000L
private const val MILLIS_BELOW = 100_000_000_000_000L
