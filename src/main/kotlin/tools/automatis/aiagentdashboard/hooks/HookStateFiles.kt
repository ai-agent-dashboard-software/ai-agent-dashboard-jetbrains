package tools.automatis.aiagentdashboard.hooks

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * The state files that the hook scripts of the plugin write: one file for each terminal shell that the IDE started, in [directory], which
 * only the IDE of this user writes to. A file holds lines of text, one for each event; what a line means is decided by the subclass, which
 * keeps one state of type [S] for each file. [readFiles] reads what was added to the files.
 *
 * A file is read from where the last read stopped, up to the last complete line, at most [MAX_READ] bytes at a time. A file that is not a
 * regular file is not read (a link is never followed). The files are only ever read and deleted here; the scripts append. A file whose
 * state [isEnded] is deleted [keepAfterEnd] milliseconds after its last change, and all of them are deleted by [clear] when the IDE starts.
 *
 * Thread-safe: the calls of the subclass must go through [locked] or the functions here, which are serialised.
 *
 * @param clock the time in milliseconds
 */
internal abstract class HookStateFiles<S : Any>(
    private val directory: Path,
    protected val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry<S>(
        val state: S,
    ) {
        var offset = 0L
        var changedAt = 0L
    }

    private val entries = HashMap<Path, Entry<S>>()
    private var version = 0L

    /** The state of a file that is new. */
    protected abstract fun newState(): S

    /** Applies one complete line, which is anything: a line that is not in the format of the script is ignored. */
    protected abstract fun accept(
        state: S,
        line: String,
    )

    /** The file was replaced by a shorter one: its state starts from nothing. */
    protected abstract fun reset(state: S)

    /** What a reader of the state can see of it: two values that are not equal when what the readers see changed. */
    protected abstract fun view(state: S): Any?

    /** Whether the writer of the state is gone, so that its file can be deleted [keepAfterEnd] milliseconds after its last change. */
    protected abstract fun isEnded(state: S): Boolean

    protected abstract val keepAfterEnd: Long

    /**
     * Reads what the scripts added to the files, and returns the version: a number that rises each time what a reader sees may have
     * changed. Every caller keeps the version it saw last, so that a change is seen by all the callers that read the same files (the
     * terminal trackers of all the projects), and not by the first one only.
     */
    @Synchronized
    fun readFiles(): Long {
        val names = listFiles()
        entries.keys.retainAll(names.toSet())
        var changed = false
        for (file in names) {
            // A file that is seen for the first time counts as changed now, so that its time to live starts here.
            changed = read(file, entries.getOrPut(file) { Entry(newState()).also { it.changedAt = clock() } }) || changed
        }
        removeEnded()
        if (changed) version++
        return version
    }

    /** Runs [action] on the states of the files, one at a time with the other calls. */
    @Synchronized
    protected fun <R> locked(action: (Collection<S>) -> R): R = action(entries.values.map { it.state })

    /** Deletes every state file: those of an earlier run of the IDE, whose terminals are gone. */
    @Synchronized
    fun clear() {
        listFiles().forEach(::delete)
        entries.clear()
    }

    private fun listFiles(): List<Path> =
        try {
            Files.list(directory).use { stream ->
                stream
                    .filter { isRegular(it) }
                    .sorted()
                    .limit(MAX_FILES.toLong())
                    .toList()
            }
        } catch (_: IOException) {
            emptyList()
        }

    private fun isRegular(file: Path): Boolean =
        try {
            Files.readAttributes(file, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).isRegularFile
        } catch (_: IOException) {
            false
        }

    // Reads the complete lines that were added, and tells whether what a reader sees of the file may have changed.
    private fun read(
        file: Path,
        entry: Entry<S>,
    ): Boolean {
        val before = view(entry.state)
        try {
            val size = Files.size(file)
            if (size < entry.offset) {
                entry.offset = 0
                reset(entry.state)
            }
            if (size == entry.offset) return before != view(entry.state)
            val bytes = readFrom(file, entry.offset, minOf(size - entry.offset, MAX_READ.toLong()).toInt())
            val end = bytes.lastIndexOf('\n'.code.toByte())
            if (end < 0) {
                // A line that is longer than any line of the script is never completed: it is skipped, so it cannot block the file.
                if (bytes.size >= MAX_READ) entry.offset += bytes.size
                return before != view(entry.state)
            }
            entry.offset += end + 1
            entry.changedAt = clock()
            String(bytes, 0, end, Charsets.UTF_8).split('\n').forEach { accept(entry.state, it) }
        } catch (_: IOException) {
            return before != view(entry.state)
        }
        return before != view(entry.state)
    }

    private fun readFrom(
        file: Path,
        offset: Long,
        length: Int,
    ): ByteArray =
        Files.newByteChannel(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { channel ->
            channel.position(offset)
            val buffer = ByteBuffer.allocate(length)
            while (buffer.hasRemaining() && channel.read(buffer) >= 0) {
                // Read until the buffer is full or the file ends.
            }
            buffer.array().copyOf(buffer.position())
        }

    private fun removeEnded() {
        val ended = entries.filter { (_, entry) -> isEnded(entry.state) && clock() - entry.changedAt >= keepAfterEnd }
        ended.keys.forEach { file ->
            delete(file)
            entries.remove(file)
        }
    }

    private fun delete(file: Path) {
        try {
            Files.deleteIfExists(file)
        } catch (_: IOException) {
            // The file stays; the next run of the IDE clears the directory.
        }
    }

    private companion object {
        const val MAX_READ = 64 * 1024
        const val MAX_FILES = 256
    }
}
