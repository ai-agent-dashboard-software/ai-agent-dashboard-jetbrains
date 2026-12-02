package tools.automatis.aiagentdashboard.kimi

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tools.automatis.aiagentdashboard.agent.TitleSignal
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

class KimiStateFilesTest {
    private lateinit var dir: Path
    private val alive = mutableSetOf<Long>()
    private var now = 1_000_000L
    private lateinit var files: KimiStateFiles
    private var seen = 0L
    private var hookInstalled = true

    // Reads the files, and tells whether the signals changed since the last call: the version that the files give went up.
    private fun refresh(): Boolean {
        val version = files.refresh()
        return (version != seen).also { seen = version }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("tmp_kimi_state")
        files = KimiStateFiles(dir, isAlive = { it in alive }, clock = { now }, hookInstalled = { hookInstalled })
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
    fun aHookThatIsGoneLeavesNoSignalOfAnAnsweredQuestion() {
        alive += 10
        append("a", "10 TurnStarted 1 -", "10 PreToolUse 1 AskUserQuestion")
        refresh()
        assertEquals(TitleSignal.ASKS, files.signalOf(10))

        // The user answers, but the script that would report it is gone: nothing ends the question in the file.
        hookInstalled = false

        assertTrue(refresh())
        assertNull(files.signalOf(10))
    }

    @Test
    fun theSignalComesBackWhenTheHookIsPutBack() {
        alive += 10
        append("a", "10 TurnStarted 1 -", "10 PreToolUse 1 AskUserQuestion")
        refresh()
        hookInstalled = false
        refresh()

        hookInstalled = true

        assertTrue(refresh())
        assertEquals(TitleSignal.ASKS, files.signalOf(10))
    }

    @Test
    fun anUnchangedHookDoesNotChangeTheVersion() {
        alive += 10
        append("a", "10 TurnStarted 1 -")
        refresh()

        assertFalse(refresh())
        hookInstalled = false
        refresh()
        assertFalse(refresh())
    }

    @Test
    fun aProcessWithoutAStateFileHasNoSignal() {
        assertFalse(refresh())
        assertNull(files.signalOf(10))
    }

    @Test
    fun theSignalIsThatOfTheProcessThatWroteTheFile() {
        alive += 10
        append("a", "10 TurnStarted 1 -")

        assertTrue(refresh())

        assertEquals(TitleSignal.WORKING, files.signalOf(10))
        assertNull(files.signalOf(11))
    }

    @Test
    fun twoFilesOfTwoTerminalsAreKeptApart() {
        alive += setOf(10, 20)
        append("a", "10 TurnStarted 1 -", "10 PermissionRequest 1 -")
        append("b", "20 TurnStarted 1 -")
        refresh()

        assertEquals(TitleSignal.ASKS, files.signalOf(10))
        assertEquals(TitleSignal.WORKING, files.signalOf(20))
    }

    @Test
    fun newLinesAreReadFromWhereTheReadStopped() {
        alive += 10
        append("a", "10 TurnStarted 1 -")
        refresh()

        append("a", "10 Stop 1 -")

        assertTrue(refresh())
        assertEquals(TitleSignal.OTHER, files.signalOf(10))
        assertFalse(refresh())
    }

    @Test
    fun aChangeThatLeavesTheSignalTheSameIsNoChange() {
        alive += 10
        append("a", "10 TurnStarted 1 -")
        refresh()

        append("a", "10 PostToolUse - Bash")

        assertFalse(refresh())
    }

    @Test
    fun aLineThatIsNotCompleteYetWaitsForItsEnd() {
        alive += 10
        append("a", raw = "10 TurnStarted 1 -\n10 Sto")
        refresh()
        assertEquals(TitleSignal.WORKING, files.signalOf(10))

        append("a", raw = "p 1 -\n")
        refresh()

        assertEquals(TitleSignal.OTHER, files.signalOf(10))
    }

    @Test
    fun linesThatAreNotInTheFormatAreIgnored() {
        alive += 10
        append("a", "garbage", "10 TurnStarted 1 -", "10 Evil 1 -", "")
        refresh()

        assertEquals(TitleSignal.WORKING, files.signalOf(10))
    }

    @Test
    fun aNewKimiProcessInTheSameShellStartsFromNothing() {
        alive += setOf(10, 11)
        append("a", "10 TurnStarted 1 -")
        refresh()

        append("a", "11 SessionEnd - -")
        refresh()

        assertNull(files.signalOf(10))
        assertEquals(TitleSignal.OTHER, files.signalOf(11))
    }

    @Test
    fun aFileThatShrankIsReadFromTheStart() {
        alive += 10
        append("a", "10 TurnStarted 1 - ".trim(), "10 PermissionRequest 1 -", "10 PermissionResult 1 -")
        refresh()
        Files.writeString(dir.resolve("a"), "10 Stop 1 -\n")

        refresh()

        assertEquals(TitleSignal.OTHER, files.signalOf(10))
    }

    @Test
    fun aFileOfAProcessThatEndedIsDeletedAfterAWhile() {
        alive += 10
        append("a", "10 TurnStarted 1 -")
        refresh()
        alive -= 10

        now += 1_000
        refresh()
        assertTrue(Files.exists(dir.resolve("a")))

        now += 60_000
        refresh()

        assertFalse(Files.exists(dir.resolve("a")))
        assertNull(files.signalOf(10))
    }

    @Test
    fun aFileOfAProcessThatRunsIsKept() {
        alive += 10
        append("a", "10 TurnStarted 1 -")
        refresh()

        now += 10 * 60_000
        refresh()

        assertTrue(Files.exists(dir.resolve("a")))
    }

    @Test
    fun aFileThatWasDeletedOutsideIsForgotten() {
        alive += 10
        append("a", "10 TurnStarted 1 -")
        refresh()

        Files.delete(dir.resolve("a"))

        refresh()
        assertNull(files.signalOf(10))
    }

    @Test
    fun clearDeletesTheFiles() {
        append("a", "10 TurnStarted 1 -")
        append("b", "11 TurnStarted 1 -")

        files.clear()

        assertEquals(0, Files.list(dir).use { it.count() })
    }

    @Test
    fun aSymbolicLinkIsNotRead() {
        alive += 10
        val target = Files.createTempFile("tmp_kimi_target", ".txt")
        try {
            Files.writeString(target, "10 TurnStarted 1 -\n")
            Files.createSymbolicLink(dir.resolve("link"), target)

            refresh()

            assertNull(files.signalOf(10))
        } finally {
            Files.deleteIfExists(target)
        }
    }

    @Test
    fun theVersionRisesWithAChangeSoEveryReaderOfTheFilesSeesIt() {
        alive += 10
        val before = files.refresh()
        append("a", "10 TurnStarted 1 -")

        val first = files.refresh()
        val second = files.refresh()

        assertTrue(first > before)
        assertEquals(first, second)
    }

    @Test
    fun aMissingDirectoryIsNoError() {
        dir.toFile().deleteRecursively()

        assertFalse(refresh())
        files.clear()
    }
}
