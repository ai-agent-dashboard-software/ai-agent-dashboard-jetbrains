package tools.automatis.aiagentdashboard.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/** The one search for the program of an agent: the directories of the path first, then the usual places. */
class ProgramSearchTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val root: Path get() = folder.root.toPath()

    private fun program(
        directory: Path,
        name: String,
        executable: Boolean = true,
    ): Path {
        Files.createDirectories(directory)
        val file = Files.writeString(directory.resolve(name), "#!/bin/sh\n")
        file.toFile().setExecutable(executable)
        return file
    }

    @Test
    fun theProgramIsFoundOnThePathAndInTheUsualPlacesAndNotWhenItIsNotExecutable() {
        val home = root.resolve("home")
        val other = Files.createDirectories(root.resolve("other"))
        assertNull(ProgramSearch.find("agy", listOf(other.toString()), home.toString(), system = emptyList(), windows = false))

        program(home.resolve(".local/bin"), "agy", executable = false)
        assertNull(
            "a file that is not executable is no program",
            ProgramSearch.find("agy", listOf(other.toString()), home.toString(), system = emptyList(), windows = false),
        )
        val local = program(home.resolve(".local/bin"), "agy")
        assertEquals(local, ProgramSearch.find("agy", listOf(other.toString()), home.toString(), system = emptyList(), windows = false))

        val first = program(other, "agy")
        assertEquals(
            "the path comes first",
            first,
            ProgramSearch.find("agy", listOf("", other.toString()), home.toString(), system = emptyList(), windows = false),
        )
    }

    @Test
    fun theInstallFoldersOfTheAgentsAreSearchedUnderTheHome() {
        val home = root.resolve("home")
        val kimi = program(home.resolve(".kimi-code/bin"), "kimi")
        val grok = program(home.resolve(".grok/bin"), "grok")

        assertEquals(kimi, ProgramSearch.find("kimi", emptyList(), home.toString(), system = emptyList(), windows = false))
        assertEquals(grok, ProgramSearch.find("grok", emptyList(), home.toString(), system = emptyList(), windows = false))
        assertNull(ProgramSearch.find("codex", emptyList(), home.toString(), system = emptyList(), windows = false))
    }

    @Test
    fun theSystemPlacesComeLast() {
        val system = Files.createDirectories(root.resolve("system"))
        val other = Files.createDirectories(root.resolve("other"))
        val inSystem = program(system, "codex")

        assertEquals(
            inSystem,
            ProgramSearch.find("codex", listOf(other.toString()), null, system = listOf(system.toString()), windows = false),
        )
    }

    @Test
    fun aDirectoryNamedLikeTheProgramIsNoProgram() {
        val other = Files.createDirectories(root.resolve("other"))
        Files.createDirectories(other.resolve("claude"))

        assertNull(ProgramSearch.find("claude", listOf(other.toString()), null, system = emptyList(), windows = false))
    }

    @Test
    fun anEntryThatIsNotAValidPathIsSkipped() {
        val other = Files.createDirectories(root.resolve("other"))
        val file = program(other, "claude")

        assertEquals(
            file,
            ProgramSearch.find("claude", listOf("bad\u0000entry", other.toString()), null, system = emptyList(), windows = false),
        )
    }

    @Test
    fun onWindowsTheExtensionsOfProgramsAreTried() {
        val other = Files.createDirectories(root.resolve("other"))
        val shim = program(other, "gemini.cmd")

        assertEquals(shim, ProgramSearch.find("gemini", listOf(other.toString()), null, system = emptyList(), windows = true))
        assertNull(ProgramSearch.find("gemini", listOf(other.toString()), null, system = emptyList(), windows = false))
    }
}
