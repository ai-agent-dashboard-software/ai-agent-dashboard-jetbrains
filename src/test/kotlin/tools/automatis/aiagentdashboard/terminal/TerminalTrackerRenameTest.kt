package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.noOutcomes
import java.time.Instant

/**
 * A rename from the panel is a change of the name of the tab and nothing else: the state of the agent stays what it was, in particular
 * Finished, which only the keyboard focus of the terminal takes away. The tests drive the tracker by hand.
 */
class TerminalTrackerRenameTest {
    private val codex = Harness("codex", "Codex")
    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()

    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { HarnessReading(HarnessMatch(codex, ProcessId(it + 1, Instant.ofEpochSecond(it + 1)))) }
            },
            sessionStatus = noOutcomes,
        )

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

    private fun finishedTerminal(): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        source.existing(terminal)
        tracker.start()
        detections.single().task()
        title(terminal, "⠋ working")
        title(terminal, "working")
        assertEquals(AgentState.FINISHED, published.last().single().agentState)
        return terminal
    }

    @Test
    fun aFinishedTerminalStaysFinishedWhileItIsRenamedAndWhenTheFocusComesBackToAnotherComponent() {
        val terminal = finishedTerminal()

        // The field of the rename takes the focus: no terminal has it, which the model tells the tracker. The rename follows.
        tracker.focusedTerminalChanged(null)
        terminal.rename("Deploy")
        runFlush()
        // The edit ends and the focus returns to the component that had it, which is not this terminal.
        tracker.focusedTerminalChanged(null)
        runFlush()

        assertEquals(listOf("Deploy"), terminal.renamedTo)
        assertEquals("Deploy", published.last().single().title)
        assertEquals(AgentState.FINISHED, published.last().single().agentState)
    }

    @Test
    fun theFocusOfTheTerminalItselfStillTakesFinishedAway() {
        val terminal = finishedTerminal()
        terminal.rename("Deploy")
        runFlush()

        tracker.focusedTerminalChanged(published.last().single().id)

        assertEquals(AgentState.IDLE, published.last().single().agentState)
    }
}
