package tools.automatis.aiagentdashboard.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeoutOrNull
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Reads session files, their status and session id, so that a read that never returns cannot stall or starve anybody. One reader belongs to one
 * project, and owns the threads that it reads on. The rule:
 * 1. A result is never shared. A caller gets a read that began after it asked, for the full [ProcessId] that it asked about, and
 *    every outcome carries a [ReadMarkers] marker: the one that the worker took when it began the read, or the one that the caller took
 *    when it gave up. Markers order outcomes; the order in which outcomes arrive does not matter.
 * 2. One read runs at a time for a session file, which is the file of the pid. A caller whose file is busy waits, suspended, until the
 *    read ends, and then takes its turn. A read that has held the file for longer than the budget is blocked: a caller that finds it
 *    gives up at once.
 * 3. A caller whose turn has come waits, suspended, for one of [readers] permits of this reader and for one unit of [threads], the
 *    budget of reader threads of the whole application. The worker gives both back when its read ends, also when the caller has left,
 *    and only then frees the file. So a reader runs at most [readers] reads at a time, and the successor of a read finds its permit free.
 * 4. The callers of one call, a batch, read concurrently and share one deadline, [budget]. An outcome counts only if it is stored
 *    before the deadline. After it the callers that have no outcome give up, with a marker of that moment, and take nothing with
 *    them, and the result of a read that ends later is dropped.
 *
 * The open of a file can block without end: a named pipe that replaced the file waits for a writer. The JDK has no open that cannot
 * block and no way to check the type of an opened file without a second look-up by path, so the open is not made safe. Blocked reads
 * hold at most [readers] threads of this reader, and the units of [threads] that they hold stay taken after [close] until the read
 * returns, so reopening a project cannot make them add up beyond the budget of the application. The thread of a blocked read returns
 * when a writer opens the pipe or the IDE ends, and its stack holds the code of the plugin, which keeps the class loader of the plugin
 * in memory after an unload until it returns.
 *
 * The threads are daemon threads of a pool with no queue and no limit, which only a read that holds both a permit and a unit can use,
 * so the pool never refuses a read before [close], and a thread is made only when none is idle.
 *
 * @param read reads the file of the process, and never throws
 * @param readers how many reads of this reader can run at a time, and so how many threads its blocked reads can hold
 * @param budget how long the callers of a batch wait, in all, for their results
 * @param threads the units of reader threads that the readers of the application share
 * @param time the clock that tells how long a read has held its file
 */
internal class BoundedSessionReader(
    private val read: (ProcessId) -> SessionRead?,
    readers: Int = READERS,
    private val budget: Duration = BUDGET,
    private val threads: Semaphore = ReaderThreads.units,
    private val time: TimeSource = TimeSource.Monotonic,
) : AutoCloseable {
    /** The read that holds a file, the moment it took the file, and its result, which only the caller that started it takes. */
    private class Running(
        val since: TimeMark,
    ) {
        val result = CompletableDeferred<ReadResult?>()
    }

    private val running = ConcurrentHashMap<Long, Running>()
    private val permits = Semaphore(readers)
    private val workers =
        ThreadPoolExecutor(
            0,
            Int.MAX_VALUE,
            IDLE_SECONDS,
            TimeUnit.SECONDS,
            SynchronousQueue(),
            ThreadFactory { task -> Thread(task, THREAD_NAME).apply { isDaemon = true } },
        )

    /**
     * The outcome for each of [processes], in the order of [processes]: all of them read concurrently, as children of one timed
     * scope. An outcome is stored in its slot only before the deadline of the batch, so a read that ends after it, also one that ends
     * before the scope has cancelled it, leaves its slot to the attempt that gave up. Each child writes its own slot, and the scope
     * returns only when every child is done, which is also what makes the writes visible to this caller: no lock is needed.
     */
    suspend fun statusOf(processes: List<ProcessId>): List<ReadResult> {
        val deadline = time.markNow() + budget
        val outcomes = arrayOfNulls<ReadResult>(processes.size)
        withTimeoutOrNull(budget) {
            processes.forEachIndexed { index, process ->
                launch {
                    val outcome = readOf(process)
                    if (!deadline.hasPassedNow()) outcomes[index] = outcome
                }
            }
        }
        return outcomes.map { it ?: gaveUp() }
    }

    /** Shuts the threads down: the idle ones end, and a blocked one stays until its read returns. */
    override fun close() {
        workers.shutdownNow()
    }

    private fun gaveUp() = ReadResult(ReadMarkers.next(), null)

    private suspend fun readOf(process: ProcessId): ReadResult {
        val mine = takeFile(process) ?: return gaveUp()
        var permit = false
        var unit = false
        var handedOver = false
        try {
            permits.acquire()
            permit = true
            threads.acquire()
            unit = true
            try {
                workers.execute {
                    var result: ReadResult? = null
                    try {
                        val marker = ReadMarkers.next()
                        val content = read(process)
                        result = ReadResult(marker, content?.status, content?.sessionId)
                    } finally {
                        threads.release()
                        permits.release()
                        running.remove(process.pid, mine)
                        mine.result.complete(result)
                    }
                }
                handedOver = true
            } catch (_: RejectedExecutionException) {
                return gaveUp()
            }
            return mine.result.await() ?: gaveUp()
        } finally {
            if (!handedOver) {
                if (unit) threads.release()
                if (permit) permits.release()
                running.remove(process.pid, mine)
                mine.result.complete(null)
            }
        }
    }

    // Waits until the file is free and takes it, or gives null when a blocked read holds it.
    private suspend fun takeFile(process: ProcessId): Running? {
        while (true) {
            // A claim is made only for a file that looks free, and putIfAbsent settles a race for it.
            val other =
                running[process.pid] ?: Running(time.markNow()).let { mine -> running.putIfAbsent(process.pid, mine) ?: return mine }
            if (other.since.elapsedNow() > budget) return null
            other.result.await()
        }
    }

    companion object {
        /** How many reads of session files run at a time in a project, and so how many threads blocked reads can hold. */
        const val READERS = 4

        /** The name of the threads that read session files. */
        const val THREAD_NAME = "AI Agent Dashboard session file reader"

        private const val IDLE_SECONDS = 10L

        /** How long the callers of a batch wait, in all, for their results. A read takes microseconds. */
        val BUDGET = 1.seconds
    }
}

/**
 * The budget of reader threads of the whole application: the units that the readers of the projects share, so that threads that are
 * left blocked by a project that was closed count until they return, and the readers that are made afterwards cannot add more threads
 * on top. It holds only a semaphore of the platform, so it keeps no class of the plugin alive, and the blocked threads, which do, are
 * the only things that outlive the plugin. It lives in the class loader of the plugin, so an update without a restart starts a new
 * budget; the threads that the old one left blocked are then not counted, and each update is an act of the user.
 *
 * The limit, plainly: a count that survives a project is shared by all projects, so while blocked reads use all the units up, no
 * reader of any project can start a read, and the Claude Code terminals of every project show no session-file state: a turn that
 * ends shows Your Turn and the clock is not shown. Titles, the detection of harnesses and the other harnesses are not affected, and a
 * unit comes back when its blocked read returns. Whoever can block a read can also write any `status` and `sessionId` into the session files.
 */
internal object ReaderThreads {
    /** Three projects can block all their readers at the same time before a fourth is left without a thread. */
    const val UNITS = BoundedSessionReader.READERS * 3

    val units = Semaphore(UNITS)
}
