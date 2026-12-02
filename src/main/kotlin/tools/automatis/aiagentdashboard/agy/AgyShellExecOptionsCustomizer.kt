package tools.automatis.aiagentdashboard.agy

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.platform.eel.provider.LocalEelDescriptor
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer
import java.nio.file.Path

/**
 * Lets the zsh, bash and fish of an IDE terminal source a script of the plugin when they start, so that the command `agy` reports the
 * state of Antigravity CLI in the terminal title. The script is sourced after the files of the user and defines the function `agy`
 * only when the program exists and the name is free. The IDE sources one script for a terminal, so when another plugin has asked for one
 * already, the terminal is left to it. No file of the user is changed, and a terminal of another shell, a remote or
 * container shell, or an IDE without the integration of the shell starts as it did before.
 */
internal class AgyShellExecOptionsCustomizer : ShellExecOptionsCustomizer {
    // The directory of the plugin in the system directory of this IDE: the files are copies that the plugin keeps current.
    private val integration = AgyShellIntegration(directory(), SystemInfo.isWindows)

    override fun customizeExecOptions(
        project: Project,
        shellExecOptions: MutableShellExecOptions,
    ) {
        try {
            val configurer = shellExecOptions.shellIntegrationConfigurer ?: return
            // The IDE sources one script only: it keeps the name of it in this variable, and a second script would replace the first.
            // A script that another plugin asked for, for example to activate a virtual environment, is not ours to replace.
            if (SOURCED_SCRIPT in shellExecOptions.envs) return
            val local = shellExecOptions.eelDescriptor == LocalEelDescriptor
            val script = integration.scriptFor(configurer.shellName.value, local) ?: return
            configurer.sourceShellScriptAtShellStartup(script)
        } catch (e: Exception) {
            // The terminal must start whatever happens here.
            log.warn("Antigravity CLI is not set up in this terminal", e)
        }
    }

    internal companion object {
        /** The directory of the plugin for the files of Antigravity CLI, in the system directory of this IDE. */
        fun directory(): Path = PathManager.getSystemDir().resolve("ai-agent-dashboard").resolve("agy")

        private val log = logger<AgyShellExecOptionsCustomizer>()
        private const val SOURCED_SCRIPT = "JEDITERM_SOURCE"
    }
}
