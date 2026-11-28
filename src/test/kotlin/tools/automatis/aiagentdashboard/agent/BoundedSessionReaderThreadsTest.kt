package tools.automatis.aiagentdashboard.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tools.automatis.aiagentdashboard.asRead
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The threads of a reader: a few daemon threads of the plugin, no queue, and none left after the reader is closed, except the ones that
 * a blocked read holds. What blocked reads of one project hold, they hold in that project only.
 */
class BoundedSessionReaderThreadsTest {
    private val release = CountDownLatch(1)
    private val blockedReads = AtomicInteger()
    private val readers = mutableListOf<BoundedSessionReader>()
    private val scope = CoroutineScope(Dispatchers.Default)

    private fun reader(
        readers: Int = BoundedSessionReader.READERS,
        budget: Duration = 60.seconds,
        read: (ProcessId) -> SessionStatus? = { SessionStatus.SHELL },
    ) = BoundedSessionReader({ read(it).asRead() }, readers, budget, Semaphore(100)).also { this.readers += it }

    // A read that does not return until the test lets it go, and that an interrupt does not free, as the open of a pipe.
    private fun blocking(read: (ProcessId) -> SessionStatus? = { null }): (ProcessId) -> SessionStatus? =
        { process ->
            blockedReads.incrementAndGet()
            var freed = false
            while (!freed) {
                try {
                    release.await()
                    freed = true
                } catch (_: InterruptedException) {
                    // The open does not notice it.
                }
            }
            read(process)
        }

    private fun process(pid: Long) = ProcessId(pid, Instant.ofEpochSecond(pid))

    // The threads of an earlier test may be on their way out.
    @Before
    fun startWithoutReaderThreads() = awaitNoReaderThreads()

    @After
    fun stop() {
        release.countDown()
        readers.forEach { it.close() }
    }

    private fun readerThreads() = Thread.getAllStackTraces().keys.filter { it.name == BoundedSessionReader.THREAD_NAME && it.isAlive }

    private fun awaitNoReaderThreads() = awaitThreads { it.isEmpty() }

    private fun awaitThreads(condition: (List<Thread>) -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition(readerThreads())) {
            assertTrue("the reader threads are ${readerThreads()}", System.nanoTime() < deadline)
            Thread.onSpinWait()
        }
    }

    private fun awaitBlocked(count: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (blockedReads.get() < count) {
            assertTrue("the reads did not start", System.nanoTime() < deadline)
            Thread.onSpinWait()
        }
    }

    private fun <T> now(block: suspend () -> T): T = runBlocking { withTimeout(5.seconds) { block() } }

    private fun BoundedSessionReader.one(pid: Long) = now { statusOf(listOf(process(pid))).single() }

    @Test
    fun theReadsRunOnDaemonThreadsOfTheReaderWithARecognisableName() {
        var thread: Thread? = null
        val reader =
            reader(read = {
                thread = Thread.currentThread()
                SessionStatus.ASKS
            })

        assertEquals(SessionStatus.ASKS, reader.one(1).status)

        assertEquals(BoundedSessionReader.THREAD_NAME, thread?.name)
        assertTrue(thread?.isDaemon == true)
    }

    @Test
    fun blockedReadsHoldAtMostTheReadersOfTheReaderAndTheNextOneWaitsForAPermitAndGivesUp() {
        val reader = reader(budget = 100.milliseconds, read = blocking())
        scope.async { reader.statusOf((1L..BoundedSessionReader.READERS).map(::process)) }
        awaitBlocked(BoundedSessionReader.READERS)

        assertNull(reader.one(99).status)

        assertEquals(BoundedSessionReader.READERS, blockedReads.get())
        assertEquals("not one thread more than the readers", BoundedSessionReader.READERS, readerThreads().size)
    }

    // Two projects have two readers. Blocked reads in A hold all the readers of A and nothing of B.
    @Test
    fun blockedReadsInOneProjectDoNotDelayAReadInAnother() {
        val a = reader(readers = 2, read = blocking())
        val b = reader(readers = 2)
        scope.async { a.statusOf(listOf(process(1), process(2))) }
        awaitBlocked(2)

        assertEquals("all the readers of A are held", 2, blockedReads.get())
        assertEquals("B reads at once", SessionStatus.SHELL, b.one(3).status)
        assertEquals(SessionStatus.SHELL, b.one(4).status)
    }

    // The threads that are blocked in a read cannot be ended from outside, as the open of a pipe cannot: the test lets them go after the
    // reader was closed, and then no thread of the reader may be left.
    @Test
    fun closeLeavesNoThreadOfTheReaderRunningOnceTheBlockedReadsReturn() {
        val blocked = blocking()
        val reader = reader(read = { process -> if (process.pid == 1L) blocked(process) else SessionStatus.SHELL })
        assertEquals(SessionStatus.SHELL, reader.one(50).status)
        scope.async { reader.statusOf(listOf(process(1))) }
        awaitBlocked(1)

        reader.close()

        assertNull("after the close no read is taken", reader.one(51).status)
        // The idle thread of the first read ends with the shutdown; the blocked one stays.
        awaitThreads { it.size <= 1 }
        assertEquals("the blocked thread is still there", 1, readerThreads().size)
        release.countDown()
        awaitNoReaderThreads()
    }

    // The readers of the application count their threads in one budget, which is not made again with a reader.
    @Test
    fun theReadersOfTheApplicationCountTheirThreadsInOneBudgetThatSurvivesTheirClose() {
        val before = ReaderThreads.units.availablePermits
        val a = BoundedSessionReader({ blocking()(it).asRead() }, budget = 100.milliseconds).also { readers += it }
        now { a.statusOf(listOf(process(1), process(2))) }
        awaitBlocked(2)
        a.close()

        val b = BoundedSessionReader({ SessionStatus.SHELL.asRead() }, budget = 100.milliseconds).also { readers += it }
        assertEquals("a reader that is made after a close sees what the first took", before - 2, ReaderThreads.units.availablePermits)
        assertEquals(SessionStatus.SHELL, b.one(3).status)

        release.countDown()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (ReaderThreads.units.availablePermits < before) {
            assertTrue("the units did not come back", System.nanoTime() < deadline)
            Thread.onSpinWait()
        }
    }
}
