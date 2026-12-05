package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The id of a session that a command line resumes, for each agent that resumes by an id: only an id of the shape of that agent after its own words. */
class SessionArgsTest {
    private val id = "11111111-2222-4333-8444-555555555555"

    @Test
    fun claudeCodeTakesTheIdAfterResumeInAnyOfItsForms() {
        assertEquals(id, SessionArgs.idOf("claude-code", "claude --resume $id"))
        assertEquals(id, SessionArgs.idOf("claude-code", "/usr/local/bin/claude --dangerously-skip-permissions -r $id"))
        assertEquals(id, SessionArgs.idOf("claude-code", "claude --resume=$id"))
    }

    @Test
    fun anArgumentThatIsNoResumeOfAnIdGivesNone() {
        assertNull(SessionArgs.idOf("claude-code", "claude --continue"))
        assertNull(SessionArgs.idOf("claude-code", "claude --resume"))
        assertNull(SessionArgs.idOf("claude-code", "claude --resume not-an-id"))
        assertNull(SessionArgs.idOf("claude-code", "claude"))
        assertNull(SessionArgs.idOf("claude-code", ""))
    }

    @Test
    fun codexTakesTheIdAfterTheWordResume() {
        assertEquals(id, SessionArgs.idOf("codex", "codex resume $id"))
        assertEquals(id, SessionArgs.idOf("codex", "/opt/homebrew/bin/codex -c model=x resume $id"))
        assertNull(SessionArgs.idOf("codex", "codex resume --last"))
        assertNull(SessionArgs.idOf("codex", "codex $id"))
    }

    @Test
    fun antigravityTakesTheIdAfterConversationResumeOrTheirShortForm() {
        assertEquals(id, SessionArgs.idOf("antigravity-cli", "agy --conversation $id"))
        assertEquals(id, SessionArgs.idOf("antigravity-cli", "agy -r $id"))
        assertEquals(id, SessionArgs.idOf("antigravity-cli", "agy --resume $id"))
        assertNull(SessionArgs.idOf("antigravity-cli", "agy --continue"))
    }

    @Test
    fun kimiCodeNeedsTheShapeOfItsOwnId() {
        assertEquals("session_$id", SessionArgs.idOf("kimi-code", "kimi -S session_$id"))
        assertEquals("session_$id", SessionArgs.idOf("kimi-code", "kimi --session=session_$id"))
        assertNull(SessionArgs.idOf("kimi-code", "kimi -S $id"))
    }

    @Test
    fun grokTakesTheIdAfterResume() {
        assertEquals(id, SessionArgs.idOf("grok", "grok -r $id"))
        assertNull(SessionArgs.idOf("grok", "grok -c"))
    }

    @Test
    fun theIdOfAnotherShapeOrOfAnotherHarnessIsNeverTaken() {
        assertEquals(id, SessionArgs.idOf("codex", "codex resume ${id.uppercase()}"))
        assertNull(SessionArgs.idOf("gemini-cli", "gemini --resume $id"))
        assertNull(SessionArgs.idOf("codex", "codex resume $id;"))
        assertNull(SessionArgs.idOf("codex", listOf("resume", "$id --evil")))
    }

    @Test
    fun theArgumentsCanBeGivenAsAListWhichKeepsAnArgumentWithSpacesWhole() {
        assertEquals(id, SessionArgs.idOf("codex", listOf("/opt/codex.js", "resume", id)))
        assertNull(SessionArgs.idOf("claude-code", listOf("-p", "resume $id")))
    }

    @Test
    fun aWordInAPromptIsNoFlagWhenItIsNotAFlagOfTheAgent() {
        assertNull(SessionArgs.idOf("claude-code", "claude please resume $id"))
        assertNull(SessionArgs.idOf("antigravity-cli", "agy summarize $id"))
    }
}
