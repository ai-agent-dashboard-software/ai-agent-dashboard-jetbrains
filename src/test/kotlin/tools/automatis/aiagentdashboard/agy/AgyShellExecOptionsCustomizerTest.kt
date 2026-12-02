package tools.automatis.aiagentdashboard.agy

import com.intellij.openapi.extensions.LoadingOrder
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import tools.automatis.aiagentdashboard.terminal.LazyTerminalToolWindow
import java.nio.file.Files
import java.nio.file.Path

/**
 * The customizer, as plugin.xml registers it, in a real terminal of the IDE: a shell starts, sources the script of the plugin, and `agy` then runs the program
 * with the settings file of the plugin. A fake `agy` writes the arguments that it gets. A shell that this machine does not have is skipped.
 */
class AgyShellExecOptionsCustomizerTest : BasePlatformTestCase() {
    private lateinit var directory: Path
    private lateinit var binDirectory: Path
    private lateinit var arguments: Path
    private lateinit var home: Path

    override fun setUp() {
        super.setUp()
        // Closing the tab of a shell that still runs its first command asks whether to terminate it: the test answers yes.
        TestDialogManager.setTestDialog(TestDialog.OK, testRootDisposable)
        directory = Files.createTempDirectory("tmp_agy_terminal")
        binDirectory = Files.createDirectory(directory.resolve("bin"))
        home = Files.createDirectory(directory.resolve("home"))
        arguments = directory.resolve("arguments.txt")
        val fake = binDirectory.resolve("agy")
        Files.writeString(fake, "#!/bin/sh\nprintf '%s\\n' \"\$@\" > '$arguments'\n")
        fake.toFile().setExecutable(true)
    }

    override fun tearDown() {
        try {
            directory.toFile().deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    // The environment of the terminal: a home directory that holds a start file of the shell, which runs `agy hello` once at the first
    // prompt, that is after the script of the plugin has been sourced; and a path that finds the fake `agy`.
    private inner class EnvironmentCustomizer : ShellExecOptionsCustomizer {
        override fun customizeExecOptions(
            project: Project,
            shellExecOptions: MutableShellExecOptions,
        ) {
            shellExecOptions.setEnvironmentVariable("HOME", home.toString())
            // Not prependEntryToPATH: newer platform versions apply that entry only after the script of the plugin has been sourced.
            shellExecOptions.setEnvironmentVariable("PATH", "$binDirectory:" + System.getenv("PATH").orEmpty())
        }
    }

    // Sources a script of its own, as another plugin does, for example one that activates a virtual environment.
    private inner class OtherPluginCustomizer(
        private val script: Path,
    ) : ShellExecOptionsCustomizer {
        override fun customizeExecOptions(
            project: Project,
            shellExecOptions: MutableShellExecOptions,
        ) {
            shellExecOptions.shellIntegrationConfigurer?.sourceShellScriptAtShellStartup(script)
        }
    }

    private fun runIn(
        shellPath: String,
        startFile: String,
        probe: String,
        otherPluginFirst: Boolean = false,
    ): List<String>? {
        if (!Files.isExecutable(Path.of(shellPath))) return null
        Files.writeString(home.resolve(startFile), probe)
        // The global start files of zsh on some systems run `compinit`, which takes more than a minute on a CI runner. The `.zshenv` of
        // the user is read before them, and this option skips them.
        Files.writeString(home.resolve(".zshenv"), "unsetopt GLOBAL_RCS\n")
        val point = ShellExecOptionsCustomizer.EP_NAME.point
        point.registerExtension(EnvironmentCustomizer(), testRootDisposable)
        if (otherPluginFirst) {
            val other = Files.writeString(directory.resolve("other.sh"), "echo other > '${directory.resolve("other.txt")}'\n")
            point.registerExtension(OtherPluginCustomizer(other), LoadingOrder.FIRST, testRootDisposable)
        }
        LazyTerminalToolWindow.install(project, testRootDisposable)
        // NON_SHELL processes do not get the shell integration, and on some platform versions leak an editor.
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
            while (System.currentTimeMillis() < deadline && (!Files.exists(arguments) || Files.size(arguments) == 0L)) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(100)
            }
            return if (Files.exists(arguments)) Files.readAllLines(arguments) else emptyList()
        } finally {
            shell.close()
        }
    }

    // A function that runs `agy hello` once, at the first prompt of the shell, and is hooked into the prompt.
    private val zshProbe =
        "__aad_done=0\n" +
            "__aad_probe() { [ \$__aad_done = 1 ] && return; __aad_done=1; agy hello }\n" +
            "precmd_functions+=(__aad_probe)\n"
    private val bashProbe =
        "__aad_done=0\n" +
            "__aad_probe() { [ \$__aad_done = 1 ] && return; __aad_done=1; agy hello; }\n" +
            "PROMPT_COMMAND=\"__aad_probe\${PROMPT_COMMAND:+;\$PROMPT_COMMAND}\"\n"

    private fun expected() = listOf("--settings", AgyShellExecOptionsCustomizer.directory().resolve("settings.json").toString(), "hello")

    fun testZshRunsAgyWithTheSettingsOfThePlugin() {
        val received = runIn("/bin/zsh", ".zshrc", zshProbe) ?: return
        assertEquals(expected(), received)
    }

    fun testZshOfAnotherPluginThatSourcesAScriptKeepsItAndGetsNoSettingsOfOurs() {
        val received = runIn("/bin/zsh", ".zshrc", zshProbe, otherPluginFirst = true) ?: return
        assertEquals(listOf("hello"), received)
        assertTrue(Files.exists(directory.resolve("other.txt")))
    }

    fun testBashRunsAgyWithTheSettingsOfThePlugin() {
        val received = runIn("/bin/bash", ".bashrc", bashProbe) ?: return
        assertEquals(expected(), received)
    }
}
