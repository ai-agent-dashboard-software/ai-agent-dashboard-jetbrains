package tools.automatis.aiagentdashboard.terminal

import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.agent.TurnOutcome
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/** A slow read of the files of Codex does not hold back the result of a Claude Code turn that is decided in the same flush. */
class TerminalTrackerMixedReadsTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")

    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private val slowRead = CompletableDeferred<Boolean>()

    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell ->
                    HarnessReading(
                        HarnessMatch(
                            if (shell ==
                                100L
                            ) {
                                claude
                            } else {
                                codex
                            },
                            ProcessId(shell + 1, Instant.ofEpochSecond(shell)),
                        ),
                    )
                }
            },
            sessionStatus = { processes -> processes.map { ReadResult(ReadMarkers.next(), SessionStatus.OTHER) } },
            turnRead = { _, _, _, _, _ -> TurnOutcome(slowRead.await()) },
            clock = { 1_000_000L },
        )

    private fun runFlush() {
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    private fun stateOf(tab: String) = published.last().first { it.harness?.id == tab }.agentState

    @Test
    fun theResultOfAClaudeCodeTurnDoesNotWaitForTheReadOfACodexTurn() {
        val first = FakeTerminal("claude", shellPid = 100)
        val second = FakeTerminal("codex", shellPid = 200)
        source.existing(first, second)
        tracker.start()
        detections.filterNot { it.cancelled }.single().task()
        first.applicationTitle = "◐ Claude Code"
        second.applicationTitle = "⠙ thread | project"
        runFlush()
        first.applicationTitle = "✳ Claude Code"
        runFlush()
        second.applicationTitle = "thread | project"
        runFlush()

        assertEquals("the Codex read is pending", AgentState.WORKING, stateOf("codex"))
        assertEquals("the Claude Code turn is decided", AgentState.FINISHED, stateOf("claude-code"))

        slowRead.complete(true)
        assertEquals(AgentState.FAILED, stateOf("codex"))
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
