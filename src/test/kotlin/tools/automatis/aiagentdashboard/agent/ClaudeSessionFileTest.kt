package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant

class ClaudeSessionFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val started = Instant.parse("2026-11-25T10:00:00Z")
    private val process = ProcessId(4242, started)

    private val directory: Path by lazy { folder.newFolder("sessions").toPath() }
    private val reader by lazy { ClaudeSessionFile(directory) }

    // The tests of the status ask for the status of what the file says.
    private fun ClaudeSessionFile.statusOf(process: ProcessId): SessionStatus? = read(process)?.status

    private fun write(
        text: String,
        pid: Long = process.pid,
        modified: Instant = started.plusSeconds(5),
    ): Path {
        val file = directory.resolve("$pid.json")
        Files.writeString(file, text)
        Files.setLastModifiedTime(file, FileTime.from(modified))
        return file
    }

    // Links need a privilege on Windows, and a runner without it skips the tests that need one, and only those. The error is not matched by
    // its message, which is the language of the system. On every other system a failure to make a link fails the test.
    private fun symbolicLink(
        link: Path,
        target: Path,
    ) {
        try {
            Files.createSymbolicLink(link, target)
        } catch (error: Exception) {
            Assume.assumeFalse("links need a privilege on Windows", System.getProperty("os.name").startsWith("Windows", ignoreCase = true))
            throw error
        }
    }

    @Test
    fun aFileWhoseStatusIsWaitingSaysThatTheHarnessAsks() {
        write("""{"pid":4242,"status":"waiting"}""")

        assertEquals(SessionStatus.ASKS, reader.statusOf(process))
    }

    @Test
    fun aFileWhoseStatusIsShellSaysThatTheHarnessWaitsForABackgroundShell() {
        write("""{"pid":4242,"status":"shell"}""")

        assertEquals(SessionStatus.SHELL, reader.statusOf(process))
    }

    @Test
    fun busyAndIdleSayThatTheHarnessDoesNotAsk() {
        for (status in listOf("busy", "idle")) {
            write("""{"status":"$status"}""")

            assertEquals(status, SessionStatus.OTHER, reader.statusOf(process))
        }
    }

    // A status that the plugin does not know yet is a usable file that says nothing of a question, not a file that tells nothing.
    @Test
    fun aStatusThatThePluginDoesNotKnowIsUsableAndDoesNotAsk() {
        for (status in listOf("sleeping", "WAITING", " waiting", "waiting ", "Shell", "shell ", "")) {
            write("""{"status":"$status"}""")

            assertEquals("<$status>", SessionStatus.OTHER, reader.statusOf(process))
        }
    }

    @Test
    fun aStatusThatIsNotAStringTellsNothing() {
        for (value in listOf("1", "true", "null", "[\"waiting\"]", "{\"waiting\":true}", "waiting")) {
            write("""{"status":$value}""")

            assertNull(value, reader.statusOf(process))
        }
    }

    @Test
    fun aFileWithoutAStatusTellsNothing() {
        write("""{"pid":4242}""")

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aMissingFileAndAMissingDirectoryTellNothing() {
        assertNull(reader.statusOf(process))
        assertNull(ClaudeSessionFile(folder.root.toPath().resolve("absent")).statusOf(process))
    }

    @Test
    fun aMalformedFileIsIgnoredWithoutAnException() {
        val malformed =
            listOf(
                "",
                "{",
                "not json",
                "[]",
                "\"waiting\"",
                "42",
                "null",
                """{"status":"waiting"""",
                """{"status":"waiting",}""",
                "\u0000\u0000\u0000",
            )

        for (text in malformed) {
            write(text)

            assertNull("<$text>", reader.statusOf(process))
        }
    }

    @Test
    fun dataAfterTheObjectMakesTheFileUnusable() {
        for (tail in listOf(" {}", "x", "{\"status\":\"idle\"}", ",", "\u0000")) {
            write("""{"status":"waiting"}$tail""")

            assertNull("<$tail>", reader.statusOf(process))
        }
    }

    @Test
    fun whiteSpaceAfterTheObjectIsAllowed() {
        write("{\"status\":\"waiting\"} \n\t ")

        assertEquals(SessionStatus.ASKS, reader.statusOf(process))
    }

    @Test
    fun aMalformedByteInsideAnotherStringMakesTheFileUnusable() {
        val head = """{"name":"a""".toByteArray()
        val tail = """b","status":"waiting"}""".toByteArray()
        Files.write(directory.resolve("${process.pid}.json"), head + byteArrayOf(0xFF.toByte()) + tail)

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aTruncatedUtf8SequenceAtTheEndMakesTheFileUnusable() {
        Files.write(directory.resolve("${process.pid}.json"), """{"status":"waiting"}""".toByteArray() + byteArrayOf(0xE2.toByte()))

        assertNull(reader.statusOf(process))
    }

    @Test
    fun whenTheStatusOccursMoreThanOnceTheLastOneCounts() {
        write("""{"status":"waiting","status":"idle"}""")
        assertEquals(SessionStatus.OTHER, reader.statusOf(process))

        write("""{"status":"idle","status":"shell"}""")
        assertEquals(SessionStatus.SHELL, reader.statusOf(process))

        write("""{"status":"waiting","status":1}""")
        assertNull("a last status that is not a string is no status", reader.statusOf(process))
    }

    @Test
    fun aStatusThatIsNotAStringIsSkippedWhateverItHolds() {
        write("""{"status":{"a":[1,2,{"b":null}]},"other":"x"}""")

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aNestingBeyondTheLimitInAnotherValueMakesTheFileUnusableAndAtTheLimitItDoesNot() {
        write("""{"a":${"[".repeat(300)}${"]".repeat(300)},"status":"waiting"}""")
        assertNull(reader.statusOf(process))

        write("""{"a":${"[".repeat(200)}${"]".repeat(200)},"status":"waiting"}""")
        assertEquals(SessionStatus.ASKS, reader.statusOf(process))
    }

    @Test
    fun anEmptyObjectIsNotAStatus() {
        write("{}")

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aFileThatIsNotUtf8IsIgnoredWithoutAnException() {
        Files.write(directory.resolve("${process.pid}.json"), byteArrayOf(0x7B, 0xFF.toByte(), 0xFE.toByte(), 0x7D))

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aDeeplyNestedFileIsIgnoredWithoutAnException() {
        write("[".repeat(ClaudeSessionFile.MAX_SIZE / 2) + "]".repeat(ClaudeSessionFile.MAX_SIZE / 2))

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aFileLargerThanTheLimitIsNotUsedEvenWhenItsFirstBytesAreAValidFileThatWaits() {
        // The first MAX_SIZE + 1 bytes are a complete document, so a read that stops at the limit would still parse it.
        write("""{"status":"waiting"}""" + " ".repeat(ClaudeSessionFile.MAX_SIZE))

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aFileOfExactlyTheLimitIsRead() {
        val head = """{"status":"waiting"}"""
        write(head + " ".repeat(ClaudeSessionFile.MAX_SIZE - head.length))

        assertEquals(SessionStatus.ASKS, reader.statusOf(process))
    }

    @Test
    fun aDirectoryInPlaceOfTheFileIsIgnored() {
        Files.createDirectory(directory.resolve("${process.pid}.json"))

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aSymbolicLinkInPlaceOfTheFileIsRefusedEvenWhenItLeadsToAValidFile() {
        val target = folder.newFile("elsewhere.json").toPath()
        Files.writeString(target, """{"status":"waiting"}""")
        Files.setLastModifiedTime(target, FileTime.from(started.plusSeconds(5)))
        symbolicLink(directory.resolve("${process.pid}.json"), target)

        assertNull(reader.statusOf(process))
    }

    @Test
    fun aDirectoryThatIsALinkIsFollowed() {
        val real = folder.newFolder("real").toPath()
        val link = folder.root.toPath().resolve("link")
        symbolicLink(link, real)
        Files.writeString(real.resolve("${process.pid}.json"), """{"status":"waiting"}""")
        Files.setLastModifiedTime(real.resolve("${process.pid}.json"), FileTime.from(started.plusSeconds(5)))

        assertEquals(SessionStatus.ASKS, ClaudeSessionFile(link).statusOf(process))
    }

    @Test
    fun aFileOlderThanItsProcessBelongsToAnEarlierProcessWithTheSameIdAndTellsNothing() {
        write("""{"status":"waiting"}""", modified = started.minusSeconds(3600))

        assertNull(reader.statusOf(process))
    }

    @Test
    fun theStartTimeOfAProcessIsRoundedSoAFileWrittenAtTheStartCounts() {
        write("""{"status":"waiting"}""", modified = started.minusMillis(900))

        assertEquals(SessionStatus.ASKS, reader.statusOf(process))
    }

    @Test
    fun aProcessWithoutAStartTimeAcceptsAFileOfAnyAge() {
        write("""{"status":"waiting"}""", modified = Instant.EPOCH)

        assertEquals(SessionStatus.ASKS, reader.statusOf(ProcessId(process.pid, null)))
    }

    @Test
    fun onlyTheFileOfTheProcessIsRead() {
        write("""{"status":"waiting"}""", pid = 1)
        write("""{"status":"idle"}""")

        assertEquals(SessionStatus.OTHER, reader.statusOf(process))
        assertEquals(SessionStatus.ASKS, reader.statusOf(ProcessId(1, started)))
    }

    @Test
    fun theOtherFieldsOfTheFileDoNotMatter() {
        write(
            """{"name":"status","cwd":"/work","nested":{"status":"waiting"},"status":"idle","waitingFor":"permission","tags":["waiting"]}""",
        )

        assertEquals(SessionStatus.OTHER, reader.statusOf(process))
    }
}
