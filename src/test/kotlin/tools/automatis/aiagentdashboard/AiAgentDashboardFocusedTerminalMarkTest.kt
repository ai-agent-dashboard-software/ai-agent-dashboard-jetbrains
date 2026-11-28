package tools.automatis.aiagentdashboard

import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The row of the terminal that has the keyboard focus. The tests give the model the
 * components that the terminals hold, and tell it which component has the focus; they never paint.
 */
internal class AiAgentDashboardFocusedTerminalMarkTest : ColumnsTestCase() {
    private val shellView = JPanel()
    private val agentView = JPanel()
    private val editor = JPanel()

    override fun setUp() {
        super.setUp()
        val held = mapOf(shellView to TerminalTarget(alpha.id, "t1"), agentView to TerminalTarget(alpha.id, "t2"))
        model.terminalHeldBy = { held[it] }
    }

    private fun focus(owner: JComponent) {
        model.focusOwnerChanged(owner)
        settle()
    }

    private fun markedItems(columns: AiAgentDashboardColumns): List<Any> =
        columns.blocks
            .flatMap { it.rows }
            .filter { it.marked }
            .map { it.item }

    fun testTheColumnsMarkTheRowOfTheFocusedTerminalAndNoOtherRow() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        assertEquals(emptyList<Any>(), markedItems(columns))

        focus(shellView)

        assertEquals(listOf<Any>(shell), markedItems(columns))
    }

    fun testTheMarkOfTheColumnsMovesWithTheFocusAndGoesWhenTheFocusLeavesTheTerminals() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))

        focus(shellView)
        focus(agentView)
        assertEquals(listOf<Any>(agent), markedItems(columns))

        focus(editor)
        assertEquals(emptyList<Any>(), markedItems(columns))

        focus(agentView)
        assertEquals(listOf<Any>(agent), markedItems(columns))

        model.focusOwnerChanged(null)
        settle()
        assertEquals(emptyList<Any>(), markedItems(columns))
    }

    fun testAFocusChangeRepaintsOnlyTheTwoRowsOfTheColumnsAndAsksForNoLayout() {
        val columns = columnsInScrollPaneOn(MutableStateFlow(listOf(alpha, beta)))
        val shellRow = rowOf(columns, 0, 1)
        val agentRow = rowOf(columns, 0, 2)
        val requests = recordRepaintRequests()

        focus(shellView)
        assertEquals(setOf<JComponent>(shellRow), requests.dirty.toSet())

        requests.dirty.clear()
        focus(agentView)
        assertEquals(setOf<JComponent>(shellRow, agentRow), requests.dirty.toSet())

        requests.dirty.clear()
        focus(editor)
        assertEquals(setOf<JComponent>(agentRow), requests.dirty.toSet())

        requests.dirty.clear()
        focus(editor)
        assertEquals(emptyList<JComponent>(), requests.dirty)
        assertEquals(emptyList<JComponent>(), requests.invalid)
    }

    fun testTheColumnsMarkNoRowWhileTheTerminalIsNotListed() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        focus(shellView)

        model.setProjectCollapsed(alpha.id, true)
        settle()
        assertEquals(emptyList<Any>(), markedItems(columns))

        model.setProjectCollapsed(alpha.id, false)
        settle()
        assertEquals(listOf<Any>(shell), markedItems(columns))

        // Focus Mode lists the terminal that has the focus, also a shell, so it is marked; when the focus goes, the row goes.
        model.setFocusMode(true)
        settle()
        assertEquals(listOf<Any>(shell), markedItems(columns))
        focus(editor)
        assertEquals(emptyList<Any>(), markedItems(columns))
        assertEquals(
            listOf<Any>(agent),
            columns.blocks[0]
                .rows
                .drop(1)
                .map { it.item },
        )
    }

    fun testTheMarkOfTheColumnsSurvivesARenameOfTheTerminal() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsOn(flow)
        focus(shellView)

        flow.value = listOf(alpha.copy(terminals = listOf(shell.copy(title = "zsh"), agent)), beta)
        settle()

        assertEquals(listOf<Any>(shell.copy(title = "zsh")), markedItems(columns))
    }

    fun testTheMarkOfTheColumnsAndTheHoverAreBothKeptOnARow() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        val row = rowOf(columns, 0, 1)
        focus(shellView)

        val center = centerOf(columns, row)
        columns.hoverListener.mouseMoved(
            MouseEvent(columns, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, center.x, center.y, 0, false),
        )

        assertTrue(row.marked)
        assertTrue(row.hovered)
    }
}
