package tools.automatis.aiagentdashboard

import junit.framework.TestCase
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.model.summaryOf

/** The state that the row of a collapsed project shows for its terminals: the order, the silence, and when it is shown. */
class ProjectSummaryPriorityTest : TestCase() {
    private val claude = Harness("claude-code", "Claude Code")
    private val shown =
        listOf(AgentState.YOUR_TURN, AgentState.FAILED, AgentState.FINISHED, AgentState.WORKING, AgentState.EXTERNAL_WAIT)

    private fun terminals(vararg states: AgentState) =
        states.mapIndexed { index, state ->
            TerminalEntry("t$index", "tab $index", TerminalState.RUNNING, claude.takeIf { state != AgentState.NONE }, state)
        }

    private fun project(
        vararg states: AgentState,
        hidden: Boolean = false,
    ) = ProjectEntry("/p", "p", "/p", terminals = terminals(*states), hidden = hidden)

    fun testTheMostImportantStateWinsForEveryPairOfStatesInBothOrders() {
        for ((rank, higher) in shown.withIndex()) {
            for (lower in shown.drop(rank + 1)) {
                assertEquals("$higher, $lower", higher, summaryOf(terminals(higher, lower)))
                assertEquals("$lower, $higher", higher, summaryOf(terminals(lower, higher)))
            }
        }
    }

    fun testTheOrderIsYourTurnFailedFinishedWorkingTheClock() {
        assertEquals(
            shown,
            listOf(AgentState.YOUR_TURN, AgentState.FAILED, AgentState.FINISHED, AgentState.WORKING, AgentState.EXTERNAL_WAIT),
        )
        val below = arrayOf(AgentState.EXTERNAL_WAIT, AgentState.WORKING, AgentState.FINISHED)
        assertEquals(AgentState.YOUR_TURN, summaryOf(terminals(*below, AgentState.FAILED, AgentState.YOUR_TURN)))
        assertEquals(AgentState.FAILED, summaryOf(terminals(*below, AgentState.FAILED)))
        assertEquals(AgentState.FINISHED, summaryOf(terminals(AgentState.EXTERNAL_WAIT, AgentState.WORKING, AgentState.FINISHED)))
        assertEquals(AgentState.WORKING, summaryOf(terminals(AgentState.EXTERNAL_WAIT, AgentState.WORKING)))
    }

    fun testAProjectWithAWorkingTerminalAndOneWithABackgroundShellShowsWorks() {
        assertEquals(AgentState.WORKING, summaryOf(terminals(AgentState.WORKING, AgentState.EXTERNAL_WAIT)))
        assertEquals(AgentState.WORKING, summaryOf(terminals(AgentState.EXTERNAL_WAIT, AgentState.IDLE, AgentState.WORKING)))
    }

    fun testAProjectWhoseOnlyActiveTerminalHasABackgroundShellShowsTheClock() {
        assertEquals(AgentState.EXTERNAL_WAIT, summaryOf(terminals(AgentState.IDLE, AgentState.EXTERNAL_WAIT, AgentState.NONE)))
    }

    fun testASingleStateOfEveryKindIsItsOwnSummary() {
        for (state in shown) assertEquals(state, summaryOf(terminals(state)))
    }

    fun testTheStatesThatShowNothingAreNeverTheSummary() {
        assertEquals(AgentState.NONE, summaryOf(terminals(AgentState.IDLE, AgentState.IDLE)))
        assertEquals(AgentState.NONE, summaryOf(terminals(AgentState.NONE, AgentState.IDLE, AgentState.NONE)))
        assertEquals(AgentState.NONE, summaryOf(emptyList()))
        for (state in shown) assertEquals(state, summaryOf(terminals(AgentState.IDLE, AgentState.NONE, state, AgentState.IDLE)))
    }

    fun testTheEntryOfAProjectKnowsItsSummaryAndItIsNotPartOfItsEquality() {
        val entry = project(AgentState.IDLE, AgentState.WORKING)

        assertEquals(AgentState.WORKING, entry.agentSummary)
        assertEquals(AgentState.NONE, entry.copy(terminals = emptyList()).agentSummary)
        assertEquals(entry, entry.copy())
    }

    fun testTheRowShowsTheSummaryOnlyWhileTheProjectIsCollapsed() {
        val entry = project(AgentState.IDLE, AgentState.YOUR_TURN)

        assertEquals(AgentState.YOUR_TURN, RowPresentation.projectSummary(entry, collapsed = true, focusMode = false))
        assertEquals(AgentState.NONE, RowPresentation.projectSummary(entry, collapsed = false, focusMode = false))
    }

    fun testAHiddenProjectIsSilentWhetherItIsCollapsedOrNot() {
        val entry = project(AgentState.YOUR_TURN, hidden = true)

        assertEquals(AgentState.NONE, RowPresentation.projectSummary(entry, collapsed = true, focusMode = false))
        assertEquals(AgentState.NONE, RowPresentation.projectSummary(entry, collapsed = false, focusMode = false))
    }
}
