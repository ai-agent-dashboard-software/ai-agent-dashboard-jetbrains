package tools.automatis.aiagentdashboard.claude

import tools.automatis.aiagentdashboard.hooks.HookStateDirectory
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * The directory of the small Claude Code plugin of this plugin, in the system directory of the IDE, which only the user can use:
 * `.claude-plugin/plugin.json`, `hooks/hooks.json` and `hooks/state-hook.sh`. The terminals of the IDE name it in `CLAUDE_CODE_PLUGIN_DIRS`,
 * so Claude Code loads it for the session of that terminal and no setting of the user is changed. The files are copies that the plugin keeps
 * current: [ensure] writes the ones that are missing or differ, and leaves the others as they are.
 */
internal class ClaudePluginDirectory(
    val path: Path,
) {
    private val files =
        listOf(
            ".claude-plugin/plugin.json" to { ClaudeHookScript.pluginManifest },
            "hooks/hooks.json" to { ClaudeHookScript.hooks },
            "hooks/state-hook.sh" to { ClaudeHookScript.text },
        )

    /** Makes the directory ready. Returns false when it cannot be made: the terminals then start without it, as without the plugin. */
    @Synchronized
    fun ensure(): Boolean =
        try {
            HookStateDirectory(path).ensureDirectory()
            for ((name, text) in files) write(path.resolve(name), text())
            true
        } catch (_: IOException) {
            false
        }

    private fun write(
        file: Path,
        text: String,
    ) {
        if (Files.isRegularFile(file) && Files.readString(file) == text) return
        Files.createDirectories(file.parent)
        // A copy that is moved over the file, so that Claude Code never reads half a file.
        val copy = file.resolveSibling("${file.fileName}.${UUID.randomUUID()}.tmp")
        try {
            Files.writeString(copy, text)
            try {
                Files.move(copy, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(copy, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(copy)
        }
    }
}
