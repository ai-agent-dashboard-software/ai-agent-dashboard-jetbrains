package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.harnessCatalogue

class AgentTitleTest {
    private fun classify(
        harnessId: String,
        title: String,
    ) = AgentTitle.classify(harnessId, title)

    @Test
    fun claudeCodeWorksWhileTheTitleStartsWithOneOfTheTwoMarksOfWork() {
        assertEquals(TitleSignal.WORKING, classify("claude-code", "◐ Claude Code"))
        assertEquals(TitleSignal.WORKING, classify("claude-code", "◑ Fix the build"))
    }

    @Test
    fun claudeCodeDoesNotWorkWithTheMarkOfRestOrWithAnyOtherStart() {
        assertEquals(TitleSignal.OTHER, classify("claude-code", "✳ Claude Code"))
        assertEquals(TitleSignal.OTHER, classify("claude-code", "Claude Code"))
        assertEquals(TitleSignal.OTHER, classify("claude-code", ""))
    }

    @Test
    fun claudeCodeNeverAsksInTheTitle() {
        assertEquals(TitleSignal.OTHER, classify("claude-code", "[ ! ] Action Required"))
        assertEquals(TitleSignal.OTHER, classify("claude-code", "✳ - Waiting for answers: which one?"))
    }

    @Test
    fun codexWorksWhileTheTitleStartsWithABrailleSpinner() {
        for (frame in "⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏") {
            assertEquals(TitleSignal.WORKING, classify("codex", "$frame project"))
        }
    }

    @Test
    fun codexAsksWithBothFramesOfTheBlinkingActionRequired() {
        assertEquals(TitleSignal.ASKS, classify("codex", "[ ! ] Action Required | thread | project"))
        assertEquals(TitleSignal.ASKS, classify("codex", "[ . ] Action Required | thread | project"))
    }

    @Test
    fun codexIsOtherWhenItWaitsForThePromptOrTheTextIsNotAtTheStart() {
        assertEquals(TitleSignal.OTHER, classify("codex", "thread | project"))
        assertEquals(TitleSignal.OTHER, classify("codex", ""))
        assertEquals(TitleSignal.OTHER, classify("codex", "thread [ ! ] Action Required"))
        assertEquals(TitleSignal.OTHER, classify("codex", " [ ! ] Action Required"))
    }

    @Test
    fun grokWorksWhileTheTitleStartsWithABrailleSpinner() {
        assertEquals(TitleSignal.WORKING, classify("grok", "⠸ - Thinking - session - grok"))
        assertEquals(TitleSignal.WORKING, classify("grok", "⠦ - Running read_file - session - grok"))
    }

    @Test
    fun grokAsksWhileTheSpinnerIsFollowedByWaitingForAnswers() {
        assertEquals(TitleSignal.ASKS, classify("grok", "⠙ - Waiting for answers: which colour?… - session - grok"))
    }

    @Test
    fun grokIsOtherWhenItWaitsForThePromptOrTheTextIsNotAtTheStart() {
        assertEquals(TitleSignal.OTHER, classify("grok", "session - grok"))
        assertEquals(TitleSignal.OTHER, classify("grok", "grok"))
        assertEquals(TitleSignal.OTHER, classify("grok", " - Waiting for answers: x"))
        assertEquals(TitleSignal.OTHER, classify("grok", "session - Waiting for answers: x"))
    }

    @Test
    fun antigravityWorksAsksAndRestsWithTheTitlesOfThePluginScript() {
        assertEquals(TitleSignal.WORKING, classify("antigravity-cli", "Antigravity · working"))
        assertEquals(TitleSignal.ASKS, classify("antigravity-cli", "Antigravity · asks"))
        assertEquals(TitleSignal.OTHER, classify("antigravity-cli", "Antigravity · idle"))
    }

    @Test
    fun antigravityTitlesAreTheOnesThatThePluginScriptPrints() {
        assertEquals(TitleSignal.WORKING, classify("antigravity-cli", AgyTitles.WORKING))
        assertEquals(TitleSignal.ASKS, classify("antigravity-cli", AgyTitles.ASKS))
        assertEquals(TitleSignal.OTHER, classify("antigravity-cli", AgyTitles.IDLE))
    }

    @Test
    fun antigravityTellsNothingWhileItStartsOrWhenTheTitleIsNotFromThePluginScript() {
        assertNull(classify("antigravity-cli", AgyTitles.STARTING))
        assertNull(classify("antigravity-cli", ""))
        assertNull(classify("antigravity-cli", "Antigravity"))
        assertNull(classify("antigravity-cli", "agy"))
        assertNull(classify("antigravity-cli", "⠋ working"))
        assertNull(classify("antigravity-cli", " Antigravity · working"))
        assertNull(classify("antigravity-cli", "project Antigravity · asks"))
    }

    @Test
    fun theOtherHarnessesHaveNoSignal() {
        val withoutSignal = harnessCatalogue.map { it.harness.id } - setOf("claude-code", "codex", "grok", "antigravity-cli")

        assertEquals(setOf("gemini-cli", "kimi-code"), withoutSignal.toSet())
        for (id in withoutSignal + "unknown") {
            assertNull(id, classify(id, "◐ working"))
            assertNull(id, classify(id, "⠋ working"))
        }
    }

    @Test
    fun theHarnessesThatTheClassifierKnowsAreInTheCatalogue() {
        val ids = harnessCatalogue.map { it.harness.id }

        assertTrue(listOf(AgentTitle.CLAUDE_CODE, "codex", "grok", "antigravity-cli").all { it in ids })
    }

    @Test
    fun aVeryLongTitleIsClassifiedByItsStartAndItsLengthDoesNotMatter() {
        val tail = "x".repeat(5_000_000)

        assertEquals(TitleSignal.WORKING, classify("claude-code", "◐ $tail"))
        assertEquals(TitleSignal.ASKS, classify("codex", "[ ! ] Action Required$tail"))
        assertEquals(TitleSignal.ASKS, classify("grok", "⠋ - Waiting for answers:$tail"))
        assertEquals(TitleSignal.OTHER, classify("codex", tail))
    }

    @Test
    fun aHostileTitleIsOnlyTextThatMatchesNothingExceptItsFixedStart() {
        val hostile =
            listOf(
                "\u0000\u001B]0;evil\u0007◐",
                "../../etc/passwd",
                "‮◐ reversed",
                "😀",
                "\uD800",
                "\n◐",
                "%s%n\${jndi:ldap://x}",
            )

        for (title in hostile) {
            for (id in listOf("claude-code", "codex", "grok")) {
                assertEquals("$id: $title", TitleSignal.OTHER, classify(id, title))
            }
        }
    }

    @Test
    fun aTitleThatIsOnlyTheStartOfAPatternIsNotThatPattern() {
        assertEquals(TitleSignal.OTHER, classify("codex", "[ ! ] Action"))
        assertEquals(TitleSignal.WORKING, classify("grok", "⠋ - Waiting"))
    }

    // The table of the title that a replacing harness finds: every row. The harnesses: Claude Code works with `◐`, Codex asks with
    // `[ ! ] Action Required`, Codex and Grok share the braille spinner, and Kimi Code has no signal.
    private fun counts(
        rewritten: Boolean,
        title: String,
        replacement: String,
        outgoing: String,
    ) = AgentTitle.countsForReplacement(rewritten, title, replacement, outgoing)

    private val ids = listOf("claude-code", "codex", "grok", "kimi-code")
    private val titles = listOf("", "x", "◐ x", "⠋ x", "[ ! ] Action Required | x", "⠋ - Waiting for answers: x")

    @Test
    fun aTitleThatWasNotRewrittenAfterTheLastConfirmationNeverCountsWhateverTheClassification() {
        for (title in titles) {
            for (replacement in ids) {
                for (outgoing in ids) assertEquals("$title $replacement $outgoing", false, counts(false, title, replacement, outgoing))
            }
        }
    }

    @Test
    fun aRewrittenTitleThatTheReplacementReadsAsAskingCounts() {
        for (outgoing in ids - "codex") assertEquals(outgoing, true, counts(true, "[ ! ] Action Required | x", "codex", outgoing))
        assertEquals(true, counts(true, "⠋ - Waiting for answers: x", "grok", "codex"))
    }

    @Test
    fun aRewrittenTitleThatTheReplacementReadsAsRestingOrNotAtAllCounts() {
        for (outgoing in ids) {
            assertEquals(true, counts(true, "x", "codex", outgoing))
            assertEquals(true, counts(true, "⠋ x", "kimi-code", outgoing))
        }
    }

    @Test
    fun aRewrittenMarkOfWorkThatOnlyTheReplacementKnowsCounts() {
        for (outgoing in listOf("codex", "grok", "kimi-code")) assertEquals(outgoing, true, counts(true, "◐ x", "claude-code", outgoing))
        assertEquals(true, counts(true, "⠋ x", "codex", "claude-code"))
    }

    @Test
    fun aRewrittenMarkOfWorkThatBothReadAsWorkIsASharedSpinnerAndWaits() {
        assertEquals(false, counts(true, "⠋ x", "codex", "grok"))
        assertEquals(false, counts(true, "⠋ x", "grok", "codex"))
    }

    // The table is decided without looking at the outgoing harness when it cannot matter; the rows above fix every result, and the
    // tests do not observe which patterns were compared, which would need a seam that only the tests use.

    @Test
    fun theFingerprintChangesWithAnyChangeOfTheTitleAndKeepsNoText() {
        val title = "[ ! ] Action Required | job A"
        assertEquals(AgentTitle.fingerprintOf(title), AgentTitle.fingerprintOf("[ ! ] Action Required | job " + "A"))
        assertNotEquals("the end", AgentTitle.fingerprintOf(title), AgentTitle.fingerprintOf("[ ! ] Action Required | job B"))
        assertNotEquals("the start", AgentTitle.fingerprintOf(title), AgentTitle.fingerprintOf("[ . ] Action Required | job A"))
        assertNotEquals("the length", AgentTitle.fingerprintOf(title), AgentTitle.fingerprintOf("$title!"))
    }

    // The classification reads the start of a title only: what follows a pattern changes nothing, whatever the length.
    @Test
    fun aVeryLongTitleIsClassifiedByItsStartOnly() {
        val long = "x".repeat(1_000_000)

        assertEquals(TitleSignal.ASKS, classify("codex", "[ ! ] Action Required$long"))
        assertEquals(TitleSignal.ASKS, classify("grok", "⠋ - Waiting for answers:$long"))
        assertEquals(TitleSignal.WORKING, classify("codex", "⠋$long"))
        assertEquals(TitleSignal.OTHER, classify("claude-code", "x$long"))
    }
}
