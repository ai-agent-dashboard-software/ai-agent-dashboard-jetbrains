package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Only an id of the exact shape of its agent reaches a command line. */
class SessionIdsTest {
    private val id = "0a1b2c3d-4e5f-6a7b-8c9d-0e1f2a3b4c5d"

    @Test
    fun aUuidIsTakenAndMadeLowerCaseForClaudeCodexGrokAndAntigravity() {
        for (harness in listOf("claude-code", "codex", "grok", "antigravity-cli")) {
            assertEquals(harness, id, SessionIds.forCommand(harness, id))
            assertEquals(harness, id, SessionIds.forCommand(harness, id.uppercase()))
        }
    }

    @Test
    fun kimiNeedsTheSessionPrefix() {
        assertEquals("session_$id", SessionIds.forCommand("kimi-code", "session_$id"))
        assertEquals("session_$id", SessionIds.forCommand("kimi-code", "session_${id.uppercase()}"))
        assertNull(SessionIds.forCommand("kimi-code", id))
    }

    @Test
    fun anyOtherTextIsRejected() {
        assertNull(SessionIds.forCommand("claude-code", "$id; rm -rf ~"))
        assertNull(SessionIds.forCommand("codex", " $id"))
        assertNull(SessionIds.forCommand("grok", "my session"))
        assertNull(SessionIds.forCommand("kimi-code", "session_$id\n"))
        assertNull(SessionIds.forCommand("claude-code", null))
    }

    @Test
    fun geminiAndUnknownHarnessesHaveNone() {
        assertNull(SessionIds.forCommand("gemini-cli", id))
        assertNull(SessionIds.forCommand("unknown", id))
    }
}
