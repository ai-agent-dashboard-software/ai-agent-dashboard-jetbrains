package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.AgyTitles
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.agent.TitleSignal
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.kimi.KimiSignals
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * The start of a wait of an agent as the tracker publishes it in [TerminalEntry.waitingSince]. The tests drive the titles, the hooks, the
 * detection passes, the focus, the flushes and the clock by hand, and nothing runs on a thread.
 */
class TerminalTrackerWaitingTimeTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val grok = Harness("grok", "Grok")
    private val kimi = Harness("kimi-code", "Kimi Code")
    private val antigravity = Harness("antigravity-cli", "Antigravity")

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private val hookPolls = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()
    private val processVersion = mutableMapOf<Long, Long>()
    private val fileSays = mutableMapOf<Long, SessionStatus>()
    private val hookSignals = mutableMapOf<Long, TitleSignal>()
    private var hookVersion = 0L
    private var now = 1_000L

    private val hooks =
        object : KimiSignals {
            override fun refresh(): Long = hookVersion

            override fun signalOf(pid: Long): TitleSignal? = hookSignals[pid]
        }

    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell ->
                    HarnessReading(harnessOfShell[shell]?.let { HarnessMatch(it, processOf(shell)) })
                }
            },
            sessionStatus = { processes -> processes.map { ReadResult(ReadMarkers.next(), fileSays[it.pid]) } },
            kimi = hooks,
            pollKimi = { task -> Task(task).also { hookPolls += it } },
            clock = { now },
        )

    private fun processOf(shell: Long) = ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1 + (processVersion[shell] ?: 0)))

    private val entry get() = published.last().single()

    private val state get() = entry.agentState

    private val since get() = entry.waitingSince

    private fun terminal(harness: Harness?): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        harnessOfShell[100] = harness
        source.existing(terminal)
        tracker.start()
        runDetection()
        return terminal
    }

    private fun runDetection() = detections.filterNot { it.cancelled }.single().task()

    private fun runFlush() {
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    private fun title(
        terminal: FakeTerminal,
        title: String,
        at: Long = now,
    ) {
        now = at
        terminal.applicationTitle = title
        runFlush()
    }

    private fun said(
        signal: TitleSignal?,
        at: Long = now,
    ) {
        now = at
        if (signal == null) hookSignals.remove(101) else hookSignals[101] = signal
        hookVersion++
        hookPolls.filterNot { it.cancelled }.single().task()
        runFlush()
    }

    // The title of Claude Code leaves the mark of work, and the flush that follows decides the end by the file.
    private fun endTurn(
        terminal: FakeTerminal,
        at: Long,
    ) {
        title(terminal, resting, at = at)
        runFlush()
    }

    private val spinner = "⠋"
    private val asks = "[ ! ] Action Required | thread | project"
    private val working = "◐ Claude Code"
    private val resting = "✳ Claude Code"

    @Test
    fun aWaitThatBeginsInFrontOfThePluginStartsAtTheMomentOfTheLook() {
        val terminal = terminal(codex)
        assertNull(since)

        title(terminal, spinner, at = 2_000)
        title(terminal, asks, at = 9_000)

        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(9_000L, since)
    }

    @Test
    fun anAgentThatDoesNotWaitHasNoStart() {
        val terminal = terminal(codex)

        title(terminal, spinner, at = 2_000)
        assertNull(since)

        title(terminal, "thread | project", at = 3_000)
        assertEquals(AgentState.FINISHED, state)
        assertEquals(3_000L, since)

        tracker.focusedTerminalChanged(entry.id)
        assertEquals(AgentState.IDLE, state)
        assertNull(since)
    }

    @Test
    fun workEndsTheWaitAndTheNextWaitStartsAgain() {
        val terminal = terminal(codex)
        title(terminal, asks, at = 2_000)

        title(terminal, spinner, at = 5_000)
        assertNull(since)

        title(terminal, asks, at = 8_000)
        assertEquals(8_000L, since)
    }

    @Test
    fun aChangeFromFinishedToYourTurnStartsANewWait() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.OTHER
        title(terminal, working, at = 2_000)
        endTurn(terminal, at = 3_000)
        assertEquals(AgentState.FINISHED, state)
        assertEquals(3_000L, since)

        // The agent asks while it is Finished: the title of Claude Code is the same, and its file says so.
        fileSays[101] = SessionStatus.ASKS
        now = 7_000
        runDetection()
        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(7_000L, since)
    }

    // 1. The first sight of a process is not the beginning of a wait.

    @Test
    fun aClaudeCodeThatIsSeenForTheFirstTimeWhileItAsksHasNoStart() {
        fileSays[101] = SessionStatus.ASKS

        terminal(claude)

        assertEquals(AgentState.YOUR_TURN, state)
        assertNull(since)
    }

    @Test
    fun aClaudeCodeWhoseFileIsNotUsableYetHasNoStartWhenTheFileSaysItAsks() {
        val terminal = terminal(claude)
        assertEquals(AgentState.IDLE, state)

        fileSays[101] = SessionStatus.ASKS
        now = 5_000
        runDetection()

        assertEquals(AgentState.YOUR_TURN, state)
        assertNull(since)
        endTurn(terminal, at = 6_000)
        assertNull(since)
    }

    @Test
    fun aClaudeCodeWhoseFileWasUsableAndWhoseTurnBeginsLaterGetsTheStartOfTheEnd() {
        fileSays[101] = SessionStatus.OTHER
        val terminal = terminal(claude)
        assertEquals(AgentState.IDLE, state)

        title(terminal, working, at = 2_000)
        fileSays[101] = SessionStatus.ASKS
        endTurn(terminal, at = 4_000)

        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(4_000L, since)
    }

    @Test
    fun aKimiCodeWhoseHooksSaidNothingYetHasNoStartWhenTheyAskFirst() {
        terminal(kimi)
        assertEquals(AgentState.IDLE, state)

        said(TitleSignal.ASKS, at = 4_000)

        assertEquals(AgentState.YOUR_TURN, state)
        assertNull(since)

        said(TitleSignal.WORKING, at = 5_000)
        said(TitleSignal.ASKS, at = 6_000)
        assertEquals(6_000L, since)
    }

    @Test
    fun aKimiCodeThatStoppedWithAnErrorWaitsFromTheMomentOfTheFailureAndAnotherWaitStartsAgain() {
        terminal(kimi)
        said(TitleSignal.WORKING, at = 2_000)
        assertNull(since)

        said(TitleSignal.FAILED, at = 3_000)
        assertEquals(AgentState.FAILED, state)
        assertEquals(3_000L, since)

        said(TitleSignal.FAILED, at = 4_000)
        assertEquals(3_000L, since)

        said(TitleSignal.WORKING, at = 5_000)
        said(TitleSignal.FAILED, at = 6_000)
        assertEquals(6_000L, since)

        tracker.focusedTerminalChanged(entry.id)
        assertEquals(AgentState.IDLE, state)
        assertNull(since)
    }

    @Test
    fun anAntigravityWithoutATitleYetHasNoStartWhenItsTitleAsksFirst() {
        val terminal = terminal(antigravity)
        assertEquals(AgentState.IDLE, state)

        title(terminal, AgyTitles.ASKS, at = 4_000)

        assertEquals(AgentState.YOUR_TURN, state)
        assertNull(since)

        title(terminal, AgyTitles.WORKING, at = 5_000)
        title(terminal, AgyTitles.ASKS, at = 6_000)
        assertEquals(6_000L, since)
    }

    @Test
    fun anAgentThatWaitsAtTheFirstRealLookHasNoStartAndTheNextLooksKeepItSo() {
        val terminal = FakeTerminal("tab", shellPid = 100)
        terminal.applicationTitle = asks
        harnessOfShell[100] = codex
        source.existing(terminal)
        tracker.start()
        runDetection()
        assertEquals(AgentState.YOUR_TURN, state)
        assertNull(since)

        now = 90_000
        runDetection()
        title(terminal, "[ . ] Action Required | thread | project", at = 91_000)

        assertNull(since)
    }

    // 2. A wait that ends and begins between two flushes.

    @Test
    fun codexThatAsksWorksAndAsksWithinOneFlushStartsTheSecondWaitAtTheSecondQuestion() {
        val terminal = terminal(codex)
        title(terminal, asks, at = 2_000)
        assertEquals(2_000L, since)
        val before = published.size

        now = 3_000
        terminal.applicationTitle = spinner
        now = 3_100
        terminal.applicationTitle = "[ . ] Action Required | thread | project"
        now = 3_200
        runFlush()

        assertEquals("the published state never left Your Turn", AgentState.YOUR_TURN, state)
        assertEquals(3_200L, since)
        assertEquals(true, published.size > before)
    }

    // 3. A title that changes while the state stays does not restart the wait.

    @Test
    fun theTwoTitlesThatCodexAlternatesWhileItAsksKeepTheStart() {
        val terminal = terminal(codex)
        title(terminal, asks, at = 2_000)

        title(terminal, "[ . ] Action Required | thread | project", at = 3_000)
        title(terminal, asks, at = 4_000)
        title(terminal, "[ . ] Action Required | thread | project", at = 5_000)

        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(2_000L, since)
    }

    @Test
    fun theSpinnerOfGrokThatKeepsTurningWhileItAsksKeepsTheStart() {
        val terminal = terminal(grok)
        title(terminal, "$spinner - Thinking - session - grok", at = 1_500)
        title(terminal, "⠙ - Waiting for answers: which colour?… - session - grok", at = 2_000)
        assertEquals(2_000L, since)

        title(terminal, "⠹ - Waiting for answers: which colour?… - session - grok", at = 3_000)
        title(terminal, "⠸ - Waiting for answers: which colour?… - session - grok", at = 4_000)

        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(2_000L, since)
    }

    // 4. What keeps the start and what drops it.

    private fun claudeThatAsksSince(start: Long): FakeTerminal {
        fileSays[101] = SessionStatus.OTHER
        val terminal = terminal(claude)
        title(terminal, working, at = start - 1_000)
        fileSays[101] = SessionStatus.ASKS
        endTurn(terminal, at = start)
        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(start, since)
        return terminal
    }

    @Test
    fun aFailedReadOfTheSessionFileAndADetectionPassKeepTheStart() {
        claudeThatAsksSince(5_000)

        fileSays.remove(101L)
        now = 9_000
        runDetection()
        now = 12_000
        runDetection()

        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(5_000L, since)
    }

    @Test
    fun aRepeatedLookAndAChangeOfTheTitleThatLeavesTheStateKeepTheStart() {
        val terminal = claudeThatAsksSince(5_000)

        title(terminal, "✳ Claude Code · another", at = 8_000)
        endTurn(terminal, at = 9_000)

        assertEquals(5_000L, since)
    }

    @Test
    fun anotherProcessInTheSameTerminalDropsTheStart() {
        claudeThatAsksSince(5_000)

        processVersion[100] = 1
        now = 9_000
        runDetection()

        // The new process is seen for the first time while its file says that it asks.
        assertEquals(AgentState.YOUR_TURN, state)
        assertNull(since)
    }

    @Test
    fun anotherHarnessInTheSameTerminalDropsTheStart() {
        val terminal = terminal(codex)
        title(terminal, asks, at = 2_000)
        assertEquals(2_000L, since)

        harnessOfShell[100] = grok
        now = 9_000
        runDetection()

        assertNull(since)
    }

    @Test
    fun aTerminalWithoutAHarnessHasNoStart() {
        val terminal = terminal(codex)
        title(terminal, asks, at = 2_000)

        harnessOfShell[100] = null
        runDetection()

        assertNull(since)
        assertEquals(AgentState.NONE, state)
    }

    private class Task(
        body: suspend () -> Unit,
    ) : AutoCloseable {
        val task: () -> Unit = { InlineTasks.run(body) }

        var cancelled = false
            private set

        override fun close() {
            cancelled = true
        }
    }

    // Your Turn keeps counting from the moment the wait began until the agent works again or leaves it: the focus, the loss of it and the looks that come with
    // them (the user sees the terminal) neither end nor restart it. Finished and Failed are different: the user looking ends them, see above.
    private fun assertAskKeepsItsStartThroughTheFocus(
        start: Long,
        afterFocus: () -> Unit = {},
    ) {
        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(start, since)
        tracker.focusedTerminalChanged(entry.id)
        assertEquals("focus", AgentState.YOUR_TURN, state)
        assertEquals("focus", start, since)
        now += 5_000
        afterFocus()
        assertEquals("a look while it has the focus", AgentState.YOUR_TURN, state)
        assertEquals("a look while it has the focus", start, since)
        tracker.focusedTerminalChanged(null)
        assertEquals("lost focus", AgentState.YOUR_TURN, state)
        assertEquals("lost focus", start, since)
    }

    @Test
    fun aCodexThatAsksKeepsItsStartWhenTheUserFocusesTheTerminalAndLeavesIt() {
        val terminal = terminal(codex)
        title(terminal, spinner, at = 1_500)
        title(terminal, asks, at = 2_000)
        assertAskKeepsItsStartThroughTheFocus(2_000) { title(terminal, "[ . ] Action Required | thread | project", at = now) }
    }

    @Test
    fun aClaudeCodeThatAsksKeepsItsStartWhenTheUserFocusesTheTerminalAndLeavesIt() {
        fileSays[101] = SessionStatus.OTHER
        val terminal = terminal(claude)
        title(terminal, working, at = 2_000)
        fileSays[101] = SessionStatus.ASKS
        endTurn(terminal, at = 4_000)
        assertAskKeepsItsStartThroughTheFocus(4_000) { runDetection() }
    }

    @Test
    fun aKimiCodeThatAsksKeepsItsStartWhenTheUserFocusesTheTerminalAndLeavesIt() {
        terminal(kimi)
        said(TitleSignal.WORKING, at = 2_000)
        said(TitleSignal.ASKS, at = 3_000)
        assertAskKeepsItsStartThroughTheFocus(3_000) { said(TitleSignal.ASKS, at = now) }
    }

    @Test
    fun anAntigravityThatAsksKeepsItsStartWhenTheUserFocusesTheTerminalAndLeavesIt() {
        val terminal = terminal(antigravity)
        title(terminal, AgyTitles.WORKING, at = 2_000)
        title(terminal, AgyTitles.ASKS, at = 3_000)
        assertAskKeepsItsStartThroughTheFocus(3_000) { title(terminal, AgyTitles.ASKS, at = now) }
    }

    // The unread flag: a wait is unread from its start until the user looks, which is the keyboard focus in the terminal.

    private val unread get() = entry.unread

    @Test
    fun aWaitIsUnreadFromItsStartAndTheLookReadsIt() {
        val terminal = terminal(codex)
        assertEquals(false, unread)

        title(terminal, spinner, at = 2_000)
        title(terminal, asks, at = 3_000)
        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(true, unread)

        tracker.focusedTerminalChanged(entry.id)
        assertEquals(false, unread)
        assertEquals("Your Turn stays when the user looks", AgentState.YOUR_TURN, state)
        assertEquals("and its time keeps counting", 3_000L, since)

        tracker.focusedTerminalChanged(null)
        assertEquals("a read wait is not unread again by leaving", false, unread)
        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(3_000L, since)
    }

    @Test
    fun aFinishedTerminalThatTheUserLooksAtGoesIdleAndIsRead() {
        val terminal = terminal(codex)
        title(terminal, spinner, at = 2_000)
        title(terminal, "thread | project", at = 3_000)
        assertEquals(AgentState.FINISHED, state)
        assertEquals(true, unread)

        tracker.focusedTerminalChanged(entry.id)

        assertEquals(AgentState.IDLE, state)
        assertEquals(false, unread)
        assertNull(since)
    }

    @Test
    fun aWaitThatStartsInTheTerminalThatHasTheFocusIsReadAtOnce() {
        val terminal = terminal(codex)
        title(terminal, spinner, at = 2_000)
        tracker.focusedTerminalChanged(entry.id)

        title(terminal, asks, at = 3_000)

        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(3_000L, since)
        assertEquals(false, unread)
    }

    @Test
    fun aNewWaitMakesTheTerminalUnreadAgain() {
        val terminal = terminal(codex)
        title(terminal, spinner, at = 2_000)
        title(terminal, asks, at = 3_000)
        tracker.focusedTerminalChanged(entry.id)
        tracker.focusedTerminalChanged(null)
        assertEquals(false, unread)

        title(terminal, spinner, at = 5_000)
        assertEquals(false, unread)
        title(terminal, asks, at = 6_000)

        assertEquals(6_000L, since)
        assertEquals("a second question is a new wait", true, unread)
    }

    @Test
    fun aChangeFromYourTurnToFinishedIsANewWaitAndUnread() {
        fileSays[101] = SessionStatus.OTHER
        val terminal = terminal(claude)
        title(terminal, working, at = 2_000)
        fileSays[101] = SessionStatus.ASKS
        endTurn(terminal, at = 4_000)
        tracker.focusedTerminalChanged(entry.id)
        tracker.focusedTerminalChanged(null)
        assertEquals(AgentState.YOUR_TURN, state)
        assertEquals(false, unread)

        title(terminal, working, at = 5_000)
        fileSays[101] = SessionStatus.OTHER
        endTurn(terminal, at = 6_000)

        assertEquals(AgentState.FINISHED, state)
        assertEquals(true, unread)
    }

    @Test
    fun aFailedTurnIsUnreadUntilTheUserLooks() {
        terminal(kimi)
        said(TitleSignal.WORKING, at = 2_000)
        said(TitleSignal.FAILED, at = 3_000)
        assertEquals(AgentState.FAILED, state)
        assertEquals(true, unread)

        tracker.focusedTerminalChanged(entry.id)

        assertEquals(AgentState.IDLE, state)
        assertEquals(false, unread)
    }

    @Test
    fun anAgentThatDoesNotWaitIsNeverUnread() {
        val terminal = terminal(codex)
        assertEquals(false, unread)
        title(terminal, spinner, at = 2_000)
        assertEquals(false, unread)
    }
}
