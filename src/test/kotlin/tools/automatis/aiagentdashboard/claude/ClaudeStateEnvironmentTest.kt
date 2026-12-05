package tools.automatis.aiagentdashboard.claude

import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.plugins.terminal.TerminalProjectOptionsProvider
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import tools.automatis.aiagentdashboard.agy.RealShellTab
import tools.automatis.aiagentdashboard.terminal.LazyTerminalToolWindow
import java.nio.file.Files
import java.nio.file.Path

/**
 * The customizer, as plugin.xml registers it, in a real terminal of the IDE: the shell gets the variable of its own state file and the plugin directory
 * of Claude Code in `CLAUDE_CODE_PLUGIN_DIRS`, after a value that the user already has. A shell that this machine does not have is skipped.
 */
class ClaudeStateEnvironmentTest : BasePlatformTestCase() {
    private lateinit var directory: Path
    private lateinit var home: Path
    private lateinit var seen: Path

    override fun setUp() {
        super.setUp()
        // Closing the tab of a shell that still runs its first command asks whether to terminate it: the test answers yes.
        TestDialogManager.setTestDialog(TestDialog.OK, testRootDisposable)
        directory = Files.createTempDirectory("tmp_claude_state_env")
        home = Files.createDirectory(directory.resolve("home"))
        seen = directory.resolve("seen.txt")
    }

    override fun tearDown() {
        try {
            service<ClaudeHookState>().files.clear()
            directory.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    private inner class HomeCustomizer : ShellExecOptionsCustomizer {
        override fun customizeExecOptions(
            project: Project,
            shellExecOptions: MutableShellExecOptions,
        ) {
            shellExecOptions.setEnvironmentVariable("HOME", home.toString())
        }
    }

    // Starts the shell, which writes the two variables once at its first prompt, and returns the two lines: the state file and the plugin directories.
    private fun variablesOf(
        shellPath: String,
        startFile: String,
        probe: (command: String) -> String,
        userValue: String? = null,
    ): List<String>? {
        if (!Files.isExecutable(Path.of(shellPath))) return null
        val command =
            "printf '%s\\n%s\\n' \"\$${ClaudeHookScript.STATE_VARIABLE}\" \"\$${ClaudeHookScript.PLUGIN_DIRS_VARIABLE}\" > '$seen'"
        Files.writeString(home.resolve(startFile), probe(command))
        // The global start files of zsh on some systems run `compinit`, which takes more than a minute on a CI runner.
        Files.writeString(home.resolve(".zshenv"), "unsetopt GLOBAL_RCS\n")
        val point = ShellExecOptionsCustomizer.EP_NAME.point
        point.registerExtension(HomeCustomizer(), testRootDisposable)
        // What the user already has comes from the settings of the terminal (Environment variables), which the platform applies before any customizer.
        if (userValue != null) {
            val options = TerminalProjectOptionsProvider.getInstance(project)
            val before = options.getEnvData()
            options.setEnvData(EnvironmentVariablesData.create(mapOf(ClaudeHookScript.PLUGIN_DIRS_VARIABLE to userValue), true))
            Disposer.register(testRootDisposable) { options.setEnvData(before) }
        }
        LazyTerminalToolWindow.install(project, testRootDisposable)
        val shell =
            RealShellTab(project) {
                TerminalToolWindowTabsManager
                    .getInstance(project)
                    .createTabBuilder()
                    .shellCommand(listOf(shellPath, "-i"))
                    .processType(TerminalProcessType.SHELL)
                    .requestFocus(false)
                    .deferSessionStartUntilUiShown(false)
                    .createTab()
            }
        try {
            shell.open()
            val deadline = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < deadline && (!Files.exists(seen) || Files.size(seen) == 0L)) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(100)
            }
            return if (Files.exists(seen)) Files.readAllLines(seen) else emptyList()
        } finally {
            shell.close()
        }
    }

    private fun zshProbe(command: String) =
        "__aad_done=0\n__aad_probe() { [ \$__aad_done = 1 ] && return; __aad_done=1; $command }\nprecmd_functions+=(__aad_probe)\n"

    private fun bashProbe(command: String) =
        "__aad_done=0\n__aad_probe() { [ \$__aad_done = 1 ] && return; __aad_done=1; $command; }\n" +
            "PROMPT_COMMAND=\"__aad_probe\${PROMPT_COMMAND:+;\$PROMPT_COMMAND}\"\n"

    private fun pluginDirectory() = service<ClaudeHookState>().pluginDirectory.path.toString()

    private fun assertOurs(
        lines: List<String>?,
        plugins: String,
    ) {
        lines ?: return
        assertEquals(2, lines.size)
        val stateFile = Path.of(lines[0])
        assertEquals(service<ClaudeHookState>().stateDirectory, stateFile.parent)
        assertFalse("the plugin only names the file, the script creates it", Files.exists(stateFile))
        assertEquals(plugins, lines[1])
        assertTrue(Files.isRegularFile(Path.of(pluginDirectory()).resolve("hooks/hooks.json")))
    }

    fun testZshGetsTheStateFileAndThePluginDirectory() {
        assertOurs(variablesOf("/bin/zsh", ".zshrc", ::zshProbe), pluginDirectory())
    }

    fun testBashGetsTheStateFileAndThePluginDirectory() {
        assertOurs(variablesOf("/bin/bash", ".bashrc", ::bashProbe), pluginDirectory())
    }

    fun testAValueThatTheUserHasIsKeptAndTheDirectoryOfThePluginComesAfterIt() {
        val lines = variablesOf("/bin/zsh", ".zshrc", ::zshProbe, userValue = "/user/one:/user/two")

        assertOurs(lines, "/user/one:/user/two:" + pluginDirectory())
    }
}
