package tools.automatis.aiagentdashboard.claude

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

class ClaudeStateFilesTest {
    private lateinit var dir: Path
    private val alive = mutableSetOf<Long>()
    private var now = 1_000_000L
    private lateinit var files: ClaudeStateFiles

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("tmp_claude_state")
        files = ClaudeStateFiles(dir, isAlive = { it in alive }, clock = { now })
    }

    @After
    fun tearDown() {
        dir.toFile().deleteRecursively()
    }

    private fun append(
        name: String,
        vararg lines: String,
        raw: String? = null,
    ) {
        Files.writeString(
            dir.resolve(name),
            raw ?: lines.joinToString("") { "$it\n" },
            StandardOpenOption.CREATE,
            StandardOpenOption.APPEND,
        )
    }

    @Test
    fun aProcessWithoutAStateFileHasNoFailure() {
        files.refresh()

        assertEquals(0, files.failures(10))
    }

    @Test
    fun eachLineOfAProcessIsAFailureOfIt() {
        alive += 10
        append("a", "10 StopFailure")
        files.refresh()
        assertEquals(1, files.failures(10))

        append("a", "10 StopFailure")
        files.refresh()

        assertEquals(2, files.failures(10))
        assertEquals(0, files.failures(11))
    }

    @Test
    fun twoFilesOfTwoTerminalsAreKeptApart() {
        alive += setOf(10, 20)
        append("a", "10 StopFailure")
        append("b", "20 StopFailure", "20 StopFailure")
        files.refresh()

        assertEquals(1, files.failures(10))
        assertEquals(2, files.failures(20))
    }

    @Test
    fun linesThatAreNotInTheFormatAreIgnored() {
        alive += 10
        append("a", "garbage", "10 Stop", "10 StopFailure", "10 StopFailure with text", "")
        files.refresh()

        assertEquals(1, files.failures(10))
    }

    @Test
    fun aLineThatIsNotCompleteYetWaitsForItsEnd() {
        alive += 10
        append("a", raw = "10 StopFailure\n10 StopFa")
        files.refresh()
        assertEquals(1, files.failures(10))

        append("a", raw = "ilure\n")
        files.refresh()

        assertEquals(2, files.failures(10))
    }

    @Test
    fun twoClaudeProcessesOfTheSameShellAreKeptApart() {
        alive += setOf(10, 11)
        append("a", "10 StopFailure", "10 StopFailure")
        files.refresh()

        // A second Claude Code of the environment of the shell, for example `claude -p` that an agent starts, fails and ends.
        append("a", "11 StopFailure")
        files.refresh()
        assertEquals(2, files.failures(10))
        assertEquals(1, files.failures(11))

        append("a", "10 StopFailure")
        files.refresh()
        assertEquals(3, files.failures(10))
        assertEquals(1, files.failures(11))
    }

    @Test
    fun aFileIsKeptWhileAnyOfItsProcessesRuns() {
        alive += 10
        append("a", "10 StopFailure", "11 StopFailure")
        files.refresh()

        now += 120_000
        files.refresh()

        assertTrue(Files.exists(dir.resolve("a")))
        assertEquals(1, files.failures(10))
    }

    @Test
    fun theProcessesThatAFileRemembersAreBounded() {
        (1L..200L).forEach { alive += it }
        append("a", *(1L..200L).map { "$it StopFailure" }.toTypedArray())
        files.refresh()

        assertEquals(1, files.failures(200))
        assertEquals(0, files.failures(1))
    }

    @Test
    fun aFileThatShrankIsReadFromTheStart() {
        alive += 10
        append("a", "10 StopFailure", "10 StopFailure", "10 StopFailure")
        files.refresh()
        Files.writeString(dir.resolve("a"), "10 StopFailure\n")

        files.refresh()

        assertEquals(1, files.failures(10))
    }

    @Test
    fun aFileOfAProcessThatEndedIsDeletedAfterAWhile() {
        alive += 10
        append("a", "10 StopFailure")
        files.refresh()
        alive -= 10

        now += 1_000
        files.refresh()
        assertTrue(Files.exists(dir.resolve("a")))

        now += 120_000
        files.refresh()

        assertFalse(Files.exists(dir.resolve("a")))
        assertEquals(0, files.failures(10))
    }

    @Test
    fun clearDeletesTheFilesOfAnEarlierRun() {
        alive += 10
        append("a", "10 StopFailure")
        files.refresh()

        files.clear()

        assertFalse(Files.exists(dir.resolve("a")))
        assertEquals(0, files.failures(10))
    }
}
