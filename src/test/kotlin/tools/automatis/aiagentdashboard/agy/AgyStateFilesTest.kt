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

    @Test
    fun withoutFilesNothingFailed() {
        refresh()

        assertEquals(0, files.failures(10))
    }

    @Test
    fun aFailedTurnCountsForEveryProcessOfTheLineAndOnlyForThose() {
        append("a", "11,10,9 StopFailure - 1")

        assertTrue(refresh())

        assertEquals(1, files.failures(10))
        assertEquals(1, files.failures(9))
        assertEquals(0, files.failures(12))
    }

    @Test
    fun everyFailedTurnCountsAndAChangeOfTheCountIsAChange() {
        append("a", "10 StopFailure - 1")
        assertTrue(refresh())

        append("a", "10 StopFailure - 2")

        assertTrue(refresh())
        assertEquals(2, files.failures(10))
        assertFalse(refresh())
    }

    @Test
    fun theFailuresOfTwoFilesAreKeptApart() {
        append("a", "10 StopFailure - 1")
        append("b", "20 StopFailure - 1", "20 StopFailure - 2")
        refresh()

        assertEquals(1, files.failures(10))
        assertEquals(2, files.failures(20))
    }

    @Test
    fun aFailedTurnIsNoQuestionAndNoQuestionIsAFailedTurn() {
        append("a", "10 PreToolUse t1 1", "10 StopFailure - 2", "20 PreToolUse t2 1", "20 PostToolUse t2 2")
        refresh()

        assertTrue(files.isAsking(10))
        assertEquals(0, files.failures(20))
        assertFalse(files.isAsking(20))
        assertEquals(1, files.failures(10))
    }

    @Test
    fun aFileThatAnOlderScriptWroteIsReadAsBefore() {
        append("a", "10 PreToolUse t1 1", "10 PostToolUse t1 2", "11 PreToolUse t2 3")

        refresh()

        assertFalse(files.isAsking(10))
        assertTrue(files.isAsking(11))
        assertEquals(0, files.failures(10))
    }

    @Test
    fun aFailedTurnDoesNotKeepAFileFromTheCleaningWhenNothingIsOpen() {
        append("a", "10 StopFailure - 1")
        refresh()

        now += 11 * 60_000
        refresh()

        assertFalse(Files.exists(dir.resolve("a")))
        assertEquals("the count goes with the file", 0, files.failures(10))
    }

    @Test
    fun aFileThatIsReplacedByAShorterOneForgetsItsFailures() {
        append("a", "10 StopFailure - 1", "10 StopFailure - 2")
        refresh()

        Files.writeString(dir.resolve("a"), "10 PostToolUse x 1\n")

        assertTrue(refresh())
        assertEquals(0, files.failures(10))
    }

    @Test
    fun theFailuresOfTheOldestProcessesAreForgottenAfterTheLimit() {
        append("a", *(1L..100L).map { "$it StopFailure - 1" }.toTypedArray())

        refresh()

        assertEquals(0, files.failures(1))
        assertEquals(1, files.failures(100))
    }

    private val one = "c013292f-9053-4790-8310-accb0583f22f"
    private val two = "e4d6cdf2-ba54-4049-a34b-c30e02002614"

    private fun process(
        pid: Long,
        startedAt: Long = 0,
    ) = tools.automatis.aiagentdashboard.harness
        .ProcessId(pid, java.time.Instant.ofEpochSecond(startedAt))

    @Test
    fun theConversationThatAProcessReportedIsTheOneItRuns() {
        append("a", "11,10 Conversation $one 1764000100")

        assertTrue(refresh())

        assertEquals(one, files.conversation(process(10, 1764000000)))
        assertEquals("the shell above it reported nothing of its own", null, files.conversation(process(12, 1764000000)))
    }

    @Test
    fun theLastLineOfAProcessWinsAndASwitchBackIsASwitch() {
        append("a", "10 Conversation $one 1764000100", "10 Conversation $two 1764000200", "10 Conversation $one 1764000300")
        refresh()

        assertEquals(one, files.conversation(process(10, 1764000000)))
    }

    @Test
    fun twoTerminalsOfOneFolderKeepTheirConversationsApart() {
        append("a", "10 Conversation $one 1764000100")
        append("b", "20 Conversation $two 1764000100")
        refresh()

        assertEquals(one, files.conversation(process(10, 1764000000)))
        assertEquals(two, files.conversation(process(20, 1764000000)))
    }

    @Test
    fun aLineThatIsOlderThanTheProcessIsOfAnotherProcessThatHadTheSameId() {
        append("a", "10 Conversation $one 1764000100")
        refresh()

        assertEquals(null, files.conversation(process(10, 1764000500)))
        assertEquals("a second of slack: the time of the line is in whole seconds", one, files.conversation(process(10, 1764000101)))
    }

    @Test
    fun aNewConversationLineIsAChangeAndASameOneIsNot() {
        append("a", "10 Conversation $one 1764000100")
        assertTrue(refresh())

        append("a", "10 Conversation $one 1764000100")
        assertFalse(refresh())
        append("a", "10 Conversation $two 1764000200")
        assertTrue(refresh())
    }

    @Test
    fun aConversationLineIsNoQuestionAndNoFailure() {
        append("a", "10 Conversation $one 1764000100")
        refresh()

        assertFalse(files.isAsking(10))
        assertEquals(0, files.failures(10))
    }
}
