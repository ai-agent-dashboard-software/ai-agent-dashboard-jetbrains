package tools.automatis.aiagentdashboard

import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import javax.swing.JViewport
import javax.swing.SwingUtilities

/**
 * Where a dragged project goes in the stacked columns, and which rows start a drag. The tests lay the component out and call
 * the handlers; they never paint it and never press the mouse.
 */
internal class AiAgentDashboardColumnsDropTest : ColumnsTestCase() {
    private fun projectOf(
        name: String,
        terminals: Int,
        hidden: Boolean = false,
    ) = ProjectEntry(
        "/work/$name",
        name,
        "/work/$name",
        terminals = (1..terminals).map { TerminalEntry("$name-$it", "bash", TerminalState.RUNNING) },
        hidden = hidden,
    )

    // The blocks have different heights: one row more than the terminals.
    private val p1 = projectOf("p1", 3)
    private val p2 = projectOf("p2", 0)
    private val p3 = projectOf("p3", 1)
    private val p4 = projectOf("p4", 2)
    private val p5 = projectOf("p5", 0)
    private val hidden = projectOf("hidden", 0, hidden = true)
    private val everyKind = listOf(p1, p2, p3, p4, p5, hidden)
    private val thickness get() = JBUI.scale(DROP_LINE_THICKNESS)

    private fun laidOut(
        entries: List<ProjectEntry>,
        columnCount: Int,
        width: Int = columnCount * JBUI.scale(230),
    ): AiAgentDashboardColumns {
        val columns = columnsOn(MutableStateFlow(entries))
        layOut(columns, width)
        return columns
    }

    private fun blockOf(
        columns: AiAgentDashboardColumns,
        project: ProjectEntry,
    ) = columns.blocks.first { it.key == project.id }

    private fun leftHalfOf(block: ProjectBlock) = Point(block.x + block.width / 4, block.y + block.height / 2)

    private fun rightHalfOf(block: ProjectBlock) = Point(block.x + block.width * 3 / 4, block.y + block.height / 2)

    private fun positionAt(
        columns: AiAgentDashboardColumns,
        point: Point,
    ): DropPosition {
        val position = columns.projectDropPositionAt(point)
        assertNotNull("the project can be dropped at $point", position)
        return position!!
    }

    private fun assertLineAtLeftEdgeOf(
        block: ProjectBlock,
        position: DropPosition,
    ) = assertLine(block, block.x, position)

    private fun assertLineAtRightEdgeOf(
        block: ProjectBlock,
        position: DropPosition,
    ) = assertLine(block, block.x + block.width, position)

    private fun assertLine(
        block: ProjectBlock,
        centerX: Int,
        position: DropPosition,
    ) {
        assertEquals(thickness, position.line.width)
        assertEquals(centerX, position.line.x + thickness / 2)
        assertEquals(block.y, position.line.y)
        assertEquals(block.height, position.line.height)
    }

    // Each block is in the shortest column at its turn, below the block that stands there, and the leftmost column wins a tie.
    fun testTheLeftHalfOfEveryBlockGoesBeforeItAndTheRightHalfBeforeTheNextProjectWithSeveralColumns() {
        for (columnCount in 2..4) {
            val columns = laidOut(everyKind, columnCount)
            val shown = listOf(p1, p2, p3, p4, p5)

            shown.forEachIndexed { index, project ->
                val block = blockOf(columns, project)
                assertEquals(
                    "$columnCount columns, left half of ${project.name}",
                    project.id,
                    positionAt(columns, leftHalfOf(block)).beforeId,
                )
                assertEquals(
                    "$columnCount columns, right half of ${project.name}",
                    shown.getOrNull(index + 1)?.id,
                    positionAt(columns, rightHalfOf(block)).beforeId,
                )
            }
        }
    }

    fun testTheTargetIsTheBlockUnderThePointerInItsColumnAndNotTheBlockAbove() {
        val columns = laidOut(everyKind, 3)
        val (b1, b2, b3, b4, b5) = listOf(p1, p2, p3, p4, p5).map { blockOf(columns, it) }

        // The heights are 4, 1, 2, 3 and 1 rows: p1, p2 and p3 take the columns, p4 goes to the shortest one, which is that of p2
        // (1 row), and p5 to the one that is then the shortest, which is that of p3 (2 rows).
        val columnsOfBlocks = listOf(b1, b2, b3, b4, b5).map { it.x }
        assertEquals("the blocks are in the shortest columns", listOf(b1.x, b2.x, b3.x, b2.x, b3.x), columnsOfBlocks)
        assertTrue("p4 is under p2", b4.y >= b2.y + b2.height)
        assertTrue("p5 is under p3", b5.y >= b3.y + b3.height)
        assertTrue("the blocks have different heights", setOf(b1.height, b2.height, b3.height, b4.height).size > 1)
        assertEquals(p4.id, positionAt(columns, leftHalfOf(b4)).beforeId)
        assertEquals(p5.id, positionAt(columns, leftHalfOf(b5)).beforeId)
        assertEquals(p2.id, positionAt(columns, leftHalfOf(b2)).beforeId)
    }

    fun testTheLineIsAtTheLeftOrTheRightEdgeOfTheTargetAsTallAsTheBlock() {
        val columns = laidOut(everyKind, 3)
        val b4 = blockOf(columns, p4)

        assertLineAtLeftEdgeOf(b4, positionAt(columns, leftHalfOf(b4)))
        assertLineAtRightEdgeOf(b4, positionAt(columns, rightHalfOf(b4)))
    }

    private fun assertAfterTheLastProject(
        columns: AiAgentDashboardColumns,
        point: Point,
    ) {
        val position = positionAt(columns, point)
        assertNull("at $point", position.beforeId)
        assertLineAtRightEdgeOf(blockOf(columns, p5), position)
    }

    // The columns are p1 | p2 and p4 | p3, p5 and the Hidden block.
    fun testAPointInTheBlankAreaBelowAColumnIsThePlaceAfterTheLastProjectAndNotTheBlockAbove() {
        val columns = laidOut(everyKind, 3)
        val b1 = blockOf(columns, p1)
        val b4 = blockOf(columns, p4)
        assertEquals("p1 is alone in its column", listOf(b1), columns.blocks.filter { it.x == b1.x })
        assertEquals("p4 is the last block of its column", p4.id, columns.blocks.last { it.x == b4.x }.key)
        val below = { block: ProjectBlock, x: Int -> Point(x, block.y + block.height + JBUI.scale(40)) }

        assertAfterTheLastProject(columns, below(b1, b1.x + 5))
        assertAfterTheLastProject(columns, below(b1, b1.x + b1.width - 5))
        assertAfterTheLastProject(columns, below(b4, b4.x + 5))
        assertAfterTheLastProject(columns, below(b4, b4.x + b4.width - 5))
    }

    fun testTheBoundsOfABlockAreInsideAndTheNextPixelOutsideOnEverySide() {
        val columns = laidOut(everyKind, 3)
        val b1 = blockOf(columns, p1)
        val inside = { x: Int, y: Int -> positionAt(columns, Point(x, y)).beforeId }

        assertEquals("the left edge", p1.id, inside(b1.x, b1.y))
        assertEquals("the right edge", p2.id, inside(b1.x + b1.width - 1, b1.y + b1.height - 1))
        assertEquals("the last pixel of the bottom edge", p1.id, inside(b1.x, b1.y + b1.height - 1))
        assertAfterTheLastProject(columns, Point(b1.x + 2, b1.y + b1.height))
        assertAfterTheLastProject(columns, Point(b1.x + 2, b1.y - 1))
        assertAfterTheLastProject(columns, Point(b1.x - 1, b1.y + 2))
        assertAfterTheLastProject(columns, Point(b1.x + b1.width, b1.y + 2))
    }

    fun testTheGapBetweenTwoStackedBlocksBelongsToTheBlockAboveItAndTheNextBlockStartsAtItsTop() {
        val columns = laidOut(everyKind, 3)
        val b2 = blockOf(columns, p2)
        val b4 = blockOf(columns, p4)
        val bottom = b2.y + b2.height
        assertTrue("the blocks have a gap", b4.y > bottom)
        val left = { y: Int -> positionAt(columns, Point(b2.x + 5, y)) }
        val right = { y: Int -> positionAt(columns, Point(b2.x + b2.width - 5, y)) }

        for (y in listOf(bottom - 1, bottom, b4.y - 1)) {
            assertEquals("left half at $y", p2.id, left(y).beforeId)
            assertLineAtLeftEdgeOf(b2, left(y))
            assertEquals("right half at $y", p3.id, right(y).beforeId)
            assertLineAtRightEdgeOf(b2, right(y))
        }
        assertEquals(p4.id, left(b4.y).beforeId)
        assertEquals(p5.id, right(b4.y).beforeId)
    }

    fun testAPointAboveTheFirstBlockOfAColumnIsThePlaceAfterTheLastProject() {
        val columns = laidOut(everyKind, 3)

        assertAfterTheLastProject(columns, Point(blockOf(columns, p2).x + 5, 0))
    }

    fun testAPointInTheSpaceBetweenTwoColumnsIsThePlaceAfterTheLastProject() {
        val columns = laidOut(everyKind, 3)
        val b1 = blockOf(columns, p1)
        val b2 = blockOf(columns, p2)

        assertAfterTheLastProject(columns, Point(b1.x + b1.width + 1, b1.y + 2))
        assertAfterTheLastProject(columns, Point(b2.x - 1, b2.y + 2))
    }

    // [columnCount] columns of the blocks, in a viewport of the given height that shows the view from [scroll] down. The view is at least
    // as high as the viewport needs to show that position: the heights of the blocks grow with the UI scale, and a view of a fixed height
    // would stop the scrolling above the position at a large scale.
    private fun scrolledColumns(
        viewportHeight: Int,
        columnCount: Int = 2,
        scroll: (AiAgentDashboardColumns) -> Int,
    ): AiAgentDashboardColumns {
        val columns = columnsOn(MutableStateFlow(everyKind))
        val viewport = JViewport()
        viewport.view = columns
        viewport.size = Dimension(columnCount * JBUI.scale(230), viewportHeight)
        layOut(columns, columnCount * JBUI.scale(230))
        val position = scroll(columns)
        columns.size = Dimension(columns.width, maxOf(columns.height, position + viewportHeight))
        viewport.viewPosition = Point(0, position)
        return columns
    }

    private fun assertInside(
        visible: Rectangle,
        line: Rectangle,
    ) = assertTrue("$line is inside $visible", visible.contains(line))

    // The cue of a block that is out of view: horizontal, along an edge of the visible part, across the width of the block.
    private fun assertCue(
        visible: Rectangle,
        block: ProjectBlock,
        line: Rectangle,
        atTop: Boolean,
        right: Boolean,
    ) {
        assertEquals(thickness, line.height)
        assertEquals(if (right) block.x + block.width / 2 else block.x, line.x)
        assertEquals(if (right) block.width - block.width / 2 else block.width / 2, line.width)
        assertEquals(if (atTop) visible.y else visible.y + visible.height - thickness, line.y)
        assertInside(visible, line)
    }

    fun testTheLineAfterTheLastProjectIsACueAlongTheBottomEdgeOfTheVisiblePartWhenTheLastBlockIsBelowIt() {
        val columns = scrolledColumns(JBUI.scale(100)) { 0 }
        val last = blockOf(columns, p5)
        val visible = columns.visibleRect
        assertTrue("the last block is below the visible part", last.y >= visible.y + visible.height)

        val position = positionAt(columns, Point(2, visible.y + 5))

        assertNull(position.beforeId)
        assertCue(visible, last, position.line, atTop = false, right = true)
    }

    fun testTheLineAfterTheLastProjectIsACueAlongTheTopEdgeOfTheVisiblePartWhenTheLastBlockIsAboveIt() {
        val columns = scrolledColumns(JBUI.scale(100)) { blockOf(it, p5).let { block -> block.y + block.height + JBUI.scale(20) } }
        val last = blockOf(columns, p5)
        val visible = columns.visibleRect
        assertTrue("the last block is above the visible part", last.y + last.height <= visible.y)

        val position = positionAt(columns, Point(2, visible.y + 5))

        assertNull(position.beforeId)
        assertCue(visible, last, position.line, atTop = true, right = true)
    }

    fun testTheLineAfterTheLastProjectIsTheEdgeOfTheLastBlockCutToTheVisiblePartWhenTheBlockIsPartlyVisible() {
        val columns = scrolledColumns(JBUI.scale(100)) { blockOf(it, p5).let { block -> block.y + block.height / 2 } }
        val last = blockOf(columns, p5)
        val visible = columns.visibleRect
        assertTrue("the last block is partly visible", last.y < visible.y && last.y + last.height > visible.y)

        val position = positionAt(columns, Point(2, visible.y + visible.height - 5))

        assertNull(position.beforeId)
        assertEquals(thickness, position.line.width)
        assertEquals(last.x + last.width, position.line.x + thickness / 2)
        assertEquals(visible.y, position.line.y)
        assertEquals(last.y + last.height - visible.y, position.line.height)
        assertInside(visible, position.line)
    }

    // Whatever the scroll position and the pointer, two places with different destinations never show the same rectangle, in a
    // viewport of a normal height and of two and three pixels. A viewport of one pixel cannot keep them apart: its top edge and its
    // bottom edge are the same row, and a place above and a place below can both be wanted there.
    fun testNoTwoPlacesWithDifferentDestinationsShowTheSameMarkerAtAnyScrollPositionOfTheColumns() {
        for (columnCount in 1..2) {
            for (shownHeight in listOf(JBUI.scale(60), 2, 3)) {
                val total = scrolledColumns(shownHeight, columnCount) { 0 }.height
                for (scroll in 0..total step if (shownHeight > 3) 3 else 1) {
                    val columns = scrolledColumns(shownHeight, columnCount) { scroll }
                    val visible = columns.visibleRect
                    val destinations = mutableMapOf<Rectangle, String?>()
                    val xs = columns.blocks.flatMap { listOf(it.x + 1, it.x + it.width - 2) } + listOf(2, columns.width - 2)
                    for (x in xs) {
                        for (y in visible.y until visible.y + visible.height step if (shownHeight > 3) 2 else 1) {
                            val position = columns.projectDropPositionAt(Point(x, y)) ?: continue
                            val known = destinations.getOrPut(position.line) { position.beforeId }
                            assertEquals(
                                "$columnCount columns, height $shownHeight, scroll $scroll, ${position.line}",
                                known,
                                position.beforeId,
                            )
                        }
                    }
                }
            }
        }
    }

    // The first block fills the viewport, and the last block is below it. Dragging the first project, a place that changes
    // nothing (before the second project) and the place after the last project are different places and must not look alike.
    fun testAPlaceThatChangesNothingAndTheAppendPlaceShowDifferentMarkersWhenTheFirstBlockFillsTheViewport() {
        val columns = scrolledColumns(JBUI.scale(40)) { blockOf(it, p1).y + JBUI.scale(30) }
        val first = blockOf(columns, p1)
        val last = blockOf(columns, p5)
        val visible = columns.visibleRect
        assertTrue("the first block fills the viewport", first.y < visible.y && first.y + first.height > visible.y + visible.height)
        assertTrue("the last block is below the viewport", last.y >= visible.y + visible.height)

        val inPlace = positionAt(columns, Point(first.x + first.width - 5, visible.y + 5))
        val append = positionAt(columns, Point(2, visible.y + 5))

        assertEquals(p2.id, inPlace.beforeId)
        assertEquals(thickness, inPlace.line.width)
        assertEquals(first.x + first.width, inPlace.line.x + thickness / 2)
        assertEquals(visible.height, inPlace.line.height)
        assertNull(append.beforeId)
        assertCue(visible, last, append.line, atTop = false, right = true)
        assertTrue("a vertical and a horizontal line", inPlace.line.height > inPlace.line.width && append.line.width > append.line.height)
        assertFalse(inPlace.line == append.line)
    }

    fun testTheLineAtTheEdgeOfABlockThatIsTallerThanTheVisiblePartIsCutToIt() {
        val columns = scrolledColumns(JBUI.scale(40)) { blockOf(it, p1).y + JBUI.scale(30) }
        val first = blockOf(columns, p1)
        val visible = columns.visibleRect
        assertTrue("the block is taller than the visible part", first.y < visible.y && first.y + first.height > visible.y + visible.height)

        val position = positionAt(columns, Point(first.x + 5, visible.y + 5))

        assertEquals(p1.id, position.beforeId)
        assertEquals(visible.y, position.line.y)
        assertEquals(visible.height, position.line.height)
        assertInside(visible, position.line)
    }

    fun testAViewThatIsNotLaidOutOffersNoPlaceBecauseNothingOfItIsVisible() {
        val columns = columnsOn(MutableStateFlow(everyKind))

        assertNull(columns.projectDropPositionAt(Point(0, 0)))
        assertNull(columns.projectDropPositionAt(Point(20, 20)))
    }

    fun testAPointOutsideTheViewIsThePlaceAfterTheLastProjectWhateverItsCoordinates() {
        val columns = laidOut(everyKind, 3)

        for (point in listOf(Point(-5, -5), Point(-5, 100), Point(100, -5), Point(columns.width + 50, columns.height + 50))) {
            assertAfterTheLastProject(columns, point)
        }
    }

    fun testAViewportOfOnePixelStillShowsTheMarkerInsideIt() {
        val columns = scrolledColumns(1) { blockOf(it, p2).y + 1 }
        val block = blockOf(columns, p2)
        val visible = columns.visibleRect
        assertEquals(1, visible.height)

        val position = positionAt(columns, Point(block.x + 5, visible.y))

        assertEquals(p2.id, position.beforeId)
        assertEquals(1, position.line.height)
        assertInside(visible, position.line)
    }

    fun testTheHiddenBlockIsNeverATargetAndAPointOverItOrBelowItIsThePlaceAfterTheLastProject() {
        val columns = laidOut(everyKind, 3)
        val hiddenBlock = columns.blocks.last()
        val last = blockOf(columns, p5)
        assertEquals(HiddenGroup, hiddenBlock.key)
        assertTrue("the Hidden block is under p3", hiddenBlock.y >= blockOf(columns, p3).y + blockOf(columns, p3).height)

        for (point in listOf(
            leftHalfOf(hiddenBlock),
            rightHalfOf(hiddenBlock),
            Point(hiddenBlock.x + 5, hiddenBlock.y + hiddenBlock.height + JBUI.scale(40)),
        )) {
            val position = positionAt(columns, point)
            assertNull("at $point", position.beforeId)
            assertLineAtRightEdgeOf(last, position)
        }
    }

    fun testTheHiddenBlockIsAlsoNotATargetWhenItStandsAloneInAColumn() {
        val columns = laidOut(listOf(p1, p2, hidden), 3)
        val hiddenBlock = columns.blocks.last()

        assertNull(positionAt(columns, leftHalfOf(hiddenBlock)).beforeId)
        assertNull(positionAt(columns, rightHalfOf(hiddenBlock)).beforeId)
    }

    fun testAPointInTheEmptyPartOfTheViewIsThePlaceAfterTheLastProject() {
        // Two blocks in a wide view: the columns are not wider than the maximum, and the rest stays empty at the right.
        val columns = laidOut(listOf(p1, p2), 2, width = JBUI.scale(1400))
        val last = blockOf(columns, p2)

        val position = positionAt(columns, Point(JBUI.scale(1300), last.y + 2))

        assertNull(position.beforeId)
        assertLineAtRightEdgeOf(last, position)
    }

    fun testACollapsedBlockIsOneRowAndStillATargetAndTheBlocksBelowItMoveUp() {
        val columns = laidOut(everyKind, 3)
        val heightBefore = blockOf(columns, p1).height
        val yBefore = blockOf(columns, p5).y

        model.setProjectCollapsed(p1.id, true)
        settle()
        layOut(columns, 3 * JBUI.scale(230))

        // p1 is now as short as p2, so p4 goes to the leftmost of the two shortest columns, under p1, and p5 takes its place
        // in the column of p2, higher than where it stood.
        val b1 = blockOf(columns, p1)
        val b4 = blockOf(columns, p4)
        assertTrue("p1 is shorter", b1.height < heightBefore)
        assertEquals("p4 is under p1", b1.x, b4.x)
        assertTrue("p4 is under p1", b4.y >= b1.y + b1.height)
        assertTrue("p5 moved up", blockOf(columns, p5).y < yBefore)
        assertEquals(p1.id, positionAt(columns, leftHalfOf(b1)).beforeId)
        assertLineAtLeftEdgeOf(b1, positionAt(columns, leftHalfOf(b1)))
        assertEquals(p4.id, positionAt(columns, leftHalfOf(b4)).beforeId)
        assertEquals(p5.id, positionAt(columns, rightHalfOf(b4)).beforeId)
    }

    fun testNothingIsDroppedWhenNoProjectIsShown() {
        assertNull(laidOut(emptyList(), 3).projectDropPositionAt(Point(10, 5)))
        assertNull(laidOut(listOf(hidden), 3).projectDropPositionAt(Point(10, 5)))
    }

    private fun headerCenter(
        columns: AiAgentDashboardColumns,
        project: ProjectEntry,
    ): Point = centerOf(columns, blockOf(columns, project).header)

    fun testADragStartsOnTheProjectRowOfAProjectThatIsNotHiddenOnATerminalRowAndNowhereElse() {
        model.setHiddenGroupExpanded(true)
        val columns = laidOut(listOf(p1, p2, hidden), 3)
        val start = columns.dragAndDrop::startOf
        val hiddenBlock = columns.blocks.last()

        assertEquals(p1.id, (start(headerCenter(columns, p1))!!.attachedObject as DraggedProject).id)
        assertEquals(p2.id, (start(headerCenter(columns, p2))!!.attachedObject as DraggedProject).id)
        val terminal = blockOf(columns, p1).rows[1]
        val carried = start(centerOf(columns, terminal))!!.attachedObject as DraggedTerminal
        assertEquals(
            "a terminal row carries its terminal",
            TerminalTarget(p1.id, (terminal.item as TerminalEntry).id),
            TerminalTarget(carried.projectId, carried.terminalId),
        )
        assertNull("the Hidden group is not dragged", start(centerOf(columns, hiddenBlock.header)))
        assertNull("a hidden project is not dragged", start(centerOf(columns, hiddenBlock.rows[1])))
        assertNull("the empty part of the view starts no drag", start(Point(columns.width - 1, columns.height - 1)))
    }

    fun testTheArrowOfAProjectRowStartsNoDrag() {
        val columns = laidOut(listOf(p1), 2)
        val header = blockOf(columns, p1).header
        val onArrow =
            SwingUtilities.convertPoint(
                header,
                header.width - header.ipad.right + arrowPlaceWidth() / 2,
                header.height / 2,
                columns,
            )

        assertNull(columns.dragAndDrop.startOf(onArrow))
        assertNotNull(columns.dragAndDrop.startOf(headerCenter(columns, p1)))
    }

    // The click listener is the one that navigates and toggles, by the arrow only.
    fun testADragThatStartsOnAProjectRowNeitherTogglesItNorNavigatesAndTheClicksStillWork() {
        val columns = laidOut(listOf(p1, p2), 2)
        val name = headerCenter(columns, p1)
        val gesture = columns.pointer.gestureListener
        val click = columns.pointer.clickListener

        gesture.mousePressed(pressed(columns, name))
        gesture.mouseDragged(dragged(columns, Point(name.x + 40, name.y + 40)))
        gesture.mouseDragged(dragged(columns, name))
        click.onClick(released(columns, name), 1)

        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)

        gesture.mousePressed(pressed(columns, name))
        click.onClick(released(columns, name), 1)
        gesture.mousePressed(pressed(columns, name))
        click.onClick(released(columns, name), 2)
        assertEquals(listOf(p1.id to p1.terminals.first().id, p1.id to p1.terminals.first().id), navigated)
        assertEquals("a double click on the name toggles nothing", emptySet<String>(), model.collapsedProjects.value)
        assertEquals("a click is not a drop", emptyList<Pair<String, String?>>(), moved)

        val header = blockOf(columns, p1).header
        val arrow =
            SwingUtilities.convertPoint(
                header,
                header.width - header.ipad.right + arrowPlaceWidth() / 2,
                header.height / 2,
                columns,
            )
        gesture.mousePressed(pressed(columns, arrow))
        click.onClick(released(columns, arrow), 1)
        assertEquals(setOf(p1.id), model.collapsedProjects.value)
    }

    private fun arrowOf(
        columns: AiAgentDashboardColumns,
        project: ProjectEntry,
    ): Point {
        val header = blockOf(columns, project).header
        return SwingUtilities.convertPoint(header, header.width - header.ipad.right + arrowPlaceWidth() / 2, header.height / 2, columns)
    }

    fun testEveryClickOfAQuickSeriesOnTheArrowStillTogglesWithTheDragAndDropInstalled() {
        val columns = laidOut(listOf(p1, p2), 2)
        val arrow = arrowOf(columns, p1)

        for (clickCount in 1..3) {
            columns.pointer.gestureListener.mousePressed(pressed(columns, arrow))
            columns.pointer.pressAndRelease(released(columns, arrow), clickCount)
            val collapsed = clickCount % 2 == 1
            assertEquals(if (collapsed) setOf(p1.id) else emptySet<String>(), model.collapsedProjects.value)
        }
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<Pair<String, String?>>(), moved)
    }

    fun testADragThatStartsOnTheArrowTogglesNothingAndReordersNothing() {
        val columns = laidOut(listOf(p1, p2), 2)
        val arrow = arrowOf(columns, p1)

        assertNull("the arrow is not a drag source", columns.dragAndDrop.startOf(arrow))
        columns.pointer.gestureListener.mousePressed(pressed(columns, arrow))
        columns.pointer.gestureListener.mouseDragged(dragged(columns, Point(arrow.x + 40, arrow.y + 40)))
        columns.pointer.gestureListener.mouseDragged(dragged(columns, arrow))
        columns.pointer.clickListener.onClick(released(columns, arrow), 1)

        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        assertEquals(emptyList<Pair<String, String?>>(), moved)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
    }

    // ---- One column: a list of the blocks. The place is the nearest boundary between two blocks by the vertical position of the
    // pointer, and the line is horizontal, in the middle of the gap between the two blocks.

    private val gapHalf get() = JBUI.scale(10) / 2

    private fun inOneColumn(entries: List<ProjectEntry> = everyKind): AiAgentDashboardColumns =
        laidOut(entries, 1).also { columns ->
            assertEquals(
                "one column",
                1,
                columns.blocks
                    .map { it.x }
                    .distinct()
                    .size,
            )
        }

    // The line of the place before [block], or after it when it is the last one: a horizontal line across the block, centred on the
    // middle of the gap above the block, or below the last block.
    private fun assertLineBefore(
        block: ProjectBlock,
        position: DropPosition,
    ) = assertHorizontalLine(block, block.y - gapHalf, position)

    private fun assertLineAfter(
        block: ProjectBlock,
        position: DropPosition,
    ) = assertHorizontalLine(block, block.y + block.height + gapHalf, position)

    private fun assertHorizontalLine(
        block: ProjectBlock,
        centerY: Int,
        position: DropPosition,
    ) {
        assertEquals(thickness, position.line.height)
        assertEquals(centerY, position.line.y + thickness / 2)
        assertEquals(block.x, position.line.x)
        assertEquals(block.width, position.line.width)
    }

    fun testInOneColumnAProjectGoesBeforeTheBlockWhoseTopBoundaryIsNearestToTheVerticalPositionWhateverTheHorizontalPosition() {
        val columns = inOneColumn()
        val shown = listOf(p1, p2, p3, p4, p5)

        shown.forEachIndexed { index, project ->
            val block = blockOf(columns, project)
            val next = shown.getOrNull(index + 1)?.id
            for (x in listOf(block.x, block.x + block.width / 2, block.x + block.width - 1, 0, columns.width + 40)) {
                assertEquals("the top of ${project.name} at x $x", project.id, positionAt(columns, Point(x, block.y)).beforeId)
                assertEquals(
                    "the bottom of ${project.name} at x $x",
                    next,
                    positionAt(columns, Point(x, block.y + block.height - 1)).beforeId,
                )
            }
        }
    }

    // The middle of a gap that has an odd number of pixels is half a pixel: the places are compared with that exact middle, and only
    // the line that is drawn is rounded. At every pointer position the place is the one that an exact comparison gives, for gaps and
    // block heights of both parities.
    fun testInOneColumnTheNearestBoundaryIsFoundWithTheExactMiddleOfAnOddGap() {
        var oddGaps = 0
        for (user in listOf(1f, 1.1f, 1.3f, 1.5f, 1.7f)) {
            withScales(user = user) {
                val gap = JBUI.scale(10)
                if (gap % 2 != 0) oddGaps++
                val columns = inOneColumn()
                val projects = listOf(p1, p2, p3, p4, p5)
                val blocks = projects.map { blockOf(columns, it) }
                // The boundaries, doubled so that the half pixel stays exact: before each block, and after the last one.
                val boundaries = blocks.map { 2 * it.y - gap } + (2 * (blocks.last().y + blocks.last().height) + gap)
                val ids = projects.map { it.id } + null
                for (y in -5..columns.height + 5) {
                    var best = 0
                    for (index in boundaries.indices) {
                        if (Math.abs(boundaries[index] - 2 * y) < Math.abs(boundaries[best] - 2 * y)) best = index
                    }
                    assertEquals("scale $user, gap $gap, y $y", ids[best], positionAt(columns, Point(blocks[0].x, y)).beforeId)
                }
            }
        }
        assertTrue("the test meets an odd gap", oddGaps > 0)
    }

    fun testInOneColumnTheBoundaryThatIsNearerWinsAndTheUpperOneWinsATie() {
        val columns = inOneColumn()
        val b3 = blockOf(columns, p3)
        val upper = b3.y - gapHalf
        val lower = b3.y + b3.height + gapHalf
        val middle = (upper + lower) / 2

        assertEquals(p3.id, positionAt(columns, Point(b3.x, middle - 1)).beforeId)
        assertEquals(p4.id, positionAt(columns, Point(b3.x, middle + 1)).beforeId)
        // A tie goes to the upper boundary, so a block of an even height has no point that two places share.
        if ((lower - upper) % 2 == 0) assertEquals(p3.id, positionAt(columns, Point(b3.x, middle)).beforeId)
    }

    fun testInOneColumnTheLineIsAThinHorizontalLineAcrossTheBlocksInTheMiddleOfTheGapAndTheLastPlaceIsBelowTheLastProject() {
        val columns = inOneColumn()

        for (project in listOf(p1, p2, p3, p4, p5)) {
            val block = blockOf(columns, project)
            assertLineBefore(block, positionAt(columns, Point(block.x + 5, block.y)))
        }
        val last = blockOf(columns, p5)
        val after = positionAt(columns, Point(last.x + 5, last.y + last.height - 1))
        assertNull(after.beforeId)
        assertLineAfter(last, after)
    }

    fun testInOneColumnAPointAboveAllTheBlocksIsBeforeTheFirstProjectAndAPointFarBelowIsAfterTheLast() {
        val columns = inOneColumn()

        for (point in listOf(Point(-50, -50), Point(5, 0), Point(columns.width + 50, -1))) {
            assertEquals("at $point", p1.id, positionAt(columns, point).beforeId)
        }
        for (point in listOf(Point(5000, 5000), Point(5, columns.height + 100), Point(-5, 99999))) {
            val position = positionAt(columns, point)
            assertNull("at $point", position.beforeId)
            assertLineAfter(blockOf(columns, p5), position)
        }
    }

    fun testInOneColumnTheHiddenBlockIsNeverATargetAndAPointOnItOrBelowItIsAfterTheLastProject() {
        model.setHiddenGroupExpanded(true)
        val columns = inOneColumn(listOf(p1, p2, projectOf("p6", 1, hidden = true), hidden))
        val hiddenBlock = columns.blocks.last()
        assertEquals(HiddenGroup, hiddenBlock.key)
        assertEquals(2, hiddenBlock.rows.size - 1)
        val last = blockOf(columns, p2)

        for (point in listOf(
            Point(hiddenBlock.x + 5, hiddenBlock.y),
            Point(hiddenBlock.x + 5, hiddenBlock.y + hiddenBlock.height / 2),
            Point(hiddenBlock.x + 5, hiddenBlock.y + hiddenBlock.height + JBUI.scale(40)),
        )) {
            val position = positionAt(columns, point)
            assertNull("at $point", position.beforeId)
            assertLineAfter(last, position)
        }
    }

    fun testInOneColumnWithOneProjectTheLinesAreBeforeItAndAfterIt() {
        val columns = inOneColumn(listOf(p1))
        val block = blockOf(columns, p1)

        val before = positionAt(columns, Point(block.x + 5, block.y))
        assertEquals(p1.id, before.beforeId)
        assertLineBefore(block, before)
        val after = positionAt(columns, Point(block.x + 5, block.y + block.height - 1))
        assertNull(after.beforeId)
        assertLineAfter(block, after)
    }

    fun testInOneColumnACollapsedProjectIsOneBlockAndItsBoundariesAreStillThoseOfAProject() {
        model.setProjectCollapsed(p1.id, true)
        settle()
        val columns = inOneColumn()
        val b1 = blockOf(columns, p1)
        assertEquals(1, b1.rows.size)

        assertEquals(p1.id, positionAt(columns, Point(b1.x, b1.y)).beforeId)
        assertEquals(p2.id, positionAt(columns, Point(b1.x, b1.y + b1.height - 1)).beforeId)
        assertEquals(p2.id, positionAt(columns, Point(b1.x, blockOf(columns, p2).y)).beforeId)
    }

    fun testInOneColumnNothingIsDroppedWhenNoProjectIsShown() {
        assertNull(laidOut(emptyList(), 1).projectDropPositionAt(Point(10, 5)))
        assertNull(laidOut(listOf(hidden), 1).projectDropPositionAt(Point(10, 5)))
    }

    fun testTheRuleFollowsTheNumberOfColumnsOfTheLayoutAtEveryWidth() {
        val columns = laidOut(everyKind, 3)
        val inTheMiddle = { block: ProjectBlock -> Point(block.x + block.width * 3 / 4, block.y + block.height / 2) }

        // Three columns: the right half of the block is the place before the next project, and the line is vertical.
        val several = positionAt(columns, inTheMiddle(blockOf(columns, p3)))
        assertTrue("a vertical line", several.line.height > several.line.width)

        // The view gets narrower: one column, and the same pointer on the same block is a place by its vertical position.
        layOut(columns, JBUI.scale(230))
        val one = positionAt(columns, inTheMiddle(blockOf(columns, p3)))
        assertTrue("a horizontal line", one.line.width > one.line.height)

        layOut(columns, 3 * JBUI.scale(230))
        assertTrue("a vertical line again", positionAt(columns, inTheMiddle(blockOf(columns, p3))).line.height > thickness)
    }

    // The line of a place that is out of the visible part stands along the edge of it on that side, as for every place out of view.
    fun testInOneColumnTheLineOfABoundaryOutOfViewStandsAtTheEdgeOfTheVisiblePartOnThatSide() {
        val probe = inOneColumn()
        val b3 = blockOf(probe, p3)
        val shown = b3.height - 2 * thickness
        val columns = scrolledColumns(shown, columnCount = 1) { blockOf(it, p3).y + thickness }
        val block = blockOf(columns, p3)
        val visible = columns.visibleRect
        assertTrue(
            "the view shows only the inside of p3",
            visible.y > block.y - gapHalf && visible.y + visible.height < block.y + block.height + gapHalf,
        )

        val atTop = positionAt(columns, Point(block.x + 5, visible.y))
        assertEquals(p3.id, atTop.beforeId)
        assertEquals(thickness, atTop.line.height)
        assertEquals(visible.y, atTop.line.y)
        assertEquals(block.x, atTop.line.x)
        assertEquals(block.width, atTop.line.width)
        assertInside(visible, atTop.line)

        val atBottom = positionAt(columns, Point(block.x + 5, visible.y + visible.height - 1))
        assertEquals(p4.id, atBottom.beforeId)
        assertEquals(thickness, atBottom.line.height)
        assertEquals(visible.y + visible.height, atBottom.line.y + atBottom.line.height)
        assertInside(visible, atBottom.line)
    }

    fun testInOneColumnThePlaceAfterTheLastProjectIsACueAlongTheTopEdgeWhileTheViewShowsTheHiddenBlock() {
        val columns = scrolledColumns(JBUI.scale(20), columnCount = 1) { it.blocks.last().y + 1 }
        val last = blockOf(columns, p5)
        val visible = columns.visibleRect
        assertTrue("the last project is above the visible part", last.y + last.height + gapHalf <= visible.y)

        val position = positionAt(columns, Point(5, visible.y + 5))

        assertNull(position.beforeId)
        assertEquals(thickness, position.line.height)
        assertEquals(visible.y, position.line.y)
        assertInside(visible, position.line)
    }

    // A viewport of two pixels inside a block: the boundary above and the boundary below are both out of view, and the pointer is
    // halfway between them. The two cues are two different rows.
    fun testInOneColumnAViewportOfTwoPixelsAcrossTheMiddleOfABlockShowsTwoDifferentCues() {
        val middle = blockOf(inOneColumn(), p3).let { it.y + it.height / 2 }
        val columns = scrolledColumns(2, columnCount = 1) { middle }
        val visible = columns.visibleRect
        assertEquals(2, visible.height)

        val first = positionAt(columns, Point(5, visible.y))
        val second = positionAt(columns, Point(5, visible.y + 1))

        assertEquals(p3.id, first.beforeId)
        assertEquals(p4.id, second.beforeId)
        assertEquals(visible.y, first.line.y)
        assertEquals(visible.y + 1, second.line.y)
        assertFalse("the cues share a pixel", first.line.intersects(second.line))
    }

    fun testInOneColumnAViewportOfOnePixelShowsTheMarkerInsideItAndAViewWithoutAVisiblePartOffersNoPlace() {
        val columns = scrolledColumns(1, columnCount = 1) { blockOf(it, p3).y + 2 }
        val visible = columns.visibleRect
        assertEquals(1, visible.height)

        val position = positionAt(columns, Point(5, visible.y))

        assertEquals(1, position.line.height)
        assertInside(visible, position.line)
        assertNull(columnsOn(MutableStateFlow(everyKind)).projectDropPositionAt(Point(5, 5)))
    }

    fun testInOneColumnTheLineOfAOnePixelWideBlockStaysInsideTheView() {
        val columns = laidOut(listOf(p1, p2), 1, width = JBUI.scale(10))
        val block = blockOf(columns, p1)
        assertEquals("the block is one pixel wide", 1, block.width)

        val position = positionAt(columns, Point(block.x, block.y + 1))

        assertEquals(p1.id, position.beforeId)
        assertInside(columns.visibleRect, position.line)
    }

    // One decision drives the marker that the drag shows, the place that the drop finds, and the result of the drop.
    fun testInOneColumnTheMarkerTheDropPlaceAndTheResultOfTheDropAreOneDecision() {
        val columns = inOneColumn()
        val b3 = blockOf(columns, p3)
        val b5 = blockOf(columns, p5)

        for ((point, beforeId) in listOf(
            Point(b3.x + 3, b3.y) to p3.id,
            Point(b3.x + b3.width - 3, b3.y + b3.height - 1) to p4.id,
            Point(2, b5.y + b5.height) to null,
            Point(columns.width + 30, columns.height + 30) to null,
        )) {
            val position = positionAt(columns, point)
            assertEquals(beforeId, position.beforeId)
            val over = FakeDragEvent(DraggedProject(p1.id), point)
            assertTrue(columns.dragAndDrop.update(over.event))
            assertEquals(position.line.location, over.highlighted!!.point.originalPoint)
            assertEquals(position.line.size, over.highlighted!!.dimension)

            moved.clear()
            columns.dragAndDrop.drop(FakeDragEvent(DraggedProject(p1.id), point).event)
            assertEquals("a drop at $point", listOf<Pair<String, String?>>(p1.id to beforeId), moved)
        }
    }
}
