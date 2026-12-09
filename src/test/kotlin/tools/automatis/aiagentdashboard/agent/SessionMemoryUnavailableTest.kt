package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When the memory of a session file says that the status is unavailable: consecutive failed reads after a usable one. */
class SessionMemoryUnavailableTest {
    private val memory = SessionMemory()

    private fun usable(status: SessionStatus = SessionStatus.OTHER) = memory.finishRead(ReadResult(ReadMarkers.next(), status))

    private fun failed() = memory.finishRead(ReadResult(ReadMarkers.next(), null))

    @Test
    fun theLimitIsThreeReadsInARow() {
        assertEquals(3, SessionMemory.UNAVAILABLE_AFTER_FAILED_READS)
    }

    @Test
    fun aSessionThatNeverGaveAUsableStatusIsNeverUnavailable() {
        repeat(10) { failed() }

        assertFalse(memory.statusUnavailable)
    }

    @Test
    fun fewerFailedReadsThanTheLimitDoNotMakeItUnavailable() {
        usable()

        failed()
        failed()

        assertFalse(memory.statusUnavailable)
    }

    @Test
    fun theLimitOfFailedReadsAfterAUsableOneMakesItUnavailable() {
        usable(SessionStatus.ASKS)

        repeat(SessionMemory.UNAVAILABLE_AFTER_FAILED_READS) { failed() }

        assertTrue(memory.statusUnavailable)
        assertEquals("the cached status stays", SessionStatus.ASKS, memory.status)
    }

    @Test
    fun aUsableStatusClearsIt() {
        usable(SessionStatus.ASKS)
        repeat(4) { failed() }
        assertTrue(memory.statusUnavailable)

        usable(SessionStatus.OTHER)

        assertFalse(memory.statusUnavailable)
        assertEquals(SessionStatus.OTHER, memory.status)
    }

    @Test
    fun aUsableStatusInTheMiddleRestartsTheCount() {
        usable()
        failed()
        failed()
        usable()
        failed()
        failed()

        assertFalse(memory.statusUnavailable)
        failed()
        assertTrue(memory.statusUnavailable)
    }

    @Test
    fun aFailedReadThatBeganBeforeTheNewestUsableOneIsNotCounted() {
        val early = ReadMarkers.next()
        val second = ReadMarkers.next()
        val third = ReadMarkers.next()
        usable()

        memory.finishRead(ReadResult(early, null))
        memory.finishRead(ReadResult(second, null))
        memory.finishRead(ReadResult(third, null))

        assertFalse(memory.statusUnavailable)
    }

    @Test
    fun aUsableReadThatEndsLateClearsOnlyTheFailuresBeforeIt() {
        val slow = ReadMarkers.next()
        repeat(3) { failed() }
        usable()
        repeat(3) { failed() }
        assertTrue(memory.statusUnavailable)

        memory.finishRead(ReadResult(slow, SessionStatus.OTHER))

        assertTrue("a late result of an older read changes nothing", memory.statusUnavailable)
    }

    @Test
    fun theFallbackToAskingAndAnewTurnKeepTheCountOfFailedReads() {
        usable(SessionStatus.OTHER)
        repeat(3) { failed() }

        memory.fallBackToAsking()
        assertTrue(memory.statusUnavailable)
        assertEquals(SessionStatus.ASKS, memory.status)

        memory.forget()
        assertTrue("a turn gives no usable status", memory.statusUnavailable)
    }

    @Test
    fun aFailedReadAfterTheFallbackCountsWithTheOnesBeforeIt() {
        usable(SessionStatus.OTHER)
        failed()
        failed()
        memory.fallBackToAsking()

        failed()

        assertTrue(memory.statusUnavailable)
    }
}
