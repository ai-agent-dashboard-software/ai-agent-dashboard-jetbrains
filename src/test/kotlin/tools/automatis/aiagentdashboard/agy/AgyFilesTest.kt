package tools.automatis.aiagentdashboard.agy

import com.google.gson.JsonParser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

/** The directory of the plugin that holds the files for Antigravity CLI. */
class AgyFilesTest {
    private lateinit var root: Path

    @Before
    fun setUp() {
        root = Files.createTempDirectory("tmp_agy_files")
    }

    @After
    fun tearDown() {
        root.toFile().deleteRecursively()
    }

    private fun write(directory: Path = root.resolve("agy")): AgyFiles? = AgyFiles.write(directory)

    @Test
    fun theDirectoryHoldsTheTitleScriptTheSettingsAndTheScriptsOfTheShells() {
        val files = write()!!

        assertEquals(AgyScripts.TITLE, Files.readString(files.titleScript))
        assertEquals(AgyScripts.posixWrapper(files.settings), Files.readString(files.posixScript))
        assertEquals(AgyScripts.fishWrapper(files.settings), Files.readString(files.fishScript))
        assertEquals(
            setOf("title.sh", "settings.json", "agy.sh", "agy.fish"),
            Files.list(files.settings.parent).use { stream -> stream.map { it.fileName.toString() }.toList().toSet() },
        )
    }

    @Test
    fun theSettingsHaveOnlyTheTitleCommand() {
        val files = write()!!

        val json = JsonParser.parseString(Files.readString(files.settings)).asJsonObject
        assertEquals(setOf("title"), json.keySet())
        val title = json.getAsJsonObject("title")
        assertEquals(setOf("type", "command"), title.keySet())
        assertEquals("command", title.get("type").asString)
        assertEquals("/bin/sh '${files.titleScript}'", title.get("command").asString)
    }

    @Test
    fun aPathWithAQuoteASpaceAndABackslashIsKeptInTheSettingsAndInTheCommand() {
        val files = write(root.resolve("it's a \"dir\"\\x"))!!

        val command =
            JsonParser
                .parseString(Files.readString(files.settings))
                .asJsonObject
                .getAsJsonObject("title")
                .get("command")
                .asString
        assertEquals("/bin/sh '" + files.titleScript.toString().replace("'", "'\\''") + "'", command)
    }

    @Test
    fun theTitleScriptCanBeRunByTheCommandOfTheSettings() {
        val files = write(root.resolve("a dir"))!!
        val command =
            JsonParser
                .parseString(Files.readString(files.settings))
                .asJsonObject
                .getAsJsonObject("title")
                .get("command")
                .asString

        val process = ProcessBuilder("/bin/sh", "-c", command).start()
        process.outputStream.use { it.write("{\"agent_state\":\"working\"}".toByteArray()) }

        assertEquals(
            tools.automatis.aiagentdashboard.agent.AgyTitles.WORKING + "\n",
            process.inputStream.readAllBytes().toString(Charsets.UTF_8),
        )
    }

    @Test
    fun aFileThatIsUpToDateIsNotWrittenAgain() {
        val files = write()!!
        val old = FileTime.fromMillis(1_000_000_000_000L)
        listOf(files.titleScript, files.settings, files.posixScript, files.fishScript).forEach { Files.setLastModifiedTime(it, old) }

        write()

        listOf(files.titleScript, files.settings, files.posixScript, files.fishScript).forEach {
            assertEquals(it.toString(), old, Files.getLastModifiedTime(it))
        }
    }

    @Test
    fun aFileThatIsOutOfDateIsReplacedAndAMissingOneIsMade() {
        val files = write()!!
        Files.writeString(files.titleScript, "old")
        Files.delete(files.fishScript)

        write()

        assertEquals(AgyScripts.TITLE, Files.readString(files.titleScript))
        assertTrue(Files.exists(files.fishScript))
    }

    @Test
    fun noTemporaryFileStaysInTheDirectory() {
        val files = write()!!
        Files.writeString(files.titleScript, "old")
        write()

        val names = Files.list(files.settings.parent).use { stream -> stream.map { it.fileName.toString() }.toList() }
        assertFalse(names.toString(), names.any { it.endsWith(".part") })
    }

    @Test
    fun aDirectoryThatCannotBeMadeGivesNoFilesAndNoFailure() {
        val blocker = root.resolve("blocker")
        Files.writeString(blocker, "a file where the directory should be")

        assertNull(AgyFiles.write(blocker.resolve("agy")))
    }
}
