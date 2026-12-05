package tools.automatis.aiagentdashboard.agent

import com.intellij.openapi.diagnostic.Logger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Runs the [TurnFailures] of an agent on threads of its own, so that a file that cannot be opened (a named pipe in the place of the file waits for
 * a writer for ever) or a program that does not return (the `sqlite3` of the thread database has its own timeout, which is the only other bound)
 * stalls neither the flush that decides the end of a turn nor any other reader. The same rules as of [BoundedSessionReader], in short: the threads
 * are daemon threads that take one unit of [threads], the budget of reader threads of the whole application, and give it back when the read
 * returns, not when the caller leaves; a caller that finds no unit free, or waits longer than [budget], gets false, which is what the tracker takes
 * for "not certain", and shows as before. A read that gives its answer after the budget is not lost: when it found a failure, the caller is told
 * through `onLate` (on the thread of the read), and decides whether the turn is still the one that was read.
 */
internal class BoundedTurnReader(
    private val read: TurnFailures,
    private val budget: Duration = BUDGET,
    private val threads: Semaphore = ReaderThreads.units,
) : AutoCloseable {
    private val workers =
        ThreadPoolExecutor(
            0,
            Int.MAX_VALUE,
            IDLE_SECONDS,
            TimeUnit.SECONDS,
            SynchronousQueue(),
            ThreadFactory { task -> Thread(task, BoundedSessionReader.THREAD_NAME).apply { isDaemon = true } },
        )

    /**
     * Whether the last turn of [process] failed, as [TurnFailures.failed] says it for the turn from [since] to [ended], or false when the read is not done
     * in the budget. A read that is not done in the budget goes on, and when it finds a failure after all, [onLate] is called once, on the thread of the
     * read, and never when the answer came in time. A read that finds no failure, or none that is certain, tells nothing.
     */
    suspend fun failed(
        harnessId: String,
        process: ProcessId,
        since: Long,
        ended: Long,
        onLate: () -> Unit = {},
    ): Boolean = outcome(harnessId, process, since, ended) { if (it.failed) onLate() }.failed

    /**
     * What [TurnFailures.outcome] says of the turn from [since] to [ended]: the failure and the session of the turn, or [TurnOutcome.None] when the read is not
     * done in the budget. A read that is not done in the budget goes on, and when it finds a failure or a session after all, [onLate] gets its outcome once, on
     * the thread of the read, and never when the answer came in time. A read that finds neither tells nothing.
     */
    suspend fun outcome(
        harnessId: String,
        process: ProcessId,
        since: Long,
        ended: Long,
        onLate: (TurnOutcome) -> Unit = {},
    ): TurnOutcome {
        if (!threads.tryAcquire()) {
            log.debug("turn read of process ${process.pid} not made: no free reader thread")
            return TurnOutcome.None
        }
        val result = CompletableDeferred<TurnOutcome>()
        val began = System.nanoTime()
        try {
            workers.execute {
                // The unit goes back before the answer is given, so that a caller that has the answer finds the unit free.
                val outcome =
                    try {
                        read.outcome(harnessId, process, since, ended)
                    } catch (_: RuntimeException) {
                        TurnOutcome.None
                    } finally {
                        threads.release()
                    }
                result.complete(outcome)
            }
        } catch (_: RejectedExecutionException) {
            threads.release()
            return TurnOutcome.None
        }
        val answer = withTimeoutOrNull(budget) { result.await() }
        if (answer != null) return answer
        log.debug("turn read of process ${process.pid} not done in $budget, it goes on")
        result.invokeOnCompletion { cause ->
            val millis = (System.nanoTime() - began) / NANOS_PER_MILLI
            val outcome = if (cause == null) result.getCompleted() else TurnOutcome.None
            log.debug(
                "turn read of process ${process.pid} done late, after $millis ms, failed=${outcome.failed}, session known=${outcome.sessionId != null}",
            )
            if (outcome != TurnOutcome.None) onLate(outcome)
        }
        return TurnOutcome.None
    }

    /** Shuts the threads down: the idle ones end, and a blocked one stays until its read returns. */
    override fun close() {
        workers.shutdownNow()
    }

    private companion object {
        const val IDLE_SECONDS = 10L
        const val NANOS_PER_MILLI = 1_000_000L
        val log = Logger.getInstance(BoundedTurnReader::class.java)

        /**
         * One read starts a program and reads the end of a file: it takes milliseconds, and on a busy computer seconds (0.5 to 4.3 s were measured under
         * the load of several builds). The flush waits that long before it shows Finished, and a failure that is found later still turns the row to Failed.
         */
        val BUDGET = 4.seconds
    }
}
