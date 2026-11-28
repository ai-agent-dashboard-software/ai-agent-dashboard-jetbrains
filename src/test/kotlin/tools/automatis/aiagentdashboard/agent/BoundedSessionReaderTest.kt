package tools.automatis.aiagentdashboard.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.asRead
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * The reader of the session files. A read that never returns, as the open of a named pipe, costs one thread and one permit and stalls
 * nobody else. The tests hold a read on a latch (the seam of the open), and nothing sleeps: what a test waits for is a counter that a
 * read sets, or the marker that the single thread of the callers runs after every caller has gone as far as it can.
 */
class BoundedSessionReaderTest {
    private val first = ProcessId(1, Instant.ofEpochSecond(1))
    private val second = ProcessId(2, Instant.ofEpochSecond(2))
    private val third = ProcessId(3, Instant.ofEpochSecond(3))

    // The callers run on one thread of their own: a caller that blocked it while it waited would stop all the others.
    private val callerThreads = Executors.newFixedThreadPool(1) { Thread(it).apply { isDaemon = true } }
    private val scope = CoroutineScope(callerThreads.asCoroutineDispatcher())

    private val started = AtomicInteger()
    private val ended = AtomicInteger()

    // What the files say now, by process; a read takes the status when it starts, and gives it when it ends. A read of a process that has
    // a gate waits for it.
    private val says = ConcurrentHashMap<ProcessId, SessionStatus>()
    private val gates = ConcurrentHashMap<ProcessId, CountDownLatch>()

    private fun read(process: ProcessId): SessionStatus? {
        val seen = says[process]
        started.incrementAndGet()
        gates[process]?.let { gate ->
            // An interrupt does not free it, as it does not free the open of a pipe.
            var freed = false
            while (!freed) {
                try {
                    gate.await()
                    freed = true
                } catch (_: InterruptedException) {
                    // The open does not notice it.
                }
            }
        }
        ended.incrementAndGet()
        return seen
    }

    private fun block(process: ProcessId) {
        gates[process] = CountDownLatch(1)
    }

    private fun release(process: ProcessId) = gates.remove(process)?.countDown()

    private val readersMade = mutableListOf<BoundedSessionReader>()

    // The units of reader threads of the application are many here, so that only the permits of a reader limit it.
    private fun reader(
        readers: Int = 3,
        budget: Duration = 5.seconds,
        time: TestTimeSource = TestTimeSource(),
        threads: Semaphore = Semaphore(100),
    ) = BoundedSessionReader({ read(it).asRead() }, readers, budget, threads, time).also { readersMade += it }

    @After
    fun stop() {
        gates.values.forEach { it.countDown() }
        readersMade.forEach { it.close() }
        callerThreads.shutdownNow()
    }

    private suspend fun BoundedSessionReader.statusOf(process: ProcessId): ReadResult = statusOf(listOf(process)).single()

    private fun <T> ask(block: suspend () -> T): Deferred<T> = scope.async { block() }

    private fun <T> await(call: Deferred<T>): T = runBlocking { withTimeout(10.seconds) { call.await() } }

    private fun statusOf(
        reader: BoundedSessionReader,
        process: ProcessId,
    ): SessionStatus? = await(ask { reader.statusOf(process) }).status

    // Runs after every caller that was asked before it has gone as far as it can: the single thread of the callers is first in, first out.
    private fun settleCallers() {
        callerThreads.submit {}.get(10, TimeUnit.SECONDS)
    }

    private fun awaitCount(
        counter: AtomicInteger,
        count: Int,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (counter.get() < count) {
            assertTrue("the count did not come", System.nanoTime() < deadline)
            Thread.onSpinWait()
        }
    }

    @Test
    fun aReadThatReturnsGivesItsStatus() {
        says[first] = SessionStatus.SHELL

        assertEquals(SessionStatus.SHELL, statusOf(reader(), first))
    }

    @Test
    fun aFileWithoutAStatusGivesAResultWithoutOne() {
        val result = await(ask { reader().statusOf(first) })

        assertNull(result.status)
        assertEquals("the read happened", 1, started.get())
    }

    @Test
    fun theMarkerOfAResultIsTakenWhenTheWorkerBeginsTheReadAndEachReadHasAGreaterOne() {
        var markerWhenReading = 0L
        val reader =
            BoundedSessionReader(
                {
                    markerWhenReading = ReadMarkers.latest()
                    null
                },
                threads = Semaphore(100),
            ).also { readersMade += it }

        val one = await(ask { reader.statusOf(first) })
        val two = await(ask { reader.statusOf(first) })

        assertEquals("the marker was taken before the read looked at the file", two.marker, markerWhenReading)
        assertTrue(one.marker < two.marker)
    }

    // The settling flush asks while a read that began before is still open: it gets a read that began after it asked, and that read
    // has the greater marker, whatever the order in which the looks planned their reads.
    @Test
    fun aCallerThatArrivesWhileAReadIsOpenGetsAReadThatBeganAfterItAsked() {
        says[first] = SessionStatus.OTHER
        block(first)
        val reader = reader()
        val early = ask { reader.statusOf(first) }
        awaitCount(started, 1)

        says[first] = SessionStatus.ASKS
        val settling = ask { reader.statusOf(first) }
        settleCallers()
        assertEquals("the settling caller waits for the file and starts nothing", 1, started.get())
        assertTrue(settling.isActive)
        release(first)

        val earlyResult = await(early)
        val settlingResult = await(settling)
        assertEquals("the early read saw the file as it was", SessionStatus.OTHER, earlyResult.status)
        assertEquals("the settling read saw the file as it is", SessionStatus.ASKS, settlingResult.status)
        assertTrue("and it began later", earlyResult.marker < settlingResult.marker)
        assertEquals(2, started.get())
    }

    // The order of the results is the order in which the reads BEGIN on a worker, not the order of the questions: a caller that asked
    // first and waited for its turn gets a greater marker than a read that began while it waited.
    @Test
    fun aCallerThatAskedFirstAndWaitedForItsTurnGetsAGreaterMarkerThanAReadThatBeganWhileItWaited() {
        block(first)
        val reader = reader()
        ask { reader.statusOf(first) }
        awaitCount(started, 1)
        val waiting = ask { reader.statusOf(first) }
        settleCallers()

        val beganMeanwhile = ReadMarkers.next()
        release(first)

        assertTrue(await(waiting).marker > beganMeanwhile)
    }

    // A process that replaced another with the same pid never takes what the read of the old one gives.
    @Test
    fun aProcessThatReusesAPidDoesNotGetTheStatusOfTheOldProcess() {
        val replacement = ProcessId(first.pid, Instant.ofEpochSecond(500))
        says[first] = SessionStatus.SHELL
        says[replacement] = SessionStatus.ASKS
        block(first)
        val reader = reader()
        val old = ask { reader.statusOf(first) }
        awaitCount(started, 1)

        val new = ask { reader.statusOf(replacement) }
        settleCallers()
        assertEquals("the replacement waits for the file of the pid", 1, started.get())
        release(first)

        assertEquals(SessionStatus.SHELL, await(old).status)
        assertEquals("the replacement read for itself", SessionStatus.ASKS, await(new).status)
        assertEquals(2, started.get())
    }

    @Test
    fun everyResultIsAFreshRead() {
        says[first] = SessionStatus.ASKS
        val reader = reader()
        assertEquals(SessionStatus.ASKS, statusOf(reader, first))

        says[first] = SessionStatus.OTHER

        assertEquals(SessionStatus.OTHER, statusOf(reader, first))
        assertEquals(2, started.get())
    }

    @Test
    fun aReadThatDoesNotReturnInTheBudgetIsNoResultAndTheCallerGoesOn() {
        block(first)

        assertNull(await(ask { reader(budget = 50.milliseconds).statusOf(first) }).status)
        assertEquals(1, started.get())
    }

    @Test
    fun theEndOfTheBudgetOfACallerStartsNoSecondRead() {
        block(first)
        val reader = reader(budget = 50.milliseconds)

        // Both callers wait for the same file, and both leave when their budget ends.
        val one = ask { reader.statusOf(first) }
        awaitCount(started, 1)
        val two = ask { reader.statusOf(first) }

        assertNull(await(one).status)
        assertNull(await(two).status)
        assertEquals("no read was started for the caller that waited", 1, started.get())
    }

    @Test
    fun whileABlockedReadOlderThanTheBudgetHoldsTheFileEveryCallerForItGetsNoResultAtOnce() {
        block(first)
        val time = TestTimeSource()
        // A budget that no test reaches: a caller that does not leave at once would make the test fail by its timeout.
        val reader = reader(budget = 60.seconds, time = time)
        ask { reader.statusOf(first) }
        awaitCount(started, 1)
        time += 61.seconds

        repeat(5) { assertNull(await(ask { reader.statusOf(first) }).status) }

        assertEquals("no second read started", 1, started.get())
    }

    @Test
    fun aBlockedFileDoesNotStopTheReadsOfTheOtherFiles() {
        says[second] = SessionStatus.SHELL
        block(first)
        val reader = reader()
        ask { reader.statusOf(first) }
        awaitCount(started, 1)

        assertEquals(SessionStatus.SHELL, statusOf(reader, second))
        assertEquals(SessionStatus.SHELL, statusOf(reader, second))
    }

    @Test
    fun whenTheBlockedReadReturnsTheReadsOfThatFileResume() {
        says[first] = SessionStatus.SHELL
        block(first)
        val time = TestTimeSource()
        val reader = reader(budget = 60.seconds, time = time)
        val blocked = ask { reader.statusOf(first) }
        awaitCount(started, 1)
        time += 61.seconds
        assertNull(await(ask { reader.statusOf(first) }).status)

        release(first)
        // The call that began the read ends when the worker has freed the file: only then is a retry certain to read.
        await(blocked)

        assertEquals(SessionStatus.SHELL, statusOf(reader, first))
    }

    // (2) The read that held the file ends and a caller of the same file takes its turn while the other permits are held by blocked
    // reads: the permit that the finishing worker gave back is the one that the successor takes.
    @Test
    fun aSuccessorIsAdmittedWhenTheFinishingReadGivesItsPermitBackAlthoughTheOtherReadersAreBusy() {
        says[first] = SessionStatus.SHELL
        block(first)
        block(second)
        val reader = reader(readers = 2, budget = 60.seconds)
        ask { reader.statusOf(first) }
        ask { reader.statusOf(second) }
        awaitCount(started, 2)
        val successor = ask { reader.statusOf(first) }
        settleCallers()
        assertEquals("both permits are held", 2, started.get())

        release(first)

        assertEquals(SessionStatus.SHELL, await(successor).status)
        assertEquals(3, started.get())
    }

    // A caller whose turn has come and who waits for a permit leaves when its budget ends, and takes nothing with it: not a permit, and
    // not the file.
    @Test
    fun aCallerThatLeavesWhileItWaitsForAPermitLeavesNothingBehind() {
        says[second] = SessionStatus.SHELL
        says[third] = SessionStatus.OTHER
        block(first)
        val reader = reader(readers = 1, budget = 60.seconds)
        ask { reader.statusOf(first) }
        awaitCount(started, 1)
        val leaving = ask { reader.statusOf(second) }
        settleCallers()
        leaving.cancel()
        settleCallers()

        // The permit count is intact: it has not been given back by the caller that left, and it is not lost.
        val next = ask { reader.statusOf(third) }
        settleCallers()
        assertEquals("the one permit is still held by the blocked read", 1, started.get())
        release(first)

        assertEquals(SessionStatus.OTHER, await(next).status)
        assertEquals("the file of the caller that left is free", SessionStatus.SHELL, statusOf(reader, second))
    }

    // The permit is the worker's: a caller that leaves while its read is blocked does not give it back.
    @Test
    fun aCallerThatLeavesWhileItsReadIsBlockedDoesNotGiveTheReadersPermitBack() {
        says[second] = SessionStatus.SHELL
        block(first)
        val reader = reader(readers = 1, budget = 60.seconds)
        val leaving = ask { reader.statusOf(first) }
        awaitCount(started, 1)
        leaving.cancel()
        settleCallers()

        val other = ask { reader.statusOf(second) }
        settleCallers()
        assertEquals("the blocked read still holds the only permit", 1, started.get())
        release(first)

        assertEquals(SessionStatus.SHELL, await(other).status)
    }

    @Test
    fun whenAllReadersAreBlockedAnotherFileWaitsForAPermitAndIsReadWhenOneFrees() {
        says[third] = SessionStatus.SHELL
        block(first)
        block(second)
        val reader = reader(readers = 2, budget = 60.seconds)
        ask { reader.statusOf(first) }
        ask { reader.statusOf(second) }
        awaitCount(started, 2)
        val waiting = ask { reader.statusOf(third) }
        settleCallers()
        assertEquals("no thread was made for it", 2, started.get())

        release(second)

        assertEquals(SessionStatus.SHELL, await(waiting).status)
    }

    @Test
    fun whenAllReadersAreBlockedAnotherFileGetsNoResultWhenItsBudgetEnds() {
        block(first)
        block(second)
        val reader = reader(readers = 2, budget = 50.milliseconds)
        ask { reader.statusOf(first) }
        ask { reader.statusOf(second) }
        awaitCount(started, 2)

        assertNull(await(ask { reader.statusOf(third) }).status)
        assertEquals(2, started.get())
    }

    // More callers than readers wait for one blocked file, on a dispatcher that has one thread: a caller that blocked its thread while
    // it waited would stop the others, and a caller that held a worker would starve the read.
    @Test
    fun callersThatWaitDoNotHoldAThreadSoMoreCallersThanReadersAllGetTheirResults() {
        says[first] = SessionStatus.SHELL
        block(first)
        val reader = reader(readers = 2)
        val callers = (1..6).map { ask { reader.statusOf(first) } }
        awaitCount(started, 1)
        settleCallers()
        assertEquals("one read, and five callers that wait for the file", 1, started.get())

        release(first)

        callers.forEach { assertEquals(SessionStatus.SHELL, await(it).status) }
    }

    @Test
    fun aReaderThatIsClosedGivesNoStatusAndKeepsNothing() {
        says[first] = SessionStatus.SHELL
        val units = Semaphore(1)
        val reader = reader(readers = 1, budget = 60.seconds, threads = units)
        reader.close()

        // The permit, the unit and the file are given back: a second call does not wait for them.
        assertNull(await(ask { reader.statusOf(first) }).status)
        assertNull(await(ask { reader.statusOf(first) }).status)
        assertEquals(1, units.availablePermits)
    }

    // Every outcome has a marker, also an attempt that gave up: the marker is taken when the caller gives up, so it is later than the
    // markers of the reads that began before.
    @Test
    fun anAttemptThatGaveUpHasAMarkerOfTheMomentItGaveUp() {
        block(first)
        val reader = reader(budget = 50.milliseconds)
        ask { reader.statusOf(first) }
        awaitCount(started, 1)
        val begun = ReadMarkers.latest()

        val gaveUp = await(ask { reader.statusOf(second) }).also { says.remove(second) }

        assertTrue("the second file read at once, and it began after the first", gaveUp.marker > begun || gaveUp.status == null)
        val blocked = await(ask { reader.statusOf(first) })
        assertNull(blocked.status)
        assertTrue("the marker is taken when the caller gives up", blocked.marker > begun)
    }

    // One deadline for a batch: twelve files and four readers that are all blocked make the callers wait one budget, not twelve.
    @Test
    fun aBatchOfManyFilesWithAllReadersBlockedWaitsOneBudgetNotOneForEachFile() {
        val processes = (1L..12L).map { ProcessId(it, Instant.ofEpochSecond(it)) }
        processes.take(4).forEach { block(it) }
        val budget = 300.milliseconds
        val reader = reader(readers = 4, budget = budget)

        val begun = System.nanoTime()
        val outcomes = await(ask { reader.statusOf(processes) })
        val took = (System.nanoTime() - begun) / 1_000_000

        assertEquals("every file has an outcome, in the order of the files", 12, outcomes.size)
        assertTrue("no outcome has a status", outcomes.all { it.status == null })
        assertEquals("only the four readers began a read", 4, started.get())
        assertTrue("one budget and not twelve: $took ms", took < 8 * budget.inWholeMilliseconds)
    }

    @Test
    fun theFilesOfABatchReadConcurrentlyAndTheOutcomesComeInTheOrderOfTheFiles() {
        says[first] = SessionStatus.ASKS
        says[second] = SessionStatus.SHELL
        says[third] = SessionStatus.OTHER
        block(first)
        val reader = reader()
        val batch = ask { reader.statusOf(listOf(first, second, third)) }
        awaitCount(started, 3)
        assertTrue("the first file is blocked, and the others were read at once", batch.isActive)
        release(first)

        assertEquals(listOf(SessionStatus.ASKS, SessionStatus.SHELL, SessionStatus.OTHER), await(batch).map { it.status })
    }

    @Test
    fun theFilesOfABatchThatGaveUpDoNotTakeTheResultsOfTheOnesThatFinished() {
        says[second] = SessionStatus.SHELL
        block(first)
        val reader = reader(budget = 200.milliseconds)

        val outcomes = await(ask { reader.statusOf(listOf(first, second)) })

        assertNull("the blocked file gave up when the deadline came", outcomes[0].status)
        assertEquals("the other kept its result", SessionStatus.SHELL, outcomes[1].status)
    }

    // The units of reader threads of the application: a reader takes one for each read, and the worker gives it back when its read ends.
    @Test
    fun aReadNeedsAUnitOfTheApplicationAndTheWorkerGivesItBackWhenTheReadEnds() {
        says[first] = SessionStatus.SHELL
        says[second] = SessionStatus.OTHER
        block(first)
        val units = Semaphore(1)
        val reader = reader(readers = 3, budget = 60.seconds, threads = units)
        ask { reader.statusOf(first) }
        awaitCount(started, 1)
        val waiting = ask { reader.statusOf(second) }
        settleCallers()
        assertEquals("a permit is free, but the application has no unit", 1, started.get())

        release(first)

        assertEquals(SessionStatus.OTHER, await(waiting).status)
    }

    // A reader that is closed leaves its blocked reads, and the units that they hold stay taken until they return: a new reader cannot
    // start more reads than the application has units, however often the project is reopened.
    @Test
    fun readersThatAreMadeAfterACloseDoNotAddThreadsBeyondTheBudgetOfTheApplication() {
        val units = Semaphore(5)
        val processes = (1L..12L).map { ProcessId(it, Instant.ofEpochSecond(it)) }
        processes.forEach { block(it) }
        val first = reader(readers = 3, budget = 100.milliseconds, threads = units)
        await(ask { first.statusOf(processes.take(3)) })
        first.close()
        val second = reader(readers = 3, budget = 100.milliseconds, threads = units)
        await(ask { second.statusOf(processes.subList(3, 6)) })
        second.close()
        val third = reader(readers = 3, budget = 100.milliseconds, threads = units)
        await(ask { third.statusOf(processes.subList(6, 9)) })

        assertEquals("three, then two: the budget of five is used up", 5, started.get())
        assertEquals(0, units.availablePermits)

        // When a blocked read returns, its unit comes back, and a read can begin.
        release(processes[0])
        awaitCount(ended, 1)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (units.availablePermits == 0) {
            assertTrue("the unit did not come back", System.nanoTime() < deadline)
            Thread.onSpinWait()
        }
        says[processes[9]] = SessionStatus.SHELL
        gates.remove(processes[9])
        val fourth = reader(readers = 3, threads = units)
        assertEquals(SessionStatus.SHELL, await(ask { fourth.statusOf(processes[9]) }).status)
    }

    // (a) The batch has one deadline, and an outcome is stored in its slot only before it: a read that ends after the deadline, also
    // before the scope has cancelled it, leaves the slot to the attempt that gave up. The clock of the reader is the test's.
    @Test
    fun aReadThatEndsAfterTheDeadlineOfTheBatchDoesNotFillItsSlot() {
        says[first] = SessionStatus.SHELL
        block(first)
        val time = TestTimeSource()
        val reader = reader(budget = 5.seconds, time = time)
        val batch = ask { reader.statusOf(listOf(first)) }
        awaitCount(started, 1)

        time += 6.seconds
        release(first)

        assertNull("the read ended after the deadline of the batch", await(batch).single().status)
    }

    @Test
    fun aReadThatEndsBeforeTheDeadlineOfTheBatchFillsItsSlot() {
        says[first] = SessionStatus.SHELL
        block(first)
        val time = TestTimeSource()
        val reader = reader(budget = 5.seconds, time = time)
        val batch = ask { reader.statusOf(listOf(first)) }
        awaitCount(started, 1)

        time += 4.seconds
        release(first)

        assertEquals(SessionStatus.SHELL, await(batch).single().status)
    }

    // The marker of an attempt that gives up is taken at the moment it gives up: at once for a file that a blocked read holds, and
    // when the deadline comes for one that is still waiting. In a batch, the first can be older than what happens while the batch
    // waits for the second, and so older than a read that confirms a status meanwhile.
    @Test
    fun theMarkerOfAnAttemptThatGaveUpIsTakenWhenItGaveUpAndNotWhenTheBatchEnds() {
        block(first)
        val time = TestTimeSource()
        val reader = reader(budget = 400.milliseconds, time = time)
        ask { reader.statusOf(listOf(first)) }
        awaitCount(started, 1)
        time += 1.seconds
        block(second)
        val batch = ask { reader.statusOf(listOf(first, second)) }
        awaitCount(started, 2)
        val meanwhile = ReadMarkers.next()

        val outcomes = await(batch)

        assertTrue("the blocked file gave up at once", outcomes[0].marker < meanwhile)
        assertTrue("the file that waited gave up when the deadline came", outcomes[1].marker > meanwhile)
    }

    // The documented limit of the budget of the application (see the class doc): while blocked reads of closed projects use it up, an
    // unrelated reader gets no status within its deadline, even for a healthy file; when a blocked read returns, its unit is back and
    // the reader reads again. Nothing else of that reader is affected.
    @Test
    fun anUnrelatedReaderGetsNoStatusWhileTheBudgetIsUsedUpAndReadsAgainWhenABlockedReadReturns() {
        says[third] = SessionStatus.SHELL
        block(first)
        block(second)
        val units = Semaphore(2)
        val closed = reader(readers = 2, budget = 100.milliseconds, threads = units)
        await(ask { closed.statusOf(listOf(first, second)) })
        closed.close()
        val unrelated = reader(readers = 2, budget = 100.milliseconds, threads = units)

        assertNull("the budget is used up: no status within the deadline", await(ask { unrelated.statusOf(listOf(third)) }).single().status)
        assertEquals("and no read was begun for the healthy file", 2, started.get())

        release(first)
        awaitCount(ended, 1)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (units.availablePermits == 0) {
            assertTrue("the unit did not come back", System.nanoTime() < deadline)
            Thread.onSpinWait()
        }
        assertEquals("a blocked read returned: the unit is back", SessionStatus.SHELL, statusOf(unrelated, third))
    }
}
