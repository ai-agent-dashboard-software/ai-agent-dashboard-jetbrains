package tools.automatis.aiagentdashboard.agy

import com.intellij.openapi.diagnostic.logger
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * The files that the plugin keeps for Antigravity CLI, in a directory that belongs to the plugin: the title script, the settings file
 * that names it, and the scripts that the shells of an IDE terminal source. Nothing is written to the files of the user.
 */
internal class AgyFiles private constructor(
    val titleScript: Path,
    val settings: Path,
    val posixScript: Path,
    val fishScript: Path,
) {
    companion object {
        private val log = logger<AgyFiles>()

        /**
         * Makes [directory] and writes the files that are missing or out of date in it, each in one step so that a CLI that reads the
         * settings meanwhile never sees half of a file. Returns the files, or null when the directory cannot be written: the
         * integration is then off, and nothing else changes.
         */
        fun write(directory: Path): AgyFiles? =
            try {
                Files.createDirectories(directory)
                val files =
                    AgyFiles(
                        titleScript = directory.resolve("title.sh"),
                        settings = directory.resolve("settings.json"),
                        posixScript = directory.resolve("agy.sh"),
                        fishScript = directory.resolve("agy.fish"),
                    )
                replace(files.titleScript, AgyScripts.TITLE)
                replace(files.settings, settingsText(files.titleScript))
                replace(files.posixScript, AgyScripts.posixWrapper(files.settings))
                replace(files.fishScript, AgyScripts.fishWrapper(files.settings))
                files
            } catch (e: IOException) {
                log.warn("The files for Antigravity CLI cannot be written to $directory", e)
                null
            }

        // The command runs through a shell: `sh` runs the script, so that the script needs no permission to execute, and the path is
        // in single quotes. The JSON text escapes the quotes and the backslashes of the path.
        private fun settingsText(titleScript: Path): String {
            val command = "/bin/sh '" + titleScript.toString().replace("'", "'\\''") + "'"
            return "{\"title\":{\"type\":\"command\",\"command\":\"" + jsonEscape(command) + "\"}}\n"
        }

        private fun jsonEscape(text: String): String =
            buildString {
                for (c in text) {
                    when {
                        c == '"' -> append("\\\"")
                        c == '\\' -> append("\\\\")
                        c < ' ' -> append("\\u%04x".format(c.code))
                        else -> append(c)
                    }
                }
            }

        private fun replace(
            file: Path,
            text: String,
        ) {
            val bytes = text.toByteArray(Charsets.UTF_8)
            if (Files.isRegularFile(file) && Files.readAllBytes(file).contentEquals(bytes)) return
            val part = Files.createTempFile(file.parent, "write", ".part")
            try {
                Files.write(part, bytes)
                try {
                    Files.move(part, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (e: AtomicMoveNotSupportedException) {
                    Files.move(part, file, StandardCopyOption.REPLACE_EXISTING)
                }
            } finally {
                Files.deleteIfExists(part)
            }
        }
    }
}
