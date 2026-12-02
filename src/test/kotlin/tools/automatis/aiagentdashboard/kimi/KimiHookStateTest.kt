package tools.automatis.aiagentdashboard.kimi

import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.agent.TitleSignal
import java.nio.file.Files

/**
 * The state files of the IDE. That the customizer of the terminal environment hands such a path to a real shell session of the IDE, which
 * then sees the variable, was shown with a terminal tab of the IDE in a throwaway test (processType SHELL; the shell wrote the variable to
 * a file). A test of that kind leaves tabs in the terminal service of the shared test project, which other tests would see, so it is not kept.
 */
class KimiHookStateTest : BasePlatformTestCase() {
    fun testEachShellGetsAFileOfItsOwnInTheOneDirectoryOfTheIde() {
        val state = service<KimiHookState>()

        val first = state.newStateFile()!!
        val second = state.newStateFile()!!

        assertFalse(first == second)
        assertEquals(first.parent, second.parent)
        assertTrue(Files.isDirectory(first.parent))
        assertFalse(Files.exists(first))
    }

    fun testTheReaderSeesTheFileThatTheScriptWritesToAPathOfTheService() {
        withKimiHome(scriptInPlace = true) {
            val state = service<KimiHookState>()
            val file = state.newStateFile()!!
            val pid = ProcessHandle.current().pid()
            Files.writeString(file, "$pid TurnStarted 3 -\n")
            try {
                state.files.refresh()

                assertEquals(TitleSignal.WORKING, state.files.signalOf(pid))
            } finally {
                Files.deleteIfExists(file)
            }
        }
    }

    fun testTheReaderSeesNothingWhileTheHookScriptIsNotInTheHomeOfKimiCode() {
        withKimiHome(scriptInPlace = false) {
            val state = service<KimiHookState>()
            val file = state.newStateFile()!!
            val pid = ProcessHandle.current().pid()
            Files.writeString(file, "$pid TurnStarted 3 -\n$pid PreToolUse 3 AskUserQuestion\n")
            try {
                state.files.refresh()

                assertNull(state.files.signalOf(pid))
            } finally {
                Files.deleteIfExists(file)
            }
        }
    }

    // Runs [test] with a home of Kimi Code of its own, which has the hook script or not, and puts the old one back.
    private fun withKimiHome(
        scriptInPlace: Boolean,
        test: () -> Unit,
    ) {
        val home = Files.createTempDirectory("tmp_kimi_home")
        val before = System.getProperty(KimiHookInstaller.HOME_PROPERTY)
        if (scriptInPlace) {
            val script = home.resolve(KimiHookInstaller.SCRIPT_DIRECTORY).resolve(KimiHookInstaller.SCRIPT)
            Files.createDirectories(script.parent)
            Files.writeString(script, "#!/bin/sh\n")
        }
        System.setProperty(KimiHookInstaller.HOME_PROPERTY, home.toString())
        try {
            test()
        } finally {
            if (before ==
                null
            ) {
                System.clearProperty(KimiHookInstaller.HOME_PROPERTY)
            } else {
                System.setProperty(KimiHookInstaller.HOME_PROPERTY, before)
            }
            home.toFile().deleteRecursively()
        }
    }
}
