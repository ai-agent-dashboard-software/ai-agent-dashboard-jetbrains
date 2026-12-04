package tools.automatis.aiagentdashboard.history

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Instant

/**
 * Reads the sessions of Kimi Code from `.kimi-code` in [home].
 *
 * Sessions live in `sessions/wd_<name>_<hash>/session_<uuid>/state.json`, where the name is a shortened form of the last name of the
 * folder and the hash is the first 12 hex digits of the SHA-256 of the folder path. The name is not needed: a folder is found by its
 * hash, and the `cwd` in each `state.json` is checked, because a session of another folder would have to share the 48 bits of the hash.
 * The directory name of a session, `session_<uuid>`, is the id that `kimi -S` takes. An archived session and one with neither a title nor
 * a last prompt are not listed.
 *
 * A session runs when `locks/sessions/<id>.lock` names a process that is alive and was started no later than the lock was written.
 */
internal class KimiSessionReader(
    private val home: Path,
    private val liveness: ProcessLiveness = ProcessLiveness.SYSTEM,
) : SessionReader {
    override val harnessId = "kimi-code"

    private val kimi: Path = home.resolve(".kimi-code")

    override fun sessions(
        folder: Path,
        limit: Int,
    ): List<StoredSession> =
        try {
            read(folder, limit)
        } catch (_: java.io.IOException) {
            emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }

    private fun read(
        folder: Path,
        limit: Int,
    ): List<StoredSession> {
        val suffix = "_" + hashOf(folder)
        val sessions = ArrayList<StoredSession>()
        val directories =
            children(kimi.resolve("sessions")).filter {
                it.fileName.toString().let { n ->
                    n.startsWith("wd_") &&
                        n.endsWith(suffix)
                }
            }
        for (directory in directories) {
            for (session in children(directory).take(MAX_SESSIONS)) {
                sessions += sessionAt(session, folder) ?: continue
            }
        }
        return sessions.sortedByDescending { it.lastActive }.take(limit).map { withLife(it) }
    }

    private fun sessionAt(
        directory: Path,
        folder: Path,
    ): StoredSession? {
        val id = SessionIds.forCommand(harnessId, directory.fileName.toString()) ?: return null
        val state = parseObject(readBounded(directory.resolve("state.json"), STATE_SIZE)) ?: return null
        if (!sameFolder(state.text("cwd"), folder)) return null
        if ((state.get("archived") as? com.google.gson.JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean == true) return null
        val title = firstTitle(state.text("title"), state.text("lastPrompt")) ?: return null
        val active = state.integer("updatedAt")?.let { Instant.ofEpochMilli(it) } ?: return null
        return StoredSession(harnessId, id, title, folder, active, live = null, pid = null)
    }

    // Only the sessions that are listed are looked up in the lock files. Without the directory of the locks nothing is known.
    private fun withLife(session: StoredSession): StoredSession {
        val locks = kimi.resolve("locks").resolve("sessions")
        if (!Files.isDirectory(locks)) return session
        val lock = parseObject(readBounded(locks.resolve("${session.sessionId}.lock"), LOCK_SIZE))
        val pid = lock?.integer("pid")
        val markedAt = instantOf(lock?.get("startedAt"))
        val alive = pid != null && (if (markedAt != null) liveness.isAliveAt(pid, markedAt) else liveness.isAlive(pid, null))
        return session.copy(live = alive, pid = pid.takeIf { alive })
    }

    private fun hashOf(folder: Path): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(folder.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(HASH_LENGTH)

    private companion object {
        const val HASH_LENGTH = 12
        const val STATE_SIZE = 1024 * 1024
        const val LOCK_SIZE = 16 * 1024
        const val MAX_SESSIONS = 5000
    }
}
