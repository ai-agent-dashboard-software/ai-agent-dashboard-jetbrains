package tools.automatis.aiagentdashboard.grok

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.history.encodeUriComponent
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/** Whether the last turn of a Grok process ended with an error, read from fixtures of `active_sessions.json` and `events.jsonl`. */
class GrokTurnsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val grok: Path by lazy { Files.createDirectories(folder.root.toPath().resolve(".grok")) }
    private val reader by lazy { GrokTurns(grok) }
    private val project = "/Users/someone/work/project"
    private val started = Instant.parse("2026-12-04T21:00:00Z")
    private val process = ProcessId(4321, started)
    private val id = "01a24302-771f-71e0-b06f-f8f157765400"
    private val since = Instant.parse("2026-12-04T21:10:00Z").toEpochMilli()

    private fun started(
        at: String,
        turn: Int = 0,
    ) = """{"ts":"$at","type":"turn_started","session_id":"$id","turn_number":$turn,"model_id":"grok-4.7"}"""

    private fun ended(
        at: String,
        outcome: String,
    ) = """{"ts":"$at","type":"turn_ended","outcome":"$outcome"}"""

    private fun noise(at: String) = """{"ts":"$at","type":"phase_changed","phase":"waiting_for_model"}"""

    private fun events(
        vararg lines: String,
        session: String = id,
        folderName: String = project,
    ) {
        val directory = Files.createDirectories(grok.resolve("sessions").resolve(encodeUriComponent(folderName)).resolve(session))
        Files.writeString(directory.resolve("events.jsonl"), lines.joinToString("\n", postfix = "\n"))
    }

    private fun active(vararg rows: String) {
        Files.writeString(grok.resolve("active_sessions.json"), rows.joinToString(",", "[", "]"))
    }

    private fun row(
        pid: Long = process.pid,
        session: String = id,
        cwd: String = project,
        start: String = "${started.toEpochMilli() * 1000}",
    ) = """{"session_id":"$session","pid":$pid,"pid_start":$start,"cwd":"$cwd","opened_at":"2026-12-04T21:00:01Z"}"""

    private fun failed(at: Long = since) = reader.failed("grok", process, at, at + 5_000)

    @Test
    fun aTurnThatEndedWithAnErrorFailed() {
        active(row())
        events(started("2026-12-04T21:10:01.000Z"), noise("2026-12-04T21:10:01.100Z"), ended("2026-12-04T21:10:02.600Z", "error"))

        assertTrue(failed())
    }

    @Test
    fun aCompletedTurnDidNotFail() {
        active(row())
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "completed"))

        assertFalse(failed())
    }

    @Test
    fun aCancelledTurnDidNotFail() {
        active(row())
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "cancelled"))

        assertFalse(failed())
    }

    @Test
    fun anInterruptThatWroteNoEndAfterAnOlderFailureDidNotFail() {
        active(row())
        events(
            started("2026-12-04T21:10:01.000Z"),
            ended("2026-12-04T21:10:02.600Z", "error"),
            started("2026-12-04T21:12:01.000Z", turn = 1),
            noise("2026-12-04T21:12:03.000Z"),
        )

        assertFalse(failed(Instant.parse("2026-12-04T21:12:00Z").toEpochMilli()))
    }

    @Test
    fun aFailureOfAnEarlierTurnIsNotTheFailureOfALaterGoodOne() {
        active(row())
        events(
            started("2026-12-04T21:10:01.000Z"),
            ended("2026-12-04T21:10:02.600Z", "error"),
            started("2026-12-04T21:12:01.000Z", turn = 1),
            ended("2026-12-04T21:12:05.000Z", "completed"),
        )

        assertFalse(failed(Instant.parse("2026-12-04T21:12:00Z").toEpochMilli()))
    }

    @Test
    fun aFailureThatEndedBeforeTheWorkBeganIsNotOfThisTurn() {
        active(row())
        events(started("2026-12-04T21:00:01.000Z"), ended("2026-12-04T21:00:02.600Z", "error"))

        assertFalse(failed())
    }

    @Test
    fun aRecordJustBeforeTheFirstSightOfTheWorkStillCounts() {
        active(row())
        events(started("2026-12-04T21:09:59.900Z"), ended("2026-12-04T21:10:00.500Z", "error"))

        assertTrue(failed())
    }

    @Test
    fun theStartTimeOfTheProcessIsReadInMicrosecondsAndMillisecondsAndText() {
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "error"))

        active(row(start = "${started.toEpochMilli() * 1000}"))
        assertTrue(failed())
        active(row(start = "${started.toEpochMilli()}"))
        assertTrue(failed())
        active(row(start = "\"$started\""))
        assertTrue(failed())
    }

    @Test
    fun aRowOfAnotherProcessWithTheSameIdIsNotTheProcess() {
        active(row(start = "${started.plusSeconds(3600).toEpochMilli() * 1000}"))
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "error"))

        assertFalse(failed())
    }

    @Test
    fun aRowOfAnotherProcessIsNotTheProcess() {
        active(row(pid = 999))
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "error"))

        assertFalse(failed())
    }

    @Test
    fun aProcessWithTwoSessionsIsNotTiedToOne() {
        val other = "01a24302-771f-71e0-b06f-f8f157765401"
        active(row(), row(session = other))
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "error"))
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "completed"), session = other)

        assertFalse(failed())
    }

    @Test
    fun aSessionIdOfAnotherShapeIsNotFollowed() {
        active(row(session = "../../x"))
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "error"), session = "x")

        assertFalse(failed())
    }

    @Test
    fun anEventsFileOfAnotherFolderIsNotTheOneOfTheRow() {
        active(row())
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "error"), folderName = "/Users/someone/elsewhere")

        assertFalse(failed())
    }

    @Test
    fun missingOrBrokenFilesGiveNoFailure() {
        assertFalse(failed())
        Files.writeString(grok.resolve("active_sessions.json"), "not json")
        assertFalse(failed())
        Files.writeString(grok.resolve("active_sessions.json"), """{"unknown":"shape"}""")
        assertFalse(failed())
        active(row())
        assertFalse(failed())
        events("not json at all", """{"type":"turn_ended"}""", """{"type":"turn_ended","outcome":"error"}""")
        assertFalse(failed())
    }

    @Test
    fun theEndOfALargeFileIsEnough() {
        active(row())
        val spam = (1..6000).map { noise("2026-12-04T21:10:01.500Z") }.toTypedArray()
        events(started("2026-12-04T21:10:01.000Z"), *spam, ended("2026-12-04T21:10:02.600Z", "error"))

        assertTrue(failed())
    }

    @Test
    fun theFilesAreOnlyRead() {
        active(row())
        events(started("2026-12-04T21:10:01.000Z"), ended("2026-12-04T21:10:02.600Z", "error"))
        val before = Files.readString(grok.resolve("active_sessions.json"))

        failed()

        assertTrue(before == Files.readString(grok.resolve("active_sessions.json")))
    }
}
