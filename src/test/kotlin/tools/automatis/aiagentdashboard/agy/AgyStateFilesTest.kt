package tools.automatis.aiagentdashboard.agy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

class AgyStateFilesTest {
    private lateinit var dir: Path
    private var now = 1_000_000L
    private lateinit var files: AgyStateFiles
    private var seen = 0L

    // Reads the files, and tells whether what a reader sees changed since the last call: the version that the files give went up.
    private fun refresh(): Boolean {
        val version = files.refresh()
        return (version != seen).also { seen = version }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("tmp_agy_state")
        files = AgyStateFiles(dir) { now }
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
    fun withoutFilesNothingAsks() {
        assertFalse(refresh())
        assertFalse(files.isAsking(10))
    }

    @Test
    fun aQuestionIsAsksOfTheProcessesOfTheLine() {
        append("a", "11,10,9 PreToolUse t1 1")

        assertTrue(refresh())

        assertTrue(files.isAsking(10))
        assertTrue(files.isAsking(9))
        assertFalse(files.isAsking(12))
    }

    @Test
    fun theAnswerEndsTheQuestionAndAChangeIsSeenOnBothEdges() {
        append("a", "10 PreToolUse t1 1")
        assertTrue(refresh())

        append("a", "10 PostToolUse t1 2")

        assertTrue(refresh())
        assertFalse(files.isAsking(10))
    }

    @Test
    fun aLineThatDoesNotChangeWhatIsAskedIsNoChange() {
        append("a", "10 PostToolUse t1 2", "garbage")

        assertFalse(refresh())
    }

    @Test
    fun twoFilesOfTwoTerminalsAreKeptApart() {
        append("a", "10 PreToolUse t1 1")
        append("b", "20 PreToolUse t2 1", "20 PostToolUse t2 2")
        refresh()

        assertTrue(files.isAsking(10))
        assertFalse(files.isAsking(20))
    }

    @Test
    fun aLineThatIsNotCompleteYetWaitsForItsEnd() {
        append("a", raw = "10 PreToolUse t1")
        assertFalse(refresh())

        append("a", raw = " 1\n")

        assertTrue(refresh())
        assertTrue(files.isAsking(10))
    }

    @Test
    fun aFileThatIsReplacedByAShorterOneStartsFromNothing() {
        append("a", "10 PreToolUse t1 1", "10 PreToolUse t2 1")
        refresh()

        Files.writeString(dir.resolve("a"), "10 PostToolUse x 1\n")

        assertTrue(refresh())
        assertFalse(files.isAsking(10))
    }

    @Test
    fun clearOfAProcessEndsItsQuestionsForTheNextReader() {
        append("a", "10 PreToolUse t1 1")
        refresh()

        files.clear(10)

        assertFalse(files.isAsking(10))
    }

    @Test
    fun aFileWithoutOpenQuestionsGoesTenMinutesAfterItsLastChangeAndAFileWithOneStays() {
        append("quiet", "10 PreToolUse t1 1", "10 PostToolUse t1 2")
        append("asking", "20 PreToolUse t2 1")
        refresh()

        now += 9 * 60_000
        refresh()
        assertTrue(Files.exists(dir.resolve("quiet")))

        now += 2 * 60_000
        refresh()

        assertFalse(Files.exists(dir.resolve("quiet")))
        assertTrue(Files.exists(dir.resolve("asking")))
        assertTrue(files.isAsking(20))
    }

    @Test
    fun clearOfTheDirectoryDeletesEveryFile() {
        append("a", "10 PreToolUse t1 1")
        refresh()

        files.clear()

        assertFalse(Files.exists(dir.resolve("a")))
        refresh()
        assertFalse(files.isAsking(10))
    }

    @Test
    fun aLinkIsNeverFollowed() {
        val outside = Files.createTempFile("tmp_agy_outside", "")
        try {
            Files.writeString(outside, "10 PreToolUse t1 1\n")
            Files.createSymbolicLink(dir.resolve("link"), outside)

            refresh()

            assertFalse(files.isAsking(10))
        } finally {
            Files.deleteIfExists(outside)
        }
    }
}
