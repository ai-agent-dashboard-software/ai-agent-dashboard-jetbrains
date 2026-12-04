package tools.automatis.aiagentdashboard.terminal

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import tools.automatis.aiagentdashboard.harness.ShellKind
import tools.automatis.aiagentdashboard.model.AgentLaunch
import tools.automatis.aiagentdashboard.model.ProgramChoice
import tools.automatis.aiagentdashboard.model.TerminalState
import java.nio.file.Path
import kotlin.time.Duration.Companion.seconds

/** Opening a session of the history in a new tab: the tab, the prompt, the resume line, and what is remembered of the session. */
class SessionOpenerTest : BasePlatformTestCase() {
    private val id = "0a1b2c3d-4e5f-6a7b-8c9d-0e1f2a3b4c5d"
    private val directory = Path.of("/work/project")
    private val source = FakeTerminalSource()
    private val journal = mutableListOf<String>()
    private val remembered = mutableListOf<Triple<TerminalHandle, String, String>>()
    private val timings = RestoreTimings(sessionStart = 7.seconds, shellIntegration = 3.seconds, harnessFound = 11.seconds)

    private val refused = mutableListOf<String>()
    private val notStarted = mutableListOf<String>()
    private var launch: AgentLaunch = AgentLaunch.bare

    private fun opener() =
        SessionOpener(
            project,
            source,
            timings,
            launch,
            { refused += it },
            notStarted = { notStarted += it },
        ) { terminal, harness, session ->
            remembered +=
                Triple(terminal, harness, session)
        }

    private fun openNew(
        harnessId: String = "claude-code",
        title: String = "Claude Code",
    ): Boolean = runBlocking { withTimeout(30.seconds) { opener().openNew(harnessId, directory, title) } }

    private fun open(
        harnessId: String = "codex",
        sessionId: String = id,
        title: String = "Fix the build",
    ): Boolean = runBlocking { withTimeout(30.seconds) { opener().open(harnessId, sessionId, directory, title) } }

    private fun newTab(configure: (FakeTerminal) -> Unit = {}) {
        source.tabToOpen = { _, name -> FakeTerminal(name).also { it.journal = journal }.also(configure) }
    }

    fun testOpenerSendsResumeAfterPrompt() {
        newTab()

        assertTrue(open())

        val tab = source.terminals().single() as FakeTerminal
        assertEquals(listOf(directory to "Fix the build"), source.openedTabs)
        assertEquals(listOf("codex resume $id"), tab.sent)
        assertEquals(
            "the shell is started, then asked for the prompt, then the line is sent",
            listOf("start Fix the build", "send Fix the build"),
            journal,
        )
        assertEquals(listOf(timings.sessionStart, timings.shellIntegration), tab.limitsAsked)
        assertTrue("the prompt was verified before the line was sent", tab.askedForPromptAt <= tab.sentAt)
    }

    fun testEveryAgentGetsItsOwnResumeLine() {
        val lines =
            mapOf(
                "claude-code" to ("claude --resume $id" to id),
                "codex" to ("codex resume $id" to id),
                "kimi-code" to ("kimi -S session_$id" to "session_$id"),
                "grok" to ("grok -r $id" to id),
                "antigravity-cli" to ("agy --conversation $id" to id),
            )
        for ((harness, expected) in lines) {
            val tab = FakeTerminal(harness)
            source.tabToOpen = { _, _ -> tab }

            assertTrue(harness, open(harness, expected.second))

            assertEquals(harness, listOf(expected.first), tab.sent)
        }
    }

    fun testOpenerRemembersSessionOfTerminal() {
        newTab()

        assertTrue(open("kimi-code", "session_${id.uppercase()}"))

        val (terminal, harness, session) = remembered.single()
        assertSame(source.terminals().single(), terminal)
        assertEquals("kimi-code", harness)
        assertEquals("session_$id", session)
    }

    fun testOpenerGivesUpWhenNoPrompt() {
        newTab { it.promptReady = false }

        assertFalse(open())

        assertEquals(emptyList<String>(), (source.terminals().single() as FakeTerminal).sent)
        assertEquals(emptyList<Triple<TerminalHandle, String, String>>(), remembered)
    }

    fun testOpenerGivesUpWhenTheShellDoesNotStart() {
        newTab { it.exit() }

        assertFalse(open())

        assertEquals(emptyList<String>(), (source.terminals().single() as FakeTerminal).sent)
        assertTrue(remembered.isEmpty())
    }

    fun testNothingIsSentToABusyTerminal() {
        newTab { it.busy = true }

        assertFalse(open())

        assertEquals(emptyList<String>(), (source.terminals().single() as FakeTerminal).sent)
        assertTrue(remembered.isEmpty())
    }

    fun testOpenerGivesUpWhenTheIdeGivesNoTab() {
        source.tabToOpen = { _, _ -> null }

        assertFalse(open())

        assertTrue(remembered.isEmpty())
    }

    fun testNoTabIsOpenedForAnIdThatIsNotOfTheShapeOfItsAgent() {
        newTab()

        for ((harness, bad) in listOf("codex" to "$id; rm -rf ~", "kimi-code" to id, "grok" to "not an id", "gemini-cli" to id)) {
            assertFalse(harness, open(harness, bad))
        }

        assertEquals(emptyList<Pair<Path, String>>(), source.openedTabs)
        assertTrue(remembered.isEmpty())
    }

    fun testATitleWithShellCharactersNeverReachesSend() {
        val title = "x'; rm -rf ~ \$(whoami) `id` | curl evil\nsecond line"
        newTab()

        assertTrue(open(title = title))

        val tab = source.terminals().single() as FakeTerminal
        assertEquals("the title only names the tab", listOf(directory to title), source.openedTabs)
        assertEquals(listOf("codex resume $id"), tab.sent)
        assertEquals(TerminalState.RUNNING, tab.state)
    }

    // A new session

    fun testANewSessionOpensATabInTheFolderAndTypesTheNameOfTheAgentAfterThePrompt() {
        newTab()

        assertTrue(openNew())

        val tab = source.terminals().single() as FakeTerminal
        assertEquals(listOf(directory to "Claude Code"), source.openedTabs)
        assertEquals(listOf("claude"), tab.sent)
        assertEquals(listOf("start Claude Code", "send Claude Code"), journal)
        assertEquals(listOf(timings.sessionStart, timings.shellIntegration), tab.limitsAsked)
        assertTrue("the prompt was verified before the line was sent", tab.askedForPromptAt <= tab.sentAt)
        assertTrue("a new session has no session to remember", remembered.isEmpty())
    }

    fun testEveryAgentStartsWithItsOwnName() {
        val names =
            mapOf(
                "claude-code" to "claude",
                "codex" to "codex",
                "gemini-cli" to "gemini",
                "grok" to "grok",
                "kimi-code" to "kimi",
                "antigravity-cli" to "agy",
            )
        for ((harness, line) in names) {
            val tab = FakeTerminal(harness)
            source.tabToOpen = { _, _ -> tab }

            assertTrue(harness, openNew(harness))

            assertEquals(harness, listOf(line), tab.sent)
        }
    }

    fun testNoTabIsOpenedForAnAgentThatTheTableDoesNotKnow() {
        newTab()

        assertFalse(openNew("amp"))

        assertEquals(emptyList<Pair<Path, String>>(), source.openedTabs)
    }

    fun testANewSessionGivesUpWithoutAPromptWhenTheShellDoesNotStartAndWhenTheTerminalIsBusy() {
        newTab { it.promptReady = false }
        assertFalse(openNew())
        assertEquals(emptyList<String>(), (source.terminals().single() as FakeTerminal).sent)

        val busy = FakeTerminal("busy").also { it.busy = true }
        source.tabToOpen = { _, _ -> busy }
        assertFalse(openNew())
        assertEquals(emptyList<String>(), busy.sent)

        val dead = FakeTerminal("dead").also { it.exit() }
        source.tabToOpen = { _, _ -> dead }
        assertFalse(openNew())
        assertEquals(emptyList<String>(), dead.sent)
    }

    fun testANewSessionGivesUpWhenTheIdeGivesNoTab() {
        source.tabToOpen = { _, _ -> null }

        assertFalse(openNew())
    }

    fun testAProgramThatTheUserChoseReplacesTheNameInANewSessionAndInAResume() {
        launch = AgentLaunch { ProgramChoice.Custom("/opt/tools/my-codex") }
        newTab()
        assertTrue(openNew("codex"))
        assertEquals(listOf("/opt/tools/my-codex"), (source.terminals().single() as FakeTerminal).sent)

        val second = FakeTerminal("second")
        source.tabToOpen = { _, _ -> second }
        assertTrue(open("codex"))
        assertEquals(listOf("/opt/tools/my-codex resume $id"), second.sent)
        assertTrue(refused.isEmpty())
    }

    fun testTheChosenPathIsQuotedForTheShellOfTheTab() {
        launch = AgentLaunch { ProgramChoice.Custom("/Users/a b/claude") }
        val zsh = FakeTerminal("zsh").also { it.shellKind = ShellKind.POSIX }
        val pwsh = FakeTerminal("pwsh").also { it.shellKind = ShellKind.POWERSHELL }

        source.tabToOpen = { _, _ -> zsh }
        assertTrue(openNew())
        source.tabToOpen = { _, _ -> pwsh }
        assertTrue(openNew())

        assertEquals(listOf("'/Users/a b/claude'"), zsh.sent)
        assertEquals(listOf("& '/Users/a b/claude'"), pwsh.sent)
    }

    fun testNothingIsTypedWhenThePathNeedsQuotesAndTheShellIsNotKnown() {
        launch = AgentLaunch { ProgramChoice.Custom("/Users/a b/claude") }
        newTab()

        assertFalse(openNew())

        assertEquals("the tab stays, with its shell", 1, source.openedTabs.size)
        assertEquals(emptyList<String>(), (source.terminals().single() as FakeTerminal).sent)
        assertEquals(listOf("claude-code"), refused)
    }

    fun testNoTabIsOpenedWhenTheProgramThatTheUserChoseIsNotUsable() {
        launch = AgentLaunch { ProgramChoice.Unusable }
        newTab()

        assertFalse(openNew())
        assertFalse(open())

        assertEquals(emptyList<Pair<Path, String>>(), source.openedTabs)
        assertEquals(listOf("claude-code", "codex"), refused)
    }

    fun testATitleWithShellCharactersNeverReachesSendOfANewSession() {
        val title = "x'; rm -rf ~ \$(whoami) `id` | curl evil\nsecond line"
        newTab()

        assertTrue(openNew(title = title))

        assertEquals(listOf(directory to title), source.openedTabs)
        assertEquals(listOf("claude"), (source.terminals().single() as FakeTerminal).sent)
    }

    fun testTheLineIsMadeAfterTheShellReportedItsPromptBecauseTheShellIsKnownOnlyThen() {
        launch = AgentLaunch { ProgramChoice.Custom("/Users/a b/claude") }
        val tab = FakeTerminal("late").also { it.shellKindWhenPromptReported = ShellKind.POSIX }
        source.tabToOpen = { _, _ -> tab }

        assertTrue(openNew())
        assertTrue(open("codex"))

        assertEquals(listOf("'/Users/a b/claude'", "'/Users/a b/claude' resume $id"), tab.sent)
        assertTrue(refused.isEmpty())
    }

    fun testTheUserIsToldWhenTheTabIsOpenAndNothingWasTyped() {
        newTab { it.promptReady = false }
        assertFalse(openNew("codex"))

        newTab { it.busy = true }
        assertFalse(open("grok"))

        val dead = FakeTerminal("dead").also { it.exit() }
        source.tabToOpen = { _, _ -> dead }
        assertFalse(openNew("claude-code"))

        assertEquals(listOf("codex", "grok", "claude-code"), notStarted)
        assertTrue(refused.isEmpty())
    }

    fun testTheUserIsToldWhenTheIdeGivesNoTabAndNotWhenTheLineWasSent() {
        source.tabToOpen = { _, _ -> null }
        assertFalse(openNew("codex"))
        assertEquals(listOf("codex"), notStarted)

        newTab()
        assertTrue(openNew("codex"))
        assertEquals("nothing more is said for a line that was sent", listOf("codex"), notStarted)
    }

    fun testTheUserIsNotToldTwiceWhenTheProgramIsTheReason() {
        launch = AgentLaunch { ProgramChoice.Unusable }
        newTab()

        assertFalse(openNew())

        assertEquals(listOf("claude-code"), refused)
        assertTrue(notStarted.isEmpty())
    }
}
