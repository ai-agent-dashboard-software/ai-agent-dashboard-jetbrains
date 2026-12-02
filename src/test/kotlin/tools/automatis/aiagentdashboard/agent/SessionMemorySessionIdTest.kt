package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The session id that the memory of a session file keeps: the newest usable result gives it, whatever else happens to the status. */
class SessionMemorySessionIdTest {
    private val first = "11111111-1111-1111-1111-111111111111"
    private val second = "22222222-2222-2222-2222-222222222222"
    private val memory = SessionMemory()

    @Test
    fun thereIsNoIdBeforeAUsableRead() {
        assertNull(memory.sessionId)
        memory.finishRead(ReadResult(ReadMarkers.next(), null))

        assertNull("a read that gave nothing says nothing of the id", memory.sessionId)
    }

    @Test
    fun theLastValueThatAReadGaveWins() {
        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, first))
        assertEquals(first, memory.sessionId)

        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, second))
        assertEquals("the id changes inside one process, after a clear or a resume", second, memory.sessionId)

        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, null))
        assertNull("a usable file without an id is the latest value", memory.sessionId)
    }

    @Test
    fun anOutcomeThatIsOlderDoesNotReplaceANewerOne() {
        val older = ReadMarkers.next()
        val newer = ReadMarkers.next()

        memory.finishRead(ReadResult(newer, SessionStatus.OTHER, second))
        memory.finishRead(ReadResult(older, SessionStatus.OTHER, first))

        assertEquals(second, memory.sessionId)
    }

    @Test
    fun aFailedAttemptChangesNothing() {
        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, first))

        memory.finishRead(ReadResult(ReadMarkers.next(), null))
        memory.finishRead(ReadResult(ReadMarkers.next(), null))

        assertEquals(first, memory.sessionId)
    }

    @Test
    fun theHarnessThatWorksAgainDoesNotDropTheId() {
        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, first))

        memory.forget()
        assertEquals("the id says nothing of a turn", first, memory.sessionId)
        assertNull(memory.status)

        memory.fallBackToAsking()
        assertEquals(first, memory.sessionId)
    }

    @Test
    fun aResultThatTheFloorDropsForTheStatusStillGivesItsId() {
        val ofTheTurnBefore = ReadMarkers.next()
        memory.forget()
        // A read that began before the harness worked again: the floor drops its status, and the id is still the newest usable value.
        memory.finishRead(ReadResult(ofTheTurnBefore, SessionStatus.ASKS, second))

        assertNull(memory.status)
        assertEquals(second, memory.sessionId)
    }

    @Test
    fun aSessionHasNoConversationUntilTheHarnessWorksInIt() {
        assertFalse(memory.hasConversation)
        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, first))
        assertFalse("the id says nothing of a conversation", memory.hasConversation)

        memory.markTurn()

        assertTrue(memory.hasConversation)
    }

    @Test
    fun aTurnBeforeAnyIdWasReadGivesTheFirstIdThatIsReadAConversation() {
        memory.markTurn()
        assertFalse("there is no id to name the session yet", memory.hasConversation)

        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, first))

        assertTrue(memory.hasConversation)
    }

    @Test
    fun aFailedReadDoesNotUseUpTheTurnThatWaitsForAnId() {
        memory.markTurn()
        memory.finishRead(ReadResult(ReadMarkers.next(), null))
        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, null))
        assertFalse(memory.hasConversation)

        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, first))

        assertTrue(memory.hasConversation)
    }

    @Test
    fun anotherIdIsAnotherSessionAndHasNoConversationUntilTheHarnessWorksInIt() {
        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, first))
        memory.markTurn()

        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, second))
        assertFalse(memory.hasConversation)

        memory.markTurn()
        assertTrue(memory.hasConversation)
    }

    @Test
    fun theConversationSurvivesTheEndOfATurn() {
        memory.finishRead(ReadResult(ReadMarkers.next(), SessionStatus.OTHER, first))
        memory.markTurn()

        memory.forget()
        memory.fallBackToAsking()

        assertTrue(memory.hasConversation)
    }
}
