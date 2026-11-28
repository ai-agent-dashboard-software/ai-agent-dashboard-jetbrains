package tools.automatis.aiagentdashboard

import com.intellij.ide.dnd.DnDEvent
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import javax.swing.JPanel
import javax.swing.JViewport
import javax.swing.SwingUtilities

/**
 * Where a dragged terminal goes in the columns, and what the drag and drop does with a terminal. The tests
 * lay the components out and call the handlers of the drag and drop directly; they never paint a component and never press
 * the mouse.
 */
internal class AiAgentDashboardTerminalDropTest : ColumnsTestCase() {
    private val first = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val second = TerminalEntry("t2", "claude", TerminalState.RUNNING, claude)
    private val third = TerminalEntry("t3", "build", TerminalState.RUNNING, claude)
    private val other = TerminalEntry("u1", "zsh", TerminalState.RUNNING)
    private val withThree = ProjectEntry("/work/alpha", "alpha", "/work/alpha", terminals = listOf(first, second, third))
    private val withOne = ProjectEntry("/work/beta", "beta", "/work/beta", terminals = listOf(other))
    private val hiddenOne = ProjectEntry("/work/delta", "delta", "/work/delta", hidden = true)
    private val dragged = DraggedTerminal(withThree.id, second.id)

    // The blocks are alpha with its three terminals, beta with its terminal, and the Hidden group (collapsed).
    private val everyKind = MutableStateFlow(listOf(withThree, withOne, hiddenOne))

    private fun beforeIdOf(position: DropPosition?): String? {
        assertNotNull("the terminal can be dropped there", position)
        return position!!.beforeId
    }

    private fun laidOutColumnsOn(flow: MutableStateFlow<List<ProjectEntry>>): AiAgentDashboardColumns = columnsOn(flow).also { layOut(it) }

    private fun terminalPosition(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
        inUpperHalf: Boolean,
        dragged: DraggedTerminal = this.dragged,
    ): DropPosition? {
        val y = if (inUpperHalf) 1 else row.height - 1
        return columns.terminalDropPositionAt(SwingUtilities.convertPoint(row, row.width / 2, y, columns), dragged)
    }

    // The blocks of the columns are alpha (header, three terminals), beta (header, one terminal) and Hidden.
    fun testInTheColumnsATerminalGoesBeforeTheTerminalOfTheRowFromTheUpperHalfAndBeforeTheNextOneFromTheLowerHalf() {
        val columns = laidOutColumnsOn(everyKind)
        val rows = columns.blocks[0].rows

        assertEquals(first.id, beforeIdOf(terminalPosition(columns, rows[1], inUpperHalf = true)))
        assertEquals(second.id, beforeIdOf(terminalPosition(columns, rows[1], inUpperHalf = false)))
        assertEquals(second.id, beforeIdOf(terminalPosition(columns, rows[2], inUpperHalf = true)))
        assertEquals(third.id, beforeIdOf(terminalPosition(columns, rows[2], inUpperHalf = false)))
        assertEquals(third.id, beforeIdOf(terminalPosition(columns, rows[3], inUpperHalf = true)))
        assertNull(beforeIdOf(terminalPosition(columns, rows[3], inUpperHalf = false)))
    }

    // The viewport shows [shownHeight] pixels of the view from [scroll] down.
    private fun scrolledColumns(
        shownHeight: Int,
        scroll: Int,
    ): AiAgentDashboardColumns {
        val columns = columnsOn(everyKind)
        val viewport = JViewport()
        viewport.view = columns
        viewport.size = Dimension(JBUI.scale(230), shownHeight)
        layOut(columns, JBUI.scale(230))
        viewport.viewPosition = Point(0, scroll)
        return columns
    }

    fun testInTheColumnsTheLineOfARowWhoseEdgeIsScrolledOutStandsAtTheEdgeOfTheVisiblePart() {
        val probe = laidOutColumnsOn(everyKind)
        val block = probe.blocks[0]
        val row = block.rows[2]
        val rowTop = block.y + row.y
        val quarter = row.height / 4

        // The top of the row is above the visible part, and the pointer is in the upper half of the row.
        val below = scrolledColumns(shownHeight = row.height * 3, scroll = rowTop + quarter)
        val visibleBelow = below.visibleRect
        val atTop = below.terminalDropPositionAt(Point(block.x + 10, visibleBelow.y + 1), dragged)!!
        assertEquals(row.item.let { (it as TerminalEntry).id }, atTop.beforeId)
        assertEquals(visibleBelow.y, atTop.line.y)
        assertTrue("${atTop.line} is inside $visibleBelow", visibleBelow.contains(atTop.line))

        // The bottom of the row is below the visible part, and the pointer is in the lower half of the row.
        val above = scrolledColumns(shownHeight = row.height + row.height / 2 - quarter, scroll = rowTop - row.height / 2)
        val visibleAbove = above.visibleRect
        val atBottom = above.terminalDropPositionAt(Point(block.x + 10, visibleAbove.y + visibleAbove.height - 1), dragged)!!
        assertEquals(visibleAbove.y + visibleAbove.height, atBottom.line.y + atBottom.line.height)
        assertTrue("${atBottom.line} is inside $visibleAbove", visibleAbove.contains(atBottom.line))
    }

    fun testNoTwoTerminalPlacesWithDifferentDestinationsShowTheSameMarkerAtAnyScrollPosition() {
        val shownHeight = JBUI.scale(40)
        val total = scrolledColumns(shownHeight, 0).height
        val blockX = laidOutColumnsOn(everyKind).blocks[0].x
        for (scroll in 0..total step 2) {
            val columns = scrolledColumns(shownHeight, scroll)
            val visible = columns.visibleRect
            val destinations = mutableMapOf<Rectangle, String?>()
            for (y in visible.y until visible.y + visible.height) {
                val position = columns.terminalDropPositionAt(Point(blockX + 10, y), dragged) ?: continue
                val known = destinations.getOrPut(position.line) { position.beforeId }
                assertEquals("scroll $scroll, ${position.line}", known, position.beforeId)
            }
        }
    }

    fun testAViewportOfOnePixelShowsTheTerminalMarkerInsideItAndAViewWithoutAVisiblePartOffersNoPlace() {
        val probe = laidOutColumnsOn(everyKind)
        val block = probe.blocks[0]
        val row = block.rows[2]
        val columns = scrolledColumns(shownHeight = 1, scroll = block.y + row.y + 2)
        val visible = columns.visibleRect
        assertEquals(1, visible.height)

        val position = columns.terminalDropPositionAt(Point(block.x + 10, visible.y), dragged)!!

        assertEquals(1, position.line.height)
        assertTrue("${position.line} is inside $visible", visible.contains(position.line))
        assertNull(columnsOn(everyKind).terminalDropPositionAt(Point(block.x + 10, 0), dragged))
    }

    fun testInTheColumnsTheLineIsAThinRectangleAcrossTheBlockOnTheEdgeBetweenTheTwoRows() {
        val columns = laidOutColumnsOn(everyKind)
        val block = columns.blocks[0]
        val rows = block.rows
        val thickness = JBUI.scale(DROP_LINE_THICKNESS)

        fun edgeOf(
            row: ColumnRow,
            top: Boolean,
        ) = block.y + row.y + if (top) 0 else row.height

        val atTop = terminalPosition(columns, rows[1], inUpperHalf = true)!!.line
        val between = terminalPosition(columns, rows[1], inUpperHalf = false)!!.line
        val atBottom = terminalPosition(columns, rows[3], inUpperHalf = false)!!.line

        assertEquals(thickness, atTop.height)
        assertEquals(edgeOf(rows[1], top = true), atTop.y + thickness / 2)
        assertEquals(block.x, atTop.x)
        assertEquals(block.width, atTop.width)
        assertEquals(edgeOf(rows[2], top = true), between.y + thickness / 2)
        assertEquals(edgeOf(rows[3], top = false), atBottom.y + thickness / 2)
        assertTrue(Rectangle(0, 0, columns.width, columns.height).contains(atTop))
    }

    fun testInTheColumnsATerminalIsNotDroppedOutsideTheTerminalRowsOfItsOwnBlock() {
        model.setHiddenGroupExpanded(true)
        val columns = laidOutColumnsOn(everyKind)
        val blocks = columns.blocks

        assertNull("the project row of its own block", terminalPosition(columns, blocks[0].header, inUpperHalf = false))
        assertNull("another project row", terminalPosition(columns, blocks[1].header, inUpperHalf = false))
        assertNull("a terminal of another block", terminalPosition(columns, blocks[1].rows[1], inUpperHalf = true))
        assertNull("the Hidden group", terminalPosition(columns, blocks[2].header, inUpperHalf = false))
        assertNull("a hidden project", terminalPosition(columns, blocks[2].rows[1], inUpperHalf = false))
        assertNull("empty space", columns.terminalDropPositionAt(Point(columns.width - 1, columns.height - 1), dragged))
    }

    fun testInTheColumnsATerminalOfAnotherBlockIsDroppedOnlyAmongTheTerminalsOfItsOwnBlock() {
        val columns = laidOutColumnsOn(everyKind)
        val ofBeta = DraggedTerminal(withOne.id, other.id)

        assertNull(terminalPosition(columns, columns.blocks[0].rows[1], inUpperHalf = true, dragged = ofBeta))
        assertNull(beforeIdOf(terminalPosition(columns, columns.blocks[1].rows[1], inUpperHalf = false, dragged = ofBeta)))
    }

    fun testInTheColumnsACollapsedProjectHasNoTerminalRowToDropOn() {
        model.setProjectCollapsed(withThree.id, true)
        val columns = laidOutColumnsOn(everyKind)

        for (block in columns.blocks) {
            for (row in block.rows) assertNull(terminalPosition(columns, row, inUpperHalf = true))
        }
    }

    private val moves = mutableListOf<String>()
    private val shownTerminalPlaces = mutableListOf<DraggedTerminal>()
    private val shownProjectPlaces = mutableListOf<Point>()

    private fun dragAndDropOver(
        terminalPlace: DropPosition?,
        projectPlace: DropPosition? = null,
    ): RowDragAndDrop {
        val component = JPanel()
        component.size = Dimension(300, 300)
        return RowDragAndDrop(
            component,
            Disposer.newDisposable(testRootDisposable, "drag and drop"),
            { x, _ -> listOf(withThree, hiddenOne).getOrNull(x) },
            { x, _ -> if (x == 5) TerminalTarget(withThree.id, second.id) else null },
            { point ->
                shownProjectPlaces.add(point)
                projectPlace
            },
            { _, dragged ->
                shownTerminalPlaces.add(dragged)
                terminalPlace
            },
            { id, beforeId -> moves.add("project $id before $beforeId") },
            { projectId, terminalId, beforeId -> moves.add("terminal $terminalId of $projectId before $beforeId") },
        ) {}
    }

    fun testADragStartsOnATerminalRowAndOnAProjectRowThatIsNotHiddenAndNowhereElse() {
        val dragAndDrop = dragAndDropOver(null)

        val ofTerminal = dragAndDrop.startOf(Point(5, 0))!!.attachedObject as DraggedTerminal
        assertEquals(withThree.id, ofTerminal.projectId)
        assertEquals(second.id, ofTerminal.terminalId)
        assertEquals(withThree.id, (dragAndDrop.startOf(Point(0, 0))!!.attachedObject as DraggedProject).id)
        assertNull("a hidden project is not dragged", dragAndDrop.startOf(Point(1, 0)))
        assertNull("no row is there", dragAndDrop.startOf(Point(7, 0)))
    }

    fun testWhileATerminalIsDraggedTheLineOfThePlaceIsShownAndTheDropIsPossible() {
        val line = Rectangle(3, 40, 200, 2)
        val dragAndDrop = dragAndDropOver(DropPosition(third.id, line))
        val event = FakeDragEvent(dragged, Point(5, 5))

        assertTrue(dragAndDrop.update(event.event))

        assertEquals(true, event.dropPossible)
        assertEquals(DnDEvent.DropTargetHighlightingType.FILLED_RECTANGLE, event.highlightingType)
        assertFalse(event.highlighterHidden)
        assertEquals(line.location, event.highlighted!!.point.originalPoint)
        assertEquals(line.size, event.highlighted!!.dimension)
        assertEquals(listOf(dragged), shownTerminalPlaces)
    }

    fun testWhereTheTerminalCannotGoTheDropIsNotPossibleAndNoLineIsShownAndNothingIsMoved() {
        val dragAndDrop = dragAndDropOver(terminalPlace = null, projectPlace = DropPosition(first.id, Rectangle(0, 0, 10, 2)))
        val event = FakeDragEvent(dragged, Point(5, 5))

        assertFalse(dragAndDrop.update(event.event))
        dragAndDrop.drop(event.event)

        assertEquals(false, event.dropPossible)
        assertNull(event.highlighted)
        assertTrue(event.highlighterHidden)
        assertEquals(emptyList<String>(), moves)
    }

    fun testTheDropMovesTheDraggedTerminalBeforeTheTerminalOfThePlaceOrLast() {
        DropPosition(third.id, Rectangle(0, 0, 10, 2)).let { dragAndDropOver(it).drop(FakeDragEvent(dragged, Point(5, 5)).event) }
        DropPosition(null, Rectangle(0, 0, 10, 2)).let { dragAndDropOver(it).drop(FakeDragEvent(dragged, Point(5, 5)).event) }

        assertEquals(
            listOf("terminal t2 of /work/alpha before t3", "terminal t2 of /work/alpha before null"),
            moves,
        )
    }

    fun testAProjectIsNeverDroppedAsATerminalAndATerminalIsNeverDroppedAsAProject() {
        val place = DropPosition(third.id, Rectangle(0, 0, 10, 2))

        // A project that is dragged asks for the project places only, and a terminal for the terminal places only.
        dragAndDropOver(terminalPlace = place, projectPlace = null).let {
            assertFalse(it.update(FakeDragEvent(DraggedProject(withThree.id), Point(5, 5)).event))
            it.drop(FakeDragEvent(DraggedProject(withThree.id), Point(5, 5)).event)
        }
        assertEquals(emptyList<DraggedTerminal>(), shownTerminalPlaces)
        dragAndDropOver(terminalPlace = null, projectPlace = place).let {
            assertFalse(it.update(FakeDragEvent(dragged, Point(5, 5)).event))
            it.drop(FakeDragEvent(dragged, Point(5, 5)).event)
        }

        assertEquals(emptyList<String>(), moves)
    }

    fun testTheDropOfAProjectStillMovesTheProject() {
        dragAndDropOver(terminalPlace = null, projectPlace = DropPosition(hiddenOne.id, Rectangle(0, 0, 10, 2)))
            .drop(FakeDragEvent(DraggedProject(withThree.id), Point(5, 5)).event)

        assertEquals(listOf("project /work/alpha before /work/delta"), moves)
        assertEquals(listOf(Point(5, 5)), shownProjectPlaces)
    }

    fun testSomethingElseThatIsDraggedOverTheComponentIsNotAccepted() {
        val dragAndDrop = dragAndDropOver(DropPosition(third.id, Rectangle(0, 0, 10, 2)), DropPosition(first.id, Rectangle(0, 0, 10, 2)))
        val event = FakeDragEvent(second.id, Point(5, 5))

        assertFalse(dragAndDrop.update(event.event))
        dragAndDrop.drop(event.event)

        assertEquals(false, event.dropPossible)
        assertEquals(emptyList<String>(), moves)
    }

    // A name that does not fit is cut when the row is painted, and the row keeps its bounds, so the whole row is still the source
    // of the drag and the target of the drop, with the same halves.
    fun testARowWithALongNameThatIsCutIsAStillADragSourceAndADropTargetOverTheWholeRow() {
        val longName = "x".repeat(300)
        val longOne = TerminalEntry("t2", longName, TerminalState.RUNNING)
        val project = withThree.copy(terminals = listOf(first, longOne, third))
        val columns = columnsOn(MutableStateFlow(listOf(project)))
        layOut(columns, JBUI.scale(230))
        val block = columns.blocks[0]
        val row = block.rows[2]
        val shown = row.shownText().first()
        assertTrue("the name is cut: $shown", shown.endsWith("…") && shown.length < longName.length)
        assertEquals("the row has the width of its block", block.width, row.width)
        val top = block.y + row.y

        for (x in listOf(row.x + block.x, row.x + block.x + row.width / 2, row.x + block.x + row.width - 1)) {
            val carried = columns.dragAndDrop.startOf(Point(x, top + row.height / 2))!!.attachedObject as DraggedTerminal
            assertEquals(TerminalTarget(project.id, longOne.id), TerminalTarget(carried.projectId, carried.terminalId))
            val dragged = DraggedTerminal(project.id, first.id)
            assertEquals("upper half at $x", longOne.id, columns.terminalDropPositionAt(Point(x, top + 1), dragged)!!.beforeId)
            val lower = columns.terminalDropPositionAt(Point(x, top + row.height - 1), dragged)!!
            assertEquals("lower half at $x", third.id, lower.beforeId)
        }
    }

    // A project row with a long name: the drag starts on the name and not on the arrow, which stays at the right edge.
    fun testAProjectRowWithALongNameStartsADragOnTheRowAndNotOnTheArrow() {
        val project = withThree.copy(name = "p".repeat(300))
        val columns = columnsOn(MutableStateFlow(listOf(project)))
        layOut(columns, JBUI.scale(230))
        val block = columns.blocks[0]
        val header = block.header
        assertTrue("the name is cut", header.shownText().first().endsWith("…"))
        val y = block.y + header.y + header.height / 2
        val arrowX = block.x + header.arrowArea().first + arrowPlaceWidth() / 2

        val onName = columns.dragAndDrop.startOf(Point(block.x + header.textLeft() + 5, y))!!.attachedObject as DraggedProject
        assertEquals(project.id, onName.id)
        assertNull("the arrow starts no drag", columns.dragAndDrop.startOf(Point(arrowX, y)))
    }

    // Under the shortest-column placement a block can be the second of its column; its terminal rows are found and marked at their
    // places in the view, below the block above.
    fun testTheMarkerOfATerminalInTheSecondBlockOfAColumnStandsAtItsRowInTheView() {
        val projects = projectsWithTerminals(3, 0, 1)
        val columns = columnsOn(MutableStateFlow(projects))
        layOut(columns, 2 * JBUI.scale(230))
        val above = columns.blocks[1]
        val block = columns.blocks[2]
        assertEquals("the third block is in the column of the second", above.x, block.x)
        assertTrue("the third block is under the second", block.y >= above.y + above.height)
        val row = block.rows[1]
        val terminal = projects[2].terminals.single()
        val dragged = DraggedTerminal(projects[2].id, terminal.id)
        val top = block.y + row.y
        val thickness = JBUI.scale(DROP_LINE_THICKNESS)

        val upper = columns.terminalDropPositionAt(Point(block.x + 10, top + 1), dragged)!!
        val lower = columns.terminalDropPositionAt(Point(block.x + 10, top + row.height - 1), dragged)!!

        assertEquals(terminal.id, upper.beforeId)
        assertNull(lower.beforeId)
        assertEquals(top, upper.line.y + thickness / 2)
        assertEquals(top + row.height, lower.line.y + thickness / 2)
        assertEquals(block.x, upper.line.x)
        assertEquals(block.width, upper.line.width)
        val ofFirst = DraggedTerminal(projects[0].id, "q0-t1")
        val foreign = columns.terminalDropPositionAt(Point(block.x + 10, top + 1), ofFirst)
        assertNull("a terminal of the first block is not dropped there", foreign)
    }
}
