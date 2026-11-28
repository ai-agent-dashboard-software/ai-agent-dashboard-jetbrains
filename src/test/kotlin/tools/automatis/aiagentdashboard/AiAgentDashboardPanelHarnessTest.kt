package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.ui.SimpleTextAttributes
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState

/**
 * The row of a terminal that runs a harness, as the panel shows it: the icon of its state, and only the name of the tab as text,
 * with the name of the harness in the tooltip and in the accessible description. The mark of the harness is the business of
 * [AiAgentDashboardColumnsHarnessMarkTest].
 */
internal class AiAgentDashboardPanelHarnessTest : ColumnsTestCase() {
    /** The row of the terminal: the row under the row of its project. */
    private fun rowOf(terminal: TerminalEntry): ColumnRow {
        val parent = Disposer.newDisposable(testRootDisposable, "panel parent")
        val flow = MutableStateFlow(listOf(beta.copy(terminals = listOf(terminal))))
        val panel = AiAgentDashboardPanel(model, beta.id, parent, flow)
        settle()
        return panel.columns.blocks[0].rows[1]
    }

    fun testATerminalWithAHarnessShowsTheIconOfItsStateAndOnlyTheTabNameAsText() {
        val row = rowOf(TerminalEntry("t1", "agent", TerminalState.RUNNING, claude, AgentState.FINISHED))

        assertEquals(listOf("agent" to SimpleTextAttributes.REGULAR_ATTRIBUTES), fragmentsOf(row))
        assertEquals(AgentState.FINISHED, row.agentIcon.state)
        assertSame(
            AiAgentDashboardIcons.terminal(AgentState.FINISHED),
            row.agentIcon.let { AiAgentDashboardIcons.terminal(it.state) },
        )
    }

    // The tooltip and the accessible name give the full name of the harness, which the two letters of the mark do not.
    fun testTheToolTipAndTheAccessibleDescriptionOfTheRowHoldTheFullNameOfTheHarness() {
        val row = rowOf(TerminalEntry("t1", "agent", TerminalState.RUNNING, claude))

        assertEquals("Claude Code", row.toolTip)
        assertEquals("Claude Code", row.accessibleContext.accessibleDescription)
        assertEquals("Claude Code · Exited", rowOf(TerminalEntry("t1", "agent", TerminalState.EXITED, claude)).toolTip)
    }

    fun testTheAccessibleDescriptionOfARowWithoutAHarnessIsEmpty() {
        val row = rowOf(TerminalEntry("t1", "bash", TerminalState.RUNNING))

        assertNull(row.toolTip)
        assertNull(row.accessibleContext.accessibleDescription)
    }

    fun testTheRowShowsTheIconOfEveryState() {
        for (state in AgentState.entries) {
            val row = rowOf(TerminalEntry("t1", "agent", TerminalState.RUNNING, claude, state))

            assertEquals(state.name, state, row.agentIcon.state)
        }
    }

    fun testTheTextOfTheRowDoesNotDependOnTheState() {
        val texts =
            AgentState.entries.map { state ->
                fragmentsOf(rowOf(TerminalEntry("t1", "agent", TerminalState.RUNNING, claude, state)))
            }

        assertEquals(1, texts.toSet().size)
    }

    fun testATerminalWithoutAHarnessLooksAsBefore() {
        val row = rowOf(TerminalEntry("t1", "bash", TerminalState.RUNNING))

        assertEquals(listOf("bash" to SimpleTextAttributes.REGULAR_ATTRIBUTES), fragmentsOf(row))
        assertEquals(AgentState.NONE, row.agentIcon.state)
    }

    fun testATerminalThatIsNotStartedHasNoHarnessTextAndKeepsItsGreyLook() {
        val row = rowOf(TerminalEntry("t1", "build", TerminalState.NOT_STARTED))

        assertEquals(listOf("build" to SimpleTextAttributes.GRAYED_ATTRIBUTES), fragmentsOf(row))
        assertEquals(AgentState.NONE, row.agentIcon.state)
        assertEquals("Not started", row.toolTip)
    }

    fun testATerminalThatExitedHasNoHarnessTextAndKeepsItsGreyLook() {
        val row = rowOf(TerminalEntry("t1", "bash", TerminalState.EXITED))

        assertEquals(listOf("bash" to SimpleTextAttributes.GRAYED_ATTRIBUTES), fragmentsOf(row))
        assertEquals("Exited", row.toolTip)
    }
}
