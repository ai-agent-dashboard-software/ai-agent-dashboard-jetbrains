package tools.automatis.aiagentdashboard

import com.intellij.openapi.actionSystem.DataContext
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Point
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/**
 * The "more" button at the right of the row of a project: it shows only on the highlighted row of a project that is not hidden, takes its room
 * out of the text, and a click on it opens the menu of the project, which a right click on the row opens as well.
 */
internal class AiAgentDashboardMoreButtonTest : ColumnsTestCase() {
    private val opened = mutableListOf<Triple<ProjectEntry?, Int, Int>>()
    private val working = TerminalEntry("t3", "build", TerminalState.RUNNING, claude, AgentState.WORKING)
    private val busy = ProjectEntry("/work/busy", "busy", "/work/busy", terminals = listOf(working))

    private fun columnsWith(
        entries: List<ProjectEntry>,
        width: Int = 1000,
    ): AiAgentDashboardColumns {
        val columns = columnsOn(MutableStateFlow(entries))
        layOut(columns, width)
        columns.pointer.popupOpener = { context: () -> DataContext, x, y ->
            opened += Triple(context().getData(AiAgentDashboardPanel.TARGET_PROJECT), x, y)
        }
        return columns
    }

    private fun AiAgentDashboardColumns.pointerOn(
        row: ColumnRow,
        x: Int = row.width / 2,
    ) {
        val point = SwingUtilities.convertPoint(row, x, row.height / 2, this)
        hoverListener.mouseMoved(MouseEvent(this, MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, point.x, point.y, 0, false))
    }

    private fun AiAgentDashboardColumns.click(
        row: ColumnRow,
        x: Int,
    ) = pointer.pressAndRelease(
        released(this, SwingUtilities.convertPoint(row, x, row.height / 2, this)),
    )

    fun testHoverButtonOnlyOnHoveredProjectRow() {
        model.setHiddenGroupExpanded(true)
        val columns = columnsWith(listOf(alpha, beta, gamma))
        val alphaHeader = rowOf(columns, 0, 0)
        val alphaTerminal = rowOf(columns, 0, 1)
        val betaHeader = rowOf(columns, 1, 0)
        val hiddenGroup = rowOf(columns, 2, 0)
        val hiddenProject = rowOf(columns, 2, 1)

        assertFalse("no row shows it before the pointer comes", alphaHeader.showsMore())

        columns.pointerOn(alphaHeader)
        assertTrue(alphaHeader.showsMore())
        assertFalse(betaHeader.showsMore())

        columns.pointerOn(alphaTerminal)
        assertFalse("the pointer left the project row", alphaHeader.showsMore())
        assertFalse("a terminal row has none", alphaTerminal.showsMore())

        columns.pointerOn(betaHeader)
        assertTrue(betaHeader.showsMore())

        columns.pointerOn(hiddenGroup)
        assertFalse("the Hidden group has none", hiddenGroup.showsMore())
        columns.pointerOn(hiddenProject)
        assertFalse("a hidden project has none", hiddenProject.showsMore())
    }

    fun testTheButtonStandsBeforeTheArrowAndGivesItsRoomAwayFromTheText() {
        val long = ProjectEntry("/work/long", textWiderThan("long", 2000), "/work/long", terminals = listOf(shell))
        val columns = columnsWith(listOf(long), width = 300)
        val header = rowOf(columns, 0, 0)
        val before = header.shownText().single()

        columns.pointerOn(header)

        val area = header.moreArea()
        assertTrue(area.last < header.arrowArea().first)
        assertTrue(area.first > header.textStart())
        assertTrue(area.first >= 0 && area.last < header.width)
        assertTrue(
            "the text is cut earlier to leave the room: ${header.shownText().single()}",
            header.shownText().single().length < before.length,
        )
        assertTrue("the arrow is still the arrow of the row", header.arrowContains(header.arrowArea().first))
        assertFalse(header.arrowContains(area.first))
    }

    fun testTheSummaryIconMakesRoomForTheButton() {
        model.setProjectCollapsed(busy.id, true)
        val columns = columnsWith(listOf(busy))
        val header = rowOf(columns, 0, 0)
        val before = header.summaryLeft()

        columns.pointerOn(header)

        assertTrue(header.summaryLeft() + header.summaryWidth() <= header.moreArea().first)
        assertTrue(header.summaryLeft() < before)
    }

    fun testTheButtonStandsWhereTheArrowWouldBeInFocusMode() {
        model.setFocusMode(true)
        val columns = columnsWith(listOf(alpha))
        val header = rowOf(columns, 0, 0)

        columns.pointerOn(header)

        assertTrue(header.showsMore())
        assertTrue(header.moreArea().last < header.width)
        assertFalse(header.moreArea().isEmpty())
    }

    fun testTheButtonGoesWhenThePointerLeavesTheRow() {
        val columns = columnsWith(listOf(alpha, beta))
        val header = rowOf(columns, 0, 0)
        columns.pointerOn(header)
        assertTrue(header.showsMore())

        columns.hoverListener.mouseExited(MouseEvent(columns, MouseEvent.MOUSE_EXITED, System.currentTimeMillis(), 0, 0, 0, 0, false))

        assertFalse(header.showsMore())
        assertTrue(header.moreArea().isEmpty())
    }

    fun testTheButtonIsHighlightedOnlyUnderThePointer() {
        val columns = columnsWith(listOf(alpha))
        val header = rowOf(columns, 0, 0)

        columns.pointerOn(header)
        assertFalse(header.moreHovered)

        columns.pointerOn(header, x = header.moreArea().first + 1)
        assertTrue(header.moreHovered)

        columns.pointerOn(header)
        assertFalse(header.moreHovered)
    }

    fun testClickOnButtonOpensProjectPopup() {
        val columns = columnsWith(listOf(alpha, beta))
        val header = rowOf(columns, 0, 0)
        columns.pointerOn(header)
        val area = header.moreArea()

        columns.click(header, area.first + 2)

        val below = SwingUtilities.convertPoint(header, area.first, header.height, columns)
        assertEquals(listOf(Triple<ProjectEntry?, Int, Int>(alpha, below.x, below.y)), opened)
        assertEquals("the click is no click on the row", emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testOtherClicksOnTheRowAreUnchanged() {
        val columns = columnsWith(listOf(alpha, beta))
        val header = rowOf(columns, 0, 0)
        columns.pointerOn(header)

        columns.click(header, header.textStart() + 1)
        columns.click(header, header.arrowArea().first)

        assertEquals(emptyList<Triple<ProjectEntry?, Int, Int>>(), opened)
        assertEquals(listOf(alpha.id to "t1"), navigated)
        assertEquals("the arrow still toggles", setOf(alpha.id), model.collapsedProjects.value)
    }

    fun testAClickWhereTheButtonIsNotShownIsAClickOnTheRow() {
        val columns = columnsWith(listOf(alpha, beta))
        val header = rowOf(columns, 0, 0)
        columns.pointerOn(header)
        val x = header.moreArea().first + 2
        columns.hoverListener.mouseExited(MouseEvent(columns, MouseEvent.MOUSE_EXITED, System.currentTimeMillis(), 0, 0, 0, 0, false))

        columns.click(header, x)

        assertEquals(emptyList<Triple<ProjectEntry?, Int, Int>>(), opened)
        assertEquals(listOf(alpha.id to "t1"), navigated)
    }
}
