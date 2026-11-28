package tools.automatis.aiagentdashboard

import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import java.awt.event.ContainerAdapter
import java.awt.event.ContainerEvent
import javax.swing.JPanel

/**
 * Focus Mode lists the terminal that has the keyboard focus too, whatever its agent does and also without an agent, and takes it
 * out again when the focus goes. The summary of the project row is still the one of the terminals that the usual rule does not
 * list, so an agent that works in the focused terminal counts. The tests give the model the components that the terminals hold,
 * and tell it which component has the focus; they never paint.
 */
internal class AiAgentDashboardFocusedListedTest : ColumnsTestCase() {
    private fun terminal(
        id: String,
        state: AgentState,
    ) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, claude, state)

    private val one = ProjectEntry("/work/one", "one", "/work/one")
    private val two = ProjectEntry("/work/two", "two", "/work/two")

    private val views = listOf("a1", "a2", "a3", "a4", "b1").associateWith { JPanel() }
    private val editor = JPanel()

    override fun setUp() {
        super.setUp()
        val held = views.entries.associate { (id, view) -> view to TerminalTarget(if (id.startsWith("a")) one.id else two.id, id) }
        model.terminalHeldBy = { held[it] }
    }

    private fun focus(id: String?) {
        model.focusOwnerChanged(if (id == null) editor else views.getValue(id))
        settle()
    }

    // The project one has two agents that work, a shell and an idle agent; two has one agent that works.
    private fun projects(
        a1: AgentState = AgentState.WORKING,
        a2: AgentState = AgentState.WORKING,
        b1: AgentState = AgentState.WORKING,
    ) = listOf(
        one.copy(
            terminals =
                listOf(
                    terminal("a1", a1),
                    terminal("a2", a2),
                    TerminalEntry("a3", "tab a3", TerminalState.RUNNING),
                    terminal("a4", AgentState.IDLE),
                ),
        ),
        two.copy(terminals = listOf(terminal("b1", b1))),
    )

    private fun columnIds(columns: AiAgentDashboardColumns): List<List<String>> =
        columns.blocks.map { block -> block.rows.map { (it.item as? TerminalEntry)?.id ?: (it.item as ProjectEntry).name } }

    // The rows that come and go in the blocks, by the id of the terminal, as the view adds and removes them.
    private fun structureEvents(columns: AiAgentDashboardColumns): MutableList<String> {
        val events = mutableListOf<String>()

        fun idOf(component: Component) = ((component as? ColumnRow)?.item as? TerminalEntry)?.id
        val listener =
            object : ContainerAdapter() {
                override fun componentAdded(event: ContainerEvent) {
                    events.add("inserted ${idOf(event.child)}")
                }

                override fun componentRemoved(event: ContainerEvent) {
                    events.add("removed ${idOf(event.child)}")
                }
            }
        columns.addContainerListener(listener)
        columns.blocks.forEach { it.addContainerListener(listener) }
        return events
    }

    // The rule.

    fun testTheTerminalThatHasTheFocusIsListedWhateverItsAgentDoesAndAlsoWithoutAnAgentAndNothingElseThatWorks() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects())
        val columns = columnsOn(flow)
        assertEquals(listOf(listOf("one", "a4"), listOf("two")), columnIds(columns))

        focus("a1")
        assertEquals(listOf(listOf("one", "a1", "a4"), listOf("two")), columnIds(columns))

        focus("a3")
        assertEquals(
            "a terminal without an agent is listed while it has the focus",
            listOf(listOf("one", "a3", "a4"), listOf("two")),
            columnIds(columns),
        )
    }

    fun testAFocusedTerminalWithAnyStateIsListedAndTheMarkIsOnItsRow() {
        model.setFocusMode(true)
        for (state in AgentState.entries) {
            val flow = MutableStateFlow(projects(a2 = state))
            val columns = columnsOn(flow)
            focus("a2")

            assertTrue(state.name, columnIds(columns)[0].contains("a2"))
            assertEquals(
                state.name,
                listOf("a2"),
                columns.blocks[0]
                    .rows
                    .filter { it.marked }
                    .map { (it.item as TerminalEntry).id },
            )
        }
    }

    fun testTheRowGoesWhenTheFocusLeavesToTheEditorToAnotherWindowOrToNoTerminalButAListedTerminalStays() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects())
        val columns = columnsOn(flow)

        focus("a1")
        focus(null)
        assertEquals(listOf(listOf("one", "a4"), listOf("two")), columnIds(columns))

        focus("a4")
        focus(null)
        assertEquals("an idle agent is listed with or without the focus", listOf(listOf("one", "a4"), listOf("two")), columnIds(columns))
    }

    // Moves of the focus.

    fun testTheFocusMovingBetweenTwoWorkingTerminalsOfAProjectSwapsTheRowsAndTouchesNoOtherProject() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects())
        val columns = columnsOn(flow)
        focus("a1")
        val other = columns.blocks[1]
        val otherRows = other.rows.toList()
        val events = structureEvents(columns)

        focus("a2")

        assertEquals(listOf(listOf("one", "a2", "a4"), listOf("two")), columnIds(columns))
        assertSame(other, columns.blocks[1])
        assertEquals(otherRows, columns.blocks[1].rows)
        assertEquals(listOf("removed a1", "inserted a2"), events.sorted().reversed())
    }

    fun testTheFocusMovingToAWorkingTerminalOfAnotherProjectUpdatesOnlyTheTwoProjects() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects())
        val columns = columnsOn(flow)
        focus("a1")
        val events = structureEvents(columns)

        focus("b1")

        assertEquals(listOf(listOf("one", "a4"), listOf("two", "b1")), columnIds(columns))
        assertEquals(listOf("removed a1", "inserted b1"), events.sortedByDescending { it })
    }

    fun testAFocusMoveThatListsNothingNewCausesNoStructureChangeAndNoLayout() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects())
        val columns = columnsInScrollPaneOn(flow)
        focus("a4")
        val events = structureEvents(columns)
        val requests = recordRepaintRequests()
        settle()
        requests.invalid.clear()
        requests.dirty.clear()
        val header = columns.blocks[0].header

        // From an idle agent, which is listed anyway, to the shell of the same project and back to an idle agent: only the shell row
        // comes and goes, and the row of the idle agent stays.
        focus("a3")
        focus("a4")

        assertEquals(listOf("inserted a3", "removed a3"), events)
        assertEquals(AgentState.WORKING, header.summary)
        assertTrue("the header is not painted again", requests.dirty.none { it === header })
    }

    fun testWithTheFocusOnAListedTerminalNothingChangesWhenTheFocusMovesBetweenListedTerminals() {
        model.setFocusMode(true)
        val flow =
            MutableStateFlow(listOf(one.copy(terminals = listOf(terminal("a1", AgentState.IDLE), terminal("a4", AgentState.FINISHED)))))
        val columns = columnsInScrollPaneOn(flow)
        focus("a1")
        val events = structureEvents(columns)
        val requests = recordRepaintRequests()
        settle()
        requests.invalid.clear()

        focus("a4")
        focus(null)

        assertEquals(emptyList<String>(), events)
        assertEquals("no layout", emptyList<Any>(), requests.invalid)
        assertEquals(listOf(listOf("one", "a1", "a4")), columnIds(columns))
    }

    fun testWithoutFocusModeAFocusMoveChangesNothingAndNothingIsRebuilt() {
        val flow = MutableStateFlow(projects())
        val columns = columnsInScrollPaneOn(flow)
        val rows = columns.blocks.flatMap { it.rows }
        val events = structureEvents(columns)
        val requests = recordRepaintRequests()
        settle()
        requests.invalid.clear()

        focus("a1")
        focus("b1")
        focus(null)

        assertEquals(rows, columns.blocks.flatMap { it.rows })
        assertEquals(emptyList<String>(), events)
        assertEquals(emptyList<Any>(), requests.invalid)
        assertEquals(listOf(listOf("one", "a1", "a2", "a3", "a4"), listOf("two", "b1")), columnIds(columns))
    }

    // The summary.

    fun testTheSummaryOfAProjectCountsTheWorkOfTheFocusedTerminalAndAFocusMoveDoesNotChangeIt() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects(a2 = AgentState.IDLE))
        val columns = columnsOn(flow)

        // The only agent of the project that works has the focus: it is listed, and the project row shows the icon of work still.
        focus("a1")
        assertEquals(listOf(AgentState.WORKING, AgentState.WORKING), columns.blocks.map { it.header.summary })

        focus("a2")
        assertEquals(listOf(AgentState.WORKING, AgentState.WORKING), columns.blocks.map { it.header.summary })
        focus(null)
        assertEquals(listOf(AgentState.WORKING, AgentState.WORKING), columns.blocks.map { it.header.summary })
    }

    fun testTwoWorkingTerminalsOneOfThemFocusedShowTheIconAndListOneRow() {
        model.setFocusMode(true)
        val columns = columnsOn(MutableStateFlow(projects()))

        focus("a2")

        assertEquals(AgentState.WORKING, columns.blocks[0].header.summary)
        assertEquals(listOf("one", "a2", "a4"), columnIds(columns)[0])
    }

    fun testAFocusedTerminalWithoutAnAgentIsListedAndContributesNothingToTheSummary() {
        model.setFocusMode(true)
        val shellOnly = one.copy(terminals = listOf(TerminalEntry("a3", "tab a3", TerminalState.RUNNING)))
        val columns = columnsOn(MutableStateFlow(listOf(shellOnly)))
        assertEquals(AgentState.NONE, columns.blocks[0].header.summary)

        focus("a3")

        assertEquals(listOf(listOf("one", "a3")), columnIds(columns))
        assertEquals(AgentState.NONE, columns.blocks[0].header.summary)
    }

    // The click and the drag.

    fun testAClickOnAProjectRowGoesToTheFirstListedTerminalWhichCanBeTheFocusedWorkingOne() {
        model.setFocusMode(true)
        val onlyWorking = one.copy(terminals = listOf(terminal("a1", AgentState.WORKING), terminal("a2", AgentState.WORKING)))
        val flow = MutableStateFlow(listOf(onlyWorking))
        val columns = columnsOn(flow).also { layOut(it) }

        // Nothing is listed: a click goes to the first terminal of the project.
        columns.pointer.pressAndRelease(released(columns, centerOf(columns, rowOf(columns, 0, 0))), 1)
        assertEquals(listOf(one.id to "a1"), navigated)

        // The second terminal has the focus and is the only listed one: a click goes to it.
        navigated.clear()
        focus("a2")
        layOut(columns)
        columns.pointer.pressAndRelease(released(columns, centerOf(columns, rowOf(columns, 0, 0))), 1)
        assertEquals(listOf(one.id to "a2"), navigated)
    }

    fun testAListedTerminalIsDraggedAmongTheListedRowsIncludingTheFocusedWorkingOne() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects())
        val columns = columnsOn(flow).also { layOut(it) }
        focus("a2")
        layOut(columns)
        // The listed rows of the project one are a2, which has the focus, and a4.
        assertEquals(listOf("one", "a2", "a4"), columnIds(columns)[0])
        val dragged = DraggedTerminal(one.id, "a4")

        val columnRow = rowOf(columns, 0, 1)
        val inColumns =
            columns.terminalDropPositionAt(javax.swing.SwingUtilities.convertPoint(columnRow, columnRow.width / 2, 1, columns), dragged)

        assertEquals("before the focused working terminal", "a2", inColumns?.beforeId)
    }

    // The orders of the events.

    fun testAWorkingStartsInTheTerminalThatHasTheFocusWithoutTheRowGoingOutAndIn() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects(a1 = AgentState.IDLE))
        val columns = columnsOn(flow)
        focus("a1")
        val row = columns.blocks[0].rows[1]
        val events = structureEvents(columns)

        flow.value = projects(a1 = AgentState.WORKING)
        settle()

        assertSame("the same row", row, columns.blocks[0].rows[1])
        assertEquals(emptyList<String>(), events)
        assertEquals(listOf(listOf("one", "a1", "a4"), listOf("two")), columnIds(columns))
    }

    fun testTheFocusComingAfterTheWorkStartedListsTheRowOnceAndTheFocusGoingRemovesItOnce() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(projects(a1 = AgentState.IDLE))
        val columns = columnsOn(flow)
        val events = structureEvents(columns)

        flow.value = projects(a1 = AgentState.WORKING)
        settle()
        focus("a1")
        flow.value = projects(a1 = AgentState.IDLE)
        settle()
        focus(null)

        // The idle agent is listed, goes when it works, comes with the focus, stays while it is idle and focused, and stays when
        // the focus goes, because it is idle: no row goes and comes back at one moment.
        assertEquals(listOf("removed a1", "inserted a1"), events)
    }

    fun testTheFocusAndTheStateOfTheSameTerminalChangingInEitherOrderNeverLeaveItOutBetween() {
        model.setFocusMode(true)
        for (focusFirst in listOf(true, false)) {
            val flow = MutableStateFlow(projects(a1 = AgentState.IDLE))
            val columns = columnsOn(flow)
            focus("a2")
            val seen = mutableListOf<List<String>>()
            // The terminal a1 is listed while it is idle; it gets the focus and starts to work.
            if (focusFirst) {
                focus("a1")
                seen.add(columnIds(columns)[0])
                flow.value = projects(a1 = AgentState.WORKING)
                settle()
                seen.add(columnIds(columns)[0])
            } else {
                flow.value = projects(a1 = AgentState.WORKING)
                settle()
                seen.add(columnIds(columns)[0])
                focus("a1")
                seen.add(columnIds(columns)[0])
            }

            // With the focus first a1 is listed at every step. With the work first it is out for one step, before the focus comes, as it
            // is not listed then by the rule; it is never listed, out and listed again with the focus on it the whole time.
            assertEquals("focus first $focusFirst", listOf("one", "a1", "a4"), seen.last())
            if (focusFirst) assertTrue(seen.all { "a1" in it })
        }
    }
}
