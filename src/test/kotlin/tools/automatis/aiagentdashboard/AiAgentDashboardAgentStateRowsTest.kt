package tools.automatis.aiagentdashboard

import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import javax.swing.JComponent

/**
 * The icon that shows what the agent of a terminal does: which icon a row shows, and that a
 * change of the state repaints only that row and lays nothing out. The tests ask for the repaint and call the handlers; they
 * never paint.
 */
internal class AiAgentDashboardAgentStateRowsTest : ColumnsTestCase() {
    private val first = TerminalEntry("t1", "one", TerminalState.RUNNING, claude, AgentState.IDLE)
    private val second = TerminalEntry("t2", "two", TerminalState.RUNNING, claude, AgentState.IDLE)
    private val plain = TerminalEntry("t3", "three", TerminalState.RUNNING)
    private val project = ProjectEntry("/work/alpha", "alpha", "/work/alpha", terminals = listOf(first, second, plain))

    private fun withStates(
        firstState: AgentState,
        secondState: AgentState = AgentState.IDLE,
    ) = project.copy(terminals = listOf(first.copy(agentState = firstState), second.copy(agentState = secondState), plain))

    fun testTheColumnsShowTheIconOfTheStateOfEachRow() {
        val columns = columnsOn(MutableStateFlow(listOf(withStates(AgentState.FINISHED, AgentState.WORKING))))

        for ((index, state) in listOf(AgentState.FINISHED, AgentState.WORKING, AgentState.NONE).withIndex()) {
            val row = rowOf(columns, 0, index + 1)
            val shown = AiAgentDashboardIcons.terminal(state)

            assertEquals(state, (row.icon as ColumnRow.AgentIcon).state)
            assertEquals(shown.iconWidth, row.icon.iconWidth)
            assertEquals(shown.iconHeight, row.icon.iconHeight)
        }
    }

    fun testEveryStateHasItsIconInTheRow() {
        for (state in AgentState.entries) {
            val columns = columnsOn(MutableStateFlow(listOf(withStates(state))))

            assertEquals(state.name, state, (rowOf(columns, 0, 1).icon as ColumnRow.AgentIcon).state)
        }
    }

    fun testAStateChangeRepaintsOnlyTheIconOfThatRowAndAsksForNoLayout() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.IDLE)))
        val columns = columnsInScrollPaneOn(flow)
        val row = rowOf(columns, 0, 1)
        val icon = row.icon
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(withStates(AgentState.WORKING))
        settle()

        assertEquals(listOf<JComponent>(row), requests.dirty)
        assertEquals("no layout", emptyList<JComponent>(), requests.invalid)
        assertSame("the row keeps its icon object", icon, row.icon)
        assertEquals(AgentState.WORKING, (row.icon as ColumnRow.AgentIcon).state)
    }

    fun testAnAgentThatWaitsForABackgroundShellShowsTheClockAndRepaintsOnlyItsRow() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.WORKING)))
        val columns = columnsInScrollPaneOn(flow)
        val row = rowOf(columns, 0, 1)
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(withStates(AgentState.EXTERNAL_WAIT))
        settle()

        assertEquals(AgentState.EXTERNAL_WAIT, row.agentIcon.state)
        assertEquals(listOf<JComponent>(row), requests.dirty)
        assertEquals("no layout", emptyList<JComponent>(), requests.invalid)
    }

    fun testTheRepaintCoversTheIconAndNotTheText() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.IDLE)))
        val columns = columnsInScrollPaneOn(flow)
        layOut(columns)
        val row = rowOf(columns, 0, 1)
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(withStates(AgentState.FINISHED))
        settle()

        val area = requests.dirtyAreas.single()
        assertTrue("the icon is inside $area", area.width >= row.agentIcon.iconWidth)
        assertTrue("the text is outside $area", area.width <= row.textStart())
        assertEquals(row.height, area.height)
    }

    fun testASeriesOfStateChangesRepaintsOnlyTheRowsThatChange() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.IDLE)))
        val columns = columnsInScrollPaneOn(flow)
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(withStates(AgentState.IDLE, AgentState.FINISHED))
        settle()

        assertEquals(listOf<JComponent>(rowOf(columns, 0, 2)), requests.dirty)
    }

    fun testAnEntryThatChangesNothingTheRowShowsRepaintsNothing() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.WORKING)))
        val columns = columnsInScrollPaneOn(flow)
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(withStates(AgentState.WORKING).copy())
        settle()

        assertEquals(emptyList<JComponent>(), requests.dirty)
        assertEquals(emptyList<JComponent>(), requests.invalid)
        assertEquals(
            3,
            columns.blocks
                .single()
                .rows.size - 1,
        )
    }

    fun testAChangeOfTheNameOrTheHarnessWithTheStateStillFillsTheRowAgain() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.WORKING)))
        val columns = columnsOn(flow)

        flow.value = listOf(project.copy(terminals = listOf(first.copy(title = "renamed", agentState = AgentState.WORKING), second, plain)))
        settle()

        assertEquals("renamed", textOf(rowOf(columns, 0, 1)))
        assertEquals(AgentState.WORKING, (rowOf(columns, 0, 1).icon as ColumnRow.AgentIcon).state)
    }

    fun testTheTextOfARowDoesNotDependOnTheState() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.IDLE)))
        val columns = columnsOn(flow)
        val before = textOf(rowOf(columns, 0, 1))

        for (state in AgentState.entries) {
            flow.value = listOf(withStates(state))
            settle()

            assertEquals(before, textOf(rowOf(columns, 0, 1)))
        }
    }

    fun testARowGetsItsIconWhenTheHarnessAppearsAndWhenItGoes() {
        val flow = MutableStateFlow(listOf(project.copy(terminals = listOf(plain))))
        val columns = columnsOn(flow)
        assertEquals(AgentState.NONE, (rowOf(columns, 0, 1).icon as ColumnRow.AgentIcon).state)

        flow.value = listOf(project.copy(terminals = listOf(plain.copy(harness = claude, agentState = AgentState.IDLE))))
        settle()
        assertEquals(AgentState.IDLE, (rowOf(columns, 0, 1).icon as ColumnRow.AgentIcon).state)
        assertEquals("three", textOf(rowOf(columns, 0, 1)))

        flow.value = listOf(project.copy(terminals = listOf(plain)))
        settle()
        assertEquals(AgentState.NONE, (rowOf(columns, 0, 1).icon as ColumnRow.AgentIcon).state)
        assertEquals("three", textOf(rowOf(columns, 0, 1)))
    }
}
