package tools.automatis.aiagentdashboard.codex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tools.automatis.aiagentdashboard.agent.TurnOutcome
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.history.SqliteFixtures
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * Whether the last turn of a Codex process ended with an error, read from fixtures of its log database, thread database and rollout file.
 * The tests need the `sqlite3` program, as the readers do.
 */
class CodexTurnsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val codex: Path by lazy { Files.createDirectories(folder.root.toPath().resolve(".codex")) }
    private val process = ProcessId(5555, Instant.parse("2026-12-04T21:00:00Z"))
    private val begin = Instant.parse("2026-12-04T21:10:00Z")
    private val since = begin.toEpochMilli()
    private val clock = begin.plusSeconds(5).toEpochMilli()
    private val folder2 by lazy {
        this.folder
            .newFolder("project")
            .toPath()
            .toRealPath()
    }
    private var knownFolder: Path? = null
    private var folderUnknown = false
    private val reader by lazy { CodexTurns(codex, now = { clock }, cwdOf = { if (folderUnknown) null else knownFolder ?: folder2 }) }
    private val thread = "01a2430f-3e42-7d32-88c1-16954df86683"

    private fun at(seconds: Long): String = begin.plusSeconds(seconds).toString()

    private fun started(seconds: Long) =
        """{"timestamp":"${at(seconds)}","type":"event_msg","payload":{"type":"task_started","turn_id":"t$seconds"}}"""

    private fun complete(
        seconds: Long,
        error: String? = null,
    ): String {
        val tail = if (error == null) "" else ""","error":$error"""
        return """{"timestamp":"${at(
            seconds,
        )}","type":"event_msg","payload":{"type":"task_complete","turn_id":"t","last_agent_message":null$tail}}"""
    }

    private fun aborted(seconds: Long) =
        """{"timestamp":"${at(seconds)}","type":"event_msg","payload":{"type":"turn_aborted","reason":"interrupted"}}"""

    private fun other(seconds: Long) =
        """{"timestamp":"${at(seconds)}","type":"response_item","payload":{"type":"message","content":"text"}}"""

    private val failure = """{"codex_error_info":{"http_connection_failed":{"http_status_code":503}},"message":"m"}"""

    private fun rollout(
        vararg lines: String,
        id: String = thread,
    ): Path {
        val directory =
            Files.createDirectories(
                codex
                    .resolve("sessions")
                    .resolve("2026")
                    .resolve("12")
                    .resolve("04"),
            )
        val file = directory.resolve("rollout-2026-12-04T16-10-00-$id.jsonl")
        Files.writeString(file, lines.joinToString("\n", postfix = "\n"))
        return file
    }

    private fun logs(
        pid: Long = process.pid,
        thread: String? = this.thread,
        ts: Long = begin.plusSeconds(2).epochSecond,
    ): String {
        val owner = thread?.let { "'" + it.replace("'", "''") + "'" } ?: "NULL"
        return "INSERT INTO logs(ts, process_uuid, thread_id) VALUES ($ts, 'pid:$pid:9b498cc2-55f2-4e48-aa13-8a13dd108d26', $owner);\n"
    }

    private fun database(
        logRows: String = logs(),
        threadRows: String = threadRow(),
    ) {
        SqliteFixtures.run(
            codex.resolve("logs_2.sqlite"),
            "CREATE TABLE logs(id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, process_uuid TEXT, thread_id TEXT);\n$logRows",
        )
        SqliteFixtures.run(
            codex.resolve("state_5.sqlite"),
            """
            CREATE TABLE threads(
                id TEXT PRIMARY KEY, rollout_path TEXT NOT NULL, archived INTEGER NOT NULL DEFAULT 0, thread_source TEXT, source TEXT NOT NULL,
                cwd TEXT NOT NULL DEFAULT '', updated_at INTEGER NOT NULL DEFAULT 0, updated_at_ms INTEGER
            );
            """.trimIndent() + "\n$threadRows",
        )
    }

    private fun threadRow(
        id: String = thread,
        path: Path =
            codex
                .resolve("sessions")
                .resolve("2026")
                .resolve("12")
                .resolve("04")
                .resolve("rollout-2026-12-04T16-10-00-$id.jsonl"),
        source: String = "user",
        archived: Int = 0,
        cwd: Path = folder2,
        updated: Long = begin.plusSeconds(4).toEpochMilli(),
        origin: String = "cli",
    ) = "INSERT INTO threads(id, rollout_path, archived, thread_source, source, cwd, updated_at_ms) " +
        "VALUES ('$id', '$path', $archived, '$source', '$origin', '$cwd', $updated);\n"

    private fun failed(
        since: Long = this.since,
        ended: Long = this.since + 5_000,
    ) = reader.failed("codex", process, since, ended)

    @Test
    fun aTurnThatCompletedWithAnErrorFailed() {
        rollout(started(1), other(2), complete(4, failure))
        database()

        assertTrue(failed())
    }

    @Test
    fun aCompletedTurnDidNotFail() {
        rollout(started(1), complete(4))
        database()

        assertFalse(failed())
    }

    @Test
    fun anInterruptedTurnDidNotFail() {
        rollout(started(1), complete(2, failure), started(3), aborted(4))
        database()

        assertFalse(failed())
    }

    @Test
    fun aFailureOfAnEarlierTurnIsNotTheFailureOfALaterGoodOne() {
        rollout(started(1), complete(2, failure), started(3), complete(4))
        database()

        assertFalse(failed())
    }

    @Test
    fun aFailureThatEndedBeforeTheWorkBeganIsNotOfThisTurn() {
        rollout(started(-600), complete(-598, failure))
        database()

        assertFalse(failed())
    }

    @Test
    fun aNullErrorIsNoError() {
        rollout(started(1), complete(4, "null"))
        database()

        assertFalse(failed())
    }

    @Test
    fun aThreadOfAnotherProcessIsNotFollowed() {
        rollout(started(1), complete(4, failure))
        database(logRows = logs(pid = 1234))

        folderUnknown = true // only the process that holds its thread is under test; the search by folder is another path
        assertFalse(failed())
    }

    @Test
    fun aProcessThatLoggedNoThreadOfItsOwnIsNotTied() {
        // A Codex that is a client of the app server of the user: its own lines carry no thread.
        rollout(started(1), complete(4, failure))
        database(logRows = logs(thread = null))

        folderUnknown = true // only the process that holds its thread is under test; the search by folder is another path
        assertFalse(failed())
    }

    @Test
    fun linesOfAnOlderRunOfTheSameProcessIdAreNotFollowed() {
        rollout(started(1), complete(4, failure))
        database(logRows = logs(ts = begin.minusSeconds(3600).epochSecond))

        folderUnknown = true // only the process that holds its thread is under test; the search by folder is another path
        assertFalse(failed())
    }

    @Test
    fun aProcessThatLoggedTwoThreadsOfAUserIsNotTiedToOne() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(started(1), complete(4, failure))
        rollout(started(1), complete(4), id = second)
        database(logRows = logs() + logs(thread = second), threadRows = threadRow() + threadRow(id = second))

        assertFalse(failed())
    }

    @Test
    fun theThreadsOfGuardiansAndSubagentsAreNotTheOnesOfTheUser() {
        val guardian = "01a2430f-3e42-7d32-88c1-16954df86685"
        rollout(started(1), complete(4, failure), id = guardian)
        rollout(started(1), complete(4))
        database(
            logRows = logs() + logs(thread = guardian),
            threadRows = threadRow() + threadRow(id = guardian, source = "guardian_review"),
        )

        assertFalse(failed())
    }

    @Test
    fun theGuardianThreadAloneIsNoThreadOfTheUser() {
        rollout(started(1), complete(4, failure))
        database(threadRows = threadRow(source = "guardian_review"))

        assertFalse(failed())
    }

    @Test
    fun anArchivedThreadIsNotFollowed() {
        rollout(started(1), complete(4, failure))
        database(threadRows = threadRow(archived = 1))

        assertFalse(failed())
    }

    @Test
    fun aRolloutPathOutsideTheDirectoryOfCodexIsNotRead() {
        val outside = folder.newFile("rollout-elsewhere.jsonl").toPath()
        Files.writeString(outside, listOf(started(1), complete(4, failure)).joinToString("\n", postfix = "\n"))
        database(threadRows = threadRow(path = outside))

        assertFalse(failed())
    }

    @Test
    fun aThreadIdOfAnotherShapeIsNotUsed() {
        rollout(started(1), complete(4, failure))
        database(logRows = logs(thread = "x' OR 1=1 --"))

        folderUnknown = true // only the process that holds its thread is under test; the search by folder is another path
        assertFalse(failed())
    }

    @Test
    fun missingFilesGiveNoFailure() {
        assertFalse(failed())
        database()
        assertFalse(failed())
    }

    @Test
    fun aBrokenRolloutGivesNoFailure() {
        rollout("not json", """{"type":"event_msg","payload":{"type":"task_complete","error":{}}}""")
        database()

        assertFalse(failed())
    }

    @Test
    fun theEndOfALargeRolloutIsEnough() {
        val spam = (1..4000).map { other(2) }.toTypedArray()
        rollout(started(1), *spam, complete(4, failure))
        database()

        assertTrue(failed())
    }

    @Test
    fun theNewestDatabaseOfTheFamilyIsRead() {
        rollout(started(1), complete(4, failure))
        database()
        Files.move(codex.resolve("logs_2.sqlite"), codex.resolve("logs_3.sqlite"))
        Files.move(codex.resolve("state_5.sqlite"), codex.resolve("state_7.sqlite"))

        assertTrue(failed())
    }

    // A Codex that is a client of the managed app server logs no thread under its own process id: the turn is found by its folder and by the two
    // moments at which the title was seen to change, which come a few milliseconds after the records of the start and of the end of the turn.
    private val clientLogs get() = logs(pid = 1234)
    private val seenStart get() = begin.plusSeconds(1).plusMillis(15).toEpochMilli()
    private val seenEnd get() = begin.plusSeconds(4).plusMillis(10).toEpochMilli()

    private fun viaTurn(
        start: Long = seenStart,
        end: Long = seenEnd,
    ) = failed(start, end)

    @Test
    fun aClientOfTheManagedServerIsFoundByTheTwoMomentsOfItsTurn() {
        rollout(started(1), other(2), complete(4, failure))
        database(logRows = clientLogs)

        assertTrue(viaTurn())
    }

    @Test
    fun aGoodTurnOfAClientIsNoFailure() {
        rollout(started(1), complete(4))
        database(logRows = clientLogs)

        assertFalse(viaTurn())
    }

    @Test
    fun anInterruptedTurnOfAClientIsNoFailure() {
        rollout(started(1), aborted(4))
        database(logRows = clientLogs)

        assertFalse(viaTurn())
    }

    @Test
    fun aTurnThatBeganLongBeforeTheWorkWasSeenIsNotTheTurn() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs)

        assertFalse(viaTurn(start = begin.plusSeconds(10).toEpochMilli()))
    }

    @Test
    fun aTurnThatEndedLongBeforeTheRestWasSeenIsNotTheTurn() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs)

        assertFalse(viaTurn(end = begin.plusSeconds(20).toEpochMilli()))
    }

    @Test
    fun aTurnThatEndedAfterTheRestWasSeenIsNotTheTurn() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs)

        assertFalse(viaTurn(end = begin.plusSeconds(2).toEpochMilli()))
    }

    @Test
    fun theWindowsLetInTheLagOfAFewHundredMillisecondsOfTheTitle() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs)

        assertTrue(
            viaTurn(start = begin.plusSeconds(1).plusMillis(400).toEpochMilli(), end = begin.plusSeconds(4).plusMillis(900).toEpochMilli()),
        )
        assertTrue(viaTurn(start = begin.plusMillis(600).toEpochMilli(), end = begin.plusSeconds(3).plusMillis(600).toEpochMilli()))
    }

    @Test
    fun aThreadOfAnotherFolderIsNotACandidate() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs, threadRows = threadRow(cwd = folder.root.toPath().resolve("elsewhere")))

        assertFalse(viaTurn())
    }

    @Test
    fun withoutTheFolderOfTheProcessNothingIsKnown() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs)
        folderUnknown = true

        assertFalse(viaTurn())
    }

    @Test
    fun aThreadThatWasNotWrittenAtTheEndIsNotACandidate() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs, threadRows = threadRow(updated = begin.plusSeconds(600).toEpochMilli()))

        assertFalse(viaTurn())
    }

    @Test
    fun aThreadWhoseLastTurnIsAnotherOneIsNotTheTurn() {
        rollout(started(1), complete(4, failure), started(6))
        database(logRows = clientLogs)

        assertFalse(viaTurn())
    }

    @Test
    fun twoThreadsThatMatchAndDisagreeLeaveTheTurnAsItWas() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(started(1), complete(4, failure))
        rollout(started(1), complete(4), id = second)
        database(logRows = clientLogs, threadRows = threadRow() + threadRow(id = second))

        assertFalse(viaTurn())
    }

    @Test
    fun twoThreadsThatMatchAndAgreeThatTheTurnFailedDecide() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(started(1), complete(4, failure))
        rollout(started(1), complete(4, failure), id = second)
        database(logRows = clientLogs, threadRows = threadRow() + threadRow(id = second))

        assertTrue(viaTurn())
    }

    @Test
    fun aThreadOfAnotherTurnInTheSameFolderIsNotACandidateNextToTheOneThatMatches() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(started(1), complete(4, failure))
        rollout(started(-30), complete(-27, failure), id = second)
        database(logRows = clientLogs, threadRows = threadRow() + threadRow(id = second, updated = begin.minusSeconds(27).toEpochMilli()))

        assertTrue(viaTurn())
    }

    @Test
    fun theThreadsOfGuardiansAreNotCandidates() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs, threadRows = threadRow(source = "guardian_review"))

        assertFalse(viaTurn())
    }

    @Test
    fun anArchivedThreadIsNotACandidate() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs, threadRows = threadRow(archived = 1))

        assertFalse(viaTurn())
    }

    @Test
    fun aFileOutsideTheDirectoryOfCodexIsNotACandidate() {
        val outside = folder.newFile("rollout-elsewhere.jsonl").toPath()
        Files.writeString(outside, listOf(started(1), complete(4, failure)).joinToString("\n", postfix = "\n"))
        database(logRows = clientLogs, threadRows = threadRow(path = outside))

        assertFalse(viaTurn())
    }

    @Test
    fun aProcessThatLoggedTwoThreadsIsNotLookedForByItsTurn() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(started(1), complete(4, failure))
        rollout(started(1), complete(4, failure), id = second)
        database(logRows = logs() + logs(thread = second), threadRows = threadRow() + threadRow(id = second))

        assertFalse(viaTurn())
    }

    @Test
    fun theProcessThatHoldsItsThreadIsFoundByItsIdAndNotByTheMomentsOfTheTurn() {
        rollout(started(1), complete(4, failure))
        database()

        // The moments do not fit the turn at all, and the thread of the process is the one.
        assertTrue(failed(since = begin.toEpochMilli(), ended = begin.plusSeconds(5).toEpochMilli()))
    }

    // A recorded test on 2026-12-04: `codex -m no-such-model` in a terminal of the IDE, `say hi` typed at once. The title showed the spinner
    // of the start of Codex, and it did not rest before the turn, so the work was seen to begin about five seconds before `task_started`.
    private fun lineAt(
        time: String,
        payload: String,
    ) = """{"timestamp":"$time","ordinal":1,"type":"event_msg","payload":$payload}"""

    private fun observed(
        started: String,
        complete: String,
        updatedAtMs: Long,
        id: String = thread,
        error: Boolean = true,
    ): String {
        rollout(
            lineAt(started, """{"type":"task_started","turn_id":"t"}"""),
            lineAt(
                complete,
                """{"type":"task_complete","turn_id":"t","last_agent_message":null${if (error) ""","error":$failure""" else ""}}""",
            ),
            id = id,
        )
        return threadRow(id = id, updated = updatedAtMs)
    }

    @Test
    fun aTurnWhoseWorkWasSeenFiveSecondsBeforeItsStartIsFound() {
        val spinnerBegins = Instant.parse("2026-12-04T23:16:35.450Z").toEpochMilli()
        val titleRests = Instant.parse("2026-12-04T23:16:45.962Z").toEpochMilli()
        val row = observed("2026-12-04T23:16:40.441Z", "2026-12-04T23:16:45.951Z", 1796426205978)
        database(logRows = clientLogs, threadRows = row)

        assertTrue(viaTurn(start = spinnerBegins, end = titleRests))
    }

    @Test
    fun theSameTurnIsNotFoundWhenItsEndIsNotAtTheRest() {
        val spinnerBegins = Instant.parse("2026-12-04T23:16:35.450Z").toEpochMilli()
        val row = observed("2026-12-04T23:16:40.441Z", "2026-12-04T23:16:45.951Z", 1796426205978)
        database(logRows = clientLogs, threadRows = row)

        assertFalse(viaTurn(start = spinnerBegins, end = Instant.parse("2026-12-04T23:16:49.000Z").toEpochMilli()))
    }

    @Test
    fun aLongTurnOfAnotherSessionThatEndsAtTheSameMomentIsNotAMatchOfAGoodTurn() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        // This terminal worked from second 20 to second 24 and the turn was good. The other session of the folder began at second 1 and failed at
        // second 24: it is no turn of this terminal, and it must not make this one a failure.
        rollout(started(20), complete(24))
        rollout(started(1), complete(24, failure), id = second)
        database(
            logRows = clientLogs,
            threadRows =
                threadRow(updated = begin.plusSeconds(24).toEpochMilli()) +
                    threadRow(id = second, updated = begin.plusSeconds(24).toEpochMilli()),
        )

        assertFalse(
            viaTurn(start = begin.plusSeconds(20).plusMillis(10).toEpochMilli(), end = begin.plusSeconds(24).plusMillis(10).toEpochMilli()),
        )
    }

    @Test
    fun aLongTurnOfAnotherSessionThatEndsAtTheSameMomentDoesNotHideAFailure() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(started(20), complete(24, failure))
        rollout(started(1), complete(24), id = second)
        database(
            logRows = clientLogs,
            threadRows =
                threadRow(updated = begin.plusSeconds(24).toEpochMilli()) +
                    threadRow(id = second, updated = begin.plusSeconds(24).toEpochMilli()),
        )

        assertTrue(
            viaTurn(start = begin.plusSeconds(20).plusMillis(10).toEpochMilli(), end = begin.plusSeconds(24).plusMillis(10).toEpochMilli()),
        )
    }

    @Test
    fun twoSessionsOfTheFolderThatEndTogetherAndDisagreeLeaveTheTurnAsItWasAlsoWithTheLooseStart() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(started(2), complete(24, failure))
        rollout(started(9), complete(24), id = second)
        database(
            logRows = clientLogs,
            threadRows =
                threadRow(updated = begin.plusSeconds(24).toEpochMilli()) +
                    threadRow(id = second, updated = begin.plusSeconds(24).toEpochMilli()),
        )

        assertFalse(viaTurn(start = begin.plusSeconds(1).toEpochMilli(), end = begin.plusSeconds(24).plusMillis(10).toEpochMilli()))
    }

    // The end of a long turn is all that the file holds in its last 256 KB: the record of its start is not there, and the end alone is strict.
    private fun longTurn(vararg end: String) = arrayOf(started(1)) + (1..4000).map { other(2) } + end

    @Test
    fun aLongTurnThatFailedIsFoundByItsEndAlthoughItsStartIsNotInTheEndOfTheFile() {
        rollout(*longTurn(complete(4, failure)))
        database(logRows = clientLogs)

        assertTrue(viaTurn())
    }

    @Test
    fun aLongGoodTurnIsNotDroppedWhenAnotherSessionOfTheFolderFailedAtTheSameMoment() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(*longTurn(complete(4)))
        rollout(started(2), complete(4, failure), id = second)
        database(logRows = clientLogs, threadRows = threadRow() + threadRow(id = second))

        assertFalse("the two disagree: nothing is certain", viaTurn())
    }

    @Test
    fun aLongFailedTurnAndAnotherFailureAtTheSameMomentAgree() {
        val second = "01a2430f-3e42-7d32-88c1-16954df86684"
        rollout(*longTurn(complete(4, failure)))
        rollout(started(2), complete(4, failure), id = second)
        database(logRows = clientLogs, threadRows = threadRow() + threadRow(id = second))

        assertTrue(viaTurn())
    }

    // The thread that the turn belongs to, read in the same pass as the end of the turn. It is the id that a restart resumes, so it is told only when it
    // is certain, and never the thread of another terminal.
    private fun outcome(
        since: Long = this.since,
        ended: Long = this.since + 5_000,
    ) = reader.outcome("codex", process, since, ended)

    private val second = "01a2430f-3e42-7d32-88c1-16954df86684"
    private val third = "01a2430f-3e42-7d32-88c1-16954df86685"

    @Test
    fun theProcessThatHoldsItsThreadGivesItsId() {
        rollout(started(1), complete(4))
        database()

        assertEquals(
            TurnOutcome(failed = false, sessionId = thread),
            outcome(since = begin.toEpochMilli(), ended = begin.plusSeconds(5).toEpochMilli()),
        )
    }

    @Test
    fun aFailedTurnOfTheProcessGivesTheIdAndTheFailure() {
        rollout(started(1), complete(4, failure))
        database()

        assertEquals(TurnOutcome(failed = true, sessionId = thread), outcome())
    }

    @Test
    fun anInterruptedTurnGivesTheId() {
        rollout(started(1), aborted(4))
        database()

        assertEquals(thread, outcome().sessionId)
    }

    @Test
    fun theGuardianThreadThatTheProcessLoggedToDoesNotHideTheThreadOfTheUser() {
        val guardian = "01a2430f-3e42-7d32-88c1-16954df86685"
        rollout(started(1), complete(4))
        rollout(started(1), complete(4, failure), id = guardian)
        database(
            logRows = logs() + logs(thread = guardian),
            threadRows = threadRow() + threadRow(id = guardian, source = "guardian_review"),
        )

        assertEquals(TurnOutcome(failed = false, sessionId = thread), outcome())
    }

    @Test
    fun aProcessThatLoggedTwoThreadsOfAUserGivesNoId() {
        rollout(started(1), complete(4, failure))
        rollout(started(1), complete(4), id = second)
        database(logRows = logs() + logs(thread = second), threadRows = threadRow() + threadRow(id = second))

        assertEquals(TurnOutcome.None, outcome())
    }

    @Test
    fun anArchivedThreadOfTheProcessGivesNoId() {
        rollout(started(1), complete(4))
        database(threadRows = threadRow(archived = 1))

        assertNull(outcome().sessionId)
    }

    @Test
    fun aGuardianThreadAloneIsNoThreadOfTheProcessForTheId() {
        rollout(started(1), complete(4))
        database(threadRows = threadRow(source = "guardian_review"))

        assertNull(outcome().sessionId)
    }

    @Test
    fun aClientOfTheManagedServerGivesTheIdOfTheThreadThatMatchesItsTurn() {
        rollout(started(1), other(2), complete(4))
        database(logRows = clientLogs)

        assertEquals(TurnOutcome(failed = false, sessionId = thread), outcome(seenStart, seenEnd))
    }

    @Test
    fun theIdIsToldAlsoWhenTheTurnFailed() {
        rollout(started(1), complete(4, failure))
        database(logRows = clientLogs)

        assertEquals(TurnOutcome(failed = true, sessionId = thread), outcome(seenStart, seenEnd))
    }

    @Test
    fun noThreadThatMatchesGivesNoId() {
        rollout(started(1), complete(4))
        database(logRows = clientLogs)

        assertEquals(TurnOutcome.None, outcome(seenStart, begin.plusSeconds(20).toEpochMilli()))
        assertEquals(TurnOutcome.None, outcome(begin.plusSeconds(10).toEpochMilli(), seenEnd))
    }

    @Test
    fun twoThreadsThatMatchGiveNoIdAlthoughTheyAgreeOnTheFailure() {
        rollout(started(1), complete(4, failure))
        rollout(started(1), complete(4, failure), id = second)
        database(logRows = clientLogs, threadRows = threadRow() + threadRow(id = second))

        val outcome = outcome(seenStart, seenEnd)

        assertTrue("the failure is decided as before", outcome.failed)
        assertNull("which of the two is this terminal is not told", outcome.sessionId)
    }

    @Test
    fun aThreadOfTheFolderThatIsNoThreadOfATerminalIsNoCandidate() {
        // `codex exec` of an agent in the same folder ends at the same moment: it is no session of any terminal of the IDE.
        rollout(started(1), complete(4))
        rollout(started(1), complete(4), id = second)
        database(logRows = clientLogs, threadRows = threadRow() + threadRow(id = second, origin = "exec"))

        assertEquals(thread, outcome(seenStart, seenEnd).sessionId)
    }

    // Two and three Codex terminals in one folder. Each one's turn is seen by the plugin at its own title, and the turns overlap in time: the one that
    // began first ends last. Each terminal gets the thread whose turn it is, and no other.
    private fun overlapping() {
        rollout(started(1), complete(40))
        rollout(started(10), complete(25), id = second)
        rollout(started(20), complete(60), id = third)
        database(
            logRows = clientLogs,
            threadRows =
                threadRow(updated = begin.plusSeconds(40).toEpochMilli()) +
                    threadRow(id = second, updated = begin.plusSeconds(25).toEpochMilli()) +
                    threadRow(id = third, updated = begin.plusSeconds(60).toEpochMilli()),
        )
    }

    private fun seen(
        started: Long,
        ended: Long,
    ) = outcome(begin.plusSeconds(started).plusMillis(15).toEpochMilli(), begin.plusSeconds(ended).plusMillis(10).toEpochMilli())

    @Test
    fun threeTerminalsOfOneFolderWithOverlappingTurnsEachGetTheirOwnThread() {
        overlapping()

        assertEquals(thread, seen(1, 40).sessionId)
        assertEquals(second, seen(10, 25).sessionId)
        assertEquals(third, seen(20, 60).sessionId)
    }

    @Test
    fun twoTerminalsOfOneFolderEachGetTheirOwnThreadAndNeverTheOtherOne() {
        overlapping()

        assertEquals(second, seen(10, 25).sessionId)
        assertEquals(thread, seen(1, 40).sessionId)
        // A terminal whose turn ended at another moment than every thread's gets none, and not the thread of the neighbour.
        assertNull(seen(10, 33).sessionId)
        assertNull(seen(1, 31).sessionId)
    }

    @Test
    fun aTurnThatWasSeenLateFindsNoThreadAndNotTheThreadOfAnother() {
        overlapping()

        // The title of the second terminal was seen 3 s late: its own turn is outside the window, and the others end much later.
        assertNull(seen(10, 28).sessionId)
    }

    @Test
    fun threeTerminalsWhoseTurnsEndTogetherAreNotTold() {
        rollout(started(5), complete(40))
        rollout(started(6), complete(40), id = second)
        rollout(started(7), complete(41), id = third)
        database(
            logRows = clientLogs,
            threadRows =
                threadRow(updated = begin.plusSeconds(40).toEpochMilli()) +
                    threadRow(id = second, updated = begin.plusSeconds(40).toEpochMilli()) +
                    threadRow(id = third, updated = begin.plusSeconds(41).toEpochMilli()),
        )

        assertNull(seen(5, 40).sessionId)
        assertNull(seen(6, 40).sessionId)
        assertNull(seen(7, 41).sessionId)
    }
}
