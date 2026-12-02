package tools.automatis.aiagentdashboard.agy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgyQuestionsTest {
    private val questions = AgyQuestions()

    private fun pre(
        callId: String?,
        vararg processes: Long,
    ) = questions.accept(AgyHookLine(processes.toList(), AgyEvent.PreToolUse, callId, 1))

    private fun post(callId: String?) = questions.accept(AgyHookLine(listOf(1), AgyEvent.PostToolUse, callId, 1))

    @Test
    fun aQuestionIsOpenFromBeforeTheToolUntilAfterIt() {
        pre("a", 5, 6)
        assertTrue(questions.asks(5))
        assertTrue(questions.asks(6))
        assertFalse(questions.asks(7))

        post("a")

        assertFalse(questions.asks(5))
        assertTrue(questions.isEmpty)
    }

    @Test
    fun theAnswerOfAnotherCallDoesNotCloseAQuestion() {
        pre("a", 5)

        post("b")

        assertTrue(questions.asks(5))
    }

    @Test
    fun aCallWithoutAnIdPairsWithTheOldestOpenQuestion() {
        pre("a", 5)
        pre(null, 5)

        post(null)
        assertEquals(1, questions.snapshot.size)
        post("zzz")
        assertTrue(questions.isEmpty)
    }

    @Test
    fun anAnswerWithoutAQuestionIsIgnored() {
        post("a")

        assertTrue(questions.isEmpty)
    }

    @Test
    fun clearDropsTheQuestionsOfOneProcessOnly() {
        pre("a", 5)
        pre("b", 8)

        questions.clear(5)

        assertFalse(questions.asks(5))
        assertTrue(questions.asks(8))
    }

    @Test
    fun resetDropsEverythingAndTheNumberOfOpenQuestionsIsLimited() {
        repeat(40) { pre("c$it", 5) }
        assertEquals(16, questions.snapshot.size)

        questions.reset()

        assertTrue(questions.isEmpty)
    }
}
