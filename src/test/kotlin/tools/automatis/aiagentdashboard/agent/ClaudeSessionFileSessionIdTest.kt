package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Instant

/**
 * The second field that the reader takes from the session file of Claude Code, `sessionId`, and the rule that it is the second and the
 * last: the reader takes `status` and `sessionId` and no other field, and an id is taken only when it is a canonical lower-case UUID.
 * The tests use their own files in a temporary folder.
 */
class ClaudeSessionFileSessionIdTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val started = Instant.parse("2026-11-25T10:00:00Z")
    private val process = ProcessId(4242, started)
    private val id = "5a5a5a5a-1234-4abc-8def-0123456789ab"
    private val directory: Path by lazy { folder.newFolder("sessions").toPath() }
    private val reader by lazy { ClaudeSessionFile(directory) }

    private fun write(text: String) {
        val file = directory.resolve("${process.pid}.json")
        Files.writeString(file, text)
        Files.setLastModifiedTime(file, FileTime.from(started.plusSeconds(5)))
    }

    private fun idOf(text: String): String? {
        write(text)
        return reader.read(process)?.sessionId
    }

    @Test
    fun aFileGivesItsStatusAndItsSessionId() {
        write("""{"pid":4242,"sessionId":"$id","status":"waiting"}""")

        val read = reader.read(process)

        assertNotNull(read)
        assertEquals(SessionStatus.ASKS, read!!.status)
        assertEquals(id, read.sessionId)
    }

    @Test
    fun theOtherFieldsOfTheFileAreNeverTaken() {
        write(
            """{"pid":4242,"cwd":"/home/user/secret-project","name":"fix the login","kind":"interactive","startedAt":1,""" +
                """"sessionId":"$id","status":"idle","transcript":"/home/user/.claude/projects/x/$id.jsonl"}""",
        )

        val read = reader.read(process)!!

        assertEquals(SessionStatus.OTHER, read.status)
        assertEquals(id, read.sessionId)
        // What the reader gives is these two values, and nothing else is read or kept.
        assertEquals(
            setOf("status", "sessionId"),
            SessionRead::class.java.declaredFields
                .map { it.name }
                .toSet(),
        )
        assertEquals(
            setOf("marker", "status", "sessionId"),
            ReadResult::class.java.declaredFields
                .map { it.name }
                .toSet(),
        )
    }

    @Test
    fun aFileWithoutASessionIdIsUsableAndHasNoId() {
        val read = reader.also { write("""{"status":"busy"}""") }.read(process)!!

        assertEquals(SessionStatus.OTHER, read.status)
        assertNull(read.sessionId)
    }

    @Test
    fun anIdThatIsNotACanonicalLowerCaseUuidIsNoId() {
        val notIds =
            listOf(
                id.uppercase(),
                "{$id}",
                " $id",
                "$id ",
                "$id\n",
                id.dropLast(1),
                id + "0",
                id.replace("-", ""),
                id.replace('0', 'g'),
                "00000000-0000-0000-0000-00000000000",
                "../../etc/passwd",
                "$id; rm -rf /",
                "$id\\n",
                "",
            )
        for (notId in notIds) {
            assertNull("<$notId>", idOf("""{"sessionId":${quote(notId)},"status":"idle"}"""))
        }
    }

    @Test
    fun anIdThatIsNotAStringIsNoId() {
        for (value in listOf("123", "true", "null", "[\"$id\"]", """{"id":"$id"}""")) {
            assertNull(value, idOf("""{"sessionId":$value,"status":"idle"}"""))
        }
    }

    @Test
    fun aValidIdIsTakenWhateverTheCaseOfTheDigitsBeforeItIsOnlyLowerCase() {
        assertEquals(
            "00000000-0000-0000-0000-000000000000",
            idOf("""{"sessionId":"00000000-0000-0000-0000-000000000000","status":"idle"}"""),
        )
        assertEquals(
            "abcdef01-2345-6789-abcd-ef0123456789",
            idOf("""{"sessionId":"abcdef01-2345-6789-abcd-ef0123456789","status":"idle"}"""),
        )
        assertNull(idOf("""{"sessionId":"abcdef01-2345-6789-ABCD-ef0123456789","status":"idle"}"""))
    }

    @Test
    fun whenTheFieldOccursMoreThanOnceTheLastOneCountsAndAValueThatIsNoStringDropsTheId() {
        val other = "11111111-2222-3333-4444-555555555555"

        assertEquals(other, idOf("""{"sessionId":"$id","status":"idle","sessionId":"$other"}"""))
        assertNull(idOf("""{"sessionId":"$id","status":"idle","sessionId":5}"""))
    }

    @Test
    fun aFileWithoutAUsableStatusHasNoIdEither() {
        write("""{"sessionId":"$id"}""")
        assertNull("without a status the file is not usable", reader.read(process))

        write("""{"sessionId":"$id","status":7}""")
        assertNull(reader.read(process))
    }

    @Test
    fun theLimitsOfTheReaderStayForTheFieldThatWasAdded() {
        write("""{"sessionId":"$id","status":"idle"} trailing""")
        assertNull("data after the object", reader.read(process))

        write("""["$id"]""")
        assertNull("not an object", reader.read(process))

        val file = directory.resolve("${process.pid}.json")
        Files.write(
            file,
            """{"sessionId":"$id","status":"idle","pad":"""".toByteArray() + ByteArray(ClaudeSessionFile.MAX_SIZE) { 'a'.code.toByte() } +
                "\"}".toByteArray(),
        )
        Files.setLastModifiedTime(file, FileTime.from(started.plusSeconds(5)))
        assertNull("over the size limit", reader.read(process))

        Files.write(file, byteArrayOf('{'.code.toByte(), 0xFF.toByte(), '}'.code.toByte()))
        assertNull("a malformed byte", reader.read(process))
    }

    private fun quote(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}
