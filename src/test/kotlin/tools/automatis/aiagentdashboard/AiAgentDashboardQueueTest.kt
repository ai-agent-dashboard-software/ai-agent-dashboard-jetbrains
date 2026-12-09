package tools.automatis.aiagentdashboard

import com.intellij.openapi.components.service
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.QueueSide
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.notification.NotifierFixture
import tools.automatis.aiagentdashboard.notification.QueueSight
import tools.automatis.aiagentdashboard.notification.RowFlashStyle
import tools.automatis.aiagentdashboard.notification.RowFlashes
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.awt.Point
import javax.swing.SwingUtilities

/**
 * The Queue block of the columns: what it lists, how the layout places it, what a click and a drag do in it. The tests lay the component out and
 * call the handlers; they never paint it and never press the mouse.
 */
internal class AiAgentDashboardQueueTest : ColumnsTestCase() {
    override val queueAtStart: Boolean = true

    private val codex = Harness("codex", "Codex")
    private val minColumn = JBUI.scale(220)
    private val padding = JBUI.scale(12)

    private fun waiting(
        id: String,
        state: AgentState,
        since: Long?,
    ) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, codex, state, waitingSince = since)

    private fun working(id: String) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, codex, AgentState.WORKING)

    private val one =
        ProjectEntry(
            "/work/one",
            "one",
            "/work/one",
            terminals = listOf(waiting("o1", AgentState.FINISHED, 3_000), working("o2"), waiting("o3", AgentState.YOUR_TURN, 1_000)),
        )
    private val two = ProjectEntry("/work/two", "two", "/work/two", terminals = listOf(waiting("w1", AgentState.FAILED, 2_000)))
    private val three = ProjectEntry("/work/three", "three", "/work/three", terminals = listOf(working("x1")))
    private val four = ProjectEntry("/work/four", "four", "/work/four")
    private val projects = listOf(one, two, three, four)

    private fun laidOut(
        entries: List<ProjectEntry> = projects,
        width: Int = 4 * minColumn,
    ): AiAgentDashboardColumns {
        val columns = columnsOn(MutableStateFlow(entries))
        layOut(columns, width)
        return columns
    }

    private fun queueTextOf(columns: AiAgentDashboardColumns) = columns.queueBlock!!.rows.map(::textOf)

    fun testTheQueueIsTheFirstBlockWithTheHeaderAndTheWaitingTerminalsOldestFirstEachWithItsProjectName() {
        val columns = laidOut()

        assertEquals(listOf(QueueGroup, one.id, two.id, three.id, four.id), columns.blocks.map { it.key })
        assertEquals(listOf("Queue", "tab o3one", "tab w1two", "tab o1one"), queueTextOf(columns))
        assertEquals("3", columns.queueBlock!!.header.count)
        assertEquals(
            listOf(TerminalTarget(one.id, "o3"), TerminalTarget(two.id, "w1"), TerminalTarget(one.id, "o1")),
            columns.queueBlock!!
                .rows
                .drop(1)
                .map { columns.terminalAt(centerOf(columns, it).x, centerOf(columns, it).y) },
        )
        assertFalse(
            "the header has no arrow",
            columns.queueBlock!!
                .header.arrow.shown,
        )
        assertTrue("the terminals stay in their own blocks", columns.blocks[1].rows.size == 4)
    }

    fun testWhenNobodyWaitsOnlyTheHeaderIsShownWithoutANumber() {
        val columns = laidOut(listOf(three, four))

        assertEquals(listOf("Queue"), queueTextOf(columns))
    }

    fun testAHiddenProjectHasNoRowAndWithoutAnOpenProjectThereIsNoQueue() {
        val hiddenOne = one.copy(hidden = true)

        assertEquals("1", laidOut(listOf(hiddenOne, two)).queueBlock!!.header.count)
        assertEquals(1, laidOut(listOf(hiddenOne, two)).queueBlock!!.rows.size - 1)
        assertNull(laidOut(listOf(hiddenOne)).queueBlock)
        assertNull(laidOut(emptyList()).queueBlock)
    }

    fun testARowFollowsTheStateOfItsTerminalAndLeavesWhenItStopsWaiting() {
        val flow = MutableStateFlow(projects)
        val columns = columnsOn(flow)
        layOut(columns)

        flow.value = listOf(one.copy(terminals = one.terminals.map { if (it.id == "o3") working("o3") else it }), two, three, four)
        settle()
        layOut(columns)

        assertEquals(listOf("Queue", "tab w1two", "tab o1one"), queueTextOf(columns))
        assertEquals("2", columns.queueBlock!!.header.count)
    }

    fun testTheQueueIsOffWithTheOptionAndThePanelIsAsItWasThen() {
        val columns = laidOut()

        service<AiAgentDashboardSettings>().showQueue = false
        settle()
        layOut(columns)

        assertNull(columns.queueBlock)
        assertEquals(projects.map { it.id }, columns.blocks.map { it.key })
        service<AiAgentDashboardSettings>().showQueue = true
        settle()
        assertEquals(QueueGroup, columns.blocks.first().key)
    }

    fun testWithSeveralColumnsTheQueueTakesTheFirstColumnAloneAndTheProjectsFillTheOthersInTheirOrder() {
        val columns = laidOut()
        val queue = columns.queueBlock!!
        val others = columns.blocks.drop(1)

        assertTrue(columns.queueHasOwnColumn())
        assertEquals(columns.insets.left + padding, queue.x)
        assertTrue("no project stands in the column of the queue", others.all { it.x > queue.x })
        // Three columns hold the projects: the first three fill them in order, and the fourth goes under the shortest.
        assertEquals(listOf(true, true, true), listOf(others[0].x < others[1].x, others[1].x < others[2].x, others[2].y == others[0].y))
        assertEquals(
            3,
            others
                .map { it.x }
                .distinct()
                .size
                .coerceAtMost(3),
        )
    }

    fun testTheQueueOnTheRightTakesTheLastColumnThatHoldsABlock() {
        model.setQueueSide(QueueSide.RIGHT)
        settle()
        val columns = laidOut()
        val queue = columns.queueBlock!!
        val others = columns.blocks.drop(1)

        assertTrue(columns.queueHasOwnColumn())
        assertTrue("every project stands left of the queue", others.all { it.x < queue.x })
        assertEquals(
            "the projects keep their order from the left",
            others
                .map {
                    it.x
                }.sorted()
                .distinct(),
            others.map { it.x }.distinct().sorted(),
        )
        assertEquals(others.first().x, columns.insets.left + padding)
    }

    // The queue is at the outer edge of its side, and the project columns fill all the rest and touch it: no empty strip anywhere, whatever the number of the projects.
    private fun assertFilled(columns: AiAgentDashboardColumns) {
        val queue = columns.queueBlock!!
        val others = columns.blocks.drop(1)
        val left = columns.insets.left
        val right = columns.width - columns.insets.right
        val inset = JBUI.scale(6)
        val card = columns.queueCard()!!

        assertTrue(columns.queueHasOwnColumn())
        if (columns.queueSide == QueueSide.RIGHT) {
            assertEquals("the queue reaches the right edge", right, queue.x + queue.width + padding)
            assertEquals("its card ends at the edge with the inset of the left side", right - inset, card.x + card.width)
            assertEquals("the project columns touch the queue", queue.x - padding, others.maxOf { it.x + it.width } + padding)
            assertEquals("the project columns start at the left edge", left, others.minOf { it.x } - padding)
        } else {
            assertEquals("the queue starts at the left edge", left, queue.x - padding)
            assertEquals("its card starts at the edge with the inset", left + inset, card.x)
            assertEquals("the project columns touch it", queue.x + queue.width + padding, others.minOf { it.x } - padding)
            assertEquals("the project columns reach the right edge", right, others.maxOf { it.x + it.width } + padding)
        }
    }

    fun testFewProjectsStretchOverTheWholeProjectAreaOnBothSides() {
        for (side in QueueSide.entries) {
            model.setQueueSide(side)
            settle()
            val columns = laidOut(listOf(one, two), width = 8 * minColumn)

            assertFilled(columns)
            assertTrue("a project column is wider than the maximum column", columns.blocks[1].width > JBUI.scale(320))
            assertEquals(
                "two columns, one for each project",
                2,
                columns.blocks
                    .drop(1)
                    .map { it.x }
                    .distinct()
                    .size,
            )
        }
    }

    // The reported case: a wide chosen queue and three projects in 1100 pixels. The queue keeps the chosen width; the one project column that fits fills the area that is left.
    fun testAWideChosenQueueKeepsItsWidthAndTheProjectColumnsFillTheAreaOnBothSides() {
        for (side in QueueSide.entries) {
            model.setQueueSide(side)
            model.setQueueWidth(700)
            settle()
            val columns = laidOut(listOf(one, two, three), width = 1100)

            assertFilled(columns)
            assertEquals("the queue has the chosen width", 700 - 2 * padding, columns.queueBlock!!.width)
            assertEquals(
                "one project column of the area that is left",
                1,
                columns.blocks
                    .drop(1)
                    .map { it.x }
                    .distinct()
                    .size,
            )
            assertEquals(1100 - 700 - 2 * padding, columns.blocks[1].width)
            assertEquals("the stored width stays", 700, model.queueWidth.value)
        }
    }

    fun testManyProjectsFillTheAreaInMinimumColumnsOnBothSides() {
        for (side in QueueSide.entries) {
            model.setQueueSide(side)
            settle()
            val columns = laidOut()

            assertFilled(columns)
            assertEquals(
                3,
                columns.blocks
                    .drop(1)
                    .map { it.x }
                    .distinct()
                    .size,
            )
        }
    }

    fun testAViewWithOneProjectColumnFillsTheWidthAtTheDefaultWidthToo() {
        for (side in QueueSide.entries) {
            model.setQueueSide(side)
            settle()

            assertFilled(laidOut(listOf(one), width = 8 * minColumn))
        }
    }

    fun testTheHandleOfAQueueOnTheRightIsTheInnerEdgeOfItsCardAndTheOnlySeparatorIsBetweenProjectColumns() {
        model.setQueueSide(QueueSide.RIGHT)
        settle()
        val columns = laidOut(listOf(one, two), width = 8 * minColumn)
        val card = columns.queueCard()!!

        assertEquals("the left edge of the card, which is the handle", card.x, columns.queueEdgeX())
        assertTrue(columns.queueResizing.inZone(card.x))
        assertFalse(columns.queueResizing.inZone(card.x - JBUI.scale(40)))
        // The line between the two project columns is the only one: the card of the queue has its own border, and the first column has no line before it.
        assertEquals(listOf(columns.blocks[2].x - padding), columns.separators().map { it.x })
    }

    fun testDropPlacesOfTheQueueOnTheRightAreTheTwoOuterEdgesAndAProjectDroppedBesideTheQueueGoesLast() {
        model.setQueueSide(QueueSide.RIGHT)
        settle()
        val columns = laidOut(listOf(one, two), width = 8 * minColumn)
        val queue = columns.queueBlock!!
        val thickness = JBUI.scale(2)

        val queueRight = columns.queueDropPositionAt(Point(columns.width - 5, 40))!!
        assertEquals(QueueSide.RIGHT, queueRight.side)
        assertEquals("the line is at the right edge of the view", columns.width, queueRight.line.x + thickness / 2)
        assertEquals(QueueSide.LEFT, columns.queueDropPositionAt(Point(5, 40))!!.side)

        assertNull("a project is never dropped into the column of the queue", columns.projectDropPositionAt(Point(queue.x + 10, 40)))
        val lastProject = columns.blocks.last()
        assertNull("below the last project", columns.projectDropPositionAt(Point(lastProject.x + 5, columns.height - 5))!!.beforeId)
    }

    fun testTheProjectsKeepTheirOrderWhateverTheSideOfTheQueue() {
        val left = laidOut()
        val leftOrder = left.blocks.drop(1).map { it.key }
        model.setQueueSide(QueueSide.RIGHT)
        settle()
        val right = laidOut()

        assertEquals(leftOrder, right.blocks.drop(1).map { it.key })
        assertEquals(projects.map { it.id }, right.blocks.drop(1).map { it.key })
    }

    fun testWithOneColumnTheQueueIsTheFirstBlockAtTheTopWhateverTheSide() {
        for (side in QueueSide.entries) {
            model.setQueueSide(side)
            settle()
            val columns = laidOut(width = minColumn + 5)
            val queue = columns.queueBlock!!

            assertFalse(columns.queueHasOwnColumn())
            assertEquals(0, columns.insets.top.let { queue.y - it })
            assertTrue("one column", columns.blocks.all { it.x == queue.x })
            assertTrue("the queue is above every project", columns.blocks.drop(1).all { it.y > queue.y + queue.height - 1 })
        }
    }

    fun testTwoColumnsGiveOneToTheQueueAndOneToAllTheProjects() {
        val columns = laidOut(width = 2 * minColumn)

        assertEquals(listOf(QueueGroup), columns.blocks.filter { it.x == columns.queueBlock!!.x }.map { it.key })
        assertEquals(
            1,
            columns.blocks
                .drop(1)
                .map { it.x }
                .distinct()
                .size,
        )
    }

    fun testAClickOnAQueueRowSwitchesToItsTerminalAndTheMenuActsOnIt() {
        val columns = laidOut()
        val row = columns.queueBlock!!.rows[2]
        val point = centerOf(columns, row)

        columns.pointer.pressAndRelease(released(columns, point), 1)

        assertEquals(listOf(two.id to "w1"), navigated)
        assertEquals("the switch of the Queue, which asks the frame to flash", listOf(two.id to "w1"), queueNavigated)
        assertEquals(TerminalTarget(two.id, "w1"), columns.terminalAt(point.x, point.y))
    }

    fun testTheRowOfAFocusedTerminalIsMarkedInTheQueueToo() {
        val columns = laidOut()
        val view = javax.swing.JPanel()
        model.terminalHeldBy = { if (it === view) TerminalTarget(two.id, "w1") else null }
        model.focusOwnerChanged(view)
        settle()

        assertEquals(listOf(false, false, true, false), columns.queueBlock!!.rows.map { it.marked })
    }

    fun testAnAgentThatStartsToWaitFlashesItsRowInTheQueueOnly() {
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val columns = columnsOn(MutableStateFlow(projects), flashes = flashes)
        layOut(columns)
        val target = TerminalTarget(one.id, "o3")

        flashes.call(target, AgentState.YOUR_TURN)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertEquals(target, columns.queueBlock!!.rows[1].let { columns.terminalAt(centerOf(columns, it).x, centerOf(columns, it).y) })
        assertNotNull(columns.queueBlock!!.rows[1].flash)
        assertNull(
            "the row of the terminal in its project block does not flash",
            columns.blocks[1]
                .rows
                .first { it.key == "o3" }
                .flash,
        )
        assertNull(columns.queueBlock!!.rows[2].flash)
        assertNull(columns.queueBlock!!.header.flash)
    }

    // A click on the header of the Queue is a click on its top row: the same switch, which asks the frame to flash, and the row of the terminal flashes in its block.
    fun testAClickOnTheHeaderOfTheQueueSwitchesToTheTopRowAsAClickOnThatRowDoes() {
        val columns = laidOut()
        val header = columns.queueBlock!!.header

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, header)), 1)

        assertEquals("the oldest wait is the top row", listOf(one.id to "o3"), queueNavigated)
        assertEquals(queueNavigated, navigated)
        // Each click of a double click switches, as everywhere else.
        columns.pointer.pressAndRelease(released(columns, centerOf(columns, header)), 2)
        assertEquals(listOf(one.id to "o3", one.id to "o3"), queueNavigated)
    }

    // The header click and the click on the top row make the same flashes: the row of the terminal in its project block flashes in the blue of the frame of the focus, and no
    // other row does, in the Queue or in a block, whatever the number of the entries of the Queue.
    private fun flashedAfter(click: (AiAgentDashboardColumns) -> Point): Set<Pair<Int, Int>> {
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val columns = columnsOn(MutableStateFlow(projects), flashes = flashes)
        layOut(columns)

        columns.pointer.pressAndRelease(released(columns, click(columns)), 1)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        return columns.blocks
            .withIndex()
            .flatMap { (b, block) ->
                block.rows.withIndex().filter { it.value.flash != null }.map {
                    b to
                        it.index
                }
            }.toSet()
    }

    fun testAClickOnTheHeaderOfTheQueueFlashesOnlyTheRowOfTheTopTerminalAsAClickOnThatRowDoes() {
        val byHeader = flashedAfter { centerOf(it, it.queueBlock!!.header) }
        val byRow = flashedAfter { centerOf(it, it.queueBlock!!.rows[1]) }

        assertEquals("three entries wait, and one row flashes", 1, byHeader.size)
        assertEquals("the row of o3 in the block of its project, which is the second block", setOf(1 to 3), byHeader)
        assertEquals("the header does what the row does", byRow, byHeader)
    }

    fun testAClickOnTheHeaderOfAnEmptyQueueDoesNothing() {
        val columns = laidOut(listOf(three, four))

        assertEquals(listOf("Queue"), queueTextOf(columns))
        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.queueBlock!!.header)), 1)

        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testOnlyAPlainLeftClickOnTheHeaderOfTheQueueSwitches() {
        val columns = laidOut()
        val point = centerOf(columns, columns.queueBlock!!.header)

        columns.pointer.pressAndRelease(released(columns, point, button = java.awt.event.MouseEvent.BUTTON3), 1)
        columns.pointer.pressAndRelease(released(columns, point, modifiers = java.awt.event.InputEvent.SHIFT_DOWN_MASK), 1)

        assertEquals(emptyList<Pair<String, String>>(), navigated)
    }

    // The press and a drag of the header that goes farther than the click tolerance is the drag that moves the block, and the release is no click.
    fun testADragOfTheHeaderOfTheQueueIsNoClick() {
        val columns = laidOut()
        val header = centerOf(columns, columns.queueBlock!!.header)

        columns.pointer.gestureListener.mousePressed(pressed(columns, header))
        columns.pointer.gestureListener.mouseDragged(dragged(columns, Point(header.x + 60, header.y)))
        columns.pointer.clickListener.onClick(released(columns, header), 1)

        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertSame("the same press starts the drag of the block", DraggedQueue, columns.dragAndDrop.startOf(header)!!.attachedObject)
    }

    // A press on one thing and a release on another is no click.
    fun testAPressOnTheHeaderOfTheQueueAndAReleaseOnARowIsNoClick() {
        val columns = laidOut()
        val header = centerOf(columns, columns.queueBlock!!.header)
        val row = centerOf(columns, columns.queueBlock!!.rows[1])

        columns.pointer.gestureListener.mousePressed(pressed(columns, header))
        columns.pointer.clickListener.onClick(released(columns, row), 1)

        assertEquals(emptyList<Pair<String, String>>(), navigated)
    }

    fun testOnlyTheHeaderOfTheQueueStartsADragAndNoTerminalOfItDoes() {
        val columns = laidOut()
        val header = centerOf(columns, columns.queueBlock!!.header)

        assertSame(DraggedQueue, columns.dragAndDrop.startOf(header)!!.attachedObject)
        assertNull("a row of the queue is not dragged", columns.dragAndDrop.startOf(centerOf(columns, columns.queueBlock!!.rows[1])))
        assertTrue(
            "the terminal in its own block is",
            columns.dragAndDrop.startOf(centerOf(columns, columns.blocks[1].rows[1]))!!.attachedObject is DraggedTerminal,
        )
    }

    fun testAProjectAndATerminalCannotBeDroppedInTheQueue() {
        val columns = laidOut()
        val queue = columns.queueBlock!!
        val inQueue =
            listOf(
                Point(queue.x + 3, queue.y + 3),
                Point(queue.x + queue.width / 2, queue.y + queue.height + 100),
                Point(queue.x - padding + 1, 400),
            )

        for (point in inQueue) assertNull("a project at $point", columns.projectDropPositionAt(point))
        assertNull(
            "a terminal on a row of the queue",
            columns.terminalDropPositionAt(centerOf(columns, queue.rows[1]), DraggedTerminal(one.id, "o3")),
        )
        val ownBlock = columns.blocks[1]
        assertNotNull("the project rows are still places", columns.projectDropPositionAt(Point(ownBlock.x + 3, ownBlock.y + 3)))
    }

    fun testTheQueueHasTwoPlacesTheFirstAndTheLastColumnByTheHalfOfTheView() {
        val columns = laidOut()
        val queue = columns.queueBlock!!
        val width = columns.blocks.maxOf { it.x + it.width } + padding

        val first = columns.queueDropPositionAt(Point(queue.x + 2, 50))!!
        val last = columns.queueDropPositionAt(Point(width - 2, 50))!!

        assertEquals(QueueSide.LEFT, first.side)
        assertEquals(QueueSide.RIGHT, last.side)
        assertTrue(
            "the line stands at the left edge of the first column",
            first.line.x <= columns.insets.left + JBUI.scale(DROP_LINE_THICKNESS),
        )
        assertTrue(
            "the line stands at the right edge of the last column",
            last.line.x + last.line.width >= width - JBUI.scale(DROP_LINE_THICKNESS),
        )
        assertEquals(
            "every place is one of the two",
            setOf(QueueSide.LEFT, QueueSide.RIGHT),
            (0 until width step 7)
                .map {
                    columns.queueDropPositionAt(Point(it, 20))!!.side
                }.toSet(),
        )
    }

    fun testTheQueueHasNoPlaceWithOneColumnAndNoQueueHasNone() {
        assertNull(laidOut(width = minColumn + 5).queueDropPositionAt(Point(10, 10)))
        service<AiAgentDashboardSettings>().showQueue = false
        assertNull(laidOut().queueDropPositionAt(Point(10, 10)))
    }

    fun testTheDropOfTheQueueMovesItToTheSideOfThePlaceAndNothingElse() {
        val columns = laidOut()
        val dropped = mutableListOf<QueueSide>()
        val moving =
            AiAgentDashboardColumns(
                alpha.id,
                model,
                MutableStateFlow(projects),
                { _, _ -> },
                { },
                { id, beforeId -> moved.add(id to beforeId) },
                { projectId, terminalId, beforeId -> movedTerminals.add(Triple(projectId, terminalId, beforeId)) },
                testRootDisposable,
                moveQueue = { dropped += it },
            )
        moving.pointerLocation = { null }
        settle()
        layOut(moving)
        val width = moving.blocks.maxOf { it.x + it.width } + padding

        val onLeft = FakeDragEvent(DraggedQueue, Point(3, 40))
        val onRight = FakeDragEvent(DraggedQueue, Point(width - 3, 40))
        moving.dragAndDrop.update(onLeft.event)
        moving.dragAndDrop.drop(onLeft.event)
        moving.dragAndDrop.update(onRight.event)
        moving.dragAndDrop.drop(onRight.event)

        assertEquals(listOf(QueueSide.LEFT, QueueSide.RIGHT), dropped)
        assertEquals(true, onRight.dropPossible)
        assertTrue(moved.isEmpty() && movedTerminals.isEmpty())
        assertNotNull(columns.queueBlock)
    }

    fun testTheDefaultMoveOfTheQueueIsTheModelsAndTheSideIsStoredForEveryWindow() {
        val columns = laidOut()
        val event = FakeDragEvent(DraggedQueue, Point(columns.width - 3, 40))

        columns.dragAndDrop.drop(event.event)
        settle()
        layOut(columns)

        assertEquals(QueueSide.RIGHT, model.queueSide.value)
        assertTrue("stored for the next session", service<AiAgentDashboardExpansionState>().queueOnRight)
        assertTrue(columns.queueBlock!!.x > columns.blocks[1].x)
    }

    fun testTheQueueHasTheBackgroundOfTheEditorAndIsOpaqueSoTheMarksAreReadAgainstIt() {
        val columns = laidOut()
        val queue = columns.queueBlock!!

        assertTrue(queue.isOpaque)
        assertEquals(QueueLook.background(columns.background), queue.background)
        assertTrue("a project block paints nothing of its own", columns.blocks.drop(1).none { it.isOpaque })
    }

    fun testTheHeaderIsTheBoldNameAndTheNumberIsABadgeAfterIt() {
        val columns = laidOut()
        val header = columns.queueBlock!!.header

        val fragments = fragmentsOf(header)
        assertEquals(listOf("Queue"), fragments.map { it.first })
        assertEquals(SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES, fragments[0].second)
        assertNull(header.icon)
        val badge = header.badgeBounds()!!
        assertEquals(JBUI.scale(16), badge.height)
        assertTrue("a pill is at least as wide as it is high", badge.width >= badge.height)
        assertTrue("it stands after the name", badge.x > header.textLeft())
        assertTrue("and inside the row", badge.x + badge.width <= header.width && badge.y >= 0 && badge.y + badge.height <= header.height)
        assertEquals("centred in the row", (header.height - badge.height) / 2, badge.y)
    }

    fun testThereIsNoBadgeWhileNobodyWaitsAndNoRowButTheHeaderHasOne() {
        val columns = laidOut(listOf(three, four))
        assertNull(columns.queueBlock!!.header.badgeBounds())

        val waitingColumns = laidOut()
        assertEquals(1, waitingColumns.blocks.flatMap { it.rows }.count { it.badgeBounds() != null })
        assertNull(waitingColumns.queueBlock!!.rows[1].badgeBounds())
    }

    fun testTheBadgeGrowsWithTheNumberOfDigitsAndFollowsTheCount() {
        val many =
            ProjectEntry(
                "/work/many",
                "many",
                "/work/many",
                terminals =
                    (1..12).map {
                        waiting(
                            "m$it",
                            AgentState.YOUR_TURN,
                            it * 1_000L,
                        )
                    },
            )
        val one = laidOut(listOf(two, four)).queueBlock!!.header.badgeBounds()!!
        val twelve = laidOut(listOf(many)).queueBlock!!.header.badgeBounds()!!

        assertTrue(twelve.width > one.width)
        assertEquals(one.height, twelve.height)
    }

    fun testTheQueueColumnIsACardInsetFromTheEdgesOfItsColumnAndTheRowsStayInsideIt() {
        val columns = laidOut()
        val queue = columns.queueBlock!!
        val card = columns.queueCard()!!
        val inset = JBUI.scale(6)

        assertEquals(queue.x - padding + inset, card.x)
        assertEquals(queue.width + 2 * padding - 2 * inset, card.width)
        assertEquals("inset from the top", inset, card.y)
        assertEquals("and from the bottom", columns.height - inset, card.y + card.height)
        assertTrue(
            "the block is in the card with room on the sides",
            queue.x - card.x >= inset && card.x + card.width - (queue.x + queue.width) >= inset,
        )
        assertTrue("and under its top edge", queue.y > card.y)
        val rows = queue.rows.map { SwingUtilities.convertRectangle(queue, it.bounds, columns) }
        assertTrue("no row touches the border", rows.all { card.contains(it) && it.x > card.x && it.x + it.width < card.x + card.width })
        assertTrue("no project block stands in the card", columns.blocks.drop(1).none { card.intersects(it.bounds) })
    }

    fun testWithOneColumnTheCardIsTheBlockAndASpaceAroundIt() {
        val columns = laidOut(width = minColumn + 5)
        val queue = columns.queueBlock!!
        val card = columns.queueCard()!!
        val inset = JBUI.scale(6)

        assertFalse(columns.queueHasOwnColumn())
        assertEquals(inset, card.x)
        assertEquals(columns.width - 2 * inset, card.width)
        assertEquals(queue.y - inset, card.y)
        assertEquals(queue.height + 2 * inset, card.height)
        assertTrue(card.contains(queue.bounds))
    }

    fun testTheCardOfAQueueOnTheRightIsInsetTooAndNoCardWithoutTheQueue() {
        model.setQueueSide(QueueSide.RIGHT)
        settle()
        val columns = laidOut()
        val queue = columns.queueBlock!!
        val card = columns.queueCard()!!

        assertEquals(queue.x - padding + JBUI.scale(6), card.x)
        assertTrue(columns.blocks.drop(1).none { card.intersects(it.bounds) })
        service<AiAgentDashboardSettings>().showQueue = false
        settle()
        layOut(columns)
        assertNull(columns.queueCard())
    }

    fun testTheLinesBetweenProjectColumnsLineUpWithTheQueueCardTopAndBottom() {
        val columns = laidOut()
        val card = columns.queueCard()!!

        assertTrue(columns.separators().isNotEmpty())
        for (line in columns.separators()) {
            assertEquals(card.y, line.y)
            assertEquals(card.y + card.height, line.y + line.height)
        }
    }

    fun testTheLinesNextToTheQueueCardAreNotDrawnAndTheOthersAre() {
        val columns = laidOut()
        val queue = columns.queueBlock!!
        val others = columns.blocks.drop(1)
        val xs = columns.separators().map { it.x }

        assertFalse("the card border stands where the line was", (queue.x + queue.width + padding) in xs)
        assertFalse((queue.x - padding) in xs)
        val between =
            others
                .map { it.x - padding }
                .distinct()
                .sorted()
                .drop(1)
        assertTrue("the lines between the project columns stay", between.isNotEmpty() && xs.containsAll(between))
    }

    fun testTheRowsStandFlushLeftWithTheHeaderText() {
        val columns = laidOut()
        val queue = columns.queueBlock!!

        assertEquals(queue.header.textStart(), queue.rows[1].ipad.left)
    }

    private fun mouse(
        columns: AiAgentDashboardColumns,
        id: Int,
        x: Int,
        button: Int = java.awt.event.MouseEvent.BUTTON1,
    ) = java.awt.event.MouseEvent(columns, id, System.currentTimeMillis(), 0, x, 40, 1, false, button)

    fun testTheQueueColumnHasTheChosenWidthAndTheProjectsShareTheRest() {
        model.setQueueWidth(300)
        settle()
        val columns = laidOut(width = 5 * minColumn)
        val queue = columns.queueBlock!!
        val others = columns.blocks.drop(1)

        assertEquals(JBUI.scale(300) - 2 * padding, queue.width)
        assertTrue(others.all { it.x >= queue.x + queue.width + padding })
        // The rest, 800 pixels at a scale of 1, holds three minimum columns of the project blocks.
        assertEquals(((5 * minColumn - JBUI.scale(300)) / minColumn).coerceAtMost(3), others.map { it.x }.distinct().size)
    }

    fun testAWidthThatDoesNotFitIsClampedAtLayoutAndTheStoredValueStays() {
        model.setQueueWidth(900)
        settle()
        val columns = laidOut(width = 3 * minColumn)

        assertEquals(3 * minColumn - minColumn - 2 * padding, columns.queueBlock!!.width)
        assertEquals(
            1,
            columns.blocks
                .drop(1)
                .map { it.x }
                .distinct()
                .size,
        )
        assertEquals(900, model.queueWidth.value)
    }

    fun testAChosenWidthDoesNotChangeTheOneColumnLayout() {
        val before = laidOut(width = minColumn + 5).blocks.map { it.bounds }
        model.setQueueWidth(300)
        settle()

        assertEquals(before, laidOut(width = minColumn + 5).blocks.map { it.bounds })
        assertNull("no handle with one column", laidOut(width = minColumn + 5).queueEdgeX())
    }

    fun testTheQueueOnTheRightGetsTheChosenWidthAtTheRightEdge() {
        model.setQueueSide(QueueSide.RIGHT)
        model.setQueueWidth(300)
        settle()
        val columns = laidOut(width = 4 * minColumn)
        val queue = columns.queueBlock!!

        assertEquals(JBUI.scale(300) - 2 * padding, queue.width)
        assertEquals("the edge of the card", queue.x - padding + JBUI.scale(6), columns.queueEdgeX())
        assertTrue(columns.blocks.drop(1).all { it.x + it.width + padding <= queue.x - padding + 1 })
    }

    fun testTheHandleIsTheEdgeOfTheCardAndOnlyAZoneAroundItIsHot() {
        val columns = laidOut()
        val edge = columns.queueEdgeX()!!
        val queue = columns.queueBlock!!

        assertEquals("the right edge of the card", queue.x + queue.width + padding - JBUI.scale(6), edge)
        assertTrue(columns.queueResizing.inZone(edge))
        assertTrue(columns.queueResizing.inZone(edge + JBUI.scale(3)))
        assertFalse(columns.queueResizing.inZone(edge + JBUI.scale(4)))
        assertFalse(columns.queueResizing.inZone(edge - JBUI.scale(4)))
        assertNull("no row is in the zone, so no click and no drag of a row starts there", columns.rowAt(edge, 40))
        assertNull(columns.dragAndDrop.startOf(Point(edge, 40)))
    }

    fun testTheCursorIsTheHorizontalResizeCursorOverTheHandleOnly() {
        val columns = laidOut()
        val edge = columns.queueEdgeX()!!
        val listener = columns.queueResizing.listener

        listener.mouseMoved(mouse(columns, java.awt.event.MouseEvent.MOUSE_MOVED, edge))
        assertEquals(java.awt.Cursor.E_RESIZE_CURSOR, columns.cursor.type)
        listener.mouseMoved(mouse(columns, java.awt.event.MouseEvent.MOUSE_MOVED, edge + 40))
        assertEquals(java.awt.Cursor.DEFAULT_CURSOR, columns.cursor.type)
    }

    fun testDraggingTheHandleChangesTheStoredWidthLiveAndAPressElsewhereChangesNothing() {
        val columns = laidOut()
        val edge = columns.queueEdgeX()!!
        val listener = columns.queueResizing.listener
        val start = columns.queueBlock!!.width + 2 * padding

        listener.mousePressed(mouse(columns, java.awt.event.MouseEvent.MOUSE_PRESSED, edge))
        listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, edge + 50))
        assertEquals(((start + 50) / JBUI.scale(1f)).toInt(), model.queueWidth.value)
        settle()
        layOut(columns, 4 * minColumn)
        assertEquals(start + 50 - 2 * padding, columns.queueBlock!!.width)
        listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, edge - 5000))
        assertEquals("not narrower than the minimum column", 220, model.queueWidth.value)
        listener.mouseReleased(mouse(columns, java.awt.event.MouseEvent.MOUSE_RELEASED, edge))
        val stored = model.queueWidth.value
        listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, edge + 30))
        assertEquals("a drag without a press changes nothing", stored, model.queueWidth.value)
        listener.mousePressed(mouse(columns, java.awt.event.MouseEvent.MOUSE_PRESSED, edge + 100))
        listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, edge + 150))
        assertEquals("a press outside the zone starts nothing", stored, model.queueWidth.value)
    }

    // The view is too narrow for the chosen width, so the width that is shown is less than the stored one. A press that does not move the edge keeps the stored choice.
    fun testAPressOnTheHandleWithoutMovingTheEdgeKeepsAStoredWidthThatTheViewShowsClamped() {
        model.setQueueWidth(900)
        settle()
        val columns = laidOut(width = 3 * minColumn)
        val edge = columns.queueEdgeX()!!
        val listener = columns.queueResizing.listener

        listener.mousePressed(mouse(columns, java.awt.event.MouseEvent.MOUSE_PRESSED, edge))
        listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, edge))
        listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, edge))
        listener.mouseReleased(mouse(columns, java.awt.event.MouseEvent.MOUSE_RELEASED, edge))

        assertEquals("the stored choice is not overwritten by the width that is shown", 900, model.queueWidth.value)

        listener.mousePressed(mouse(columns, java.awt.event.MouseEvent.MOUSE_PRESSED, edge))
        listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, edge - 20))
        assertTrue("a real move of the edge stores the new width", model.queueWidth.value != 900)
    }

    fun testAChangeOfTheStoredWidthLaysTheViewOutAgainThroughTheInputsOfTheView() {
        val columns = laidOut(width = 8 * minColumn)
        val before = columns.queueBlock!!.width

        model.setQueueWidth(500)
        settle()
        layOut(columns, 8 * minColumn)

        assertTrue(columns.queueBlock!!.width != before)
        assertEquals(JBUI.scale(500) - 2 * padding, columns.queueBlock!!.width)
    }

    fun testDraggingTheHandleOfTheQueueOnTheRightToTheLeftMakesItWider() {
        model.setQueueSide(QueueSide.RIGHT)
        settle()
        val columns = laidOut()
        val edge = columns.queueEdgeX()!!
        val listener = columns.queueResizing.listener
        val start = columns.queueBlock!!.width + 2 * padding

        listener.mousePressed(mouse(columns, java.awt.event.MouseEvent.MOUSE_PRESSED, edge))
        listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, edge - 40))

        assertEquals(((start + 40) / JBUI.scale(1f)).toInt(), model.queueWidth.value)
    }

    fun testNoHandleWorksWithOneColumn() {
        val columns = laidOut(width = minColumn + 5)

        assertFalse(columns.queueResizing.inZone(columns.width / 2))
        columns.queueResizing.listener.mousePressed(mouse(columns, java.awt.event.MouseEvent.MOUSE_PRESSED, columns.width / 2))
        columns.queueResizing.listener.mouseDragged(mouse(columns, java.awt.event.MouseEvent.MOUSE_DRAGGED, columns.width / 2 + 30))
        assertEquals(0, model.queueWidth.value)
    }

    // The events of the real flow, in their order: the model publishes the snapshot, the notifier evaluates it at once and asks for the flash,
    // and the view, which collects the same flow in a task of the event queue, makes the row of the queue only after that.
    fun testATerminalThatStartsToWaitFlashesItsQueueRowThoughTheRowIsMadeAfterTheFlashWasAsked() {
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val fixture =
            NotifierFixture(flasher = flashes, queueInView = { QueueSight.IDE_ACTIVE }).also {
                com.intellij.openapi.util.Disposer
                    .register(testRootDisposable, it.notifier)
            }
        val columns = columnsOn(fixture.projects, flashes = flashes)
        val target = TerminalTarget(one.id, "o1")
        val before = one.copy(terminals = listOf(working("o1")))
        val after = one.copy(terminals = listOf(waiting("o1", AgentState.FINISHED, 1_000)))
        fixture.update(before)
        settle()
        layOut(columns)

        fixture.update(after)
        assertEquals("the queue row is not made yet", 1, columns.queueBlock!!.rows.size)
        settle()
        layOut(columns)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertEquals(2, columns.queueBlock!!.rows.size)
        assertNotNull("the queue row flashes", columns.queueBlock!!.rows[1].flash)
        assertNull(
            "the project row does not",
            columns.blocks[1]
                .rows
                .first { it.key == "o1" }
                .flash,
        )
        assertEquals(emptyList<Any>(), fixture.alerts.balloons)
        assertNotNull(target)
    }

    fun testWithoutTheQueueTheRowOfTheTerminalInItsProjectBlockFlashesAsBefore() {
        service<AiAgentDashboardSettings>().showQueue = false
        settle()
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val columns = columnsOn(MutableStateFlow(projects), flashes = flashes)
        layOut(columns)

        flashes.call(TerminalTarget(one.id, "o3"), AgentState.YOUR_TURN)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertNull(columns.queueBlock)
        assertNotNull(
            columns.blocks[0]
                .rows
                .first { it.key == "o3" }
                .flash,
        )
    }

    fun testTheFlashMovesFromTheProjectRowToTheQueueRowWhenTheQueueRowAppearsLater() {
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val flow = MutableStateFlow(listOf(one.copy(terminals = listOf(working("o3")))))
        val columns = columnsOn(flow, flashes = flashes)
        layOut(columns)
        flashes.call(TerminalTarget(one.id, "o3"), AgentState.YOUR_TURN)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()
        assertNotNull(
            "without a queue row the project row flashes",
            columns.blocks[1]
                .rows
                .first { it.key == "o3" }
                .flash,
        )

        flow.value = listOf(one.copy(terminals = listOf(waiting("o3", AgentState.YOUR_TURN, 1_000))))
        settle()
        layOut(columns)

        assertNotNull(columns.queueBlock!!.rows[1].flash)
        assertNull(
            columns.blocks[1]
                .rows
                .first { it.key == "o3" }
                .flash,
        )
    }

    // The view with the flashes and the frame flasher of the test, and the clicks that it switches by.
    private fun clickingView(
        flashes: RowFlashes,
        entries: List<ProjectEntry> = projects,
    ): AiAgentDashboardColumns {
        val columns =
            AiAgentDashboardColumns(
                alpha.id,
                model,
                MutableStateFlow(entries),
                { projectId, terminalId -> navigated.add(projectId to terminalId) },
                { projectId -> raised.add(projectId) },
                { id, beforeId -> moved.add(id to beforeId) },
                { projectId, terminalId, beforeId -> movedTerminals.add(Triple(projectId, terminalId, beforeId)) },
                testRootDisposable,
                flashes = flashes,
                navigateFromQueue = { projectId, terminalId ->
                    navigated.add(projectId to terminalId)
                    queueNavigated.add(projectId to terminalId)
                },
            )
        columns.pointerLocation = { null }
        settle()
        layOut(columns)
        return columns
    }

    fun testAClickOnAnOrdinaryTerminalRowFlashesNoRow() {
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val columns = clickingView(flashes)

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.blocks[1].rows[1])), 1)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertEquals(1, navigated.size)
        assertEquals("an ordinary row makes the ordinary switch", emptyList<Pair<String, String>>(), queueNavigated)
        assertEquals(emptyList<RowFlashes.Level>(), flashes.levels())
    }

    fun testAClickOnAQueueRowFlashesTheRowOfTheTerminalInItsProjectBlockInBlueAndNotTheQueueRow() {
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val columns = clickingView(flashes)

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.queueBlock!!.rows[1])), 1)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        val own = columns.blocks[1].rows.first { it.key == "o3" }
        val blue = JBUI.CurrentTheme.DefaultTabs.underlineColor()
        assertEquals(listOf(blue.red, blue.green, blue.blue), own.flash!!.let { listOf(it.red, it.green, it.blue) })
        assertEquals(
            RowFlashStyle.alpha(
                1f,
                com.intellij.ui.JBColor
                    .isBright(),
            ),
            own.flash!!.alpha,
        )
        assertTrue(
            "the other rows stay",
            columns.blocks
                .flatMap { it.rows }
                .filter { it !== own }
                .all { it.flash == null },
        )
    }

    fun testTheBlueFlashSurvivesTheEndOfTheWaitThatTheClickCauses() {
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val columns = clickingView(flashes)
        val target = TerminalTarget(one.id, "o3")
        flashes.call(target, AgentState.YOUR_TURN)

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.queueBlock!!.rows[1])), 1)
        flashes.end(target)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertNotNull(
            columns.blocks[1]
                .rows
                .first { it.key == "o3" }
                .flash,
        )
        assertNull("the queue row has no flash of its wait any more", columns.queueBlock!!.rows[1].flash)
    }

    fun testTheProjectRowFlashesInBlueWhenTheProjectIsCollapsed() {
        model.setProjectCollapsed(one.id, true)
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true })
        val columns = clickingView(flashes)

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.queueBlock!!.rows[1])), 1)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertNotNull(columns.blocks[1].header.flash)
        assertEquals(1, columns.blocks[1].rows.size)
    }

    fun testWithTheFlashesOffAClickOnAQueueRowFlashesNoRowButStillSwitches() {
        var time = 10_000L
        val flashes = RowFlashes({ time }, { true }, { false })
        val columns = clickingView(flashes)

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.queueBlock!!.rows[1])), 1)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertEquals(1, navigated.size)
        assertTrue(columns.blocks.flatMap { it.rows }.all { it.flash == null })
    }

    // The time of a wait that asks is a time of the entry: the focus mark of the row, the click and the seen terminal do not hide it, in the rows of the
    // project block and in the rows of the Queue.
    fun testTheWaitingTimeOfAnAgentThatAsksStaysInBothRowsWhileTheTerminalHasTheFocus() {
        var time = 100_000L
        val asking = one.copy(terminals = listOf(waiting("o1", AgentState.YOUR_TURN, 40_000)))
        val columns = columnsOn(MutableStateFlow(listOf(asking)), clock = { time })
        layOut(columns)
        val view = javax.swing.JPanel()
        model.terminalHeldBy = { if (it === view) TerminalTarget(one.id, "o1") else null }

        fun times() = listOf(columns.queueBlock!!.rows[1], columns.blocks[1].rows[1]).map { it.waitText(time) }

        assertEquals(listOf("1m", "1m"), times())
        model.focusOwnerChanged(view)
        settle()
        time += 120_000
        columns.refreshWaits()
        assertTrue("the row of the focused terminal is marked", columns.blocks[1].rows[1].marked)
        assertEquals(listOf("3m", "3m"), times())
        model.focusOwnerChanged(null)
        settle()
        assertEquals(listOf("3m", "3m"), times())
    }

    // The name of a terminal whose wait the user has not looked at is bold, in the rows of the project block and of the Queue; read, it is not.
    private fun nameAttributesOf(row: ColumnRow) = fragmentsOf(row).first().second

    fun testTheNameOfAnUnreadTerminalIsBoldInBothRowsAndAReadOneIsNot() {
        val unread = one.copy(terminals = listOf(waiting("o1", AgentState.YOUR_TURN, 1_000).copy(unread = true)))
        val read = one.copy(terminals = listOf(waiting("o1", AgentState.YOUR_TURN, 1_000)))
        val flow = MutableStateFlow(listOf(unread))
        val columns = columnsOn(flow)
        layOut(columns)

        assertEquals(SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES, nameAttributesOf(columns.queueBlock!!.rows[1]))
        assertEquals(SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES, nameAttributesOf(columns.blocks[1].rows[1]))
        val bold = columns.queueBlock!!.rows[1]
        assertTrue("the font of the text is bold", bold.shownText().isNotEmpty())

        flow.value = listOf(read)
        settle()
        layOut(columns)

        assertEquals(SimpleTextAttributes.REGULAR_ATTRIBUTES, nameAttributesOf(columns.queueBlock!!.rows[1]))
        assertEquals(SimpleTextAttributes.REGULAR_ATTRIBUTES, nameAttributesOf(columns.blocks[1].rows[1]))
        assertEquals("a read Your Turn stays in the queue", 2, columns.queueBlock!!.rows.size)
    }

    fun testTheTextOfAnUnreadNameIsFittedWithTheBoldFont() {
        val long = "very-long-terminal-name-".repeat(6)
        val unread =
            one.copy(
                terminals =
                    listOf(
                        TerminalEntry("o1", long, TerminalState.RUNNING, codex, AgentState.YOUR_TURN, waitingSince = 1_000, unread = true),
                    ),
            )
        val columns = columnsOn(MutableStateFlow(listOf(unread)))
        layOut(columns)
        val row = columns.queueBlock!!.rows[1]

        val parts = fragmentsOf(row)
        assertEquals(true, parts.first().second.style and SimpleTextAttributes.STYLE_BOLD != 0)
        assertTrue("the name is cut with an ellipsis in the room of the row", row.shownText().first().endsWith("…"))
    }

    // The row of the Queue paints the icon of the project between the two names, and the name of the project in the plain text of a project row.
    fun testTheQueueRowShowsTheNameOfTheProjectPlainAndPaintsItsIconWhenThereIsRoom() {
        // The widest column of the layout: the names, the icon with its gaps, the time and the mark all fit.
        val columns = laidOut(width = 10 * minColumn)
        val row = columns.queueBlock!!.rows[1]

        val fragments = fragmentsOf(row)
        assertEquals(listOf("tab o3", "one"), fragments.map { it.first })
        assertEquals(SimpleTextAttributes.REGULAR_ATTRIBUTES, fragments[1].second)
        val fit = row.shownFit().first
        assertTrue("the icon of the project stands between the names", fit.iconShown)
        assertEquals(listOf("tab o3", "one"), fit.texts)
        assertEquals(
            "a project block row has no icon of the kind",
            false,
            columns.blocks[1]
                .rows[1]
                .shownFit()
                .first.iconShown,
        )
    }

    fun testANarrowQueueRowCutsTheNameOfTheProjectThenDropsItKeepingTheIconThenDropsTheIconAndCutsTheTerminal() {
        val long =
            ProjectEntry(
                "/work/long",
                "a-project-with-a-long-name",
                "/work/long",
                terminals = listOf(waiting("w9", AgentState.FAILED, 500)),
            )
        val columns = laidOut(listOf(long), width = JBUI.scale(300))
        val row = columns.queueBlock!!.rows[1]
        val metrics = row.getFontMetrics(row.font)
        val icon = RowPresentation.iconOf(long)
        val iconRoom = JBUI.scale(12) + icon.iconWidth
        val terminalWidth = metrics.stringWidth("tab w9")
        val parts = row.parts()

        fun fitIn(room: Int) = fitQueueRow(parts, room, iconRoom, row.iconTextGap) { text, _ -> metrics.stringWidth(text) }

        assertTrue(
            "the whole row fits in a column",
            fitIn(JBUI.scale(300)).let {
                it.iconShown &&
                    it.texts[1] == "a-project-with-a-long-name"
            },
        )
        val cut = fitIn(terminalWidth + iconRoom + row.iconTextGap + JBUI.scale(70))
        assertTrue(cut.iconShown && cut.texts[1].endsWith("…"))
        val iconOnly = fitIn(terminalWidth + iconRoom)
        assertEquals(listOf("tab w9", ""), iconOnly.texts)
        assertTrue(iconOnly.iconShown)
        val none = fitIn(terminalWidth - JBUI.scale(5))
        assertFalse(none.iconShown)
        assertEquals("", none.texts[1])
        assertTrue(none.texts[0].endsWith("…"))
    }
}
