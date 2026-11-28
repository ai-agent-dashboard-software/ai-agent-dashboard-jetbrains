package tools.automatis.aiagentdashboard

import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * What a click on a project row does: it switches to the first terminal that the project
 * lists, or brings the window of the project to the front when it has no terminal. The tests give the click listener the
 * release of a click, as the platform's click listener would.
 */
internal class AiAgentDashboardProjectClickTest : ColumnsTestCase() {
    private val build = TerminalEntry("t3", "build", TerminalState.NOT_STARTED)

    // Two terminals, none of them runs a harness.
    private val plain = ProjectEntry("/work/plain", "plain", "/work/plain", terminals = listOf(shell, build))

    // Three terminals, the second one runs a harness.
    private val mixed = ProjectEntry("/work/mixed", "mixed", "/work/mixed", terminals = listOf(shell, agent, build))

    private val all = listOf(alpha, beta, plain, gamma)

    // The view is as wide as four columns at any UI scale, so that the four blocks stand side by side and every one is in the view.
    private fun columnsWith(entries: List<ProjectEntry>): AiAgentDashboardColumns =
        columnsOn(MutableStateFlow(entries)).also { layOut(it, JBUI.scale(1000)) }

    private fun AiAgentDashboardColumns.clickOnBlock(
        block: Int,
        row: Int = 0,
        clickCount: Int = 1,
        button: Int = MouseEvent.BUTTON1,
        modifiers: Int = 0,
    ) = pointer.pressAndRelease(released(this, centerOf(this, rowOf(this, block, row)), button, modifiers), clickCount)

    private fun nothingHappened() {
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testAClickOnAProjectBlockSwitchesToItsFirstTerminal() {
        val columns = columnsWith(all)

        columns.clickOnBlock(0)
        columns.clickOnBlock(2)

        assertEquals(listOf(alpha.id to "t1", plain.id to "t1"), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    // The click goes through the code of a click on the terminal row: the same ids, in the same callback.
    fun testAClickOnAProjectRowGivesTheSameNavigationAsAClickOnItsFirstTerminalRow() {
        val columns = columnsWith(listOf(alpha))
        columns.clickOnBlock(0, row = 0)
        columns.clickOnBlock(0, row = 1)

        assertEquals(List(2) { alpha.id to "t1" }, navigated)
    }

    fun testAClickOnACollapsedProjectStillSwitchesToItsFirstListedTerminal() {
        model.setProjectCollapsed(mixed.id, true)
        val columns = columnsWith(listOf(mixed))
        assertEquals(1, columns.blocks[0].rows.size)

        columns.clickOnBlock(0)

        assertEquals(listOf(mixed.id to "t1"), navigated)
        assertEquals(emptyList<String>(), raised)
        assertEquals("the click does not expand", setOf(mixed.id), model.collapsedProjects.value)
    }

    fun testAClickOnAProjectWithoutTerminalsBringsItsWindowToTheFront() {
        val columns = columnsWith(all)

        columns.clickOnBlock(1)

        assertEquals(listOf(beta.id), raised)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
    }

    fun testEveryClickOfADoubleClickOnAProjectRowSwitchesAndNothingCollapses() {
        val columns = columnsWith(listOf(alpha))

        columns.clickOnBlock(0, clickCount = 1)
        columns.clickOnBlock(0, clickCount = 2)

        assertEquals(List(2) { alpha.id to "t1" }, navigated)
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        assertEquals(Arrow.EXPANDED, columns.blocks[0].header.arrow)
    }

    private fun AiAgentDashboardColumns.clickOnHeaderAt(
        block: Int,
        x: Int,
    ) {
        val header = blocks[block].header
        val point = SwingUtilities.convertPoint(header, x, header.height / 2, this)
        pointer.pressAndRelease(released(this, point), 1)
    }

    // The arrow area is the one the row paints and the context menu skips; the click goes to the listener of the view.
    fun testAClickOnTheArrowOfAProjectWithTerminalsTogglesAndDoesNotSwitch() {
        val columns = columnsWith(all)
        val header = columns.blocks[0].header
        val area = header.arrowArea()

        columns.clickOnHeaderAt(0, area.first)
        assertEquals(setOf(alpha.id), model.collapsedProjects.value)
        nothingHappened()

        settle()
        columns.clickOnHeaderAt(0, area.last)
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        nothingHappened()
    }

    fun testAClickOnTheArrowOfACollapsedProjectExpandsItAndDoesNotSwitch() {
        model.setProjectCollapsed(alpha.id, true)
        val columns = columnsWith(all)
        assertEquals(Arrow.COLLAPSED, columns.blocks[0].header.arrow)

        columns.clickOnHeaderAt(
            0,
            columns.blocks[0]
                .header
                .arrowArea()
                .first,
        )

        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        nothingHappened()
    }

    fun testAClickOneStepLeftOfTheArrowIsAClickOnTheProjectRow() {
        val columns = columnsWith(all)

        columns.clickOnHeaderAt(
            0,
            columns.blocks[0]
                .header
                .arrowArea()
                .first - 1,
        )

        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        assertEquals(listOf(alpha.id to "t1"), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testAClickOnTheArrowOfTheHiddenBlockTogglesAndDoesNotSwitch() {
        val columns = columnsWith(all)
        val header = columns.blocks[3].header
        assertEquals(HiddenGroup, header.item)

        columns.clickOnHeaderAt(3, header.arrowArea().first)

        assertTrue(model.hiddenGroupExpanded.value)
        nothingHappened()
    }

    // A project without a terminal has no arrow, so its whole row, also the right edge where an arrow would be, brings its window forward.
    fun testAClickAtTheRightEdgeOfAProjectRowWithoutTerminalsBringsItsWindowToTheFront() {
        val columns = columnsWith(all)
        val header = columns.blocks[1].header
        assertEquals(Arrow.NONE, header.arrow)

        columns.clickOnHeaderAt(1, header.width - 1)

        assertEquals(listOf(beta.id), raised)
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
    }

    fun testAClickOnAHiddenProjectOrOnTheHiddenGroupDoesNothing() {
        model.setHiddenGroupExpanded(true)
        val columns = columnsWith(all)

        columns.clickOnBlock(3, row = 0)
        columns.clickOnBlock(3, row = 1)

        nothingHappened()
        assertTrue(model.hiddenGroupExpanded.value)
    }

    fun testAClickWithAModifierKeyOrAnotherButtonOnAProjectRowDoesNothing() {
        val columns = columnsWith(all)

        for (modifier in listOf(
            InputEvent.SHIFT_DOWN_MASK,
            InputEvent.CTRL_DOWN_MASK,
            InputEvent.META_DOWN_MASK,
            InputEvent.ALT_DOWN_MASK,
        )) {
            columns.clickOnBlock(0, modifiers = modifier)
            columns.clickOnBlock(1, modifiers = modifier)
        }
        for (button in listOf(MouseEvent.BUTTON2, MouseEvent.BUTTON3)) {
            columns.clickOnBlock(0, button = button)
            columns.clickOnBlock(1, button = button)
        }

        nothingHappened()
    }

    fun testAPressThatMovesBeyondTheToleranceOnAProjectRowIsNotAClick() {
        val columns = columnsWith(all)
        val columnsPoint = centerOf(columns, columns.blocks[0].header)

        fun press(
            source: java.awt.Component,
            id: Int,
            point: Point,
        ) = MouseEvent(source, id, 0, InputEvent.BUTTON1_DOWN_MASK, point.x, point.y, 1, false, MouseEvent.BUTTON1)
        columns.pointer.gestureListener.mousePressed(press(columns, MouseEvent.MOUSE_PRESSED, columnsPoint))
        columns.pointer.gestureListener
            .mouseDragged(press(columns, MouseEvent.MOUSE_DRAGGED, Point(columnsPoint.x + 40, columnsPoint.y)))
        columns.pointer.clickListener.onClick(released(columns, columnsPoint), 1)

        nothingHappened()
    }

    fun testTheClickOnAProjectRowIsNotConsumed() {
        val columns = columnsWith(all)

        assertFalse(columns.clickOnBlock(0))
        assertEquals(1, navigated.size)
    }

    // The click only navigates; the mark follows the focus owner that the navigation produces.
    fun testAfterAClickOnAProjectRowTheMarkFollowsTheFocusToTheTerminalItSwitchedTo() {
        val firstView = JPanel()
        model.terminalHeldBy = { if (it === firstView) TerminalTarget(alpha.id, "t1") else null }
        model.setTerminals(project, listOf(shell, agent))
        val columns = columnsWith(all)

        columns.clickOnBlock(0)
        assertEquals(listOf(alpha.id to "t1"), navigated)
        assertNull("the click itself marks nothing", model.focusedTerminal.value)

        model.focusOwnerChanged(firstView)
        assertEquals(TerminalTarget(alpha.id, "t1"), model.focusedTerminal.value)
    }

    fun testAClickOnAProjectWithoutTerminalsRaisesTheWindowAndSetsNoMarkItself() {
        val agentView = JPanel()
        model.terminalHeldBy = { if (it === agentView) TerminalTarget(alpha.id, "t2") else null }
        model.setTerminals(project, listOf(shell, agent))
        val columns = columnsWith(all)

        columns.clickOnBlock(1)

        assertEquals(listOf(beta.id), raised)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertNull("the click marks nothing, the focus does", model.focusedTerminal.value)

        // The mark follows the focus as usual: it goes to a terminal that gets the focus and leaves when the focus leaves.
        model.focusOwnerChanged(agentView)
        assertEquals(TerminalTarget(alpha.id, "t2"), model.focusedTerminal.value)
        columns.clickOnBlock(1)
        assertEquals(TerminalTarget(alpha.id, "t2"), model.focusedTerminal.value)
        model.focusOwnerChanged(JPanel())
        assertNull(model.focusedTerminal.value)
    }

    fun testTheMarkedRowAndTheProjectClickDoNotDisturbEachOther() {
        val shellView = JPanel()
        model.terminalHeldBy = { if (it === shellView) TerminalTarget(alpha.id, "t1") else null }
        model.setTerminals(project, listOf(shell, agent))
        val columns = columnsWith(all)
        val rows = columns.blocks.flatMap { it.rows }

        model.focusOwnerChanged(shellView)
        settle()

        assertEquals("only the marked terminal row is marked", listOf(rows[1]), rows.filter { it.marked })
        columns.hoverListener.mouseMoved(hovered(columns, centerOf(columns, columns.blocks[0].header)))
        assertTrue("the project row keeps its hover", columns.blocks[0].header.hovered)
        columns.hoverListener.mouseMoved(hovered(columns, centerOf(columns, rows[1])))
        assertTrue(rows[1].hovered)
        assertFalse(columns.blocks[0].header.hovered)
        columns.hoverListener.mouseExited(hovered(columns, Point(0, 0)))

        columns.clickOnBlock(0, row = 0)
        columns.clickOnBlock(0, row = 1)

        assertEquals(listOf(alpha.id to "t1", alpha.id to "t1"), navigated)
        assertEquals(TerminalTarget(alpha.id, "t1"), model.focusedTerminal.value)
        assertEquals(listOf(rows[1]), rows.filter { it.marked })
    }

    private fun hovered(
        columns: AiAgentDashboardColumns,
        point: Point,
    ) = MouseEvent(columns, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, point.x, point.y, 0, false)
}
