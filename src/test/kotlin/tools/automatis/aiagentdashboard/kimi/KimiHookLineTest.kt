package tools.automatis.aiagentdashboard.kimi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KimiHookLineTest {
    @Test
    fun parsesAFullLine() {
        assertEquals(
            KimiHookLine(4242, KimiEvent.PreToolUse, 7, "AskUserQuestion"),
            KimiHookLine.parse("4242 PreToolUse 7 AskUserQuestion"),
        )
    }

    @Test
    fun aDashStandsForAMissingValue() {
        assertEquals(KimiHookLine(1, KimiEvent.SessionEnd, null, null), KimiHookLine.parse("1 SessionEnd - -"))
    }

    @Test
    fun anEventThatTheScriptDoesNotKnowIsDropped() {
        assertNull(KimiHookLine.parse("1 UserPromptSubmit - -"))
        assertNull(KimiHookLine.parse("1 turnstarted - -"))
    }

    @Test
    fun aLineThatIsNotInTheFormatIsDropped() {
        assertNull(KimiHookLine.parse(""))
        assertNull(KimiHookLine.parse("TurnStarted"))
        assertNull(KimiHookLine.parse("x TurnStarted 1 -"))
        assertNull(KimiHookLine.parse("1 TurnStarted x -"))
        assertNull(KimiHookLine.parse("1 TurnStarted 1 - extra"))
        assertNull(KimiHookLine.parse("1  TurnStarted 1 -"))
        assertNull(KimiHookLine.parse("1 PreToolUse 1 a/b"))
        assertNull(KimiHookLine.parse("99999999999999999999 Stop - -"))
        assertNull(KimiHookLine.parse("1 Stop 99999999999999999999 -"))
        assertNull(KimiHookLine.parse("1 PreToolUse 1 ${"a".repeat(65)}"))
    }
}
