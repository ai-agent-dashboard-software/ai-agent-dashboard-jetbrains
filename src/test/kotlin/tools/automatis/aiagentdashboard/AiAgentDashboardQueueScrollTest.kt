package tools.automatis.aiagentdashboard

import com.intellij.openapi.components.service
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.QueueSide
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.awt.Color
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.image.BufferedImage
import javax.swing.JViewport

/**
 * The projects and the Queue scroll on their own while the Queue has a column of its own: the Queue column stands still while the projects scroll, the rows
 * of a Queue that is taller than its card scroll in it, and each area has its own scroll bar. The tests put the view in the scroll pane of the panel,
 * lay it out and call the handlers; the painting goes to an image.
 */
internal class AiAgentDashboardQueueScrollTest : ColumnsTestCase() {
    override val queueAtStart: Boolean = true

    private val codex = Harness("codex", "Codex")
    private val minColumn = JBUI.scale(220)
    private val padding = JBUI.scale(12)
    private val inset = JBUI.scale(6)
    private val now = 10_000_000L

    private fun waiting(
        id: String,
        index: Int,
    ) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, codex, AgentState.YOUR_TURN, waitingSince = now - 60_000L * (index + 1))

    private fun idle(id: String) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, codex, AgentState.WORKING)

    // A project with [waits] terminals that wait for the user, and [others] that do not.
    private fun project(
        index: Int,
        waits: Int,
        others: Int,
    ) = ProjectEntry(
        "/work/s$index",
        "s$index",
        "/work/s$index",
        terminals = (0 until waits).map { waiting("s$index-w$it", index * 100 + it) } + (0 until others).map { idle("s$index-i$it") },
    )

    /** Six projects of ten rows with three waiting each: the Queue has 18 rows, and the projects fill the columns of 4 columns and a height of 300 many times. */
    private val tall = (0 until 6).map { project(it, waits = 3, others = 8) }

    /** Two projects of two rows: they fit, and so does a Queue of the two waiting terminals. */
    private val short = (0 until 2).map { project(it, waits = 1, others = 1) }

    /** Two projects of two rows, with the Queue of 20 rows. */
    private val shortWithLongQueue = (0 until 2).map { project(it, waits = 10, others = 0) }

    private class Scene(
        val columns: AiAgentDashboardColumns,
        val pane: ProjectsScrollPane,
    ) {
        val viewport: JViewport get() = pane.viewport
    }

    private fun layOutAll(container: Container) {
        container.doLayout()
        container.components.filterIsInstance<Container>().forEach(::layOutAll)
    }

    private fun resize(
        scene: Scene,
        width: Int,
        height: Int,
    ) {
        scene.pane.size = Dimension(width, height)
        // The layout of the pane, of the viewport and of the view, twice: the first pass can change the bar and with it the width of the view.
        repeat(2) { layOutAll(scene.pane) }
    }

    private fun sceneOn(
        flow: MutableStateFlow<List<ProjectEntry>>,
        side: QueueSide = QueueSide.LEFT,
        width: Int = 4 * minColumn,
        height: Int = 300,
    ): Scene {
        model.setQueueSide(side)
        settle()
        val columns = columnsOn(flow, clock = { now })
        val scene = Scene(columns, ProjectsScrollPane(columns))
        resize(scene, width, height)
        return scene
    }

    private fun sceneOn(
        entries: List<ProjectEntry>,
        side: QueueSide = QueueSide.LEFT,
        width: Int = 4 * minColumn,
        height: Int = 300,
    ) = sceneOn(MutableStateFlow(entries), side, width, height)

    private fun scrollProjects(
        scene: Scene,
        to: Int,
    ) {
        scene.viewport.viewPosition = Point(0, to)
    }

    private fun visibleTop(scene: Scene) = scene.viewport.viewPosition.y

    // What the user sees of the Queue column: the card and the rows, relative to the top of the visible part.
    private fun queueLook(scene: Scene): List<Any> {
        val columns = scene.columns
        val top = visibleTop(scene)
        val card = columns.queueCard()!!
        val queue = columns.queueBlock!!
        return listOf(
            Rectangle(card.x, card.y - top, card.width, card.height),
            Rectangle(queue.x, queue.y - top, queue.width, queue.height),
            queue.rows.map { it.bounds },
            columns.queueScrollOffset,
        )
    }

    private fun projectLook(columns: AiAgentDashboardColumns) =
        columns.blocks.drop(1).map {
            listOf(it.bounds, it.rows.map { row -> row.bounds })
        }

    private fun inQueueColumn(columns: AiAgentDashboardColumns): Point {
        val queue = columns.queueBlock!!
        return Point(queue.x + queue.width / 2, queue.y + queue.height / 2)
    }

    private fun inProjects(columns: AiAgentDashboardColumns): Point {
        val project = columns.blocks[1]
        return Point(project.x + project.width / 2, project.y + project.height / 2)
    }

    // ---- the Queue stands still while the projects scroll

    fun testTheQueueColumnStandsStillWhileTheProjectsScrollOnBothSides() {
        for (side in QueueSide.entries) {
            val scene = sceneOn(tall, side)
            val columns = scene.columns
            assertTrue("the projects scroll", columns.height - scene.viewport.height > 150)
            assertTrue(columns.queueHasOwnColumn())
            val before = queueLook(scene)

            for (position in listOf(40, 150, columns.height - scene.viewport.height)) {
                scrollProjects(scene, position)

                assertEquals("the Queue at $position on $side", before, queueLook(scene))
                assertEquals("the card is at the same place in the view", position + inset, columns.queueCard()!!.y)
            }
            scrollProjects(scene, 0)
            assertEquals(before, queueLook(scene))
        }
    }

    fun testTheCardFillsTheVisibleHeightWithTheInsetAtTheTopAndAtTheBottomWhateverTheContent() {
        for (side in QueueSide.entries) {
            for (entries in listOf(tall, short, shortWithLongQueue)) {
                val scene = sceneOn(entries, side)
                val card = scene.columns.queueCard()!!

                assertEquals("the top of $entries", visibleTop(scene) + inset, card.y)
                assertEquals("the height", scene.viewport.height - 2 * inset, card.height)
            }
        }
    }

    fun testTheCardAndTheQueueFollowAChangeOfTheHeightOfTheViewport() {
        val scene = sceneOn(tall)
        scrollProjects(scene, 60)

        resize(scene, 4 * minColumn, 500)

        assertEquals(scene.viewport.height - 2 * inset, scene.columns.queueCard()!!.height)
        assertEquals(visibleTop(scene) + scene.columns.insets.top, scene.columns.queueBlock!!.y)
    }

    fun testTheProjectsDoNotMoveWhileTheQueueScrolls() {
        val scene = sceneOn(tall)
        val columns = scene.columns
        scrollProjects(scene, 100)
        val projects = projectLook(columns)

        columns.scrollQueueTo(40)

        assertEquals(40, columns.queueScrollOffset)
        assertEquals(100, visibleTop(scene))
        assertEquals(projects, projectLook(columns))
    }

    // ---- the Queue scrolls on its own

    fun testAQueueThatIsTallerThanItsCardScrollsItsRowsInTheCardAndNothingElse() {
        val scene = sceneOn(shortWithLongQueue)
        val columns = scene.columns
        val queue = columns.queueBlock!!
        val rows = queue.rows.map { it.bounds }
        val card = columns.queueCard()!!

        assertTrue(columns.queueScrolls())
        assertTrue("the block is as high as the room in the card, not as its rows", queue.height < rows.last().let { it.y + it.height })
        assertEquals(rows.last().let { it.y + it.height } - queue.height, columns.queueScrollRange)

        columns.scrollQueueTo(50)

        assertEquals(rows.map { Rectangle(it.x, it.y - 50, it.width, it.height) }, queue.rows.map { it.bounds })
        assertEquals("the block stays", queue.y, columns.queueBlock!!.y)
        assertEquals("the card stays", card, columns.queueCard())
        assertEquals(0, visibleTop(scene))
    }

    fun testTheQueueScrollsToItsEndAndNoFurther() {
        val scene = sceneOn(shortWithLongQueue)
        val columns = scene.columns
        val queue = columns.queueBlock!!

        columns.scrollQueueTo(1_000_000)

        assertEquals(columns.queueScrollRange, columns.queueScrollOffset)
        assertEquals("the last row ends where the block ends", queue.height, queue.rows.last().let { it.y + it.height })
        columns.scrollQueueTo(-5)
        assertEquals(0, columns.queueScrollOffset)
        assertEquals(0, queue.rows[0].y)
    }

    fun testTheRowsOfTheQueueNeverPaintOutsideItsBlockWhichStandsInsideTheCard() {
        val scene = sceneOn(shortWithLongQueue)
        val columns = scene.columns
        columns.scrollQueueTo(37)
        val queue = columns.queueBlock!!
        val card = columns.queueCard()!!

        assertTrue(
            "the block is inside the card with room for the border",
            queue.y > card.y + 1 && queue.y + queue.height < card.y + card.height - 1,
        )
        assertTrue(queue.x > card.x && queue.x + queue.width < card.x + card.width)
        assertTrue("a row is cut at the top", queue.rows.any { it.y < 0 })
        assertEquals("the rows are children of the block, which clips them", queue.rows.size, queue.componentCount)
    }

    fun testALongQueueMakesTheProjectsNeitherScrollNorGrow() {
        // The height is of the rows, which the fonts of the system change: a project of eleven rows with room around it, and a Queue of twenty-one rows, which is taller.
        val scene = sceneOn(shortWithLongQueue, height = 16 * JBUI.CurrentTheme.Tree.rowHeight())

        assertTrue("the projects fit", scene.columns.preferredSize.height <= scene.viewport.height)
        assertFalse("no bar of the projects", scene.pane.verticalScrollBar.isVisible)
        assertTrue(scene.columns.queueScrolls())
    }

    // The same projects, with the terminals that wait or not: the Queue has 18 rows or none, and the height of the projects is the same.
    fun testTheScrollRangeOfTheProjectsDoesNotDependOnTheQueue() {
        val waiting = sceneOn(tall)
        val calm =
            sceneOn(
                tall.map { entry ->
                    entry.copy(terminals = entry.terminals.map { it.copy(agentState = AgentState.WORKING, waitingSince = null) })
                },
            )

        assertEquals(
            calm.columns.queueBlock!!
                .rows.size,
            1,
        )
        assertEquals(calm.columns.preferredSize.height, waiting.columns.preferredSize.height)
        assertEquals(calm.columns.height, waiting.columns.height)
    }

    fun testTheRangeOfTheQueueDoesNotDependOnTheProjects() {
        val fewRows = sceneOn(shortWithLongQueue)
        val manyRows = sceneOn(shortWithLongQueue + (2 until 8).map { project(it, waits = 0, others = 9) })

        assertEquals(fewRows.columns.queueScrollRange, manyRows.columns.queueScrollRange)
        assertTrue(manyRows.columns.height > fewRows.columns.height)
    }

    // ---- the offset of the Queue

    fun testTheOffsetIsCutWhenRowsLeaveAndStaysWhenRowsAreAdded() {
        val flow = MutableStateFlow(shortWithLongQueue)
        val scene = sceneOn(flow)
        val columns = scene.columns
        columns.scrollQueueTo(1_000_000)
        val end = columns.queueScrollOffset
        assertTrue(end > 0)

        flow.value = shortWithLongQueue.map { it.copy(terminals = it.terminals + waiting("${it.id}-added", 999)) }
        settle()
        layOutAll(scene.pane)
        assertEquals("rows are added: the position stays", end, columns.queueScrollOffset)
        assertTrue("and the range grew", columns.queueScrollRange > end)

        columns.scrollQueueTo(1_000_000)
        val high = columns.queueScrollOffset
        flow.value = shortWithLongQueue.map { it.copy(terminals = it.terminals.take(7)) }
        settle()
        layOutAll(scene.pane)
        assertTrue(columns.queueScrollOffset < high)
        assertEquals("rows leave: the position is cut to the end", columns.queueScrollRange, columns.queueScrollOffset)

        flow.value = short
        settle()
        layOutAll(scene.pane)
        assertEquals("the Queue fits: no offset", 0, columns.queueScrollOffset)
        assertFalse(columns.queueScrolls())
        assertFalse(columns.queueScrollBar.isVisible)
        assertTrue(columns.queueBlock!!.rows.all { it.y >= 0 })
    }

    fun testTheOffsetOfTheQueueIsNotChangedByAScrollOfTheProjectsOrAResize() {
        val scene = sceneOn(shortWithLongQueue + (2 until 8).map { project(it, waits = 0, others = 9) })
        val columns = scene.columns
        columns.scrollQueueTo(33)

        scrollProjects(scene, 120)
        resize(scene, 4 * minColumn + 21, 320)

        assertEquals(33, columns.queueScrollOffset)
    }

    // ---- the wheel

    // A scene whose components have peers (the lightweight ones, which a headless test can have), so that AWT itself delivers a wheel event: to the deepest component that
    // takes wheel events, and from a component that takes none to its parents, up to the scroll pane.
    private fun wheelScene(
        entries: List<ProjectEntry>,
        side: QueueSide = QueueSide.LEFT,
        width: Int = 4 * minColumn,
    ): Scene {
        val scene = sceneOn(entries, side, width)
        scene.pane.addNotify()
        com.intellij.openapi.util.Disposer
            .register(testRootDisposable) { scene.pane.removeNotify() }
        return scene
    }

    // The event goes to the component that is deepest at [point] (in the coordinates of the view), as the mouse events of AWT do, or to [target].
    private fun dispatchWheel(
        scene: Scene,
        point: Point,
        rotation: Int = 3,
        shift: Boolean = false,
        target: java.awt.Component = javax.swing.SwingUtilities.getDeepestComponentAt(scene.columns, point.x, point.y),
    ): MouseWheelEvent {
        val inTarget = javax.swing.SwingUtilities.convertPoint(scene.columns, point, target)
        val event =
            MouseWheelEvent(
                target,
                MouseEvent.MOUSE_WHEEL,
                System.currentTimeMillis(),
                if (shift) java.awt.event.InputEvent.SHIFT_DOWN_MASK else 0,
                inTarget.x,
                inTarget.y,
                0,
                false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL,
                3,
                rotation,
            )
        target.dispatchEvent(event)
        settle()
        // The platform scrolls the projects smoothly where the look asks for it (Windows and Linux, in a test too): the position moves in steps of a timer, the first one at once and
        // the rest in the next half second. A test that looks at the position looks after the steps, as it looks after the animation of the bar of the Queue.
        repeat(SCROLL_STEPS) {
            Thread.sleep(SCROLL_STEP_MILLIS)
            settle()
        }
        return event
    }

    fun testTheWheelOverTheProjectsScrollsThemAndNotTheQueueOnBothSides() {
        for (side in QueueSide.entries) {
            val scene = wheelScene(tall, side)
            val columns = scene.columns
            columns.scrollQueueTo(30)

            dispatchWheel(scene, inProjects(columns))

            assertTrue("the projects scroll on $side", visibleTop(scene) > 0)
            assertEquals("the Queue stays", 30, columns.queueScrollOffset)
        }
    }

    fun testTheWheelOverAProjectRowAndOverTheBlankSpaceOfTheProjectsScrollsThem() {
        val scene = wheelScene(tall)
        val columns = scene.columns
        val row = columns.blocks[1].rows[1]

        assertSame(
            "the deepest component is a row",
            row,
            javax.swing.SwingUtilities.getDeepestComponentAt(columns, centerOf(columns, row).x, centerOf(columns, row).y),
        )
        dispatchWheel(scene, centerOf(columns, row))
        assertTrue(visibleTop(scene) > 0)

        scrollProjects(scene, 0)
        val gap = Point(columns.blocks[1].x + columns.blocks[1].width / 2, columns.blocks[1].y - 2)
        dispatchWheel(scene, gap)
        assertTrue("over the gap above a block too", visibleTop(scene) > 0)
    }

    fun testTheWheelOverTheQueueScrollsTheQueueOnlyOnBothSides() {
        for (side in QueueSide.entries) {
            val scene = wheelScene(tall, side)
            val columns = scene.columns
            scrollProjects(scene, 50)

            val event = dispatchWheel(scene, inQueueColumn(columns))
            com.intellij.testFramework.PlatformTestUtil
                .waitWithEventsDispatching("the Queue scrolls", { columns.queueScrollOffset > 0 }, 5)

            assertTrue("consumed", event.isConsumed)
            assertEquals("the projects do not scroll on $side", 50, visibleTop(scene))
        }
    }

    fun testTheWheelOverTheBarOfTheQueueScrollsTheQueue() {
        val scene = wheelScene(tall)
        val columns = scene.columns
        scrollProjects(scene, 50)
        val bar = columns.queueScrollBar

        val event = dispatchWheel(scene, Point(bar.x + bar.width / 2, bar.y + bar.height / 2), target = bar)
        com.intellij.testFramework.PlatformTestUtil
            .waitWithEventsDispatching("the Queue scrolls", { columns.queueScrollOffset > 0 }, 5)

        assertTrue(event.isConsumed)
        assertEquals(50, visibleTop(scene))
        assertSame(
            "the bar is the deepest component there",
            bar,
            javax.swing.SwingUtilities.getDeepestComponentAt(
                columns,
                bar.x + 2,
                bar.y + 20,
            ),
        )
    }

    fun testTheWheelOverAQueueThatFitsIsTakenAndMovesNothingAnywhere() {
        for (side in QueueSide.entries) {
            val scene =
                wheelScene(
                    listOf(project(0, waits = 1, others = 12), project(1, waits = 0, others = 12), project(2, waits = 0, others = 12)),
                    side,
                )
            val columns = scene.columns
            assertFalse(columns.queueScrolls())
            assertTrue("the projects scroll", scene.pane.verticalScrollBar.isVisible)

            val event = dispatchWheel(scene, inQueueColumn(columns))

            assertTrue(event.isConsumed)
            assertEquals(0, columns.queueScrollOffset)
            assertEquals("the projects do not scroll on $side", 0, visibleTop(scene))
            dispatchWheel(scene, inProjects(columns))
            assertTrue("the same wheel over the projects scrolls them", visibleTop(scene) > 0)
        }
    }

    fun testTheWheelOverAQueueAtItsEndDoesNotScrollTheProjects() {
        for (side in QueueSide.entries) {
            val scene = wheelScene(tall, side)
            val columns = scene.columns
            columns.scrollQueueTo(1_000_000)
            scrollProjects(scene, 70)

            val event = dispatchWheel(scene, inQueueColumn(columns), rotation = 5)

            assertTrue(event.isConsumed)
            assertEquals(70, visibleTop(scene))
            assertEquals(columns.queueScrollRange, columns.queueScrollOffset)
        }
    }

    fun testTheWheelOverAQueueAtItsTopDoesNotScrollTheProjectsEither() {
        val scene = wheelScene(tall)
        scrollProjects(scene, 70)

        dispatchWheel(scene, inQueueColumn(scene.columns), rotation = -5)

        assertEquals(70, visibleTop(scene))
        assertEquals(0, scene.columns.queueScrollOffset)
    }

    fun testAHorizontalMovementOverTheQueueDoesNotScrollItVertically() {
        val scene = wheelScene(tall)
        val columns = scene.columns
        scrollProjects(scene, 50)

        val event = dispatchWheel(scene, inQueueColumn(columns), shift = true)
        settle()

        assertTrue("taken", event.isConsumed)
        assertEquals(0, columns.queueScrollOffset)
        assertEquals(50, visibleTop(scene))
    }

    fun testWithOneColumnTheWheelOverTheQueueBlockScrollsTheList() {
        val scene = wheelScene(tall, width = minColumn + 5)
        val columns = scene.columns
        assertFalse(columns.queueHasOwnColumn())

        dispatchWheel(scene, centerOf(columns, columns.queueBlock!!.rows[1]))

        assertTrue("the list scrolls", visibleTop(scene) > 0)
        assertEquals(0, columns.queueScrollOffset)
    }

    // Nothing under the view takes wheel events itself, which would stop the event there: AWT gives it to the parents only from a component that takes none.
    fun testNoComponentUnderTheViewTakesWheelEventsItself() {
        val scene = wheelScene(tall)

        fun walk(component: java.awt.Component): List<java.awt.Component> =
            listOf(component) + ((component as? Container)?.components?.flatMap(::walk) ?: emptyList())
        val taking = walk(scene.columns).filter { it.mouseWheelListeners.isNotEmpty() }
        assertEquals(emptyList<java.awt.Component>(), taking)
    }

    // ---- the scroll bars

    fun testTheBarOfTheQueueIsShownOnlyWhileTheQueueNeedsItAndStandsInsideItsCardAtTheRightEdge() {
        for (side in QueueSide.entries) {
            val scene = sceneOn(shortWithLongQueue, side)
            val columns = scene.columns
            val bar = columns.queueScrollBar
            val card = columns.queueCard()!!

            assertTrue(bar.isVisible)
            assertSame("the bar is a child of the view", columns, bar.parent)
            assertTrue("inside the card", card.contains(bar.bounds))
            assertTrue("at its right edge", card.x + card.width - bar.x - bar.width <= JBUI.scale(2))
            assertEquals(columns.queueScrollOffset, bar.value)
            assertEquals(columns.queueBlock!!.preferredSize.height, bar.maximum)
            assertEquals(columns.queueBlock!!.height, bar.visibleAmount)
        }
        assertFalse(sceneOn(short).columns.queueScrollBar.isVisible)
        assertFalse(sceneOn(tall.take(1)).columns.queueScrollBar.isVisible)
    }

    fun testMovingTheBarOfTheQueueScrollsTheQueue() {
        val scene = sceneOn(shortWithLongQueue)
        val columns = scene.columns
        val rows = columns.queueBlock!!.rows.map { it.y }

        columns.queueScrollBar.model.value = 41

        assertEquals(41, columns.queueScrollOffset)
        assertEquals(rows.map { it - 41 }, columns.queueBlock!!.rows.map { it.y })
        assertEquals(0, visibleTop(scene))
    }

    fun testTheBarOfTheQueueIsPinnedToo() {
        val scene = sceneOn(tall)
        val columns = scene.columns
        val bar = columns.queueScrollBar
        val before = Rectangle(bar.x, bar.y - visibleTop(scene), bar.width, bar.height)

        scrollProjects(scene, 90)

        assertEquals(before, Rectangle(bar.x, bar.y - visibleTop(scene), bar.width, bar.height))
    }

    fun testTheBarOfTheProjectsStandsAtTheRightEdgeOfTheProjectAreaOnBothSides() {
        for (side in QueueSide.entries) {
            val scene = sceneOn(tall, side)
            val columns = scene.columns
            val bar = scene.pane.verticalScrollBar
            val queue = columns.queueBlock!!

            assertTrue("the projects scroll", bar.isVisible)
            assertEquals("the viewport is as wide as the pane", scene.pane.width, scene.viewport.width)
            if (side == QueueSide.LEFT) {
                assertEquals("at the right edge of the pane", scene.pane.width, bar.x + bar.width)
            } else {
                assertEquals("next to the column of the Queue", scene.viewport.x + queue.x - padding, bar.x + bar.width)
                assertTrue("it does not cover the card of the Queue", bar.x + bar.width <= columns.queueCard()!!.x)
            }
            assertEquals(
                "the same place after the projects scroll",
                bar.bounds,
                scene.pane.verticalScrollBar.bounds
                    .also { scrollProjects(scene, 80) },
            )
            assertEquals(bar.bounds, scene.pane.verticalScrollBar.bounds)
        }
    }

    fun testABarThatTakesRoomLeavesAStripFreeAtTheEdgeOfTheProjectAreaAndInTheCardOfTheQueue() {
        for (side in QueueSide.entries) {
            model.setQueueSide(side)
            settle()
            val columns = columnsOn(MutableStateFlow(tall), clock = { now })
            val pane = ProjectsScrollPane(columns)
            val scene = Scene(columns, pane)
            val room = JBUI.scale(15)
            pane.verticalScrollBar.isOpaque = true
            pane.verticalScrollBar.preferredSize = Dimension(room, 0)
            resize(scene, 4 * minColumn, 300)
            val bar = pane.verticalScrollBar
            val projects = columns.blocks.drop(1)

            assertTrue(bar.isVisible)
            assertEquals("the bar is as wide as it asks", room, bar.width)
            assertEquals(
                "no project is under the bar",
                emptyList<Any>(),
                projects.filter {
                    it.x + it.width + padding > bar.x &&
                        it.x < bar.x + bar.width
                },
            )
            assertTrue(
                "the project columns fill the rest",
                projects.maxOf { it.x + it.width } + padding >= bar.x - 1 || side == QueueSide.LEFT,
            )
            if (side == QueueSide.LEFT) {
                assertEquals(pane.width, bar.x + bar.width)
            } else {
                assertEquals(viewportX(scene) + columns.queueBlock!!.x - padding, bar.x + bar.width)
            }

            // The opaque bar of the Queue takes its room from the rows.
            columns.scrollQueueTo(0)
            val queueBar = columns.queueScrollBar
            assertTrue(queueBar.isVisible)
            assertTrue(
                "no row is under the bar of the Queue",
                columns.queueBlock!!.rows.all {
                    columns.queueBlock!!.x + it.x + it.width <=
                        queueBar.x
                },
            )
        }
    }

    private fun viewportX(scene: Scene) = scene.viewport.x

    // ---- the scroll bars are painted

    // A scene as it looks on a Mac that always shows the bars: both bars take room (opaque), a panel of 150 pixels, many projects, a long Queue.
    private fun barScene(
        side: QueueSide,
        opaque: Boolean,
    ): Scene {
        model.setQueueSide(side)
        settle()
        val columns = columnsOn(MutableStateFlow(tall), clock = { now })
        val pane = ProjectsScrollPane(columns)
        pane.verticalScrollBar.isOpaque = opaque
        if (opaque) pane.verticalScrollBar.preferredSize = Dimension(JBUI.scale(14), 0)
        val scene = Scene(columns, pane)
        resize(scene, 4 * minColumn, 150)
        return scene
    }

    private fun barBoundsInPane(
        scene: Scene,
        bar: javax.swing.JScrollBar,
    ): Rectangle = javax.swing.SwingUtilities.convertRectangle(bar.parent, bar.bounds, scene.pane)

    // Whether the bar changes the picture where it stands: the pane painted with the bar and without it differ in its bounds. A bar that something covers changes nothing.
    private fun barShowsInPicture(
        scene: Scene,
        bar: javax.swing.JScrollBar,
    ): Boolean {
        val area = barBoundsInPane(scene, bar)
        val with = paint(scene)
        bar.isVisible = false
        val without = paint(scene)
        bar.isVisible = true
        for (y in area.y until area.y + area.height) {
            for (x in area.x until area.x + area.width) {
                if (with.getRGB(x, y) !=
                    without.getRGB(x, y)
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun overlayBarsShowTheirThumbs(scene: Scene) {
        listOf(
            scene.pane.verticalScrollBar,
            scene.columns.queueScrollBar,
        ).forEach { (it as com.intellij.ui.components.JBScrollBar).toggle(true) }
    }

    private fun waitUntilPainted(
        scene: Scene,
        bar: javax.swing.JScrollBar,
    ): Boolean {
        var shows = false
        com.intellij.testFramework.PlatformTestUtil
            .waitWithEventsDispatching("the thumb is shown", { barShowsInPicture(scene, bar).also { shows = it } }, 3)
        return shows
    }

    fun testTheBarOfTheProjectsIsPaintedOverTheViewportWhenItTakesRoom() {
        for (side in QueueSide.entries) {
            val scene = barScene(side, opaque = true)
            val bar = scene.pane.verticalScrollBar

            assertTrue(bar.isVisible)
            assertTrue("the bar is painted on $side", barShowsInPicture(scene, bar))
        }
    }

    fun testTheBarOfTheQueueIsPaintedWhenItTakesRoom() {
        for (side in QueueSide.entries) {
            val scene = barScene(side, opaque = true)

            assertTrue(scene.columns.queueScrollBar.isVisible)
            assertTrue("the bar of the Queue is painted on $side", barShowsInPicture(scene, scene.columns.queueScrollBar))
        }
    }

    fun testBothBarsAreAboveWhatLiesUnderThemInTheOrderOfTheChildrenAndRepaintsOfThatStartAbove() {
        for (side in QueueSide.entries) {
            val scene = barScene(side, opaque = true)
            val pane = scene.pane
            val columns = scene.columns

            assertTrue(
                "the bar of the projects is painted after the viewport",
                pane.getComponentZOrder(pane.verticalScrollBar) < pane.getComponentZOrder(pane.viewport),
            )
            assertFalse("the bar overlaps the viewport, so the pane does not tile its children", pane.isOptimizedDrawingEnabled)
            assertEquals("the bar of the Queue is painted after the blocks", 0, columns.getComponentZOrder(columns.queueScrollBar))
            assertFalse("the bar overlaps the Queue block, so the view does not tile its children", columns.isOptimizedDrawingEnabled)
        }
        val fits = sceneOn(short)
        assertTrue("nothing overlaps without a bar of the Queue", fits.columns.isOptimizedDrawingEnabled)
    }

    fun testTheBarsOfTheProjectsAndOfTheQueueStayAfterTheProjectsScrollWhenTheyTakeRoom() {
        val scene = barScene(QueueSide.RIGHT, opaque = true)
        scrollProjects(scene, 60)
        scene.columns.scrollQueueTo(25)

        assertTrue(barShowsInPicture(scene, scene.pane.verticalScrollBar))
        assertTrue(barShowsInPicture(scene, scene.columns.queueScrollBar))
    }

    fun testFloatingBarsAreShownToo() {
        for (side in QueueSide.entries) {
            val scene = barScene(side, opaque = false)
            overlayBarsShowTheirThumbs(scene)

            assertTrue("the bar of the projects floats over the view on $side", waitUntilPainted(scene, scene.pane.verticalScrollBar))
            assertTrue("the bar of the Queue floats over the card on $side", waitUntilPainted(scene, scene.columns.queueScrollBar))
            assertTrue(
                "a bar that floats keeps the order of the children too",
                scene.columns.getComponentZOrder(scene.columns.queueScrollBar) == 0,
            )
        }
    }

    // ---- one column and the changes of the layout

    fun testWithOneColumnTheQueueIsABlockOfTheListAndScrollsWithItWithoutABar() {
        val scene = sceneOn(tall, width = minColumn + 5)
        val columns = scene.columns
        val queue = columns.queueBlock!!
        val y = queue.y

        assertFalse(columns.queueHasOwnColumn())
        assertFalse(columns.queueScrollBar.isVisible)
        scrollProjects(scene, 100)

        assertEquals("the Queue is a block of the list: its place in the view is the same", y, queue.y)
        assertEquals(0, columns.queueScrollOffset)
        assertEquals("not clipped to a card", queue.preferredSize.height, queue.height)
        assertTrue(queue.rows.all { it.y >= 0 })
        val card = columns.queueCard()!!
        assertEquals(columns.queueBlock!!.y - inset, card.y)
    }

    fun testSwitchingBetweenOneColumnAndSeveralLeavesNoStaleOffset() {
        val scene = sceneOn(tall)
        val columns = scene.columns
        columns.scrollQueueTo(77)
        scrollProjects(scene, 60)

        resize(scene, minColumn + 5, 300)
        assertFalse(columns.queueHasOwnColumn())
        assertEquals(0, columns.queueScrollOffset)
        assertTrue(columns.queueBlock!!.rows.all { it.y >= 0 })

        resize(scene, 4 * minColumn, 300)
        assertTrue(columns.queueHasOwnColumn())
        assertEquals(0, columns.queueScrollOffset)
        assertEquals(visibleTop(scene) + columns.insets.top, columns.queueBlock!!.y)
        assertEquals(visibleTop(scene) + inset, columns.queueCard()!!.y)
    }

    fun testChangingTheSideHidingAndShowingTheQueueAndResizingNeedNoRefresh() {
        val scene = sceneOn(tall)
        val columns = scene.columns
        scrollProjects(scene, 100)
        columns.scrollQueueTo(20)

        model.setQueueSide(QueueSide.RIGHT)
        settle()
        layOutAll(scene.pane)
        assertEquals(QueueSide.RIGHT, columns.queueSide)
        assertTrue(columns.blocks.drop(1).all { it.x < columns.queueBlock!!.x })
        assertEquals(visibleTop(scene) + inset, columns.queueCard()!!.y)
        assertEquals(20, columns.queueScrollOffset)
        assertEquals(columns.queueCard()!!.x + columns.queueCard()!!.width, columns.queueScrollBar.let { it.x + it.width + JBUI.scale(1) })

        service<AiAgentDashboardSettings>().showQueue = false
        settle()
        layOutAll(scene.pane)
        assertNull(columns.queueBlock)
        assertFalse(columns.queueScrollBar.isVisible)
        assertEquals(columns.blockCount, columns.blocks.size)

        service<AiAgentDashboardSettings>().showQueue = true
        settle()
        layOutAll(scene.pane)
        assertNotNull(columns.queueBlock)
        assertEquals(0, columns.queueScrollOffset)
        assertEquals(visibleTop(scene) + inset, columns.queueCard()!!.y)

        resize(scene, 6 * minColumn, 260)
        assertEquals(scene.viewport.height - 2 * inset, columns.queueCard()!!.height)
    }

    fun testTheViewportDoesNotCopyPixelsWhichWouldMoveTheQueueWithTheProjects() {
        val scene = sceneOn(tall)

        assertEquals(JViewport.SIMPLE_SCROLL_MODE, scene.viewport.scrollMode)
    }

    // ---- what works at any position

    fun testTheHighlightFollowsThePointerAfterTheProjectsAndAfterTheQueueScroll() {
        val scene = sceneOn(tall)
        val columns = scene.columns
        scrollProjects(scene, 30)
        val row = columns.queueBlock!!.rows[2]
        // The pointer stays where it is on the screen: its place in the view follows the scroll of the projects.
        var onScreen: Point? = centerOf(columns, row).let { Point(it.x, it.y - visibleTop(scene)) }
        columns.pointerLocation = { onScreen?.let { Point(it.x, it.y + visibleTop(scene)) } }
        val inView = columns.pointerLocation()!!
        columns.hoverListener.mouseMoved(MouseEvent(columns, MouseEvent.MOUSE_MOVED, 0, 0, inView.x, inView.y, 0, false))
        assertTrue(row.hovered)

        scrollProjects(scene, 120)
        assertTrue("the Queue row stays under the pointer", row.hovered)

        columns.scrollQueueTo(row.height)
        val place = columns.pointerLocation()!!
        val under = columns.rowAt(place.x, place.y)!!
        assertNotSame(row, under)
        assertTrue("the row that came under the pointer is highlighted", under.hovered)
        assertFalse(row.hovered)

        onScreen = null
        scrollProjects(scene, 0)
        assertFalse("nothing is under a pointer that left", under.hovered)
    }

    fun testAClickAndTheMenuActOnTheRowUnderThePointerAtAnyScrollPosition() {
        val scene = sceneOn(tall)
        val columns = scene.columns
        scrollProjects(scene, 80)
        columns.scrollQueueTo(columns.queueBlock!!.rows[1].height * 3)
        val row = columns.queueBlock!!.rows.first { it.y >= 0 && it.item is TerminalEntry }
        val point = centerOf(columns, row)
        val target = columns.terminalAt(point.x, point.y)!!

        columns.pointer.pressAndRelease(released(columns, point), 1)

        assertEquals(listOf(target.projectId to target.terminalId), queueNavigated)
        assertEquals(row.item, (columns.queueBlock!!.rows.first { it === row }).item)
        assertNull("above the block, in the margin of the card, there is no row", columns.rowAt(point.x, columns.queueBlock!!.y - 1))
        assertNull("below the block too", columns.rowAt(point.x, columns.queueBlock!!.y + columns.queueBlock!!.height))
    }

    fun testTheHeaderThatIsScrolledOutOfTheCardCannotBeDragged() {
        val scene = sceneOn(shortWithLongQueue)
        val columns = scene.columns
        val header = columns.queueBlock!!.header
        assertTrue(columns.queueHeaderAt(centerOf(columns, header).x, centerOf(columns, header).y))

        columns.scrollQueueTo(header.height * 2)

        assertTrue("the header is above the block", header.y + header.height <= 0)
        assertFalse(columns.queueHeaderAt(columns.queueBlock!!.x + 5, columns.queueBlock!!.y + 3))
    }

    fun testTheTooltipOfARowFollowsItWhereverTheQueueIsScrolledTo() {
        val scene = sceneOn(shortWithLongQueue)
        val columns = scene.columns
        columns.scrollQueueTo(columns.queueBlock!!.rows[1].height * 4)
        val row = columns.queueBlock!!.rows.first { it.y >= 0 && it.item is TerminalEntry }
        val point = centerOf(columns, row)

        assertEquals(
            row.currentToolTip(),
            columns.getToolTipText(MouseEvent(columns, MouseEvent.MOUSE_MOVED, 0, 0, point.x, point.y, 0, false)),
        )
    }

    fun testARowOfTheQueueThatAsksToBeShownScrollsTheQueueAndNotTheProjects() {
        val scene = sceneOn(shortWithLongQueue.take(2) + (2 until 8).map { project(it, waits = 0, others = 9) })
        val columns = scene.columns
        scrollProjects(scene, 40)
        val last = columns.queueBlock!!.rows.last()
        assertTrue("the last row is cut", last.y + last.height > columns.queueBlock!!.height)

        last.scrollRectToVisible(Rectangle(0, 0, last.width, last.height))

        assertEquals(40, visibleTop(scene))
        assertEquals(columns.queueBlock!!.height, last.y + last.height)
        assertEquals(columns.queueScrollRange, columns.queueScrollOffset)
    }

    fun testTheWidthOfTheQueueIsChangedAtTheEdgeOfItsCardAtAnyScrollPosition() {
        for (side in QueueSide.entries) {
            val scene = sceneOn(tall, side)
            val columns = scene.columns
            scrollProjects(scene, 90)
            columns.scrollQueueTo(25)
            val edge = columns.queueEdgeX()!!

            assertTrue(columns.queueResizing.inZone(edge))
            assertEquals(edge, if (side == QueueSide.RIGHT) columns.queueCard()!!.x else columns.queueCard()!!.let { it.x + it.width })
            columns.queueResizing.listener.mousePressed(pressed(columns, Point(edge, 150)))
            columns.queueResizing.listener.mouseDragged(dragged(columns, Point(edge + if (side == QueueSide.RIGHT) -30 else 30, 150)))
            assertTrue("the width is changed", model.queueWidth.value > 0)
            model.setQueueWidth(0)
            columns.queueResizing.listener.mouseReleased(released(columns, Point(edge, 150)))
        }
    }

    fun testDraggingTheQueueHeaderAndTheProjectsOfAScrolledViewKeepTheirPlaces() {
        for (side in QueueSide.entries) {
            val scene = sceneOn(tall, side)
            val columns = scene.columns
            scrollProjects(scene, 100)
            columns.scrollQueueTo(35)
            val visible = Rectangle(0, 100, scene.viewport.width, scene.viewport.height)

            assertNull("no project is dropped in the column of the Queue", columns.projectDropPositionAt(inQueueColumn(columns)))
            val edges = listOf(Point(5, 150), Point(columns.width - 5, 150))
            for (point in edges) {
                val position = columns.queueDropPositionAt(point)!!
                assertEquals(if (point.x < columns.width / 2) QueueSide.LEFT else QueueSide.RIGHT, position.side)
                assertTrue("the line is in the visible part", visible.contains(position.line))
            }
            val project = columns.projectDropPositionAt(inProjects(columns))
            assertNotNull(project)
            assertTrue(visible.contains(project!!.line))
        }
    }

    fun testTheSeparatorsBelongToTheProjectsAndStayClearOfTheQueueColumn() {
        for (side in QueueSide.entries) {
            val scene = sceneOn(tall, side)
            val columns = scene.columns
            scrollProjects(scene, 100)
            columns.scrollQueueTo(35)
            val card = columns.queueCard()!!
            val lines = columns.separators()

            assertTrue(lines.isNotEmpty())
            assertTrue("no line in the Queue column", lines.none { it.x >= card.x - 1 && it.x <= card.x + card.width + 1 })
            assertTrue("the lines are as high as the projects", lines.all { it.height >= columns.height - 2 * inset - 1 })
        }
    }

    fun testTheCardOfTheCurrentProjectScrollsWithTheProjectsAndTheCardOfTheQueueDoesNot() {
        val scene = sceneOn(tall.mapIndexed { index, entry -> if (index == 0) entry.copy(id = alpha.id) else entry })
        val columns = scene.columns
        columns.cardTint = Color(0x24A394)
        val queueCard = columns.queueCard()!!
        val current = columns.currentCard()!!

        scrollProjects(scene, 60)

        assertEquals("the card of the project is a card of the view, as before", current, columns.currentCard())
        assertEquals("the card of the Queue follows the visible part", queueCard.y + 60, columns.queueCard()!!.y)
        assertFalse("no card covers the other", current.intersects(columns.queueCard()!!))
    }

    fun testTheBarOfTheQueueIsPaintedOverTheBlocksAndTheBarIsHitBeforeAnyRow() {
        val scene = sceneOn(shortWithLongQueue)
        val columns = scene.columns
        val bar = columns.queueScrollBar

        assertEquals("the first child is the top one", 0, columns.getComponentZOrder(bar))
        assertEquals(columns.blocks, columns.components.drop(1).toList())
        assertNull("no row is under the bar", columns.rowAt(bar.x + bar.width / 2, bar.y + bar.height / 2))
    }

    fun testTheEmptyTextStillShowsWithoutProjects() {
        val scene = sceneOn(emptyList<ProjectEntry>())

        assertNull(scene.columns.queueBlock)
        assertFalse(scene.columns.queueScrollBar.isVisible)
        assertEquals(0, scene.columns.blockCount)
    }

    // ---- painting

    private fun paint(scene: Scene): BufferedImage {
        val image = BufferedImage(scene.pane.width, scene.pane.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            scene.pane.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return image
    }

    // The part of the image that the column of the Queue covers, with its padding on both sides.
    private fun queueColumnOf(
        scene: Scene,
        image: BufferedImage,
    ): BufferedImage {
        val card = scene.columns.queueCard()!!
        return image.getSubimage(card.x - inset, 0, card.width + 2 * inset, image.height)
    }

    private fun sameImage(
        left: BufferedImage,
        right: BufferedImage,
    ): Boolean {
        if (left.width != right.width || left.height != right.height) return false
        for (y in 0 until left.height) for (x in 0 until left.width) if (left.getRGB(x, y) != right.getRGB(x, y)) return false
        return true
    }

    fun testTheCardAndTheRowsOfTheQueueAreOnTheSamePixelsAfterTheProjectsScroll() {
        for (side in QueueSide.entries) {
            val scene = sceneOn(tall, side)
            scene.columns.scrollQueueTo(18)
            val before = queueColumnOf(scene, paint(scene))

            for (position in listOf(40, 111)) {
                scrollProjects(scene, position)
                val after = queueColumnOf(scene, paint(scene))

                assertTrue("the Queue column of $side at $position is the same picture", sameImage(before, after))
            }
        }
    }

    fun testNoRowOfTheQueuePaintsOutsideItsCardNorOverItsBorderWhateverTheOffset() {
        for (side in QueueSide.entries) {
            val scene = sceneOn(shortWithLongQueue, side)
            val columns = scene.columns
            val card = columns.queueCard()!!
            val background = columns.queueBlock!!.background!!.rgb
            for (offset in listOf(0, 13, columns.queueScrollRange / 2, columns.queueScrollRange)) {
                columns.scrollQueueTo(offset)
                val image = paint(scene)
                val queue = columns.queueBlock!!
                val arc = JBUI.scale(10)

                // The strip between the border of the card and the block, above and below the rows: only the background of the Queue.
                val left = card.x + arc
                // The bar of the Queue stands in the strip too, over the right end of it.
                val bar = columns.queueScrollBar
                val right = if (bar.isVisible) bar.x - 1 else card.x + card.width - arc
                for (y in listOf(card.y + 2 until queue.y, queue.y + queue.height until card.y + card.height - 2).flatMap { it.toList() }) {
                    for (x in left until right) {
                        assertEquals("pixel $x,$y of $side at offset $offset", background, image.getRGB(x, y))
                    }
                }
                // Outside the card, on the side of the projects, nothing of the Queue is painted either: the column of the Queue ends at the card.
                assertEquals(columns.queueCard(), card)
            }
        }
    }

    fun testARowThatIsCutAtTheTopOrTheBottomPaintsItsFlashOnlyInsideTheBlock() {
        val scene = sceneOn(shortWithLongQueue)
        val columns = scene.columns
        columns.scrollQueueTo(columns.queueBlock!!.rows[1].height / 2 + columns.queueBlock!!.rows[1].height)
        val queue = columns.queueBlock!!
        val cut = queue.rows.first { it.y < 0 && it.y + it.height > 0 }
        val plain = paint(scene)

        cut.flash = Color(255, 0, 0, 200)
        val flashed = paint(scene)

        val card = columns.queueCard()!!
        var changedInside = 0
        for (y in 0 until flashed.height) {
            for (x in 0 until flashed.width) {
                if (plain.getRGB(x, y) == flashed.getRGB(x, y)) continue
                assertTrue(
                    "the changed pixel $x,$y is inside the block",
                    x >= queue.x && x < queue.x + queue.width && y >= queue.y && y < queue.y + queue.height,
                )
                changedInside++
            }
        }
        assertTrue("the visible part of the row is painted", changedInside > 0)
        assertTrue(card.contains(Rectangle(queue.x, queue.y, queue.width, queue.height)))
    }

    private companion object {
        const val SCROLL_STEPS = 8
        const val SCROLL_STEP_MILLIS = 60L
    }
}
