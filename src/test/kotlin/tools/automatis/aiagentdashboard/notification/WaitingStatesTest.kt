package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.StateColours
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.terminal.ShownTerminal
import tools.automatis.aiagentdashboard.terminal.TerminalPanes
import javax.swing.JPanel

/** Every state that waits for the user has the same treatment, and no other state has it: a new state cannot be left out of one of the places. */
class WaitingStatesTest {
    private var now = 10_000L
    private val rows = RowFlashes({ now }, { true }, { true })
    private val frames = FrameFlashes({ now }, { true }, { true })
    private val target = TerminalTarget("/work/alpha", "t1")

    private fun frameOf(state: AgentState) =
        TerminalPanes
            .frames(listOf(ShownTerminal(JPanel(), state)), focusOwner = null, toolWindow = null, windowFocused = true)
            .singleOrNull()

    // The states of the flash of the frame and of the flash of the row that play for the terminal at the peak.
    private fun flashesOf(state: AgentState): Pair<AgentState?, AgentState?> {
        frames.update(target.projectId, emptyList(), mapOf(target to state))
        now += RowFlashStyle.RISE_MILLIS
        return frames.callLevels()[target]?.state to rows.levels().singleOrNull()?.state
    }

    @Test
    fun `a state waits for the user exactly when it has a colour, a frame, a flash of the frame and a flash of the row`() {
        for (state in AgentState.entries) {
            val expected = state.takeIf { it.waitsForUser() }
            assertEquals("the colour of $state", expected != null, StateColours.of(state) != null)
            assertEquals("the frame of $state", expected, frameOf(state)?.kind?.state)

            rows.call(target, state)
            frames.call(target, state)

            assertEquals("the flashes of $state", expected to expected, flashesOf(state))
            rows.end(target)
            frames.end(target)
        }
    }

    @Test
    fun `the notifier calls the flash of the row and the flash of the frame for every state that waits`() {
        for (state in AgentState.entries.filter { it.waitsForUser() }) {
            val fixture = NotifierFixture(RowFlashers(listOf(rows, frames)))
            fixture.update(project(target.projectId, "alpha", terminal(target.terminalId, AgentState.WORKING)))

            fixture.update(project(target.projectId, "alpha", terminal(target.terminalId, state)))
            assertEquals("$state", state to state, flashesOf(state))

            // The end of the notifier ends both.
            Disposer.dispose(fixture.notifier)
            assertEquals("$state", null to null, flashesOf(state))
        }
    }
}
