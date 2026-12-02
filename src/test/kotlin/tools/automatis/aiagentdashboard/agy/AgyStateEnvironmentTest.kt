package tools.automatis.aiagentdashboard.agy

import com.intellij.openapi.components.service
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
 * The customizer, as plugin.xml registers it, in a real terminal of the IDE: the shell gets the variable of the state file, a hook script that
 * the shell runs (as Antigravity runs it) writes the question of the tool call to that file, and the reader of the plugin sees the shell as
 * the process that asks. A shell that this machine does not have is skipped.
 */
class AgyStateEnvironmentTest : BasePlatformTestCase() {
    private lateinit var directory: Path
    private lateinit var home: Path
    private lateinit var shellPidFile: Path

    override fun setUp() {
        super.setUp()
        // Closing the tab of a shell that still runs its first command asks whether to terminate it: the test answers yes.
        TestDialogManager.setTestDialog(TestDialog.OK, testRootDisposable)
        directory = Files.createTempDirectory("tmp_agy_state_env")
        home = Files.createDirectory(directory.resolve("home"))
        shellPidFile = directory.resolve("shell-pid.txt")
    }

    override fun tearDown() {
        try {
            service<AgyHookState>().files.clear()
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

    // Starts the shell, which runs `command` once at its first prompt, and waits for the file that the command writes last: the id of the shell.
    private fun shellPidOf(
        shellPath: String,
        startFile: String,
        probe: (command: String) -> String,
    ): Long? {
        if (!Files.isExecutable(Path.of(shellPath))) return null
        val script = Files.writeString(directory.resolve("state-hook.sh"), AgyHookScript.text)
        val command =
            "printf '%s' '{\"toolCall\":{\"id\":\"t9\",\"name\":\"ask_question\"}}' | /bin/sh '$script' pre > /dev/null; " +
                "echo \$\$ > '$shellPidFile'"
        Files.writeString(home.resolve(startFile), probe(command))
        // The global start files of zsh on some systems run `compinit`, which takes more than a minute on a CI runner.
        Files.writeString(home.resolve(".zshenv"), "unsetopt GLOBAL_RCS\n")
        ShellExecOptionsCustomizer.EP_NAME.point.registerExtension(HomeCustomizer(), testRootDisposable)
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
            while (System.currentTimeMillis() < deadline && (!Files.exists(shellPidFile) || Files.size(shellPidFile) == 0L)) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(100)
            }
            return if (Files.exists(shellPidFile)) Files.readString(shellPidFile).trim().toLongOrNull() else null
        } finally {
            shell.close()
        }
    }

    private fun zshProbe(command: String) =
        "__aad_done=0\n__aad_probe() { [ \$__aad_done = 1 ] && return; __aad_done=1; $command }\nprecmd_functions+=(__aad_probe)\n"

    private fun bashProbe(command: String) =
        "__aad_done=0\n__aad_probe() { [ \$__aad_done = 1 ] && return; __aad_done=1; $command; }\n" +
            "PROMPT_COMMAND=\"__aad_probe\${PROMPT_COMMAND:+;\$PROMPT_COMMAND}\"\n"

    private fun assertTheShellAsks(shellPid: Long?) {
        shellPid ?: return
        val files = service<AgyHookState>().files

        files.refresh()

        assertTrue("the shell of the terminal is a process of the line that the hook wrote", files.isAsking(shellPid))
        assertFalse(files.isAsking(shellPid + 1_000_000))
    }

    fun testAHookThatZshRunsWritesToTheStateFileOfItsTerminal() = assertTheShellAsks(shellPidOf("/bin/zsh", ".zshrc", ::zshProbe))

    fun testAHookThatBashRunsWritesToTheStateFileOfItsTerminal() = assertTheShellAsks(shellPidOf("/bin/bash", ".bashrc", ::bashProbe))
}
