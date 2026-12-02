package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * The session id of Claude Code as the tracker publishes it with the terminal, and the tab name that it publishes beside the label. The
 * tests drive the detection passes by hand, and nothing runs on a thread.
 */
class TerminalTrackerSessionIdTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val first = "11111111-1111-1111-1111-111111111111"
    private val second = "22222222-2222-2222-2222-222222222222"

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val detections = mutableListOf<Task>()
    private val flushes = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()
    private val processVersion = mutableMapOf<Long, Long>()

    // What the session file of a process says: the status and the id. A process that is not in the map has no usable file.
    private val fileSays = mutableMapOf<Long, Pair<SessionStatus, String?>>()

    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell -> HarnessReading(harnessOfShell[shell]?.let { HarnessMatch(it, processOf(shell)) }) }
            },
            sessionStatus = { processes ->
                processes.map { process ->
                    val said = fileSays[process.pid]
                    ReadResult(ReadMarkers.next(), said?.first, said?.second)
                }
            },
        )

    private fun processOf(shell: Long) = ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1 + (processVersion[shell] ?: 0)))

    private val latest get() = published.last()

    private fun runDetection() = detections.filterNot { it.cancelled }.single().task()

    private fun terminal(
        harness: Harness?,
        shell: Long = 100,
    ): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = shell)
        harnessOfShell[shell] = harness
        source.existing(terminal)
        tracker.start()
        return terminal
    }

    @Test
    fun theIdOfTheSessionFileOfClaudeCodeIsPublishedWithTheTerminal() {
        terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first

        runDetection()

        assertEquals(first, latest.single().sessionId)
    }

    @Test
    fun theIdIsTheLastValueThatAReadGaveAndItChangesInsideOneProcess() {
        terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first
        runDetection()

        fileSays[101] = SessionStatus.OTHER to second
        runDetection()
        assertEquals(second, latest.single().sessionId)

        fileSays[101] = SessionStatus.OTHER to null
        runDetection()
        assertNull("a file that has no valid id is the latest value", latest.single().sessionId)
    }

    @Test
    fun aFileThatCannotBeReadKeepsTheIdThatWasRead() {
        terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first
        runDetection()

        fileSays.remove(101)
        runDetection()

        assertEquals(first, latest.single().sessionId)
    }

    @Test
    fun aNewProcessStartsWithoutAnIdUntilItsFileIsRead() {
        terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first
        runDetection()

        processVersion[100] = 1
        fileSays.remove(101)
        runDetection()

        assertNull("the id of the process that is gone is not the id of the one that replaced it", latest.single().sessionId)
    }

    @Test
    fun aSessionThatHasHadNoTurnHasNoConversation() {
        terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first

        runDetection()

        assertEquals("the id is known: Claude Code names its session when it starts", first, latest.single().sessionId)
        assertFalse("it keeps no transcript before the first message, so there is nothing to resume", latest.single().conversationStarted)
    }

    @Test
    fun aTurnInTheSessionGivesItAConversation() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first
        runDetection()

        terminal.applicationTitle = "\u25D0 Claude Code"
        runDetection()

        assertTrue(latest.single().conversationStarted)
        assertEquals(first, latest.single().sessionId)
    }

    @Test
    fun aTurnBeforeTheFirstReadOfTheIdGivesTheFirstIdAConversation() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first
        // The file is not read while the harness works, so the id is not known at the first turn: it is read when the turn ends.
        terminal.applicationTitle = "\u25D0 Claude Code"
        runDetection()
        assertNull(latest.single().sessionId)

        terminal.applicationTitle = "\u2733 Claude Code"
        runDetection()

        assertEquals(first, latest.single().sessionId)
        assertTrue(latest.single().conversationStarted)
    }

    @Test
    fun aSessionThatTheClearOrTheResumeOfTheHarnessStartsHasNoConversationUntilItWorks() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first
        runDetection()
        terminal.applicationTitle = "\u25D0 Claude Code"
        runDetection()
        terminal.applicationTitle = "\u2733 Claude Code"
        runDetection()
        assertEquals(first, latest.single().sessionId)
        assertTrue(latest.single().conversationStarted)

        fileSays[101] = SessionStatus.OTHER to second
        runDetection()
        assertEquals(second, latest.single().sessionId)
        assertFalse("the new session has had no turn", latest.single().conversationStarted)

        terminal.applicationTitle = "\u25D1 Claude Code"
        runDetection()
        assertTrue(latest.single().conversationStarted)
    }

    @Test
    fun aNewProcessHasNoConversationOfTheOneBefore() {
        val terminal = terminal(claude)
        fileSays[101] = SessionStatus.OTHER to first
        runDetection()
        terminal.applicationTitle = "\u25D0 Claude Code"
        runDetection()
        terminal.applicationTitle = "\u2733 Claude Code"
        runDetection()
        assertTrue(latest.single().conversationStarted)

        processVersion[100] = 1
        fileSays.remove(101)
        fileSays[101] = SessionStatus.OTHER to first
        runDetection()

        assertFalse(latest.single().conversationStarted)
    }

    @Test
    fun theOtherHarnessesHaveNoConversationFlag() {
        val terminal = terminal(codex)
        terminal.applicationTitle = "\u280B working"

        runDetection()

        assertFalse(latest.single().conversationStarted)
    }

    @Test
    fun theOtherHarnessesHaveNoId() {
        terminal(codex)
        fileSays[101] = SessionStatus.OTHER to first

        runDetection()

        assertNull(latest.single().sessionId)
    }

    @Test
    fun aTerminalWithoutAHarnessHasNoId() {
        terminal(null)

        runDetection()

        assertNull(latest.single().sessionId)
    }

    @Test
    fun theTabNameIsPublishedBesideTheLabelAndIsTheLabelWhenNothingSaysOtherwise() {
        val terminal = terminal(null)
        assertEquals("tab", latest.single().tabName)

        terminal.storedName = "Local"
        terminal.title = "✳ Claude Code"
        flushes.filterNot { it.cancelled }.forEach { it.task() }

        assertEquals(
            "the label is the title of the program, the name is the one that the IDE stores",
            "✳ Claude Code",
            latest.single().title,
        )
        assertEquals("Local", latest.single().tabName)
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
