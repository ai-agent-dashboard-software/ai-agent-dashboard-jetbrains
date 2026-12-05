package tools.automatis.aiagentdashboard.agy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgyHookLineTest {
    @Test
    fun aLineOfTheScriptIsParsed() {
        assertEquals(
            AgyHookLine(listOf(10, 20, 30), AgyEvent.PreToolUse, "toolu_01", 1764000000),
            AgyHookLine.parse("10,20,30 PreToolUse toolu_01 1764000000"),
        )
        assertEquals(AgyHookLine(listOf(7), AgyEvent.PostToolUse, null, null), AgyHookLine.parse("7 PostToolUse - -"))
    }

    @Test
    fun theLineOfAFailedTurnIsParsed() {
        assertEquals(
            AgyHookLine(listOf(11, 10), AgyEvent.StopFailure, null, 1764000000),
            AgyHookLine.parse("11,10 StopFailure - 1764000000"),
        )
        assertEquals(AgyHookLine(listOf(7), AgyEvent.StopFailure, null, null), AgyHookLine.parse("7 StopFailure - -"))
    }

    @Test
    fun theLineOfAConversationIsParsedWithItsIdInTheFieldOfTheCall() {
        val id = "c013292f-9053-4790-8310-accb0583f22f"

        assertEquals(
            AgyHookLine(listOf(11, 10), AgyEvent.Conversation, id, 1764000000),
            AgyHookLine.parse("11,10 Conversation $id 1764000000"),
        )
        assertNull("an id that is not of the shape of an id is no line", AgyHookLine.parse("10 Conversation a?b 1"))
    }

    @Test
    fun aLineThatIsNotInTheFormatOfTheScriptIsNoLine() {
        val lines =
            listOf(
                "",
                "10 PreToolUse toolu_01",
                "10 PreToolUse toolu_01 1 extra",
                "x PreToolUse a 1",
                "10,x PreToolUse a 1",
                "1,2,3,4,5,6,7,8 PreToolUse a 1",
                "10 Stop a 1",
                "10 StopFailure a?b 1",
                "10 stopfailure - 1",
                "10 PreToolUse a?b 1",
                "10 PreToolUse ${"a".repeat(65)} 1",
                "10 PreToolUse a x",
                "10 PreToolUse a 1234567890123456",
                "10  PreToolUse a 1",
            )

        lines.forEach { assertNull(it, AgyHookLine.parse(it)) }
    }
}
