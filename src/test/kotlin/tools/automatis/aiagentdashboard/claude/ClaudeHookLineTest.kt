package tools.automatis.aiagentdashboard.claude

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClaudeHookLineTest {
    @Test
    fun parsesTheLineOfAFailedTurn() {
        assertEquals(ClaudeHookLine(4242), ClaudeHookLine.parse("4242 StopFailure"))
    }

    @Test
    fun anyOtherEventIsDropped() {
        assertNull(ClaudeHookLine.parse("1 Stop"))
        assertNull(ClaudeHookLine.parse("1 stopfailure"))
        assertNull(ClaudeHookLine.parse("1 UserPromptSubmit"))
    }

    @Test
    fun aLineThatIsNotInTheFormatIsDropped() {
        assertNull(ClaudeHookLine.parse(""))
        assertNull(ClaudeHookLine.parse("StopFailure"))
        assertNull(ClaudeHookLine.parse("x StopFailure"))
        assertNull(ClaudeHookLine.parse("1  StopFailure"))
        assertNull(ClaudeHookLine.parse("1 StopFailure rate_limit"))
        assertNull(ClaudeHookLine.parse("-1 StopFailure"))
        assertNull(ClaudeHookLine.parse("99999999999999999999 StopFailure"))
    }
}
