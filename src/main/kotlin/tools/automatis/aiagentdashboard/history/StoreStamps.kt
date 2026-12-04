package tools.automatis.aiagentdashboard.history

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * A number for each agent that changes when the files that its reader reads change: the modification time and the size of each file, and,
 * for a folder, of each file in it (one level; the folders of the stores are flat, or have one folder for each project). It costs a few
 * `stat` calls, never a read of a file, so the history can ask it at each look to find out whether the answer of a reader is still good.
 * It does not see a file that changes in place inside a folder below the first level; the history asks the reader again after
 * [SessionHistory.MAX_AGE_MILLIS] in any case.
 *
 * @param home the home directory of the user, where the agents keep their stores
 */
internal class StoreStamps(
    private val home: Path,
) {
    /** The stamp of the stores of the agent [harnessId]; 0 for an agent without a reader. A store that is missing has a stamp too. */
    fun of(harnessId: String): Long =
        when (harnessId) {
            "claude-code" -> fingerprint(home.resolve(".claude/history.jsonl"), home.resolve(".claude/sessions"))
            "codex" -> fingerprint(*matching(home.resolve(".codex"), "state_"))
            "kimi-code" -> fingerprint(home.resolve(".kimi-code/sessions"), home.resolve(".kimi-code/locks/sessions"))
            "grok" -> fingerprint(home.resolve(".grok/sessions"), home.resolve(".grok/active_sessions.json"))
            "antigravity-cli" -> fingerprint(*matching(home.resolve(".gemini/antigravity-cli"), "conversation_summaries.db"))
            else -> 0L
        }

    /**
     * Whether the home directory has the folder of the stores of any agent. A few `stat` calls, so it is cheap off the event dispatch thread.
     * A machine without one has no sessions to wait for.
     */
    fun anyStore(): Boolean = STORE_FOLDERS.any { Files.isDirectory(home.resolve(it)) }

    // The databases and the files that belong to them (`-wal`, `-shm`), which a database that is open in the WAL mode changes first.
    private fun matching(
        directory: Path,
        prefix: String,
    ): Array<Path> =
        try {
            Files.newDirectoryStream(directory).use { files -> files.filter { it.fileName.toString().startsWith(prefix) } }.toTypedArray()
        } catch (_: IOException) {
            emptyArray()
        }

    private fun fingerprint(vararg paths: Path): Long {
        var result = 1L
        for (path in paths) result = result * PRIME + stampOf(path, nested = true)
        return result
    }

    private fun stampOf(
        path: Path,
        nested: Boolean,
    ): Long {
        try {
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
            var result =
                path.fileName
                    .toString()
                    .hashCode()
                    .toLong() * PRIME + attributes.lastModifiedTime().toMillis()
            result = result * PRIME + attributes.size()
            if (attributes.isDirectory && nested) {
                Files.newDirectoryStream(path).use { children ->
                    for (child in children.sortedBy { it.fileName.toString() }.take(MAX_CHILDREN)) {
                        result =
                            result * PRIME + stampOf(child, nested = false)
                    }
                }
            }
            return result
        } catch (_: IOException) {
            return MISSING
        } catch (_: SecurityException) {
            return MISSING
        }
    }

    private companion object {
        const val PRIME = 1_000_003L
        const val MISSING = -1L

        // The folder of the stores of each agent that has a reader, in the home directory.
        val STORE_FOLDERS = listOf(".claude", ".codex", ".kimi-code", ".grok", ".gemini/antigravity-cli")

        // A folder of the stores does not hold more than this in practice; more is not looked at, which only makes the stamp less sensitive.
        const val MAX_CHILDREN = 2_000
    }
}
