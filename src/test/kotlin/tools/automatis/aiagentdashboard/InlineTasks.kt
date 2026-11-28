package tools.automatis.aiagentdashboard

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionRead
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.harness.ProcessId
import kotlin.time.Duration.Companion.seconds

/**
 * Runs the suspend tasks of the tracker in the thread of the test. A task runs at once up to its first suspension, and goes on in the
 * thread that resumes it, so a test that holds a read in a `CompletableDeferred` decides the order of the looks without a thread and
 * without a sleep. What a task throws is kept, and [rethrow] raises it in the test.
 */
object InlineTasks {
    // A supervisor: a task that fails must not cancel the scope for the tasks of the tests that run after it.
    private val failures = mutableListOf<Throwable>()
    private val jobs = mutableListOf<Job>()
    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, error -> failures += error })

    /** Starts [block] and runs it until it suspends, also when a task starts another one while it runs. */
    fun run(block: suspend () -> Unit): Job {
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { block() }
        jobs += job
        rethrow()
        return job
    }

    /** The point after which [settle] waits for the tasks: call it at the start of the test that settles. */
    fun mark(): Int = jobs.size

    /** Waits until every task that was started after [mark] has ended, for tests that hold a real timeout. */
    fun settle(mark: Int) {
        runBlocking { withTimeout(30.seconds) { jobs.drop(mark).joinAll() } }
        rethrow()
    }

    /** Raises the first failure of a task, and forgets them all. */
    fun rethrow() {
        val first = failures.firstOrNull() ?: return
        failures.clear()
        throw first
    }
}

/** What a session file with this status and no session id says: the tests that are about the status only read files like it. */
internal fun SessionStatus?.asRead(): SessionRead? = this?.let { SessionRead(it, null) }

/** The reader of a tracker that has no session file: every attempt gives no status. */
val noOutcomes: suspend (List<ProcessId>) -> List<ReadResult> = { processes -> processes.map { ReadResult(ReadMarkers.next(), null) } }
