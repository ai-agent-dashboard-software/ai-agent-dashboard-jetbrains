package tools.automatis.aiagentdashboard.agent

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

/** The reads of the files of Grok and Codex are bounded: a read that does not return stalls nobody and holds one unit of the thread budget. */
class BoundedTurnReaderTest {
    private val release = CountDownLatch(1)
    private val readers = mutableListOf<BoundedTurnReader>()
    private val process = ProcessId(7, Instant.ofEpochSecond(7))

    private fun reader(
        units: Int = 4,
        threads: Semaphore = Semaphore(units),
        read: TurnFailures,
    ) = BoundedTurnReader(read, 300.milliseconds, threads).also { readers += it }

    @After
    fun close() {
        release.countDown()
        readers.forEach(BoundedTurnReader::close)
    }

    @Test
    fun theAnswerOfTheReadIsTheAnswerOfTheReader() =
        runBlocking {
            val seen = mutableListOf<Triple<String, ProcessId, Long>>()
            val reader = reader { harnessId, process, since, _ -> seen.add(Triple(harnessId, process, since)).let { true } }

            assertTrue(reader.failed("grok", process, 5, 5))
            assertEquals(listOf(Triple("grok", process, 5L)), seen)
        }

    @Test
    fun aReadThatSaysNoFailureIsFalse() =
        runBlocking {
            assertFalse(reader { _, _, _, _ -> false }.failed("codex", process, 0, 0))
        }

    @Test
    fun aReadThatThrowsIsFalse() =
        runBlocking {
            assertFalse(reader { _, _, _, _ -> throw IllegalStateException("broken") }.failed("codex", process, 0, 0))
        }

    @Test
    fun aReadThatDoesNotReturnInTheBudgetIsFalseAndHoldsItsUnitUntilItReturns() =
        runBlocking {
            val threads = Semaphore(1)
            val reader = reader(threads = threads) { _, _, _, _ -> release.await(30, TimeUnit.SECONDS).let { true } }

            assertFalse(reader.failed("grok", process, 0, 0))
            assertEquals("the blocked read still holds its unit", 0, threads.availablePermits)

            release.countDown()
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (threads.availablePermits == 0 && System.nanoTime() < end) Thread.sleep(10)
            assertEquals("the unit comes back when the read returns", 1, threads.availablePermits)
        }

    @Test
    fun withoutAFreeUnitNothingIsReadAndTheAnswerIsFalse() =
        runBlocking {
            var reads = 0
            val reader = reader(threads = Semaphore(1).also { assertTrue(it.tryAcquire()) }) { _, _, _, _ -> true.also { reads++ } }

            assertFalse(reader.failed("grok", process, 0, 0))
            assertEquals(0, reads)
        }

    @Test
    fun theUnitIsGivenBackAfterEachRead() =
        runBlocking {
            val threads = Semaphore(1)
            val reader = reader(threads = threads) { _, _, _, _ -> true }

            repeat(5) { assertTrue(reader.failed("grok", process, 0, 0)) }

            assertEquals(1, threads.availablePermits)
        }

    @Test
    fun aClosedReaderReadsNothingAndKeepsNoUnit() =
        runBlocking {
            val threads = Semaphore(1)
            val reader = reader(threads = threads) { _, _, _, _ -> true }
            reader.close()

            assertFalse(reader.failed("grok", process, 0, 0))
            assertEquals(1, threads.availablePermits)
        }

    private fun waitFor(condition: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition() && System.nanoTime() < end) Thread.sleep(10)
    }

    @Test
    fun aFailureThatTheReadFindsAfterTheBudgetIsToldToTheCaller() =
        runBlocking {
            val late = AtomicInteger()
            val reader = reader { _, _, _, _ -> release.await(30, TimeUnit.SECONDS).let { true } }

            assertFalse(reader.failed("codex", process, 0, 0) { late.incrementAndGet() })
            assertEquals("not yet: the read has not returned", 0, late.get())

            release.countDown()
            waitFor { late.get() > 0 }
            assertEquals(1, late.get())
        }

    @Test
    fun aReadThatFindsNoFailureAfterTheBudgetTellsNothing() =
        runBlocking {
            val late = AtomicInteger()
            val reader = reader { _, _, _, _ -> release.await(30, TimeUnit.SECONDS).let { false } }

            assertFalse(reader.failed("codex", process, 0, 0) { late.incrementAndGet() })
            release.countDown()
            Thread.sleep(200)

            assertEquals(0, late.get())
        }

    @Test
    fun aReadThatThrowsAfterTheBudgetTellsNothing() =
        runBlocking {
            val late = AtomicInteger()
            val reader =
                reader { _, _, _, _ ->
                    release.await(30, TimeUnit.SECONDS)
                    throw IllegalStateException("broken")
                }

            assertFalse(reader.failed("codex", process, 0, 0) { late.incrementAndGet() })
            release.countDown()
            Thread.sleep(200)

            assertEquals(0, late.get())
        }

    @Test
    fun aReadThatAnswersInTheBudgetNeverTellsLate() =
        runBlocking {
            val late = AtomicInteger()
            val reader = reader { _, _, _, _ -> true }

            assertTrue(reader.failed("codex", process, 0, 0) { late.incrementAndGet() })
            Thread.sleep(100)

            assertEquals(0, late.get())
        }
}
