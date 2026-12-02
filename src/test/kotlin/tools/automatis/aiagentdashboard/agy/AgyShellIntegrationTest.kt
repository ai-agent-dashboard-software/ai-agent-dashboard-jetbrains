package tools.automatis.aiagentdashboard.agy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/** Which script of the plugin the shell of an IDE terminal sources, if any. */
class AgyShellIntegrationTest {
    private lateinit var root: Path
    private lateinit var directory: Path

    @Before
    fun setUp() {
        root = Files.createTempDirectory("tmp_agy_integration")
        directory = root.resolve("agy")
    }

    @After
    fun tearDown() {
        root.toFile().deleteRecursively()
    }

    private fun scriptFor(
        shell: String?,
        local: Boolean = true,
        windows: Boolean = false,
    ): Path? = AgyShellIntegration(directory, windows).scriptFor(shell, local)

    @Test
    fun zshAndBashSourceTheScriptOfThePosixShells() {
        assertEquals(directory.resolve("agy.sh"), scriptFor("zsh"))
        assertEquals(directory.resolve("agy.sh"), scriptFor("bash"))
    }

    @Test
    fun fishSourcesTheScriptOfFish() {
        assertEquals(directory.resolve("agy.fish"), scriptFor("fish"))
    }

    @Test
    fun theFilesAreWrittenBeforeTheShellStarts() {
        scriptFor("zsh")

        for (name in listOf("agy.sh", "agy.fish", "settings.json", "title.sh")) {
            assertTrue(name, Files.isRegularFile(directory.resolve(name)))
        }
    }

    @Test
    fun anotherShellGetsNothingAndNoFileIsWritten() {
        for (shell in listOf("pwsh", "powershell", "sh", "nu", "cmd", "dash", "ksh", "", null)) {
            assertNull(shell, scriptFor(shell))
        }

        assertFalse(Files.exists(directory))
    }

    @Test
    fun aShellThatIsNotOnThisMachineGetsNothing() {
        assertNull(scriptFor("zsh", local = false))
        assertFalse(Files.exists(directory))
    }

    @Test
    fun windowsGetsNothing() {
        assertNull(scriptFor("bash", windows = true))
        assertFalse(Files.exists(directory))
    }

    @Test
    fun whenTheFilesCannotBeWrittenTheShellStartsAsBefore() {
        Files.writeString(directory, "a file where the directory should be")

        assertNull(scriptFor("zsh"))
    }
}
