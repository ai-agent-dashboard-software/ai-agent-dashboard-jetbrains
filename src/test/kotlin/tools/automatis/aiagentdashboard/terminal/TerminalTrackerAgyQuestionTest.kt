package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.AgyTitles
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agy.AgyQuestionSignals
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * The state of Antigravity as the tracker publishes it from the title of its terminal and the questions that its hook reports: an open
 * question turns the Working of the title into Asks, and nothing else. The tests drive the polls, the titles and the flushes by hand.
 */
class TerminalTrackerAgyQuestionTest {
    private val agy = Harness("antigravity-cli", "Antigravity")
    private val codex = Harness("codex", "Codex")

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private val hookPolls = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()

    // The process ids that have an open question, as the hook says; the id of the process of shell n is n + 1.
    private val asking = mutableSetOf<Long>()
    private val cleared = mutableListOf<Long>()
    private var version = 0L

    private val hook =
        object : AgyQuestionSignals {
            override fun refresh(): Long = version

            override fun isAsking(pid: Long) = pid in asking

            override fun clear(pid: Long) {
                cleared += pid
                asking -= pid
            }
        }

    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell ->
                    HarnessReading(harnessOfShell[shell]?.let { HarnessMatch(it, ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1))) })
                }
            },
            sessionStatus = { processes -> processes.map { ReadResult(0, null) } },
            agy = hook,
            pollAgy = { task -> Task(task).also { hookPolls += it } },
        )

    private val latest get() = published.last()

    private fun stateOf() = latest[0].agentState

    private fun terminal(harness: Harness?): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        harnessOfShell[100] = harness
        source.existing(terminal)
        tracker.start()
        detections.filterNot { it.cancelled }.single().task()
        return terminal
    }

    private fun flush() {
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    private fun title(
        terminal: FakeTerminal,
        title: String,
    ) {
        terminal.applicationTitle = title
        flush()
    }

    // The hook wrote a line: the question of the process is open, or not.
    private fun question(
        open: Boolean,
        pid: Long = 101,
    ) {
        if (open) asking += pid else asking -= pid
        version++
        hookPolls.filterNot { it.cancelled }.single().task()
        flush()
    }

    @Test
    fun aQuestionTurnsTheWorkingOfTheTitleIntoAsksAndTheAnswerTurnsItBack() {
        val terminal = terminal(agy)
        title(terminal, AgyTitles.WORKING)
        assertEquals(AgentState.WORKING, stateOf())

        question(open = true)
        assertEquals(AgentState.YOUR_TURN, stateOf())

        question(open = false)
        assertEquals(AgentState.WORKING, stateOf())

        title(terminal, AgyTitles.IDLE)
        assertEquals(AgentState.FINISHED, stateOf())
    }

    @Test
    fun anOpenQuestionMakesTheRowTitleAsksAndTheAnswerMakesItWorkingAgain() {
        val terminal = terminal(agy)
        terminal.storedName = "my tab"
        terminal.title = AgyTitles.WORKING
        title(terminal, AgyTitles.WORKING)
        assertEquals(AgyTitles.WORKING, latest[0].title)

        question(open = true)
        assertEquals(AgyTitles.ASKS, latest[0].title)
        assertEquals("the tab name is not changed", "my tab", latest[0].tabName)

        question(open = false)
        assertEquals(AgyTitles.WORKING, latest[0].title)
    }

    @Test
    fun theRowTitleIsNotReplacedWhenItIsNotWorking() {
        val terminal = terminal(agy)
        terminal.title = AgyTitles.IDLE
        title(terminal, AgyTitles.IDLE)
        question(open = true)
        assertEquals(AgyTitles.IDLE, latest[0].title)
    }

    @Test
    fun theRowTitleOfAnotherHarnessIsNeverReplaced() {
        val terminal = terminal(codex)
        terminal.title = AgyTitles.WORKING
        asking += 101L
        title(terminal, AgyTitles.WORKING)
        assertEquals(AgyTitles.WORKING, latest[0].title)
    }

    @Test
    fun theApprovalOfAToolStillAsksByTheTitleAlone() {
        val terminal = terminal(agy)

        title(terminal, AgyTitles.WORKING)
        title(terminal, AgyTitles.ASKS)

        assertEquals(AgentState.YOUR_TURN, stateOf())
        title(terminal, AgyTitles.WORKING)
        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun aQuestionThatIsOpenWhenTheTitleSaysTheAgentRestsIsEnded() {
        val terminal = terminal(agy)
        title(terminal, AgyTitles.WORKING)
        question(open = true)

        title(terminal, AgyTitles.IDLE)

        assertEquals(AgentState.IDLE, stateOf())
        assertEquals(setOf(101L), cleared.toSet())
        title(terminal, AgyTitles.WORKING)
        assertEquals("the next turn is not asked about the old question", AgentState.WORKING, stateOf())
    }

    @Test
    fun aQuestionDoesNotMakeAnIdleAgentAsk() {
        val terminal = terminal(agy)
        title(terminal, AgyTitles.IDLE)

        question(open = true)

        assertEquals(AgentState.IDLE, stateOf())
    }

    @Test
    fun theQuestionOfAnotherProcessIsNotTheQuestionOfTheTerminal() {
        val terminal = terminal(agy)
        title(terminal, AgyTitles.WORKING)

        question(open = true, pid = 999)

        assertEquals(AgentState.WORKING, stateOf())
    }

    @Test
    fun withoutTheHookAnAntigravityIsShownByItsTitleAlone() {
        val terminal = terminal(agy)

        title(terminal, AgyTitles.WORKING)
        flush()

        assertEquals(AgentState.WORKING, stateOf())
        assertEquals(emptyList<Long>(), cleared)
    }

    @Test
    fun theHookIsPolledOnlyWhileTheTerminalRunsAntigravity() {
        terminal(codex)
        assertEquals(0, hookPolls.size)

        harnessOfShell[100] = agy
        detections.filterNot { it.cancelled }.single().task()
        assertEquals(1, hookPolls.filterNot { it.cancelled }.size)

        harnessOfShell[100] = null
        detections.filterNot { it.cancelled }.single().task()
        assertTrue(hookPolls.all { it.cancelled })
    }

    @Test
    fun aPollThatFindsNothingNewPublishesNothing() {
        terminal(agy)
        val before = published.size

        hookPolls.filterNot { it.cancelled }.single().task()

        assertEquals(before, published.size)
    }

    @Test
    fun theHookIsNotPolledAfterTheTrackerIsDisposed() {
        terminal(agy)

        tracker.dispose()

        assertTrue(hookPolls.all { it.cancelled })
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
