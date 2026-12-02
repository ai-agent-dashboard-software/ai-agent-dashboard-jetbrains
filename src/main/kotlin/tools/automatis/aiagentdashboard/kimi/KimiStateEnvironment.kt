package tools.automatis.aiagentdashboard.kimi

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer

/**
 * Gives the shell of each terminal that the IDE starts the variable [KimiHookScript.STATE_VARIABLE], with the path of a state file that no
 * other shell has. The programs of the shell inherit it, so the hook script of Kimi Code, which the plugin added on request, writes the
 * events of the Kimi Code of this terminal to this file, and to no other. A Kimi Code that runs outside the IDE terminals has no such
 * variable, and its hook script does nothing. The variable names a path only; nothing is created until the script writes.
 */
internal class KimiStateEnvironment : ShellExecOptionsCustomizer {
    override fun customizeExecOptions(
        project: Project,
        shellExecOptions: MutableShellExecOptions,
    ) {
        if (System.getProperty("os.name").startsWith("Windows")) return
        val file = service<KimiHookState>().newStateFile() ?: return
        shellExecOptions.setEnvironmentVariable(KimiHookScript.STATE_VARIABLE, file.toString())
    }
}
