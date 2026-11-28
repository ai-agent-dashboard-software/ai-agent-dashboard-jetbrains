package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionMemoryTest {
    private val memory = SessionMemory()

    // A read begins when its worker takes its marker, and ends when its result comes back.
    private fun begin() = ReadMarkers.next()

    private fun result(
        marker: Long,
        status: SessionStatus?,
    ) = ReadResult(marker, status)

    @Test
    fun aResultIsAppliedWhenNoLaterReadWasApplied() {
        val read = begin()

        memory.finishRead(result(read, SessionStatus.ASKS))

        assertEquals(SessionStatus.ASKS, memory.status)
    }

    @Test
    fun aSlowReadThatEndsAfterANewerOneChangesNothing() {
        val slow = begin()
        val fast = begin()

        memory.finishRead(result(fast, SessionStatus.OTHER))
        memory.finishRead(result(slow, SessionStatus.ASKS))

        assertEquals(SessionStatus.OTHER, memory.status)
    }

    @Test
    fun readsThatEndInTheOrderTheyBeganAreAllApplied() {
        val first = begin()
        val second = begin()

        memory.finishRead(result(first, SessionStatus.ASKS))
        memory.finishRead(result(second, SessionStatus.OTHER))

        assertEquals(SessionStatus.OTHER, memory.status)
    }

    @Test
    fun aReadThatBeganBeforeTheHarnessWorkedAgainIsDiscarded() {
        val before = begin()
        memory.forget()

        memory.finishRead(result(before, SessionStatus.ASKS))

        assertNull(memory.status)
        memory.finishRead(result(begin(), SessionStatus.SHELL))
        assertEquals(SessionStatus.SHELL, memory.status)
    }

    @Test
    fun oneReadWithoutAResultKeepsTheShellAndTwoDropIt() {
        memory.finishRead(result(begin(), SessionStatus.SHELL))

        memory.finishRead(result(begin(), null))
        assertEquals(SessionStatus.SHELL, memory.status)

        memory.finishRead(result(begin(), null))
        assertNull(memory.status)
    }

    @Test
    fun anAttemptThatGaveUpCountsAsAnAttemptWithoutAStatus() {
        memory.finishRead(result(begin(), SessionStatus.SHELL))

        memory.finishRead(result(begin(), null))
        memory.finishRead(result(begin(), null))

        assertNull(memory.status)
    }

    // A detection pass times out on the file of A, and holds the outcome while it waits for another file. Meanwhile the settling flush
    // reads `shell` for A. The timeout is older than that status, and when the pass commits it counts for nothing against it: only
    // one attempt since the status has failed.
    @Test
    fun aTimeoutThatIsOlderThanAConfirmedShellDoesNotCountAgainstIt() {
        val timeout = result(begin(), null)
        memory.finishRead(result(begin(), SessionStatus.SHELL))

        memory.finishRead(timeout)
        memory.finishRead(result(begin(), null))

        assertEquals("one failed attempt since the status keeps the clock", SessionStatus.SHELL, memory.status)
    }

    @Test
    fun aTimeoutThatIsNewerThanAConfirmedShellCountsAgainstIt() {
        memory.finishRead(result(begin(), SessionStatus.SHELL))

        memory.finishRead(result(begin(), null))
        memory.finishRead(result(begin(), null))

        assertNull(memory.status)
    }

    @Test
    fun aUsableReadBetweenFailuresStartsTheCountAgain() {
        memory.finishRead(result(begin(), SessionStatus.SHELL))
        memory.finishRead(result(begin(), null))
        memory.finishRead(result(begin(), SessionStatus.SHELL))
        memory.finishRead(result(begin(), null))

        assertEquals(SessionStatus.SHELL, memory.status)
    }

    @Test
    fun theStatusesThatAskAreNotDroppedByReadsWithoutAResult() {
        memory.finishRead(result(begin(), SessionStatus.ASKS))
        repeat(5) { memory.finishRead(result(begin(), null)) }
        assertEquals(SessionStatus.ASKS, memory.status)

        memory.forget()
        memory.fallBackToAsking()
        repeat(5) { memory.finishRead(result(begin(), null)) }
        assertEquals(SessionStatus.ASKS, memory.status)
    }

    // A failed attempt never moves the marker that usable results are compared with: a usable result that began before it is kept,
    // whichever of the two is committed first, and the failure counts toward the expiry of a shell only if it is the later one.
    @Test
    fun aUsableResultThatBeganBeforeAFailedAttemptIsKeptWhicheverIsCommittedFirst() {
        val usable = begin()
        val failed = begin()
        memory.finishRead(result(failed, null))
        memory.finishRead(result(usable, SessionStatus.OTHER))
        assertEquals(SessionStatus.OTHER, memory.status)
        assertEquals(SessionStatus.OTHER, memory.statusSince(usable - 1))

        val other = SessionMemory()
        other.finishRead(result(usable + 100, SessionStatus.OTHER))
        other.finishRead(result(usable + 101, null))
        assertEquals(SessionStatus.OTHER, other.status)
    }

    @Test
    fun aShellThatBeganBeforeAFailedAttemptSurvivesOneFailureAndNotTwo() {
        val shell = begin()
        val one = begin()
        val two = begin()
        memory.finishRead(result(one, null))
        memory.finishRead(result(shell, SessionStatus.SHELL))
        assertEquals("one attempt since the status failed", SessionStatus.SHELL, memory.status)

        memory.finishRead(result(two, null))

        assertNull("two attempts since the status failed", memory.status)
    }

    @Test
    fun failedAttemptsThatAreOlderThanTheNewestUsableResultDoNotCountForItsExpiry() {
        val old = begin()
        val older = begin()
        val shell = begin()
        memory.finishRead(result(shell, SessionStatus.SHELL))

        memory.finishRead(result(old, null))
        memory.finishRead(result(older, null))
        memory.finishRead(result(begin(), null))

        assertEquals(SessionStatus.SHELL, memory.status)
    }

    // The failures hide the clock and do not change how a turn ended: a settled `shell` that is committed after two newer failures still
    // answers for the end of the turn, and the clock is not shown.
    @Test
    fun twoNewerFailuresHideTheClockButTheSettledReadStillAnswersForTheEndOfTheTurn() {
        val floor = ReadMarkers.latest()
        val settled = begin()
        memory.finishRead(result(begin(), null))
        memory.finishRead(result(begin(), null))

        memory.finishRead(result(settled, SessionStatus.SHELL))

        assertEquals("the settled read answers for the end", SessionStatus.SHELL, memory.statusSince(floor))
        assertNull("the clock is not shown", memory.status)
    }

    @Test
    fun withoutNewerFailuresTheClockIsShownAndTheSettledReadAnswers() {
        val floor = ReadMarkers.latest()
        val settled = begin()
        memory.finishRead(result(begin(), null))

        memory.finishRead(result(settled, SessionStatus.SHELL))

        assertEquals(SessionStatus.SHELL, memory.statusSince(floor))
        assertEquals(SessionStatus.SHELL, memory.status)
    }

    @Test
    fun aStatusThatAReadGaveBeforeTheFloorDoesNotAnswerForIt() {
        memory.finishRead(result(begin(), SessionStatus.OTHER))
        val floor = ReadMarkers.latest()

        assertNull("the cache is older than the floor", memory.statusSince(floor))
        memory.finishRead(result(begin(), null))
        assertNull("a read without a result does not make the cache newer", memory.statusSince(floor))
        assertEquals("the cache still serves the plain look", SessionStatus.OTHER, memory.status)
    }

    @Test
    fun aStatusOfAReadThatBeganAfterTheFloorAnswersForIt() {
        val floor = ReadMarkers.latest()
        val settled = begin()
        val later = begin()

        memory.finishRead(result(settled, SessionStatus.ASKS))
        assertEquals(SessionStatus.ASKS, memory.statusSince(floor))

        memory.finishRead(result(later, SessionStatus.OTHER))
        assertEquals("a read that began even later answers too", SessionStatus.OTHER, memory.statusSince(floor))
    }

    @Test
    fun theFallbackIsNotUndoneByAReadThatBeganBeforeIt() {
        val slow = begin()
        memory.fallBackToAsking()

        memory.finishRead(result(slow, SessionStatus.OTHER))

        assertEquals(SessionStatus.ASKS, memory.status)
    }

    @Test
    fun forgettingDropsTheAnswerForEveryRead() {
        val floor = ReadMarkers.latest()
        memory.finishRead(result(begin(), SessionStatus.ASKS))
        memory.forget()

        assertNull(memory.statusSince(floor))
    }
}
