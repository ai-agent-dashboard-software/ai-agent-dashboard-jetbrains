package tools.automatis.aiagentdashboard.notification

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState

/** The names of the notifications: bounded, on one line, and escaped for the IDE only. */
class WaitingTextsTest : BasePlatformTestCase() {
    private fun alert(
        terminal: String,
        project: String = "alpha",
        kind: AgentState = AgentState.YOUR_TURN,
        agent: String? = null,
    ) = WaitingAlert(project, terminal, kind, agent?.let { Harness(it.lowercase().replace(" ", "-"), it) })

    fun testAShortNameIsKept() {
        assertEquals("claude (dev)", WaitingTexts.plainName("claude (dev)"))
    }

    fun testANameOfExactlyTheLimitIsKept() {
        val name = "n".repeat(MAX_NOTIFIED_NAME_LENGTH)

        assertEquals(name, WaitingTexts.plainName(name))
    }

    fun testALongNameIsCutToTheLimitWithAnEllipsis() {
        val cut = WaitingTexts.plainName("n".repeat(MAX_NOTIFIED_NAME_LENGTH + 1))

        assertEquals(MAX_NOTIFIED_NAME_LENGTH, cut.length)
        assertEquals("n".repeat(MAX_NOTIFIED_NAME_LENGTH - 1) + "…", cut)
    }

    fun testAHugeNameIsCut() {
        val cut = WaitingTexts.plainName("x".repeat(1_000_000))

        assertEquals(MAX_NOTIFIED_NAME_LENGTH, cut.length)
    }

    fun testTheCutNeverSplitsASurrogatePair() {
        val pair = "😀"
        for (prefix in MAX_NOTIFIED_NAME_LENGTH - 3..MAX_NOTIFIED_NAME_LENGTH) {
            val cut = WaitingTexts.plainName("a".repeat(prefix) + pair.repeat(10))

            assertTrue("$prefix", cut.length <= MAX_NOTIFIED_NAME_LENGTH)
            assertFalse("$prefix", cut.dropLast(1).last().isHighSurrogate())
            assertTrue("$prefix", cut.endsWith("…"))
        }
    }

    fun testLineBreaksAndRunsOfWhiteSpaceBecomeOneSpace() {
        assertEquals("one two three", WaitingTexts.plainName("  one\ntwo\r\n\t three \n"))
    }

    fun testControlCharactersAreReplaced() {
        assertEquals("a�b", WaitingTexts.plainName("a\u0007b"))
    }

    fun testTheSystemTextIsPlainTextAndKeepsTheCharactersOfTheName() {
        val a = alert("<b>x</b> & y", project = "<p>")

        assertEquals("<p>", WaitingTexts.plainTitle(a))
        assertEquals("Agent asks: <b>x</b> & y", WaitingTexts.plainContent(a))
    }

    fun testTheIdeTextEscapesTheMarkupOfTheName() {
        val a = alert("<b>x</b> & y", project = "<p>")

        assertEquals("&lt;p&gt;", WaitingTexts.htmlTitle(a))
        assertEquals("Agent asks: &lt;b&gt;x&lt;/b&gt; &amp; y", WaitingTexts.htmlContent(a))
    }

    fun testALinkInAnameIsNotALinkInTheIdeText() {
        val a = alert("<a href=\"https://example.com\">open</a>")

        assertFalse(WaitingTexts.htmlContent(a).contains("<a"))
    }

    fun testTheTextAroundTheNameIsNotEscapedAndNotFormatted() {
        // The name goes in as an argument of the message: braces and quotes in it are not read as a format.
        val a = alert("{0} 'x' {1}", kind = AgentState.FINISHED)

        assertEquals("Agent finished: {0} 'x' {1}", WaitingTexts.plainContent(a))
    }

    fun testAnAgentThatStoppedWithAnErrorSaysSo() {
        assertEquals(
            "Kimi Code stopped with an error: Local",
            WaitingTexts.plainContent(alert("Local", kind = AgentState.FAILED, agent = "Kimi Code")),
        )
        assertEquals("Agent stopped with an error: tab", WaitingTexts.plainContent(alert("tab", kind = AgentState.FAILED)))
        assertEquals(
            "Kimi Code stopped with an error",
            WaitingTexts.plainContent(alert("Kimi Code", kind = AgentState.FAILED, agent = "Kimi Code")),
        )
        assertEquals(
            "&lt;A&gt; stopped with an error: &amp;",
            WaitingTexts.htmlContent(alert("&", kind = AgentState.FAILED, agent = "<A>")),
        )
    }

    fun testAStateThatDoesNotWaitHasNoText() {
        assertThrows(IllegalArgumentException::class.java) { WaitingTexts.plainContent(alert("t", kind = AgentState.IDLE)) }
    }

    fun testTheTextNamesTheAgentOfTheTerminal() {
        assertEquals(
            "Kimi Code finished: Local",
            WaitingTexts.plainContent(alert("Local", kind = AgentState.FINISHED, agent = "Kimi Code")),
        )
        assertEquals("Claude Code asks: fix tests", WaitingTexts.plainContent(alert("fix tests", agent = "Claude Code")))
        assertEquals("Codex asks: fix tests", WaitingTexts.htmlContent(alert("fix tests", agent = "Codex")))
    }

    fun testATerminalWithoutAKnownAgentSaysAgent() {
        assertEquals("Agent asks: tab", WaitingTexts.plainContent(alert("tab")))
        assertEquals("Agent asks: tab", WaitingTexts.plainContent(alert("tab", agent = null)))
    }

    fun testTheAgentIsNotSaidTwiceWhenTheTitleHoldsItsName() {
        assertEquals("Antigravity asks", WaitingTexts.plainContent(alert("Antigravity · asks", agent = "Antigravity")))
        assertEquals(
            "Claude Code finished",
            WaitingTexts.plainContent(alert("✳ Claude Code", kind = AgentState.FINISHED, agent = "Claude Code")),
        )
        assertEquals(
            "Claude Code finished",
            WaitingTexts.htmlContent(alert("✳ claude code", kind = AgentState.FINISHED, agent = "Claude Code")),
        )
    }

    fun testAnEmptyTitleIsNotShownAfterAColon() {
        assertEquals("Codex asks", WaitingTexts.plainContent(alert("  ", agent = "Codex")))
    }

    fun testTheNameOfTheAgentIsEscapedInTheIdeTextOnly() {
        assertEquals("<A> asks: t", WaitingTexts.plainContent(alert("t", agent = "<A>")))
        assertEquals("&lt;A&gt; asks: t", WaitingTexts.htmlContent(alert("t", agent = "<A>")))
    }
}
