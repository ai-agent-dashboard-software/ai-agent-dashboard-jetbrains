package tools.automatis.aiagentdashboard.terminal

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.AgyTitles
import tools.automatis.aiagentdashboard.agent.BoundedSessionReader
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.asRead
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.time.Instant
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.milliseconds

/**
 * The state of the harness of a terminal as the tracker publishes it. The tests drive the titles, the detection passes, the
 * focus and the flushes by hand, and nothing runs on a thread.
 */
class TerminalTrackerAgentStateTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val grok = Harness("grok", "Grok")
    private val kimi = Harness("kimi-code", "Kimi Code")
    private val antigravity = Harness("antigravity-cli", "Antigravity")

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()

    // The harness that runs under a shell and the process that it is; the process of the harness of shell n is n + 1.
    private val harnessOfShell = mutableMapOf<Long, Harness?>()
    private val processVersion = mutableMapOf<Long, Long>()

    // What the session file of a process says. A process that is not in the map has no usable file. The reads of session files
    // are listed.
    private val fileSays = mutableMapOf<Long, SessionStatus>()
    private val sessionReads = mutableListOf<Long>()

    // What a read does between the moment it sees the file and the moment its result comes back: another look, as on another thread.
    private var whileReading: (ProcessId) -> Unit = {}

    // The read of a session file. It sees the file when it starts, and gives that result after [whileReading] ran.
    private var reading: suspend (ProcessId) -> ReadResult = { process ->
        val marker = ReadMarkers.next()
        sessionReads += process.pid
        val said = fileSays[process.pid]
        whileReading(process)
        ReadResult(marker, said)
    }

    // The reads of a batch run concurrently, as the reader runs them.
    private var batchReading: suspend (List<ProcessId>) -> List<ReadResult> =
        { processes -> coroutineScope { processes.map { async { reading(it) } }.awaitAll() } }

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
            sessionStatus = { processes -> batchReading(processes) },
        )

    private fun processOf(shell: Long) = ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1 + (processVersion[shell] ?: 0)))

    private val latest get() = published.last()

    private fun stateOf(index: Int = 0) = latest[index].agentState

    private fun terminal(
        harness: Harness?,
        shell: Long = 100,
    ): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = shell)
        harnessOfShell[shell] = harness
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
    ) {
        terminal.applicationTitle = title
        runFlush()
    }

    private val spinner = "⠋"

    @Test
    fun aTerminalWithoutAHarnessHasNoStateWhateverItsTitleSays() {
        val terminal = terminal(null)

        title(terminal, "◐ Claude Code")
        title(terminal, "$spinner busy")

        assertEquals(AgentState.NONE, stateOf())
    }

    @Test
    fun aHarnessThatIsSeenForTheFirstTimeAndDoesNotWorkIsIdle() {
        terminal(codex)

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aHarnessThatIsSeenForTheFirstTimeWhileItWorksIsWorking() {
        val terminal = FakeTerminal("tab", shellPid = 100)
        terminal.applicationTitle = "$spinner project"
        harnessOfShell[100] = codex
        source.existing(terminal)
        tracker.start()

        runDetection()

        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun aHarnessWithoutASignalIsIdleAndItsTitleChangesNothing() {
        val terminal = terminal(kimi)

        title(terminal, "$spinner Run the shell command")
        title(terminal, "◐ anything")

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun codexWorksAsksAndFinishes() {
        val terminal = terminal(codex)

        title(terminal, "$spinner thread | project")
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, "[ ! ] Action Required | thread | project")
        assertEquals(AgentState.YOUR_TURN, stateOf())

        title(terminal, "[ . ] Action Required | thread | project")
        assertEquals(AgentState.YOUR_TURN, stateOf())

        title(terminal, "$spinner thread | project")
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, "thread | project")
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun grokWorksAsksAndFinishes() {
        val terminal = terminal(grok)

        title(terminal, "$spinner - Thinking - session - grok")
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, "⠙ - Waiting for answers: which colour?… - session - grok")
        assertEquals(AgentState.YOUR_TURN, stateOf())

        title(terminal, "$spinner - Waiting for response… - session - grok")
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, "session - grok")
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun antigravityWorksAsksAndFinishesWithTheTitlesOfThePluginScript() {
        val terminal = terminal(antigravity)

        title(terminal, AgyTitles.STARTING)
        assertEquals(AgentState.IDLE, stateOf())

        title(terminal, AgyTitles.IDLE)
        assertEquals(AgentState.IDLE, stateOf())

        title(terminal, AgyTitles.WORKING)
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, AgyTitles.ASKS)
        assertEquals(AgentState.YOUR_TURN, stateOf())

        title(terminal, AgyTitles.WORKING)
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, AgyTitles.IDLE)
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun antigravityWithATitleThatIsNotFromThePluginScriptIsIdleAsBefore() {
        val terminal = terminal(antigravity)

        title(terminal, "$spinner working")
        title(terminal, "Antigravity")

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun finishedGoesWhenTheTerminalGetsTheFocusAndYourTurnStaysWithTheFocus() {
        val terminal = terminal(codex)
        val id = latest.single().id

        title(terminal, "$spinner x")
        title(terminal, "x")
        assertEquals(AgentState.FINISHED, stateOf())
        tracker.focusedTerminalChanged(id)
        assertEquals(AgentState.IDLE, stateOf())
        tracker.focusedTerminalChanged(null)
        assertEquals(AgentState.IDLE, stateOf())

        title(terminal, "[ ! ] Action Required | x")
        tracker.focusedTerminalChanged(id)
        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun workThatEndsInTheFocusedTerminalIsIdleAtOnce() {
        val terminal = terminal(codex)
        tracker.focusedTerminalChanged(latest.single().id)

        title(terminal, "$spinner x")
        title(terminal, "x")

        assertEquals(AgentState.IDLE, stateOf())
    }

    // The user is in the terminal when the work ends, and clicks the editor before the flush that publishes the title: the moment of the end
    // is the moment the title changed, and the user was looking. The mirror: the user left before the title changed, and it is Finished.
    private fun endsWhileFocusedAndFocusLeavesBeforeTheFlush(
        harness: Harness,
        working: String,
        resting: String,
        leaveFirst: Boolean = false,
    ): FakeTerminal {
        val terminal = terminal(harness)
        tracker.focusedTerminalChanged(latest.single().id)
        title(terminal, working)
        assertEquals(AgentState.WORKING, stateOf())
        if (leaveFirst) tracker.focusedTerminalChanged(null)

        terminal.applicationTitle = resting
        if (!leaveFirst) tracker.focusedTerminalChanged(null)
        runFlush()
        return terminal
    }

    @Test
    fun codexWorkThatEndsWhileTheUserLooksIsNotFinishedWhenTheUserLeavesBeforeTheFlush() {
        endsWhileFocusedAndFocusLeavesBeforeTheFlush(codex, "$spinner x", "x")

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun grokWorkThatEndsWhileTheUserLooksIsNotFinishedWhenTheUserLeavesBeforeTheFlush() {
        endsWhileFocusedAndFocusLeavesBeforeTheFlush(grok, "$spinner - Thinking - session - grok", "session - grok")

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun workThatEndsAfterTheUserLeftIsFinished() {
        endsWhileFocusedAndFocusLeavesBeforeTheFlush(codex, "$spinner x", "x", leaveFirst = true)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    private fun claudeEndsWhileFocusedAndFocusLeavesBeforeTheFlush(says: SessionStatus): AgentState {
        fileSays[101] = says
        endsWhileFocusedAndFocusLeavesBeforeTheFlush(claude, working, resting)
        runFlush()
        return stateOf()
    }

    @Test
    fun claudeWorkThatEndsWhileTheUserLooksIsTheIdleLookWhenTheFileSaysIdle() {
        assertEquals(AgentState.IDLE, claudeEndsWhileFocusedAndFocusLeavesBeforeTheFlush(SessionStatus.OTHER))
    }

    @Test
    fun claudeWorkThatEndsWhileTheUserLooksShowsTheClockWhenTheFileSaysShell() {
        assertEquals(AgentState.EXTERNAL_WAIT, claudeEndsWhileFocusedAndFocusLeavesBeforeTheFlush(SessionStatus.SHELL))
    }

    @Test
    fun claudeThatAsksIsYourTurnWhateverTheUserLookedAt() {
        assertEquals(AgentState.YOUR_TURN, claudeEndsWhileFocusedAndFocusLeavesBeforeTheFlush(SessionStatus.ASKS))
    }

    @Test
    fun claudeWorkThatEndsAfterTheUserLeftIsFinished() {
        fileSays[101] = SessionStatus.OTHER
        endsWhileFocusedAndFocusLeavesBeforeTheFlush(claude, working, resting, leaveFirst = true)
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    // The terminal that lost the focus before its flush is not looked at again as unseen when a later turn ends without the user.
    @Test
    fun theNextTurnThatEndsWithoutTheUserIsFinishedAgain() {
        val terminal = endsWhileFocusedAndFocusLeavesBeforeTheFlush(codex, "$spinner x", "x")
        assertEquals(AgentState.IDLE, stateOf())

        title(terminal, "$spinner x")
        title(terminal, "x")

        assertEquals(AgentState.FINISHED, stateOf())
    }

    // A first turn ends while the user looks, and a look makes its pending end with the user seen. The user leaves, and a second turn starts
    // and ends before the next look: the two title events come with no look between them, and the second turn is a turn of its own.
    private fun twoTurnsBetweenTwoLooks(userInTheSecondEnd: Boolean) {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.OTHER
        tracker.focusedTerminalChanged(latest.single().id)
        title(terminal, working)
        terminal.applicationTitle = resting
        runFlush()
        tracker.focusedTerminalChanged(null)

        terminal.applicationTitle = working
        if (userInTheSecondEnd) tracker.focusedTerminalChanged(latest.single().id)
        terminal.applicationTitle = resting
        runFlush()
        runFlush()

        assertEquals(if (userInTheSecondEnd) AgentState.IDLE else AgentState.FINISHED, stateOf())
    }

    @Test
    fun aSecondTurnThatStartsAndEndsBetweenTwoLooksIsFinishedWhenTheUserIsAway() = twoTurnsBetweenTwoLooks(userInTheSecondEnd = false)

    @Test
    fun aSecondTurnThatEndsWhileTheUserLooksIsNotFinishedEvenAfterAFirstOneThatTheUserSaw() =
        twoTurnsBetweenTwoLooks(userInTheSecondEnd = true)

    // A harness that replaces another finds the title that the first one wrote. It is not an observation of the new one: the new one starts
    // as a harness seen for the first time, and follows the titles that come after.
    @Test
    fun aReplacementThatFindsTheWorkingTitleOfTheHarnessBeforeItDoesNotTakeItForItsOwnWork() {
        val terminal = terminal(grok)
        title(terminal, "$spinner - Thinking - session - grok")
        assertEquals(AgentState.WORKING, stateOf())

        harnessOfShell[100] = codex
        runDetection()
        assertEquals("the spinner is Grok's, not Codex's work", AgentState.IDLE, stateOf())
        title(terminal, "thread | project")

        assertEquals("Codex never worked", AgentState.IDLE, stateOf())
    }

    @Test
    fun aReplacementThatReallyStartsToWorkAfterTheChangeIsFinishedWhenTheUserIsAway() {
        val terminal = terminal(grok)
        title(terminal, "$spinner - Thinking - session - grok")
        harnessOfShell[100] = codex
        runDetection()

        title(terminal, "$spinner thread | project")
        assertEquals(AgentState.WORKING, stateOf())
        title(terminal, "thread | project")

        assertEquals(AgentState.FINISHED, stateOf())
    }

    // Codex replaces Claude Code and posts its own title before the next detection pass: the title came after the outgoing harness was last
    // confirmed, so it is Codex's, and the asking shows at once, without a second event.
    @Test
    fun aTitleThatTheReplacementPostedBeforeTheDetectionIsTakenAtOnce() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        runDetection()

        title(terminal, "[ ! ] Action Required | thread | project")
        harnessOfShell[100] = codex
        runDetection()

        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aRestingTitleThatTheReplacementPostedBeforeTheDetectionIsTheIdleLookAndNotFinished() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        runDetection()

        title(terminal, "thread | project")
        harnessOfShell[100] = codex
        runDetection()

        assertEquals(AgentState.IDLE, stateOf())
    }

    // The mark of work that the old harness left after it was last confirmed is the same spinner for the new one, and is not taken: the new
    // one did no work, and its first resting title is not a Finished. A spinner that really is the new one's comes again with the next event.
    @Test
    fun aSpinnerThatCameAfterTheLastConfirmationIsNotTakenForTheWorkOfTheReplacement() {
        val terminal = terminal(grok)
        title(terminal, "$spinner - Thinking - session - grok")
        harnessOfShell[100] = codex
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())

        title(terminal, "thread | project")
        assertEquals(AgentState.IDLE, stateOf())

        title(terminal, "$spinner thread | project")
        assertEquals(AgentState.WORKING, stateOf())
    }

    // Grok is confirmed while it works, and Codex replaces it with no event between: the spinner on the terminal is Grok's.
    @Test
    fun aSpinnerThatNoEventFollowedAfterTheConfirmationIsTheOldHarnessesAndIsNotTaken() {
        val terminal = terminal(grok)
        title(terminal, "$spinner - Thinking - session - grok")
        runDetection()
        harnessOfShell[100] = codex
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())

        title(terminal, "thread | project")

        assertEquals("Codex never worked", AgentState.IDLE, stateOf())
    }

    // (A) The title is an old one that a command left, and the terminal only notifies a change of its state or its shell: it is no new title.
    @Test
    fun aNotificationThatIsNotAChangeOfTheTitleDoesNotMakeAnOldAskingTitleNew() {
        val terminal = terminal(claude)
        terminal.applicationTitle = "[ ! ] Action Required | thread | project"
        runDetection()

        terminal.shellPid = 100
        harnessOfShell[100] = codex
        runDetection()

        assertEquals("the title was there before the confirmation: it is not Codex's", AgentState.IDLE, stateOf())
    }

    // The name of the tab changes, which the platform also announces as a change of the title: the title that the program set did not
    // change, so the old asking title is still no new title.
    @Test
    fun aRenameOfTheTabDoesNotMakeAnOldAskingTitleNew() {
        val terminal = terminal(claude)
        terminal.applicationTitle = "[ ! ] Action Required | thread | project"
        runDetection()

        terminal.title = "renamed by the user"
        harnessOfShell[100] = codex
        runDetection()

        assertEquals(AgentState.IDLE, stateOf())
    }

    // Codex replaces Claude Code while the old asking title is on the terminal, and then writes an asking title of its own that differs
    // only at the end: it is a new title, and it shows at once, without a further event.
    @Test
    fun aTitleThatDiffersOnlyAtTheEndFromTheOldOneCountsAsSoonAsTheReplacementWritesIt() {
        val terminal = terminal(claude)
        terminal.applicationTitle = "[ ! ] Action Required | job A"
        runDetection()
        harnessOfShell[100] = codex
        runDetection()
        assertEquals("the old title is not Codex's", AgentState.IDLE, stateOf())

        title(terminal, "[ ! ] Action Required | job B")

        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    // (B) A working mark that only the replacement knows is the replacement's at once, and its end in an unfocused terminal is Finished.
    @Test
    fun aMarkOfWorkThatOnlyTheReplacementKnowsIsTakenAtOnceAndItsEndIsFinished() {
        val terminal = terminal(codex)
        title(terminal, working)
        harnessOfShell[100] = claude
        fileSays[101] = SessionStatus.OTHER
        runDetection()
        assertEquals("the mark is Claude's", AgentState.WORKING, stateOf())

        title(terminal, resting)
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun claudeThatReplacesCodexDoesNotTakeTheTitleOfCodexForItsOwnAndStartsToWorkLater() {
        val terminal = terminal(codex)
        title(terminal, "$spinner x")
        harnessOfShell[100] = claude
        fileSays[101] = SessionStatus.OTHER
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())

        claudeWorks(terminal)
        assertEquals(AgentState.WORKING, stateOf())
        title(terminal, resting)
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    // A process that replaces itself with another program keeps its id and start time, and the other program starts from nothing.
    @Test
    fun aHarnessThatReplacesTheOneOfTheSameProcessDoesNotInheritItsState() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        assertEquals(AgentState.WORKING, stateOf())

        harnessOfShell[100] = codex
        runDetection()
        title(terminal, "x")

        assertEquals("Codex did no work", AgentState.IDLE, stateOf())
    }

    @Test
    fun aHarnessThatReplacesCodexOfTheSameProcessDoesNotInheritItsStateEither() {
        val terminal = terminal(codex)
        title(terminal, "$spinner x")
        assertEquals(AgentState.WORKING, stateOf())

        harnessOfShell[100] = claude
        runDetection()
        title(terminal, resting)
        runFlush()

        assertEquals("Claude Code did no work", AgentState.IDLE, stateOf())
    }

    @Test
    fun theFocusOfAnotherTerminalClearsNothing() {
        val first = terminal(codex, shell = 100)
        harnessOfShell[200] = codex
        val second = FakeTerminal("two", shellPid = 200)
        source.appear(second)
        runDetection()
        title(first, "$spinner x")
        title(first, "x")

        tracker.focusedTerminalChanged(latest[1].id)

        assertEquals(AgentState.FINISHED, stateOf(0))
        assertEquals(AgentState.IDLE, stateOf(1))
    }

    @Test
    fun aFocusChangeThatChangesNothingPublishesNothing() {
        val terminal = terminal(codex)
        title(terminal, "$spinner x")
        val count = published.size

        tracker.focusedTerminalChanged(latest.single().id)
        tracker.focusedTerminalChanged(latest.single().id)

        assertEquals(count, published.size)
    }

    @Test
    fun whenTheHarnessExitsTheRowHasNoStateAndNoStaleStateReachesTheNextHarness() {
        val terminal = terminal(codex)
        title(terminal, "$spinner x")
        title(terminal, "x")
        assertEquals(AgentState.FINISHED, stateOf())

        harnessOfShell[100] = null
        runDetection()
        assertEquals(AgentState.NONE, stateOf())

        harnessOfShell[100] = codex
        processVersion[100] = 50
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun whenTheTerminalClosesItsStateGoesWithIt() {
        val terminal = terminal(codex)
        title(terminal, "$spinner x")

        terminal.close()

        assertEquals(emptyList<TerminalEntry>(), latest)
    }

    @Test
    fun whenTheShellExitsTheRowHasNoState() {
        val terminal = terminal(codex)
        title(terminal, "$spinner x")

        terminal.exit()
        runFlush()

        assertEquals(AgentState.NONE, stateOf())
        assertEquals(TerminalState.EXITED, latest.single().state)
    }

    @Test
    fun aHarnessReplacedByAnotherInTheSameTerminalStartsFromIdle() {
        val terminal = terminal(codex)
        title(terminal, "$spinner x")
        title(terminal, "x")
        assertEquals(AgentState.FINISHED, stateOf())

        harnessOfShell[100] = grok
        processVersion[100] = 7
        runDetection()

        assertEquals(AgentState.IDLE, stateOf())
        assertEquals(grok, latest.single().harness)
    }

    @Test
    fun aSpinnerThatTurnsRepublishesNothingWhileTheStateStaysTheSame() {
        val terminal = terminal(codex)

        title(terminal, "$spinner a")
        val count = published.size
        title(terminal, "⠙ a")
        title(terminal, "⠹ a")

        assertEquals(AgentState.WORKING, stateOf())
        assertEquals("the title is not part of the entry, so a spinner step changes nothing that is published", count, published.size)
    }

    // Claude Code.

    private val working = "◐ Claude Code"
    private val resting = "✳ Claude Code"

    private fun claudeWorks(terminal: FakeTerminal) = title(terminal, working)

    @Test
    fun claudeCodeWorksWhileItsTitleHasTheMarkOfWork() {
        val terminal = terminal(claude)

        claudeWorks(terminal)
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, "◑ Claude Code")
        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun whenClaudeCodeStopsTheEndIsDecidedAtTheNextFlushAfterTheFileWasRead() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        sessionReads.clear()
        fileSays[101] = SessionStatus.OTHER

        title(terminal, resting)
        assertEquals("the end waits for the file", AgentState.WORKING, stateOf())
        assertEquals("the file is not read yet", emptyList<Long>(), sessionReads)

        runFlush()
        assertEquals(AgentState.FINISHED, stateOf())
        assertEquals(listOf(101L), sessionReads)
    }

    @Test
    fun whenTheFileSaysWaitingTheEndOfWorkIsYourTurn() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.ASKS

        title(terminal, resting)
        runFlush()

        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun yourTurnOfClaudeCodeEndsWhenItWorksAgainAndTheOldStatusIsNotKept() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.ASKS
        title(terminal, resting)
        runFlush()

        fileSays[101] = SessionStatus.OTHER
        claudeWorks(terminal)
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, resting)
        runFlush()
        assertEquals("the file is read again, and it says idle", AgentState.FINISHED, stateOf())
    }

    @Test
    fun aStatusThatWasReadBeforeTheWorkIsNotUsedAfterIt() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.ASKS
        runDetection()
        assertEquals(AgentState.YOUR_TURN, stateOf())
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        // The read of the next end is not done by a detection pass, so only a stale value could say that it waits.
        title(terminal, resting)
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun theDetectionPassReadsTheFileAndTheFileCanSayWaitingWhileTheTitleSaysRest() {
        terminal(claude)
        assertEquals(AgentState.IDLE, stateOf())

        fileSays[101] = SessionStatus.ASKS
        runDetection()
        assertEquals(AgentState.YOUR_TURN, stateOf())

        fileSays[101] = SessionStatus.OTHER
        runDetection()
        assertEquals("the harness no longer asks and the user has answered", AgentState.IDLE, stateOf())
    }

    // Nothing tells a question from the end of a task without the file, so the rule is that the row shows Your Turn.
    @Test
    fun workThatEndsWithoutAUsableFileIsYourTurnAndStaysUntilTheHarnessWorksAgain() {
        val terminal = terminal(claude)
        claudeWorks(terminal)

        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.YOUR_TURN, stateOf())

        runDetection()
        assertEquals("a file that is still missing does not say that the harness stopped asking", AgentState.YOUR_TURN, stateOf())

        claudeWorks(terminal)
        assertEquals(AgentState.WORKING, stateOf())
        fileSays[101] = SessionStatus.OTHER
        title(terminal, resting)
        runFlush()
        assertEquals("the file that is usable now says that the work ended", AgentState.FINISHED, stateOf())
    }

    @Test
    fun aFileThatBecomesUsableAfterYourTurnWithoutOneSaysWhetherTheHarnessStillWaits() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.YOUR_TURN, stateOf())

        fileSays[101] = SessionStatus.OTHER
        runDetection()

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun whatWasKnownOfAClaudeCodeProcessDoesNotReachTheNextOneInTheTerminal() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.ASKS
        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.YOUR_TURN, stateOf())

        harnessOfShell[100] = null
        runDetection()
        harnessOfShell[100] = claude
        processVersion[100] = 9
        fileSays.clear()
        title(terminal, resting)
        runDetection()

        assertEquals("the new process has not asked", AgentState.IDLE, stateOf())
    }

    @Test
    fun anEndOfWorkThatWasPendingWhenTheProcessWasReplacedIsNotDecidedForTheNewOne() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        title(terminal, resting)

        harnessOfShell[100] = claude
        processVersion[100] = 9
        runDetection()
        fileSays[101] = SessionStatus.ASKS
        runFlush()

        assertEquals("the new process starts from idle and its file is read at the next pass", AgentState.IDLE, stateOf())
    }

    // The interleavings of looks that run on several threads. A read sees the file when it starts and gives its result later, and
    // in between another look runs; the tests run that look inside the read, as another thread would.

    private fun secondClaudeTerminal(): FakeTerminal {
        val terminal = FakeTerminal("two", shellPid = 200)
        harnessOfShell[200] = claude
        source.appear(terminal)
        runDetection()
        return terminal
    }

    @Test
    fun aFlushDecidesOnlyTheEndsItReadAndAnEndThatComesWhileItReadsWaitsForItsOwnFlush() {
        val one = terminal(claude)
        val two = secondClaudeTerminal()
        claudeWorks(one)
        claudeWorks(two)
        fileSays[101] = SessionStatus.OTHER
        fileSays[201] = SessionStatus.OTHER
        one.applicationTitle = resting
        runFlush()
        assertEquals("the end of the first waits for its flush", AgentState.WORKING, stateOf(0))
        sessionReads.clear()

        // While the flush reads the file of the first, the second stops working and a focus change looks at it.
        whileReading = { process ->
            if (process.pid == 101L) {
                whileReading = {}
                two.applicationTitle = resting
                tracker.focusedTerminalChanged("elsewhere")
            }
        }
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf(0))
        assertEquals("the end that came while the flush read is not decided by it", AgentState.WORKING, stateOf(1))
        assertEquals("and its file was not read by it", listOf(101L), sessionReads)

        runFlush()
        assertEquals("the flush that was scheduled for it decides it, after reading its file", AgentState.FINISHED, stateOf(1))
        assertEquals(listOf(101L, 201L), sessionReads)
    }

    @Test
    fun aPermissionPromptThatEndsWhileAnotherFlushReadsIsNotFinishedByThatFlush() {
        val one = terminal(claude)
        val two = secondClaudeTerminal()
        claudeWorks(one)
        claudeWorks(two)
        fileSays[101] = SessionStatus.OTHER
        fileSays[201] = SessionStatus.ASKS
        one.applicationTitle = resting
        runFlush()
        whileReading = { process ->
            if (process.pid == 101L) {
                whileReading = {}
                two.applicationTitle = resting
                tracker.focusedTerminalChanged("elsewhere")
            }
        }
        runFlush()
        assertEquals(AgentState.WORKING, stateOf(1))

        runFlush()

        assertEquals("a normal completion is not Your Turn and a permission is not Finished", AgentState.YOUR_TURN, stateOf(1))
    }

    @Test
    fun aSlowReadThatCameBeforeANewerOneDoesNotBringBackItsStatus() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()
        // The detection pass reads `waiting`, and before its result comes back the flush reads `idle` and decides.
        fileSays[101] = SessionStatus.ASKS
        whileReading = {
            whileReading = {}
            fileSays[101] = SessionStatus.OTHER
            runFlush()
        }

        runDetection()

        assertEquals("the older read does not turn the finished turn into Your Turn", AgentState.FINISHED, stateOf())
        runDetection()
        assertEquals(AgentState.FINISHED, stateOf())
    }

    // (A) The detection pass reads the file while the permission prompt is not there yet (`busy`), and the read is still open when the
    // prompt comes and the settling flush asks: the flush gets a read of its own, and the answer of the older read does not undo it.
    @Test
    fun aDetectionReadThatStartedBeforeThePromptDoesNotTurnTheSettledQuestionIntoFinished() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()
        val held = CompletableDeferred<SessionStatus?>()
        sessionReads.clear()
        reading = { process ->
            val marker = ReadMarkers.next()
            sessionReads += process.pid
            ReadResult(marker, if (sessionReads.size == 1) held.await() else fileSays[process.pid])
        }
        runDetection()
        assertEquals("the detection read is open", listOf(101L), sessionReads)

        fileSays[101] = SessionStatus.ASKS
        runFlush()
        assertEquals("the settling flush read the file for itself", listOf(101L, 101L), sessionReads)
        assertEquals(AgentState.YOUR_TURN, stateOf())
        held.complete(SessionStatus.OTHER)
        InlineTasks.rethrow()

        assertEquals("the older answer came back late and changes nothing", AgentState.YOUR_TURN, stateOf())
    }

    // (C) A detection pass during the settling delay caches `busy`. The settled read has no usable result, and the cache must not decide
    // the end: the turn is Your Turn, as without any file.
    @Test
    fun aStatusCachedDuringTheSettlingDelayDoesNotDecideTheEndOfTheTurn() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()
        runDetection()
        assertEquals("the end waits for its flush", AgentState.WORKING, stateOf())
        fileSays.remove(101L)

        runFlush()

        assertEquals("the settled read gave nothing: the cache of `busy` does not make the turn Finished", AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aStatusCachedDuringTheSettlingDelayStillServesTheIdleLookAfterTheEnd() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.SHELL
        terminal.applicationTitle = resting
        runFlush()
        runDetection()
        runFlush()
        assertEquals(AgentState.FINISHED, stateOf())
        focus(true)
        assertEquals("the clock is the idle look while a shell runs", AgentState.EXTERNAL_WAIT, stateOf())

        fileSays.remove(101L)
        runDetection()

        assertEquals("one read without a result keeps what the cache holds", AgentState.EXTERNAL_WAIT, stateOf())
    }

    // The cache keeps only what a read of the settled one or later gave: an older read that returns after the settled one adds nothing.
    @Test
    fun aReadThatStartedBeforeTheSettledOneAndReturnsAfterItDoesNotDecideTheEnd() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()
        val held = CompletableDeferred<SessionStatus?>()
        sessionReads.clear()
        reading = { process ->
            val marker = ReadMarkers.next()
            sessionReads += process.pid
            ReadResult(marker, if (sessionReads.size == 1) held.await() else null)
        }
        runDetection()
        runFlush()
        assertEquals("the settled read gave nothing and the fallback holds", AgentState.YOUR_TURN, stateOf())

        held.complete(SessionStatus.OTHER)
        InlineTasks.rethrow()

        assertEquals("the older answer came back late and changes nothing", AgentState.YOUR_TURN, stateOf())
    }

    // A read that started after the settled one may decide the end, as the settled one does.
    @Test
    fun aReadThatStartedAfterTheSettledOneMayDecideTheEnd() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()
        val held = CompletableDeferred<SessionStatus?>()
        sessionReads.clear()
        reading = { process ->
            val marker = ReadMarkers.next()
            sessionReads += process.pid
            ReadResult(marker, if (sessionReads.size == 1) held.await() else SessionStatus.OTHER)
        }
        // The settled read is open when a detection pass starts a read, and that one returns first, before the flush commits.
        runFlush()
        assertEquals(AgentState.WORKING, stateOf())
        runDetection()
        assertEquals("the later read gave `idle` and decides the end, whichever read it was", AgentState.WORKING, stateOf())

        held.complete(null)
        InlineTasks.rethrow()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    // The flush plans its read first, and then waits for its turn on the file, as it does behind a read of the detection pass. The
    // detection read begins first, reads `busy` and commits; the flush then reads `waiting` in a read that begins later. The order of the
    // results is the order in which the reads began, not the order of the plans, so the later read is applied.
    @Test
    fun aFlushThatPlansFirstButReadsAfterTheDetectionReadIsNotDroppedAsOlder() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()
        val turn = CompletableDeferred<Unit>()
        sessionReads.clear()
        reading = { process ->
            sessionReads += process.pid
            // The first read is the one of the flush: it waits for its turn before it begins.
            if (sessionReads.size == 1) turn.await()
            val marker = ReadMarkers.next()
            ReadResult(marker, fileSays[process.pid])
        }
        runFlush()
        assertEquals("the flush planned its read and waits for its turn", listOf(101L), sessionReads)

        runDetection()
        assertEquals("the detection read began first and saw `busy`", listOf(101L, 101L), sessionReads)
        fileSays[101] = SessionStatus.ASKS
        turn.complete(Unit)
        InlineTasks.rethrow()

        assertEquals("the settled read found the prompt", AgentState.YOUR_TURN, stateOf())
    }

    // A read that began in the turn before is dropped when the harness works again, even when it returns after the next turn ended.
    @Test
    fun aReadOfAnEarlierTurnThatReturnsAfterTheNextTurnEndedDoesNotSettleIt() {
        val terminal = terminal(claude)
        val held = CompletableDeferred<SessionStatus?>()
        sessionReads.clear()
        reading = { process ->
            val marker = ReadMarkers.next()
            sessionReads += process.pid
            ReadResult(marker, if (sessionReads.size == 1) held.await() else fileSays[process.pid])
        }
        runDetection()
        assertEquals("the detection read of the first turn is open", listOf(101L), sessionReads)

        title(terminal, "◑ Claude Code")
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()
        held.complete(SessionStatus.ASKS)
        InlineTasks.rethrow()
        assertEquals("the end of the second turn waits for its own flush", AgentState.WORKING, stateOf())
        runFlush()

        assertEquals("the question of the first turn is not the end of the second", AgentState.FINISHED, stateOf())
    }

    // A detection pass times out on the file of A and holds that outcome while it waits for the file of B. The settling flush reads
    // `shell` for A meanwhile, and the user looks at A, so the clock shows. The old timeout comes with the commit of the pass, and it
    // counts for nothing against the newer status: one failed attempt since the status keeps the clock, and only a second one drops it.
    @Test
    fun aTimeoutOfADetectionPassThatIsOlderThanTheShellOfAFlushDoesNotAgeIt() {
        val one = terminal(claude)
        val two = secondClaudeTerminal()
        var oneSays: SessionStatus? = SessionStatus.SHELL
        val gateOfTwo = CompletableDeferred<Unit>()
        reading = { process ->
            val marker = ReadMarkers.next()
            if (process.pid == 201L) gateOfTwo.await()
            ReadResult(marker, if (process.pid == 101L) oneSays else null)
        }
        claudeWorks(one)
        title(one, resting)
        runFlush()
        tracker.focusedTerminalChanged(latest[0].id)
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf(0))
        claudeWorks(one)
        title(one, resting)
        oneSays = null

        runDetection()
        oneSays = SessionStatus.SHELL
        runFlush()
        gateOfTwo.complete(Unit)
        InlineTasks.rethrow()
        assertEquals("the flush confirmed the shell, and the pass has committed its older timeout", AgentState.EXTERNAL_WAIT, stateOf(0))

        oneSays = null
        runDetection()

        assertEquals("one failed attempt since the status keeps the clock", AgentState.EXTERNAL_WAIT, stateOf(0))
        runDetection()
        assertEquals("the second one drops it", AgentState.IDLE, stateOf(0))
    }

    // The first step of a look publishes what needs no session file, and the second what does. A Claude Code terminal whose turn ended
    // stays Working until its settled read comes, and a Codex terminal that changes is shown at once.
    @Test
    fun whatNeedsNoSessionFileIsPublishedBeforeTheReadsOfTheBatchEndAndATurnThatEndedStaysWorking() {
        val one = terminal(claude)
        claudeWorks(one)
        fileSays[101] = SessionStatus.OTHER
        one.applicationTitle = resting
        runFlush()
        val gate = CompletableDeferred<Unit>()
        reading = { process ->
            val marker = ReadMarkers.next()
            gate.await()
            ReadResult(marker, fileSays[process.pid])
        }
        val codexTerminal = FakeTerminal("codex", shellPid = 300)
        codexTerminal.applicationTitle = "$spinner project"
        harnessOfShell[300] = codex
        source.appear(codexTerminal)

        runDetection()
        assertEquals("the Codex terminal is published while the read of the Claude one is open", AgentState.WORKING, stateOf(1))
        assertEquals(codex, latest[1].harness)
        assertEquals("the Claude terminal keeps its state", AgentState.WORKING, stateOf(0))

        runFlush()
        assertEquals("its end waits for the settled read, whatever the title says", AgentState.WORKING, stateOf(0))
        gate.complete(Unit)
        InlineTasks.rethrow()

        assertEquals(AgentState.FINISHED, stateOf(0))
    }

    @Test
    fun aClaudeTerminalThatIsNotReadYetKeepsTheStateItHadWhileAPassReadsItsFile() {
        val one = terminal(claude)
        claudeWorks(one)
        fileSays[101] = SessionStatus.ASKS
        title(one, resting)
        runFlush()
        assertEquals(AgentState.YOUR_TURN, stateOf())
        val gate = CompletableDeferred<Unit>()
        reading = { process ->
            val marker = ReadMarkers.next()
            gate.await()
            ReadResult(marker, fileSays[process.pid])
        }
        fileSays[101] = SessionStatus.OTHER

        runDetection()
        assertEquals("the question that the file asked is not answered by the title", AgentState.YOUR_TURN, stateOf())
        gate.complete(Unit)
        InlineTasks.rethrow()

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aClaudeTerminalOfAProcessThatIsSeenForTheFirstTimeShowsTheIdleLookUntilItsFileIsRead() {
        val gate = CompletableDeferred<Unit>()
        reading = { process ->
            val marker = ReadMarkers.next()
            gate.await()
            ReadResult(marker, fileSays[process.pid])
        }
        fileSays[101] = SessionStatus.ASKS
        val terminal = FakeTerminal("tab", shellPid = 100)
        harnessOfShell[100] = claude
        source.existing(terminal)
        tracker.start()

        runDetection()
        assertEquals("nothing is claimed before the file is read", AgentState.IDLE, stateOf())
        gate.complete(Unit)
        InlineTasks.rethrow()

        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    // The outcomes of a batch are applied by their markers, so the states do not depend on which read ended first.
    private fun twoEndsInOneFlush(firstToEnd: Long) {
        val one = terminal(claude)
        val two = secondClaudeTerminal()
        claudeWorks(one)
        claudeWorks(two)
        fileSays[101] = SessionStatus.OTHER
        fileSays[201] = SessionStatus.ASKS
        one.applicationTitle = resting
        two.applicationTitle = resting
        runFlush()
        val gates = mapOf(101L to CompletableDeferred<Unit>(), 201L to CompletableDeferred<Unit>())
        reading = { process ->
            val marker = ReadMarkers.next()
            gates.getValue(process.pid).await()
            ReadResult(marker, fileSays[process.pid])
        }

        runFlush()
        assertEquals(AgentState.WORKING, stateOf(0))
        assertEquals(AgentState.WORKING, stateOf(1))
        gates.getValue(firstToEnd).complete(Unit)
        InlineTasks.rethrow()
        assertEquals("nothing is decided before the whole batch has come", AgentState.WORKING, stateOf(0))
        gates.getValue(if (firstToEnd == 101L) 201L else 101L).complete(Unit)
        InlineTasks.rethrow()

        assertEquals(AgentState.FINISHED, stateOf(0))
        assertEquals(AgentState.YOUR_TURN, stateOf(1))
    }

    @Test
    fun theStatesOfABatchAreTheSameWhenTheFirstReadEndsFirst() = twoEndsInOneFlush(101L)

    @Test
    fun theStatesOfABatchAreTheSameWhenTheSecondReadEndsFirst() = twoEndsInOneFlush(201L)

    // The settling flush reads `idle` for A while another file of its batch is held, and a detection pass reads A while its file is being
    // rewritten and fails. Whichever of the two commits first, the valid settling result decides the end: Finished, and not Your Turn.
    private fun aFailedAttemptAndASettlingResult(failureCommitsFirst: Boolean) {
        val one = terminal(claude)
        val two = secondClaudeTerminal()
        claudeWorks(one)
        claudeWorks(two)
        one.applicationTitle = resting
        two.applicationTitle = resting
        runFlush()
        val held = CompletableDeferred<Unit>()
        val calls = mutableMapOf<Long, Int>()
        reading = { process ->
            val marker = ReadMarkers.next()
            val call = (calls[process.pid] ?: 0) + 1
            calls[process.pid] = call
            val settling = call == 1
            // The first read of the second file is held in the pass that commits last.
            if (process.pid == 201L && call == (if (failureCommitsFirst) 1 else 2)) held.await()
            when {
                process.pid == 101L && settling -> ReadResult(marker, SessionStatus.OTHER)
                process.pid == 101L -> ReadResult(marker, null)
                else -> ReadResult(marker, SessionStatus.ASKS)
            }
        }

        runFlush()
        runDetection()
        held.complete(Unit)
        InlineTasks.rethrow()

        assertEquals("the valid result of the settling flush decides", AgentState.FINISHED, stateOf(0))
        assertEquals(AgentState.YOUR_TURN, stateOf(1))
    }

    @Test
    fun aFailedAttemptThatIsCommittedBeforeTheSettlingResultDoesNotDiscardIt() =
        aFailedAttemptAndASettlingResult(failureCommitsFirst = true)

    @Test
    fun aFailedAttemptThatIsCommittedAfterTheSettlingResultLeavesTheEndFinished() =
        aFailedAttemptAndASettlingResult(failureCommitsFirst = false)

    // The settling flush reads `shell` and is delayed before it commits, and two newer reads fail and commit first. The failures hide the
    // clock and do not change how the turn ended: it is Finished (and the idle look once the user looked), and not Your Turn.
    private fun aSettledShellThatCommitsAfterTwoFailures(failures: Int) {
        val one = terminal(claude)
        claudeWorks(one)
        one.applicationTitle = resting
        runFlush()
        val held = CompletableDeferred<Unit>()
        var calls = 0
        reading = { _ ->
            val marker = ReadMarkers.next()
            if (++calls == 1) {
                held.await()
                ReadResult(marker, SessionStatus.SHELL)
            } else {
                ReadResult(marker, null)
            }
        }

        runFlush()
        repeat(failures) { runDetection() }
        held.complete(Unit)
        InlineTasks.rethrow()

        assertEquals("how the turn ended does not depend on the failures", AgentState.FINISHED, stateOf())
        tracker.focusedTerminalChanged(latest[0].id)
        assertEquals(
            if (failures >= 2) AgentState.IDLE else AgentState.EXTERNAL_WAIT,
            stateOf(),
        )
    }

    @Test
    fun twoFailuresThatCommitBeforeTheSettledShellHideTheClockAndDoNotMakeTheTurnYoursToAnswer() =
        aSettledShellThatCommitsAfterTwoFailures(2)

    @Test
    fun oneFailureThatCommitsBeforeTheSettledShellLeavesTheClockAndTheEndOfTheTurn() = aSettledShellThatCommitsAfterTwoFailures(1)

    @Test
    fun aReadThatStartedBeforeTheWorkMarkReturnedSaysNothingAboutTheNextEnd() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.ASKS
        whileReading = {
            whileReading = {}
            title(terminal, "◑ Claude Code")
        }

        runDetection()

        fileSays[101] = SessionStatus.OTHER
        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aTurnThatEndedWhileTheTerminalHadTheFocusIsNeverFinishedEvenWhenTheUserLeavesBeforeTheFlush() {
        val terminal = terminal(claude)
        focus(true)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER

        terminal.applicationTitle = resting
        runFlush()
        focus(false)
        runFlush()

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aTurnThatTheUserLookedAtDuringTheDelayIsNeverFinishedEvenWhenTheUserLeavesBeforeTheFlush() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()

        focus(true)
        focus(false)
        runFlush()

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aTurnThatTheUserLookedAtShowsTheClockWhileAShellRunsAndYourTurnWhenTheFileAsks() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.SHELL
        terminal.applicationTitle = resting
        runFlush()
        focus(true)
        focus(false)
        runFlush()
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())

        claudeWorks(terminal)
        fileSays[101] = SessionStatus.ASKS
        terminal.applicationTitle = resting
        runFlush()
        focus(true)
        focus(false)
        runFlush()
        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aTurnThatNobodyLookedAtIsFinishedAfterAFocusThatWentToAnotherTerminal() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        terminal.applicationTitle = resting
        runFlush()

        tracker.focusedTerminalChanged("elsewhere")
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf())
    }

    // The clock needs a status that a read confirmed lately.

    private fun clockOfClaude(): FakeTerminal {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.SHELL)
        focus(true)
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())
        return terminal
    }

    @Test
    fun oneReadWithoutAUsableResultKeepsTheClockAndTwoDropThemQuietly() {
        clockOfClaude()
        fileSays.remove(101L)

        runDetection()
        assertEquals("the file may be being rewritten", AgentState.EXTERNAL_WAIT, stateOf())

        runDetection()
        assertEquals("nothing confirms the shell any more", AgentState.IDLE, stateOf())
        assertEquals(
            "quietly: never Finished or Your Turn",
            listOf(AgentState.NONE, AgentState.IDLE, AgentState.WORKING),
            published
                .map {
                    it.single().agentState
                }.distinct()
                .take(3),
        )
    }

    @Test
    fun aGoodReadAfterTheDropShowsTheClockAgain() {
        clockOfClaude()
        fileSays.remove(101L)
        runDetection()
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())

        fileSays[101] = SessionStatus.SHELL
        runDetection()

        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())
    }

    @Test
    fun aFailedReadBetweenTwoGoodOnesDoesNotCountTowardsTheDrop() {
        clockOfClaude()

        for (round in 1..3) {
            fileSays.remove(101L)
            runDetection()
            fileSays[101] = SessionStatus.SHELL
            runDetection()
            assertEquals("round $round", AgentState.EXTERNAL_WAIT, stateOf())
        }
    }

    @Test
    fun theDropOfTheClockDoesNotTouchTheFallbackOfYourTurnForAnEndWithoutAFile() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        title(terminal, resting)
        runFlush()
        assertEquals("no usable file: the end of the turn is Your Turn", AgentState.YOUR_TURN, stateOf())

        repeat(4) { runDetection() }

        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aSessionFileThatCannotBeOpenedDoesNotStopTheReadsOfTheOtherTerminalsOfTheProject() {
        val mark = InlineTasks.mark()
        val one = terminal(claude)
        val two = secondClaudeTerminal()
        claudeWorks(one)
        claudeWorks(two)
        val blocked = CountDownLatch(1)
        val reader =
            BoundedSessionReader(
                { process -> if (process.pid == 101L) blocked.await().let { null } else fileSays[process.pid].asRead() },
                budget = 50.milliseconds,
                threads = Semaphore(8),
            )
        batchReading = reader::statusOf
        fileSays[201] = SessionStatus.ASKS
        one.applicationTitle = resting
        two.applicationTitle = resting
        runFlush()

        runFlush()
        InlineTasks.settle(mark)
        runDetection()
        InlineTasks.settle(mark)

        assertEquals("the blocked file is a read without a result: the end of its turn is Your Turn", AgentState.YOUR_TURN, stateOf(0))
        assertEquals("the other terminal got its status", AgentState.YOUR_TURN, stateOf(1))
        blocked.countDown()
        reader.close()
    }

    // The status `shell` says only that a background shell runs. A turn that ends is Finished first, with or without one, and the
    // clock is what a terminal that does not work and does not ask shows after the user looked, while the shell runs.

    private fun endTurn(
        terminal: FakeTerminal,
        status: SessionStatus?,
    ) {
        if (status == null) fileSays.remove(101L) else fileSays[101] = status
        title(terminal, resting)
        runFlush()
    }

    private fun focus(on: Boolean) = tracker.focusedTerminalChanged(if (on) latest.single().id else null)

    // (a) A development server that runs for hours: the status is `shell` the whole time, and every turn really ends.
    @Test
    fun aDevelopmentServerThatRunsAcrossTurnsShowsFinishedAtTheEndOfEveryTurnAndTheClockOnlyAfterTheUserLooked() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        assertEquals(AgentState.WORKING, stateOf())

        endTurn(terminal, SessionStatus.SHELL)
        assertEquals("turn 1 ends unfocused", AgentState.FINISHED, stateOf())

        focus(true)
        assertEquals("the user looked", AgentState.EXTERNAL_WAIT, stateOf())

        focus(false)
        runDetection()
        assertEquals("the user left, the shell runs", AgentState.EXTERNAL_WAIT, stateOf())

        claudeWorks(terminal)
        assertEquals(AgentState.WORKING, stateOf())
        endTurn(terminal, SessionStatus.SHELL)
        assertEquals("turn 2 ends unfocused: finished again, not the clock", AgentState.FINISHED, stateOf())

        runDetection()
        assertEquals("the shell runs on and the user has not seen it", AgentState.FINISHED, stateOf())
    }

    // (b) A run that the agent waited for: it ends, the mark returns, and that work ends again.
    @Test
    fun aRunThatTheAgentWaitedForShowsFinishedThenTheClockThenWorkingThenFinishedAgain() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.SHELL)
        assertEquals(AgentState.FINISHED, stateOf())

        focus(true)
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())
        focus(false)

        fileSays[101] = SessionStatus.OTHER
        claudeWorks(terminal)
        assertEquals("the shell ended and the agent goes on", AgentState.WORKING, stateOf())

        endTurn(terminal, SessionStatus.OTHER)
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aTurnThatEndsWithABackgroundShellIsNotYourTurn() {
        val terminal = terminal(claude)
        claudeWorks(terminal)

        endTurn(terminal, SessionStatus.SHELL)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aPermissionPromptIsStillYourTurn() {
        val terminal = terminal(claude)
        claudeWorks(terminal)

        endTurn(terminal, SessionStatus.ASKS)

        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aPermissionPromptDuringABackgroundShellIsYourTurnAndTheFocusDoesNotClearIt() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.SHELL)
        focus(true)
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())

        fileSays[101] = SessionStatus.ASKS
        runDetection()
        assertEquals(AgentState.YOUR_TURN, stateOf())

        focus(false)
        focus(true)
        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aPermissionPromptDoesNotFlashAsFinishedWhileTheFileStillSaysBusy() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER

        title(terminal, resting)
        assertEquals("the end waits for the settled file", AgentState.WORKING, stateOf())
        fileSays[101] = SessionStatus.ASKS
        runFlush()

        assertEquals(AgentState.YOUR_TURN, stateOf())
        assertEquals(
            listOf(AgentState.NONE, AgentState.IDLE, AgentState.WORKING, AgentState.YOUR_TURN),
            published
                .map {
                    it.single().agentState
                }.distinct(),
        )
    }

    @Test
    fun aTurnThatEndsWhileTheTerminalHasTheFocusShowsTheClockAtOnceWhenAShellRunsAndIdleOtherwise() {
        val terminal = terminal(claude)
        focus(true)
        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.SHELL)
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())

        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.OTHER)
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun whenTheShellEndsAndNothingFollowsTheClockBecomesIdleAndNotFinished() {
        val terminal = terminal(claude)
        focus(true)
        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.SHELL)
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())

        fileSays[101] = SessionStatus.OTHER
        runDetection()

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun aFinishedThatWasNotSeenStaysFinishedWhenTheShellEnds() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.SHELL)

        fileSays[101] = SessionStatus.OTHER
        runDetection()
        assertEquals(AgentState.FINISHED, stateOf())

        focus(true)
        assertEquals("seen, and no shell runs", AgentState.IDLE, stateOf())
    }

    @Test
    fun aClaudeCodeThatIsSeenForTheFirstTimeWhileAShellRunsShowsTheClock() {
        fileSays[101] = SessionStatus.SHELL

        terminal(claude)

        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())
    }

    @Test
    fun anIdleClaudeCodeShowsTheClockWhenTheFileStartsToSayShellWithoutAMarkOfWork() {
        terminal(claude)
        assertEquals(AgentState.IDLE, stateOf())

        fileSays[101] = SessionStatus.SHELL
        runDetection()
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())

        fileSays[101] = SessionStatus.OTHER
        runDetection()
        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun theEndOfATurnIsDecidedAtTheNextFlushWhateverTheFileSaysAboutAShell() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.SHELL

        title(terminal, resting)
        assertEquals("the end waits for the file", AgentState.WORKING, stateOf())
        assertEquals(1, flushes.count { !it.cancelled })

        runFlush()
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun aStatusThatThePluginDoesNotKnowIsNotAQuestionAndTheEndIsFinished() {
        val terminal = terminal(claude)
        claudeWorks(terminal)

        endTurn(terminal, SessionStatus.OTHER)

        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun whatWasKnownOfAClaudeCodeWithAShellDoesNotReachItsReplacement() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.SHELL)
        focus(true)
        assertEquals(AgentState.EXTERNAL_WAIT, stateOf())

        harnessOfShell[100] = claude
        processVersion[100] = 9
        fileSays.clear()
        runDetection()

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun whenClaudeCodeExitsWhileTheClockShowsTheRowHasNoState() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        endTurn(terminal, SessionStatus.SHELL)
        focus(true)

        harnessOfShell[100] = null
        runDetection()

        assertEquals(AgentState.NONE, stateOf())
    }

    @Test
    fun theOtherHarnessesNeverWaitForAShell() {
        for (harness in listOf(codex, grok, kimi)) {
            val terminal = terminal(harness, shell = 300)
            fileSays[301] = SessionStatus.SHELL
            title(terminal, "$spinner x")
            title(terminal, "x")
            runDetection()

            assertTrue(harness.id, latest.none { it.agentState == AgentState.EXTERNAL_WAIT })
        }
    }

    @Test
    fun claudeCodeIsIdleWhenTheFileIsMissingAndTheTitleSaysRest() {
        terminal(claude)

        assertEquals(AgentState.IDLE, stateOf())
        assertEquals(listOf(101L), sessionReads)
    }

    @Test
    fun theFileIsReadAtEveryDetectionPassAndNotAtEveryTitleChange() {
        val terminal = terminal(claude)
        sessionReads.clear()

        title(terminal, working)
        title(terminal, "◑ Claude Code")
        title(terminal, working)
        assertEquals(emptyList<Long>(), sessionReads)

        runDetection()
        assertEquals("a terminal that works is not read: its file says nothing about a turn that goes on", emptyList<Long>(), sessionReads)

        title(terminal, resting)
        assertEquals(emptyList<Long>(), sessionReads)

        runDetection()
        assertEquals(listOf(101L), sessionReads)
    }

    // A read is planned only for a harness that is active, as the evaluation sees it: a cached match under a shell that is gone is not read.
    @Test
    fun aHarnessThatIsNotActiveAnyMoreIsNotReadWhenItsPendingEndIsDue() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        terminal.applicationTitle = resting
        runFlush()
        terminal.shellPid = 150
        sessionReads.clear()

        runFlush()

        assertEquals(emptyList<Long>(), sessionReads)
    }

    // The settling flush of a terminal that ended is read, and a terminal that works at the same time is not: four of them cannot hold
    // the readers of the project against the one whose turn ended.
    @Test
    fun aFlushReadsTheTerminalThatEndedAndNotTheOnesThatWork() {
        val ended = terminal(claude)
        val working = secondClaudeTerminal()
        claudeWorks(ended)
        claudeWorks(working)
        fileSays[101] = SessionStatus.OTHER
        ended.applicationTitle = resting
        runFlush()
        sessionReads.clear()

        runFlush()
        runDetection()

        assertEquals("the flush and then the pass read the one that ended, and nobody that works", listOf(101L, 101L), sessionReads)
    }

    @Test
    fun theFileIsReadOnlyForTheProcessOfClaudeCode() {
        terminal(codex)
        val terminal = FakeTerminal("two", shellPid = 200)
        harnessOfShell[200] = kimi
        source.appear(terminal)
        runDetection()

        assertEquals(emptyList<Long>(), sessionReads)
    }

    @Test
    fun workThatEndsInTheFocusedClaudeCodeTerminalIsIdleUnlessTheFileSaysWaiting() {
        val terminal = terminal(claude)
        tracker.focusedTerminalChanged(latest.single().id)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER

        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.IDLE, stateOf())

        claudeWorks(terminal)
        fileSays[101] = SessionStatus.ASKS
        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aTitleThatReturnsToWorkBeforeTheEndIsDecidedKeepsTheWork() {
        val terminal = terminal(claude)
        claudeWorks(terminal)

        title(terminal, resting)
        title(terminal, "◑ Claude Code")
        fileSays[101] = SessionStatus.ASKS
        runFlush()

        assertEquals(AgentState.WORKING, stateOf())
        title(terminal, resting)
        runFlush()
        assertEquals(AgentState.YOUR_TURN, stateOf())
    }

    @Test
    fun aDetectionPassBetweenTheTwoFlushesDoesNotDecideTheEnd() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[101] = SessionStatus.OTHER
        title(terminal, resting)

        runDetection()

        assertEquals(AgentState.WORKING, stateOf())
        runFlush()
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun claudeCodeThatExitsWhileTheEndIsPendingHasNoState() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        title(terminal, resting)

        harnessOfShell[100] = null
        runDetection()
        runFlush()

        assertEquals(AgentState.NONE, stateOf())
    }

    @Test
    fun aSessionFileOfAnotherProcessIsNotAskedFor() {
        val terminal = terminal(claude)
        claudeWorks(terminal)
        fileSays[999] = SessionStatus.ASKS
        fileSays[101] = SessionStatus.OTHER
        title(terminal, resting)
        runFlush()

        assertEquals(AgentState.FINISHED, stateOf())
        assertTrue(sessionReads.all { it == 101L })
    }

    @Test
    fun disposeEndsTheLooks() {
        val terminal = terminal(codex)
        tracker.dispose()
        val count = published.size

        title(terminal, "$spinner x")
        tracker.focusedTerminalChanged("anything")

        assertEquals(count, published.size)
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
}
