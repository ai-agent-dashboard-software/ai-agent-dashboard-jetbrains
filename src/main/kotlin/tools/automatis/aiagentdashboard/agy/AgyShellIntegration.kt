package tools.automatis.aiagentdashboard.agy

import java.nio.file.Path

/**
 * Decides which script of the plugin the shell of an IDE terminal sources, and makes the files that the script needs.
 *
 * @param directory the directory of the plugin for the files of Antigravity CLI
 * @param windows whether the IDE runs on Windows, where the scripts are not used
 */
internal class AgyShellIntegration(
    private val directory: Path,
    private val windows: Boolean,
) {
    /**
     * The script that the shell named [shell] sources, or null when the terminal gets none: another shell, a shell that does not run on
     * this machine ([local] is false), Windows, or files that cannot be written. The files are written only when there is a script.
     */
    fun scriptFor(
        shell: String?,
        local: Boolean,
    ): Path? {
        if (windows || !local) return null
        val script =
            when (shell) {
                "zsh", "bash" -> AgyFiles::posixScript
                "fish" -> AgyFiles::fishScript
                else -> return null
            }
        return AgyFiles.write(directory)?.let(script)
    }
}
