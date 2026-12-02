package tools.automatis.aiagentdashboard.agy

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer
import tools.automatis.aiagentdashboard.hooks.HookStateDirectory
import java.nio.file.Path

/**
 * The state files of Antigravity for this IDE: the directory that the hook script writes to and the reader of its files. The directory is in
 * the system directory of the IDE, only the user can use it, and it is cleared when the service is made, which is once for each run of the IDE.
 */
@Service(Service.Level.APP)
internal class AgyHookState {
    private val directory = HookStateDirectory(PathManager.getSystemDir().resolve("ai-agent-dashboard").resolve("agy-state"))

    /** The reader of the files, for the terminal trackers of all projects. */
    val files = AgyStateFiles(directory.path)

    init {
        files.clear()
    }

    /** The path of a state file that is new, which the IDE gives to one terminal shell; see [HookStateDirectory.newStateFile]. */
    fun newStateFile(): Path? = directory.newStateFile()
}

/**
 * Gives the shell of each terminal that the IDE starts the variable [AgyHookScript.STATE_VARIABLE], with the path of a state file that no
 * other shell has. The programs of the shell inherit it, so the hook script of Antigravity, which the plugin installed on request, writes the
 * questions of the Antigravity of this terminal to this file, and to no other. An Antigravity that runs outside the IDE terminals has no such
 * variable, and its hook script does nothing. The variable names a path only; nothing is created until the script writes.
 */
internal class AgyStateEnvironment : ShellExecOptionsCustomizer {
    override fun customizeExecOptions(
        project: Project,
        shellExecOptions: MutableShellExecOptions,
    ) {
        if (System.getProperty("os.name").startsWith("Windows")) return
        val file = service<AgyHookState>().newStateFile() ?: return
        shellExecOptions.setEnvironmentVariable(AgyHookScript.STATE_VARIABLE, file.toString())
    }
}
