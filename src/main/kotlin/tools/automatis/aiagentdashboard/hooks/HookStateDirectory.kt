package tools.automatis.aiagentdashboard.hooks

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

/** The directory of the state files of one agent, in the system directory of the IDE, which only the user can use. */
internal class HookStateDirectory(
    val path: Path,
) {
    /**
     * The path of a state file that is new, which the IDE gives to one terminal shell. The file does not exist until the hook script writes to
     * it, and the directory exists. Null when the directory cannot be made: the terminal then starts without the variable, as without the plugin.
     */
    fun newStateFile(): Path? =
        try {
            ensureDirectory()
            path.resolve(UUID.randomUUID().toString())
        } catch (_: IOException) {
            null
        }

    /** Makes the directory when it is missing, readable and writable by the user only where the file system has such modes. */
    fun ensureDirectory() {
        if (Files.isDirectory(path)) return
        val permissions = setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE)
        try {
            Files.createDirectories(path, PosixFilePermissions.asFileAttribute(permissions))
        } catch (_: UnsupportedOperationException) {
            Files.createDirectories(path)
        }
    }
}
