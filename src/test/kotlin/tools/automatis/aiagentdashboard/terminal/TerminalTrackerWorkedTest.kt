package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * Whether the agent of a terminal worked there, as the tracker publishes it: the only sign that an agent has a session of its own when the plugin does
 * not read its id. An agent that only shows its prompt has none, and the restore starts it fresh.
 */
class TerminalTrackerWorkedTest {
    private val codex = Harness("codex", "Codex")

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private val harnessOfShell = mutableMapOf<Long, Harness?>()
    private val processVersion = mutableMapOf<Long, Long>()

    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell -> HarnessReading(harnessOfShell[shell]?.let { HarnessMatch(it, processOf(shell)) }) }
            },
            sessionStatus = { processes -> processes.map { ReadResult(ReadMarkers.next(), null) } },
            followSessions = { followed++ },
            argumentsOf = { process ->
                argumentReads++
                arguments[process.pid].orEmpty()
            },
            cwdOf = { process ->
                directoryReads++
                directories[process.pid]
            },
        )

    private var followed = 0
    private var directoryReads = 0
    private var argumentReads = 0
    private val arguments = mutableMapOf<Long, List<String>>()
    private val resumed = "11111111-2222-4333-8444-555555555555"
    private val directories = mutableMapOf<Long, java.nio.file.Path>()

    private fun processOf(shell: Long) = ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1 + (processVersion[shell] ?: 0)))

    private val entry get() = published.last().single()

    private fun terminal(harness: Harness?): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        harnessOfShell[100] = harness
        source.existing(terminal)
        tracker.start()
        runDetection()
        return terminal
    }

    private fun runDetection() = detections.filterNot { it.cancelled }.single().task()

    private fun title(
        terminal: FakeTerminal,
        title: String,
    ) {
        terminal.applicationTitle = title
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    @Test
    fun anAgentThatShowsOnlyItsPromptHasNotWorked() {
        val terminal = terminal(codex)

        title(terminal, "thread | project")

        assertFalse(entry.workedHere)
    }

    @Test
    fun anAgentThatWorkedHasWorkedAlsoWhenItRestsAgain() {
        val terminal = terminal(codex)

        title(terminal, "⠋")
        assertTrue(entry.workedHere)
        title(terminal, "thread | project")

        assertTrue(entry.workedHere)
    }

    @Test
    fun theWorkOfAnAgentThatIsGoneIsNotTheWorkOfTheAgentThatReplacesIt() {
        val terminal = terminal(codex)
        title(terminal, "⠋")
        assertTrue(entry.workedHere)
        title(terminal, "thread | project")

        processVersion[100] = 5
        runDetection()
        title(terminal, "thread | project")

        assertFalse(entry.workedHere)
    }

    @Test
    fun theHistoryIsToldWhenTheAgentBeganAndWhereItRuns() {
        terminal(codex)
        directories[101] =
            java.nio.file.Path
                .of("/work/alpha")

        val told = tracker.historyTerminals().single()

        assertEquals(Instant.ofEpochSecond(101).toEpochMilli(), told.agentStartedAt)
        assertEquals(
            java.nio.file.Path
                .of("/work/alpha"),
            told.agentDirectory,
        )
    }

    @Test
    fun theDirectoryOfAnAgentIsReadOnceForEachProcess() {
        terminal(codex)
        directories[101] =
            java.nio.file.Path
                .of("/work/alpha")

        tracker.historyTerminals()
        tracker.historyTerminals()
        assertEquals(1, directoryReads)

        processVersion[100] = 5
        runDetection()
        tracker.historyTerminals()
        assertEquals(2, directoryReads)
    }

    @Test
    fun anAgentThatWasResumedByAnIdKnowsItsSessionFromItsArgumentsAlsoWhenThePluginWasUpdatedAfterward() {
        arguments[101] = listOf("resume", resumed)

        terminal(codex)

        assertEquals(resumed, entry.sessionId)
        assertTrue(entry.conversationStarted)
    }

    @Test
    fun theArgumentsOfAProcessAreReadOnceAndAgainForAnotherProcess() {
        arguments[101] = listOf("resume", resumed)
        val terminal = terminal(codex)
        runDetection()
        runDetection()
        assertEquals(1, argumentReads)

        processVersion[100] = 5
        arguments[101] = listOf("resume", "22222222-2222-4333-8444-555555555555")
        runDetection()
        title(terminal, "thread | project")

        assertEquals(2, argumentReads)
        assertEquals("22222222-2222-4333-8444-555555555555", entry.sessionId)
    }

    @Test
    fun anAgentWhoseArgumentsNameNoSessionHasNoIdFromThem() {
        arguments[101] = listOf("--continue")

        terminal(codex)

        assertNull(entry.sessionId)
    }

    @Test
    fun aTerminalThatTheHistoryFoundNoSessionOfItsOwnPublishesIt() {
        terminal(codex)
        assertFalse(entry.noSessionOfItsOwn)

        tracker.noSessionOfItsOwn(entry.id, "codex")

        assertTrue(entry.noSessionOfItsOwn)
    }

    @Test
    fun theVerdictBelongsToTheAgentItWasMadeForAndNotToAnotherOneInTheTerminal() {
        val terminal = terminal(codex)
        tracker.noSessionOfItsOwn(entry.id, "grok")
        assertFalse("another harness", entry.noSessionOfItsOwn)
        tracker.noSessionOfItsOwn(entry.id, "codex")
        assertTrue(entry.noSessionOfItsOwn)

        processVersion[100] = 5
        runDetection()
        title(terminal, "thread | project")

        assertFalse("a new process", entry.noSessionOfItsOwn)
    }

    @Test
    fun theHistoryIsAskedToLookWhileACodexOrAnAntigravityRunsAsItIsForKimiCodeAndGrok() {
        terminal(codex)
        assertTrue(followed > 0)
    }

    @Test
    fun aTerminalWithoutAnAgentHasNotWorked() {
        terminal(null)

        assertFalse(entry.workedHere)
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
