package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * The conversation of an Antigravity terminal, which its title script reports to the state file of the terminal: the entry of the terminal carries it as
 * its session id, so the restore resumes that conversation, also when several Antigravity terminals work in one folder. The tests drive the polls by hand.
 */
class TerminalTrackerAgyConversationTest {
    private val agy = Harness("antigravity-cli", "Antigravity")
    private val codex = Harness("codex", "Codex")
    private val one = "c013292f-9053-4790-8310-accb0583f22f"
    private val two = "e4d6cdf2-ba54-4049-a34b-c30e02002614"
    private val three = "0a1b2c3d-9053-4790-8310-accb0583f22f"

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private val hookPolls = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()

    // The conversation that the files of the title script name for each process id; the process of shell n has the id n + 1.
    private val conversations = mutableMapOf<Long, String>()
    private var version = 0L

    private val hook =
        object : AgyQuestionSignals {
            override fun refresh(): Long = version

            override fun isAsking(pid: Long) = false

            override fun clear(pid: Long) = Unit

            override fun conversation(process: ProcessId): String? = conversations[process.pid]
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

    private fun terminals(
        count: Int,
        harness: Harness = agy,
    ): List<FakeTerminal> {
        val all = (1..count).map { FakeTerminal("tab$it", shellPid = it * 100L) }
        all.forEach { harnessOfShell[checkNotNull(it.shellPid)] = harness }
        source.existing(*all.toTypedArray())
        tracker.start()
        detections.filterNot { it.cancelled }.single().task()
        return all
    }

    private fun entryOf(terminal: FakeTerminal) = latest.first { it.id == tracker.idOf(terminal) }

    // The title script wrote a line for the process of the shell, and the next poll of the files found it.
    private fun reported(
        shell: Long,
        conversation: String,
    ) {
        conversations[shell + 1] = conversation
        version++
        hookPolls.filterNot { it.cancelled }.single().task()
        flushes.filterNot { it.cancelled }.also { flushes.clear() }.forEach { it.task() }
    }

    @Test
    fun theConversationThatTheTitleScriptReportedIsTheSessionOfTheTerminal() {
        val (terminal) = terminals(1)
        assertNull(latest.single().sessionId)

        reported(100, one)

        assertEquals(one, entryOf(terminal).sessionId)
        assertTrue("a conversation that the agent reports has a conversation to resume", entryOf(terminal).conversationStarted)
    }

    @Test
    fun withoutAReportTheTerminalHasNoId() {
        val (terminal) = terminals(1)
        terminal.applicationTitle = AgyTitles.WORKING
        flushes.filterNot { it.cancelled }.also { flushes.clear() }.forEach { it.task() }

        assertNull(latest.single().sessionId)
    }

    @Test
    fun twoAndThreeTerminalsOfOneFolderEachKeepTheirOwnConversation() {
        val all = terminals(3)

        reported(200, two)
        reported(100, one)
        reported(300, three)

        assertEquals(listOf(one, two, three), all.map { entryOf(it).sessionId })
    }

    @Test
    fun aConversationThatTheUserSwitchedToReplacesTheOldOne() {
        val (terminal) = terminals(1)
        reported(100, one)

        reported(100, two)

        assertEquals(two, entryOf(terminal).sessionId)
    }

    @Test
    fun aConversationThatAnotherTerminalHoldsIsNotGivenToTheSecondTerminal() {
        val (first, second) = terminals(2)
        reported(100, one)

        reported(200, one)

        assertEquals(one, entryOf(first).sessionId)
        assertNull(entryOf(second).sessionId)
    }

    @Test
    fun theConversationOfTheTitleScriptIsExactForTheHistory() {
        terminals(1)
        reported(100, one)

        val history = tracker.historyTerminals().single()

        assertEquals(one, history.sessionId)
        assertTrue(history.sessionExact)
    }

    @Test
    fun theReportOfAnotherProgramIsNotTakenForAnAntigravityTerminal() {
        val (terminal) = terminals(1, harness = codex)

        conversations[101] = one
        version++
        detections.filterNot { it.cancelled }.single().task()

        assertNull(entryOf(terminal).sessionId)
        assertFalse(tracker.historyTerminals().single().sessionExact)
    }

    @Test
    fun aConversationThatIsNotOfTheShapeOfAnIdIsNotTaken() {
        val (terminal) = terminals(1)

        reported(100, "x' OR 1=1 --")

        assertNull(entryOf(terminal).sessionId)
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
