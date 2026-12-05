package tools.automatis.aiagentdashboard.claude

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.platform.eel.provider.LocalEelDescriptor
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer
import tools.automatis.aiagentdashboard.hooks.HookStateDirectory
import java.nio.file.Path

/**
 * What Claude Code needs from the IDE to report a failed turn, one for the IDE: the directory of the hook script of its small plugin and the
 * directory that the script writes to, with the reader of its files. Both are in the system directory of the IDE and only the user can use them.
 * The state directory is cleared when the service is made, which is once for each run of the IDE: the terminals of an earlier run are gone.
 */
@Service(Service.Level.APP)
internal class ClaudeHookState {
    private val root = PathManager.getSystemDir().resolve("ai-agent-dashboard")
    private val directory = HookStateDirectory(root.resolve("claude-state"))

    /** The directory of the state files. */
    val stateDirectory: Path = directory.path

    /** The Claude Code plugin that holds the hook. */
    val pluginDirectory = ClaudePluginDirectory(root.resolve("claude-plugin"))

    /** The reader of the files, for the terminal trackers of all projects. */
    val files = ClaudeStateFiles(directory.path)

    init {
        files.clear()
    }

    /** The path of a state file that is new, which the IDE gives to one terminal shell; see [HookStateDirectory.newStateFile]. */
    fun newStateFile(): Path? = directory.newStateFile()
}

/**
 * Gives the shell of each terminal that the IDE starts two variables: [ClaudeHookScript.STATE_VARIABLE] with the path of a state file that no
 * other shell has, and [ClaudeHookScript.PLUGIN_DIRS_VARIABLE] with the directory of the Claude Code plugin of this plugin, added after the
 * directories that the variable already holds (the value of the user stays). The programs of the shell inherit them, so a Claude Code of this
 * terminal loads the plugin for its session and its hook writes the failed turns to this file, and to no other. A Claude Code that runs outside
 * the IDE terminals has neither variable. A terminal that does not run on this machine, and a system without the shell of Unix, start as before.
 * The variable of the state file names a path only; nothing is created until the script writes.
 */
internal class ClaudeStateEnvironment : ShellExecOptionsCustomizer {
    override fun customizeExecOptions(
        project: Project,
        shellExecOptions: MutableShellExecOptions,
    ) {
        if (System.getProperty("os.name").startsWith("Windows") || shellExecOptions.eelDescriptor != LocalEelDescriptor) return
        try {
            val state = service<ClaudeHookState>()
            if (!state.pluginDirectory.ensure()) return
            val file = state.newStateFile() ?: return
            shellExecOptions.setEnvironmentVariable(ClaudeHookScript.STATE_VARIABLE, file.toString())
            shellExecOptions.appendEntryToPathLikeEnv(ClaudeHookScript.PLUGIN_DIRS_VARIABLE, state.pluginDirectory.path)
        } catch (e: Exception) {
            // The terminal must start whatever happens here.
            log.warn("Failed turns of Claude Code are not reported in this terminal", e)
        }
    }

    private companion object {
        val log = logger<ClaudeStateEnvironment>()
    }
}
