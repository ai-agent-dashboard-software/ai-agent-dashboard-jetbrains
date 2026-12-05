package tools.automatis.aiagentdashboard.codex

import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.Logger
import tools.automatis.aiagentdashboard.agent.TurnFailures
import tools.automatis.aiagentdashboard.agent.TurnOutcome
import tools.automatis.aiagentdashboard.harness.ProcessCwd
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.history.SessionIds
import tools.automatis.aiagentdashboard.history.SqliteReader
import tools.automatis.aiagentdashboard.history.USER_THREAD
import tools.automatis.aiagentdashboard.history.child
import tools.automatis.aiagentdashboard.history.instantOf
import tools.automatis.aiagentdashboard.history.newestCodexDatabase
import tools.automatis.aiagentdashboard.history.parseObject
import tools.automatis.aiagentdashboard.history.readTail
import tools.automatis.aiagentdashboard.history.text
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.time.Duration

/**
 * Tells from the files of Codex in [codex] (`.codex` of the user's home) whether the last turn of a Codex process ended with an error. A turn that
 * ends writes `task_complete` to the rollout file of its thread, with an `error` object only when it failed (after the retries of Codex); a turn that
 * the user interrupts writes `turn_aborted` instead, and a normal end has no `error`. The record is written within a few milliseconds of the change of
 * the title of the terminal to rest, before or after it.
 *
 * The rollout file of a process is found only when the process holds its thread itself: a Codex that runs on its own app server (one that is started with
 * `-c` options does; whether it is also the way without a managed app server was not tested) logs every line of its thread to `logs_<n>.sqlite` with
 * `process_uuid` `pid:<process id>:<uuid>` and the id of the thread. The thread must be one of a user (see [USER_THREAD]: guardian reviews and subagents log
 * under the same process) and the only one that the process logged in the last seconds of the turn; its `rollout_path` in `state_<n>.sqlite` must lie in
 * [codex]. A Codex that is a client of the managed app server of the user leaves no thread under its own process id: the server holds the thread, and
 * nothing ties the terminal to it with certainty, so nothing is known and the turn is shown as before. Two Codex sessions in the same folder are never
 * mixed up, because the process id is what ties a thread.
 *
 * The files hold the whole conversation, so the reader takes ids and one path from the databases, and from the end of the rollout file (the last
 * [TAIL] bytes) only the type of the records `task_started`, `task_complete` and `turn_aborted`, the presence of `error` and the time. The turn that has
 * just ended is the last record of those after the last `task_started`, and it counts when it is dated not before the time that the caller gives, so an
 * older failure never marks a later turn. Nothing of the files is kept or logged. The caller must not call it on the event dispatch thread.
 *
 * The same read tells which thread the turn belongs to ([outcome]), which is the session that a restart of the IDE resumes with `codex resume <id>`. It is
 * the thread of a user that the process holds, or, for a client of the managed app server, the one thread of the folder whose turn matches the two moments of
 * the turn. Two matching threads (two terminals of one folder whose turns end together) give no id: the id of another terminal is worse than none.
 */
internal class CodexTurns(
    private val codex: Path,
    private val sqlite: SqliteReader = SqliteReader(timeout = Duration.ofSeconds(1)),
    private val now: () -> Long = System::currentTimeMillis,
    private val cwdOf: (ProcessId) -> Path? = ProcessCwd::of,
) : TurnFailures {
    override fun failed(
        harnessId: String,
        process: ProcessId,
        since: Long,
        ended: Long,
    ): Boolean = outcome(harnessId, process, since, ended).failed

    override fun outcome(
        harnessId: String,
        process: ProcessId,
        since: Long,
        ended: Long,
    ): TurnOutcome =
        try {
            val own = threadsOf(process, since)
            when {
                own == null -> none("the log database of the process cannot be read")
                own.size > MAX_THREADS -> none("the process logged more than $MAX_THREADS threads")
                own.isNotEmpty() -> byProcess(own, since)
                else -> byTurn(process, since, ended)
            }
        } catch (e: IOException) {
            none("a file could not be read (${e.javaClass.simpleName})")
        } catch (e: RuntimeException) {
            none("the read failed (${e.javaClass.simpleName})")
        }

    // Nothing is known of the turn; the reason goes to the debug log.
    private fun none(reason: String): TurnOutcome = TurnOutcome.None.also { log.debug("codex turn: $reason") }

    // The ids of the threads that the process logged lately (empty for a client of a managed app server), or null when the log cannot be read.
    private fun threadsOf(
        process: ProcessId,
        since: Long,
    ): List<String>? {
        val logs = newestCodexDatabase(codex, "logs") ?: return null
        val from = maxOf(since - TurnFailures.WINDOW_BEFORE_MILLIS, now() - RECENT_MILLIS) / 1000
        return sqlite
            .query(
                logs,
                "SELECT DISTINCT thread_id AS id FROM logs WHERE ts >= ? AND process_uuid LIKE ? AND thread_id IS NOT NULL LIMIT ?",
                listOf(from, "pid:${process.pid}:%", MAX_THREADS + 1),
            ) { SessionIds.forCommand("codex", it.string("id")) }
            ?.filterNotNull()
            ?.distinct()
    }

    // The process holds its thread: of the threads that it logged, exactly one is the thread of a user (the others are guardian reviews and subagents), and
    // that is its thread. Its last turn is the one if it ended after the work began.
    private fun byProcess(
        threads: List<String>,
        since: Long,
    ): TurnOutcome {
        val state = newestCodexDatabase(codex, "state") ?: return TurnOutcome.None
        val rows =
            sqlite
                .query(
                    state,
                    "SELECT id AS id, rollout_path AS path FROM threads WHERE archived = 0 AND $USER_THREAD " +
                        "AND id IN (${placeholders(threads)})",
                    threads,
                ) { Candidate(SessionIds.forCommand("codex", it.string("id")), it.string("path"), null) }
                ?.filterNotNull() ?: return TurnOutcome.None
        if (rows.size > 1) return none("the process logged ${rows.size} threads of a user, so none is its own")
        val row = rows.singleOrNull() ?: return TurnOutcome.None
        val turn = row.path?.let(::inside)?.let(::lastTurn)
        return TurnOutcome(
            failed = turn != null && turn.failed && turn.endedAt >= since - TurnFailures.WINDOW_BEFORE_MILLIS,
            sessionId = row.id,
        )
    }

    private fun placeholders(values: List<String>): String = values.joinToString(",") { "?" }

    // A client of a managed app server has no thread under its own process id. Its turn is the last turn of a thread of a user in the folder of the
    // process that was written at the end of the turn, and that began at the moment the title went to work and ended at the moment it went to rest, to
    // within the windows of [TurnFailures]. One such turn decides; several decide only when they all say the same; none leaves the turn as it was.
    private fun byTurn(
        process: ProcessId,
        since: Long,
        ended: Long,
    ): TurnOutcome {
        val folder =
            cwdOf(process)
                ?: return TurnOutcome.None.also {
                    log.debug(
                        "codex turn: the folder of process ${process.pid} is not known, no turn is looked for",
                    )
                }
        val state =
            newestCodexDatabase(codex, "state")
                ?: return TurnOutcome.None.also { log.debug("codex turn: the thread database is not found") }
        val margin = TurnFailures.WINDOW_BEFORE_MILLIS + DATABASE_LAG_MILLIS
        val paths =
            sqlite
                .query(
                    state,
                    """
                    SELECT id AS id, rollout_path AS path, COALESCE(updated_at_ms, updated_at * 1000) AS updated FROM threads
                    WHERE cwd = ? AND archived = 0 AND source <> 'exec' AND $USER_THREAD
                      AND COALESCE(updated_at_ms, updated_at * 1000) BETWEEN ? AND ?
                    LIMIT ?
                    """.trimIndent(),
                    listOf(
                        folder.toString(),
                        ended - margin,
                        ended + TurnFailures.WINDOW_AFTER_MILLIS + DATABASE_LAG_MILLIS,
                        MAX_THREADS + 1,
                    ),
                ) { Candidate(SessionIds.forCommand("codex", it.string("id")), it.string("path"), it.long("updated")) }
                ?.filterNotNull() ?: return none("the thread database could not be asked")
        if (paths.size > MAX_THREADS) return none("more than $MAX_THREADS threads of the folder ended in the window")
        val verdicts = paths.map { candidate -> verdict(candidate, since, ended) }
        if (log.isDebugEnabled) {
            log.debug(
                "codex turn: process ${process.pid}, work seen from $since to $ended, ${paths.size} candidate threads: " +
                    verdicts.joinToString("; ") { it.describe(since, ended) },
            )
        }
        val matching = verdicts.filter { it.matches }
        val failed = matching.isNotEmpty() && matching.all { it.turn?.failed == true }
        // Which thread this terminal runs is told only when one thread matches: with two, one of them is another terminal's.
        val session = matching.singleOrNull()?.candidate?.id
        log.debug("codex turn: ${matching.size} matching threads, failed=$failed, thread known=${session != null}")
        return TurnOutcome(failed, session)
    }

    /** A thread of the folder that was written at the end: its id, its rollout file and when it was written. */
    private class Candidate(
        val id: String?,
        val path: String?,
        val updated: Long?,
    )

    private class Verdict(
        val candidate: Candidate,
        val turn: Turn?,
        val startFits: Boolean,
        val endFits: Boolean,
    ) {
        val matches get() = startFits && endFits

        // Ids of threads, times in milliseconds relative to the moments that the plugin saw, and what each of the two ends did; nothing of the files.
        fun describe(
            since: Long,
            ended: Long,
        ): String =
            "${candidate.id} written ${candidate.updated?.minus(ended)} from the end, " +
                if (turn == null) {
                    "no turn that ended in the file"
                } else {
                    "began ${turn.startedAt?.minus(
                        since,
                    ) ?: "before the end of the file"} from the start (fits=$startFits), ended ${turn.endedAt - ended} from the end " +
                        "(fits=$endFits), failed=${turn.failed}"
                }
    }

    private fun verdict(
        candidate: Candidate,
        since: Long,
        ended: Long,
    ): Verdict {
        val turn = candidate.path?.let(::inside)?.let(::lastTurn)
        return Verdict(
            candidate,
            turn,
            // A start that is not in the end of the file belongs to a long turn, which began long before the work was seen to end: it fits, and the
            // end, which is strict, and the rule that all matches agree tell the turns apart.
            startFits = turn != null && (turn.startedAt?.let { begins(it, since, ended) } ?: true),
            endFits = turn?.let { fits(it.endedAt, ended) } == true,
        )
    }

    // Whether a turn that began at [record] is of the work that the plugin saw from [since] to [ended]. The title shows work before the turn: Codex
    // starts (servers, hooks of the prompt) and the title shows the spinner of the start, which goes on into the turn when the user typed meanwhile,
    // so a turn can begin many seconds after the work was seen to begin. Only the end must be exact; the start must not be earlier than the work (less
    // the lag of the title) and must be before the end. A turn whose start is not in the read part of the file is a long one and fits.
    private fun begins(
        record: Long,
        since: Long,
        ended: Long,
    ): Boolean = record >= since - TurnFailures.WINDOW_BEFORE_MILLIS && record <= ended + TurnFailures.WINDOW_AFTER_MILLIS

    // Whether a record dated [record] is of the moment [seen] at which the plugin saw the title change.
    private fun fits(
        record: Long,
        seen: Long,
    ): Boolean = record >= seen - TurnFailures.WINDOW_BEFORE_MILLIS && record <= seen + TurnFailures.WINDOW_AFTER_MILLIS

    // The path from the database counts only when it names a file in the directory of Codex.
    private fun inside(path: String): Path? =
        try {
            Path.of(path).toRealPath().takeIf { it.startsWith(codex.toRealPath()) && Files.isRegularFile(it) }
        } catch (_: IOException) {
            null
        } catch (_: InvalidPathException) {
            null
        }

    /** The last turn of a rollout file that ended: when it began (null when its start is not in the end of the file), when it ended, and whether it failed. */
    private class Turn(
        val startedAt: Long?,
        val endedAt: Long,
        val failed: Boolean,
    )

    // The last turn in the end of the rollout file, or null when the last record of a turn is the start of one that has not ended.
    private fun lastTurn(rollout: Path): Turn? {
        var started: Long? = null
        var last: Turn? = null
        for (line in readTail(rollout, TAIL).orEmpty().lineSequence()) {
            if (!MARKS.any(line::contains)) continue
            val record = parseObject(line) ?: continue
            val payload = record.child("payload") ?: continue
            if (record.text("type") != "event_msg") continue
            val at = instantOf(record["timestamp"])?.toEpochMilli() ?: continue
            when (payload.text("type")) {
                "task_started" -> {
                    started = at
                    last = null
                }

                "task_complete" -> {
                    last = Turn(started, at, payload.child("error") != null)
                }

                "turn_aborted" -> {
                    last = Turn(started, at, failed = false)
                }
            }
        }
        return last
    }

    private companion object {
        val log = Logger.getInstance(CodexTurns::class.java)
        const val TAIL = 256 * 1024

        // Only the last seconds of the log are looked at, so that the read of a long turn does not scan the log of the whole turn.
        const val RECENT_MILLIS = 30_000L
        const val MAX_THREADS = 8

        // The thread database is written a moment after the rollout file.
        const val DATABASE_LAG_MILLIS = 2_000L
        val MARKS = listOf("\"task_started\"", "\"task_complete\"", "\"turn_aborted\"")
    }
}
