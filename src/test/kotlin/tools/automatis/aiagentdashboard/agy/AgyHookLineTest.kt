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
                "10 PreToolUse a?b 1",
                "10 PreToolUse ${"a".repeat(65)} 1",
                "10 PreToolUse a x",
                "10 PreToolUse a 1234567890123456",
                "10  PreToolUse a 1",
            )

        lines.forEach { assertNull(it, AgyHookLine.parse(it)) }
    }
}
