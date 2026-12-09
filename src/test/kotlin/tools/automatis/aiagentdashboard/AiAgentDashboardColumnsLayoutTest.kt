package tools.automatis.aiagentdashboard

import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Dimension
import javax.swing.JScrollPane
import javax.swing.JViewport

/** How the columns put the blocks of the projects in columns, and where they draw their lines. */
internal class AiAgentDashboardColumnsLayoutTest : ColumnsTestCase() {
    private val minColumn = JBUI.scale(220)
    private val maxColumn = JBUI.scale(320)
    private val padding = JBUI.scale(12)

    // Project i has i terminals, so that the blocks have different heights: the heights show that no line is shared.
    private fun project(index: Int) =
        ProjectEntry(
            "/work/p$index",
            "p$index",
            "/work/p$index",
            terminals = (1..index).map { TerminalEntry("p$index-t$it", "tab $it", TerminalState.RUNNING) },
        )

    // The lower block is in the column of the upper one, a small gap below it.
    private fun assertStandsUnder(
        columns: AiAgentDashboardColumns,
        upper: Int,
        lower: Int,
    ) {
        val above = columns.blocks[upper]
        val below = columns.blocks[lower]
        assertEquals("the column of block $lower", above.x, below.x)
        assertTrue("block $lower under block $upper", below.y - (above.y + above.height) in 1..JBUI.scale(20))
    }

    private fun columnsOfProjects(count: Int) = columnsOn(MutableStateFlow((0 until count).map(::project)))

    private fun columnOf(
        columns: AiAgentDashboardColumns,
        block: Int,
    ) = columns.blocks[block].let { (it.x - columns.insets.left - padding) / currentColumnWidth(columns) }

    // The width of a column, found from the places of the blocks, which are a padding inside the column.
    private fun currentColumnWidth(columns: AiAgentDashboardColumns) = columns.blocks[0].width + 2 * padding

    // A scrollbar that takes room, as the classic one does; the one of the test look may float over the view.
    private val barRoom = JBUI.scale(15)

    private fun paneWithOpaqueBarAround(columns: AiAgentDashboardColumns) =
        JScrollPane(columns).also {
            it.verticalScrollBar.isOpaque = true
            it.verticalScrollBar.preferredSize = Dimension(barRoom, 0)
        }

    // The layouts of the scroll pane, of its viewport and of the view, in the order in which Swing runs them. Returns the
    // number of the columns that hold a block.
    private fun usedColumns(
        pane: JScrollPane,
        view: AiAgentDashboardColumns,
        innerWidth: Int,
        height: Int,
    ): Int {
        pane.setSize(innerWidth + pane.insets.left + pane.insets.right, height)
        pane.doLayout()
        pane.viewport.doLayout()
        view.doLayout()
        return view.blocks
            .map { it.x }
            .distinct()
            .size
    }

    fun testAViewWithoutBlocksNeedsOnlyItsInsets() {
        val columns = columnsOn(MutableStateFlow(emptyList()))
        layOut(columns, width = 5 * minColumn)

        val insets = columns.insets
        assertEquals(Dimension(insets.left + insets.right, insets.top + insets.bottom), columns.preferredSize)
    }

    fun testTheNumberOfColumnsIsTheNumberOfMinimumColumnsThatFitInTheWidth() {
        val columns = columnsOfProjects(8)

        for ((width, expected) in listOf(
            minColumn to 1,
            2 * minColumn - 1 to 1,
            2 * minColumn to 2,
            3 * minColumn - 1 to 2,
            3 * minColumn to 3,
            5 * minColumn + 7 to 5,
        )) {
            layOut(columns, width)
            assertEquals(
                "width $width",
                expected,
                columns.blocks
                    .map { it.x }
                    .distinct()
                    .size,
            )
        }
    }

    fun testEveryBlockStandsDirectlyUnderThePreviousBlockOfItsColumn() {
        val columns = columnsOn(MutableStateFlow(projectsWithTerminals(5, 1, 1, 1, 1, 1, 1)))
        layOut(columns, width = 3 * minColumn + 5)

        assertEquals(listOf(0, 1, 2, 1, 2, 1, 2), columns.blocks.indices.map { columnOf(columns, it) })
        val gap = columns.blocks[3].y - (columns.blocks[1].y + columns.blocks[1].height)
        assertTrue("a small gap", gap in 1..JBUI.scale(20))
        for (index in 3 until 7) {
            val above = columns.blocks[index - 2]
            assertEquals("block $index under block ${index - 2}", above.y + above.height + gap, columns.blocks[index].y)
            assertEquals(above.x, columns.blocks[index].x)
        }
        assertEquals(
            "the first blocks start at the top",
            listOf(columns.insets.top),
            columns.blocks
                .take(3)
                .map { it.y }
                .distinct(),
        )
    }

    // Four columns, one project with four terminals and four with one: the fifth block does not go under the first one.
    fun testTheNextBlockGoesToTheShortestColumnAndFollowsTheHeightsWhenAProjectGetsMoreTerminals() {
        val flow = MutableStateFlow(projectsWithTerminals(4, 1, 1, 1, 1))
        val columns = columnsOn(flow)
        layOut(columns, width = 4 * minColumn)

        assertEquals(listOf(0, 1, 2, 3, 1), columns.blocks.indices.map { columnOf(columns, it) })
        assertStandsUnder(columns, upper = 1, lower = 4)
        val blocks = columns.blocks
        val rows = blocks.map { it.rows }

        flow.value = projectsWithTerminals(4, 5, 1, 1, 1)
        settle()
        layOut(columns, width = 4 * minColumn)

        assertEquals(listOf(0, 1, 2, 3, 2), columns.blocks.indices.map { columnOf(columns, it) })
        assertEquals("the same blocks", blocks.map(System::identityHashCode), columns.blocks.map(System::identityHashCode))
        assertEquals(
            "the rows of the blocks that did not change are the same",
            listOf(0, 2, 3, 4).map { rows[it].map(System::identityHashCode) },
            listOf(0, 2, 3, 4).map { columns.blocks[it].rows.map(System::identityHashCode) },
        )
        assertStandsUnder(columns, upper = 2, lower = 4)
        assertEquals(listOf("/work/q0", "/work/q1", "/work/q2", "/work/q3", "/work/q4"), columns.blocks.map { it.key })
    }

    fun testWhenColumnsAreEquallyHighTheLeftmostOneTakesTheNextBlock() {
        val columns = columnsOn(MutableStateFlow(projectsWithTerminals(1, 1, 1, 1, 1, 1, 1)))
        layOut(columns, width = 3 * minColumn)

        assertEquals(listOf(0, 1, 2, 0, 1, 2, 0), columns.blocks.indices.map { columnOf(columns, it) })
    }

    fun testASingleColumnIsAPlainStackInTheOrderOfTheProjects() {
        val columns = columnsOn(MutableStateFlow(projectsWithTerminals(4, 1, 2, 1)))
        layOut(columns, width = minColumn + 20)

        assertEquals(
            1,
            columns.blocks
                .map { it.x }
                .distinct()
                .size,
        )
        for (index in 1 until 4) {
            assertTrue(
                "block $index below block ${index - 1}",
                columns.blocks[index].y >= columns.blocks[index - 1].y + columns.blocks[index - 1].height,
            )
        }
        assertEquals((0 until 4).map { "/work/q$it" }, columns.blocks.map { it.key })
    }

    fun testFewerBlocksThanColumnsStandInTheFirstColumnsInOrder() {
        val columns = columnsOn(MutableStateFlow(projectsWithTerminals(6, 1)))
        layOut(columns, width = 5 * minColumn)

        assertEquals(listOf(0, 1), columns.blocks.indices.map { columnOf(columns, it) })
        assertEquals(columns.insets.top, columns.blocks[1].y)
    }

    fun testAResizeThatChangesTheNumberOfColumnsPlacesTheBlocksAgainByTheSameRule() {
        val columns = columnsOn(MutableStateFlow(projectsWithTerminals(4, 1, 1, 1, 1)))
        val blocks = columns.blocks

        layOut(columns, width = 4 * minColumn)
        assertEquals(listOf(0, 1, 2, 3, 1), blocks.indices.map { columnOf(columns, it) })
        layOut(columns, width = 3 * minColumn)
        assertEquals(listOf(0, 1, 2, 1, 2), blocks.indices.map { columnOf(columns, it) })
        layOut(columns, width = 4 * minColumn)
        assertEquals(listOf(0, 1, 2, 3, 1), blocks.indices.map { columnOf(columns, it) })
        assertEquals(blocks.map(System::identityHashCode), columns.blocks.map(System::identityHashCode))
    }

    fun testThePreferredHeightIsTheHeightOfTheTallestColumn() {
        val columns = columnsOn(MutableStateFlow(projectsWithTerminals(4, 1, 1, 1, 1, 1, 1, 1)))
        layOut(columns, width = 3 * minColumn)

        val bottoms =
            columns.blocks
                .groupBy { it.x }
                .values
                .map { blocks -> blocks.maxOf { it.y + it.height } }
        assertTrue("the columns are uneven", bottoms.distinct().size > 1)
        assertEquals(bottoms.max() + columns.insets.bottom, columns.preferredSize.height)
    }

    fun testThereIsNoSharedLineHeightSoABlockUnderAShortBlockCanBeHigherThanOneUnderATallBlock() {
        val columns = columnsOfProjects(4)
        layOut(columns, width = 2 * minColumn)

        // Blocks 0 and 2 are in column 0, blocks 1 and 3 in column 1. Block 0 is a row high and block 1 is two rows high.
        assertTrue(columns.blocks[2].y < columns.blocks[3].y)
    }

    fun testTheOrderOfTheBlocksIsTheOrderOfTheProjectsAtEveryWidth() {
        val columns = columnsOfProjects(6)

        for (width in listOf(minColumn / 2, minColumn, 2 * minColumn, 3 * minColumn, 4 * minColumn + 30, 10 * minColumn)) {
            layOut(columns, width)
            assertEquals("width $width", (0 until 6).map { "/work/p$it" }, columns.blocks.map { it.key })
        }
    }

    fun testTheColumnsShareTheWidthEquallyUpToTheMaximumAndTheRestStaysEmptyOnTheRight() {
        val columns = columnsOfProjects(5)

        layOut(columns, width = 3 * minColumn + 40)
        assertEquals("three columns share the width", (3 * minColumn + 40) / 3, currentColumnWidth(columns))

        val wide = 10 * maxColumn
        layOut(columns, width = wide)
        assertEquals("the maximum", maxColumn, currentColumnWidth(columns))
        assertEquals(
            "five columns of the maximum",
            5,
            columns.blocks
                .map { it.x }
                .distinct()
                .size,
        )
        val right = columns.blocks.maxOf { it.x + it.width + padding }
        assertEquals(5 * maxColumn, right)
        assertTrue(right < wide)
    }

    // Two projects on a wide panel: the width is shared by the two columns that hold a block, up to the maximum.
    fun testFewBlocksOnAWidePanelShareTheWidthAmongTheColumnsThatHoldThem() {
        val columns = columnsOfProjects(2)

        layOut(columns, width = 2 * minColumn + 60)
        assertEquals(minColumn + 30, currentColumnWidth(columns))

        layOut(columns, width = 6 * maxColumn)
        assertEquals(maxColumn, currentColumnWidth(columns))
    }

    fun testAPanelNarrowerThanOneMinimumColumnShrinksTheSingleColumnToItsWidth() {
        val columns = columnsOfProjects(3)

        val narrow = minColumn / 2
        layOut(columns, width = narrow)

        assertEquals(narrow, currentColumnWidth(columns))
        assertEquals(listOf(columns.insets.left + padding), columns.blocks.map { it.x }.distinct())
        assertEquals(narrow - 2 * padding, columns.blocks[0].width)
        assertTrue(columns.blocks[1].y > columns.blocks[0].y)
    }

    // A panel that is narrower than two minimum columns has one column, which is a list: it takes all the width and has no maximum.
    fun testASingleColumnInAPanelNarrowerThanTwoMinimumColumnsTakesTheWholeWidth() {
        val columns = columnsOfProjects(3)

        for (width in listOf(minColumn, minColumn + 1, maxColumn - 1, maxColumn, maxColumn + 1, 2 * minColumn - 1)) {
            layOut(columns, width = width)

            assertEquals(
                "width $width",
                1,
                columns.blocks
                    .map { it.x }
                    .distinct()
                    .size,
            )
            assertEquals("width $width", width, currentColumnWidth(columns))
            assertEquals("width $width", width - 2 * padding, columns.blocks[0].width)
            assertEquals("the blocks are as wide as the view", columns.blocks[0].width, columns.blocks[2].width)
        }
    }

    // The same rule with the scroll pane: the room of an opaque scrollbar is not part of the width, and the column takes all that is left.
    fun testTheSingleColumnTakesTheWidthThatIsLeftWhenTheScrollbarTakesRoom() {
        val columns = columnsOfProjects(8)
        val pane = paneWithOpaqueBarAround(columns)
        val innerWidth = maxColumn + JBUI.scale(40)

        assertEquals(1, usedColumns(pane, columns, innerWidth, height = 100))

        assertEquals(innerWidth - barRoom, currentColumnWidth(columns))
    }

    // From two minimum columns the present rule stays: the columns share the width up to the maximum.
    fun testFromTwoMinimumColumnsThePresentRuleStays() {
        val columns = columnsOfProjects(5)

        layOut(columns, width = 2 * minColumn)
        assertEquals(
            2,
            columns.blocks
                .map { it.x }
                .distinct()
                .size,
        )
        assertEquals(minColumn, currentColumnWidth(columns))

        layOut(columns, width = 2 * minColumn + 30)
        assertEquals(
            2,
            columns.blocks
                .map { it.x }
                .distinct()
                .size,
        )
        assertEquals(minColumn + 15, currentColumnWidth(columns))
    }

    // One project in a wide panel: unchanged. Its column has the maximum width and the rest stays empty on the right; in a panel
    // that is narrower than two minimum columns it takes the whole width, like every single column.
    fun testOneProjectInAWidePanelKeepsItsColumnAtTheMaximumWidth() {
        val columns = columnsOfProjects(1)

        for (width in listOf(2 * minColumn, 3 * maxColumn, 10 * maxColumn)) {
            layOut(columns, width = width)

            assertEquals("width $width", maxColumn, currentColumnWidth(columns))
            assertEquals(
                "width $width",
                1,
                columns.blocks
                    .map { it.x }
                    .distinct()
                    .size,
            )
        }
        layOut(columns, width = 2 * minColumn - 1)
        assertEquals(2 * minColumn - 1, currentColumnWidth(columns))
    }

    fun testABlockMovesToAnotherColumnWhenThePanelIsResizedAndKeepsItsComponentsAndRows() {
        val columns = columnsOfProjects(4)
        layOut(columns, width = 4 * minColumn)
        val blocks = columns.blocks
        val rows = blocks.map { it.rows }
        assertEquals(listOf(0, 1, 2, 3), blocks.indices.map { columnOf(columns, it) })

        layOut(columns, width = 2 * minColumn)

        assertEquals(listOf(0, 1, 0, 1), blocks.indices.map { columnOf(columns, it) })
        assertEquals(blocks.map(System::identityHashCode), columns.blocks.map(System::identityHashCode))
        assertEquals(rows.flatten().map(System::identityHashCode), columns.blocks.flatMap { it.rows }.map(System::identityHashCode))
    }

    fun testAnUpdateThatKeepsTheStructureDoesNotMoveTheBlocksOfTheLayout() {
        val flow = MutableStateFlow((0 until 4).map(::project))
        val columns = columnsOn(flow)
        layOut(columns, width = 2 * minColumn)
        val places = columns.blocks.map { it.bounds }

        flow.value = flow.value.map { it.copy(terminals = it.terminals.map { terminal -> terminal.copy(title = "renamed") }) }
        settle()
        layOut(columns, width = 2 * minColumn)

        assertEquals(places, columns.blocks.map { it.bounds })
    }

    fun testASeparatorRunsBetweenEveryTwoColumnsOverTheWholeHeightOfTheView() {
        val columns = columnsOfProjects(7)
        layOut(columns, width = 3 * minColumn + 5)
        val columnWidth = currentColumnWidth(columns)

        val separators = columns.separators()

        assertEquals("between three columns", 2, separators.size)
        assertEquals(listOf(columnWidth, 2 * columnWidth), separators.map { it.x - columns.insets.left })
        val inset = JBUI.scale(6)
        for (line in separators) {
            assertEquals("the inset of the card of the queue at the top", inset, line.y)
            assertEquals(
                "to the inset at the bottom of the viewport, which is taller than the short content",
                columns.height - 2 * inset,
                line.height,
            )
            assertEquals(JBUI.scale(1), line.width)
        }
    }

    // The content is taller than the viewport and scrolls: the lines are as high as the content.
    fun testSeparatorsOfTallScrollingContentRunOverTheHeightOfTheContent() {
        val columns = columnsOfProjects(7)
        layOut(columns, width = 3 * minColumn + 5)
        val contentBottom = columns.blocks.maxOf { it.y + it.height }
        val inset = JBUI.scale(6)
        columns.size = java.awt.Dimension(columns.width, contentBottom / 2)

        for (line in columns.separators()) {
            assertEquals(inset, line.y)
            assertEquals("down to the content, as the card of the queue goes", contentBottom + inset - 2 * inset, line.height)
        }
    }

    // One column holds a single tall block and another holds several short ones: the lines stand at the left edges of the
    // columns and run down to the lowest block of any column.
    fun testSeparatorsOfUnevenColumnsStandAtTheColumnEdgesOverTheHeightOfTheTallestColumn() {
        val columns = columnsOn(MutableStateFlow(projectsWithTerminals(9, 1, 1, 1, 1)))
        layOut(columns, width = 3 * minColumn)
        val columnWidth = currentColumnWidth(columns)

        assertEquals(listOf(0, 1, 2, 1, 2), columns.blocks.indices.map { columnOf(columns, it) })
        val separators = columns.separators()

        assertEquals(listOf(columnWidth, 2 * columnWidth), separators.map { it.x - columns.insets.left })
        val lowest = columns.blocks.maxOf { it.y + it.height }
        assertEquals(columns.blocks[0].y + columns.blocks[0].height, lowest)
        val inset = JBUI.scale(6)
        for (line in separators) assertEquals(Math.max(columns.height, lowest + inset) - 2 * inset, line.height)
    }

    // The lines are read from the places of the blocks, not worked out again from their preferred sizes at every paint.
    fun testTheSeparatorsAreReadFromTheBoundsOfTheBlocks() {
        val columns = columnsOfProjects(3)
        layOut(columns, width = 3 * minColumn)
        columns.blocks[1].setBounds(500, 40, 100, 70)
        columns.blocks[2].setBounds(900, 60, 100, 300)

        val separators = columns.separators()

        assertEquals(listOf(500 - padding, 900 - padding), separators.map { it.x })
        for (line in separators) {
            assertEquals(JBUI.scale(6), line.y)
            assertEquals(
                "the view is taller than the lowest block, so to the bottom of the view",
                columns.height - 2 * JBUI.scale(6),
                line.height,
            )
        }
    }

    fun testThereIsNoSeparatorBeforeTheFirstColumnAfterTheLastOneOrInASingleColumn() {
        val columns = columnsOfProjects(2)

        layOut(columns, width = 5 * minColumn)
        assertEquals("two columns hold a block, so one line", 1, columns.separators().size)
        assertTrue("it is inside the used width", columns.separators().single().x < columns.blocks.maxOf { it.x + it.width })

        layOut(columns, width = minColumn + 10)
        assertEquals("a single column", emptyList<Any>(), columns.separators())
        layOut(columns, width = minColumn / 3)
        assertEquals("a narrow single column", emptyList<Any>(), columns.separators())
        assertEquals(emptyList<Any>(), columnsOfProjects(1).also { layOut(it, 8 * minColumn) }.separators())
        assertEquals(emptyList<Any>(), columnsOn(MutableStateFlow(emptyList())).separators())
    }

    // The only lines of the view are the vertical ones between the columns: none runs under a project row, whatever the width
    // and whatever the blocks hold, and the rows below the header keep a little room under it.
    fun testNoLineRunsUnderTheProjectRowAndTheSeparatorsAreTheVerticalLinesBetweenTheColumnsOnly() {
        val columns = columnsOfProjects(4)

        for (width in listOf(minColumn / 3, minColumn, 2 * minColumn, 4 * minColumn)) {
            layOut(columns, width)
            val used =
                columns.blocks
                    .map { it.x }
                    .distinct()
                    .size
            val separators = columns.separators()
            assertEquals("width $width", used - 1, separators.size)
            for (line in separators) {
                assertEquals(JBUI.scale(1), line.width)
                assertTrue("vertical", line.height > line.width)
                assertTrue("between the blocks of two columns", columns.blocks.none { it.x < line.x && line.x < it.x + it.width })
            }
        }
        layOut(columns, 2 * minColumn)
        val block = columns.blocks[3]
        assertEquals("room under the header", JBUI.scale(3), block.rows[1].y - (block.header.y + block.header.height))
    }

    // The columns that need the scrollbar are laid out in the width of the scroll pane without the room of the scrollbar, so the
    // lines stand at the edges of the columns that are laid out.
    fun testTheSeparatorsStandAtTheEdgesOfTheLaidOutColumnsWhenTheScrollbarTakesRoomFromTheWidth() {
        val columns = columnsOn(MutableStateFlow((0 until 6).map(::project)))
        val pane = paneWithOpaqueBarAround(columns)
        pane.setSize(3 * minColumn + barRoom / 2, JBUI.scale(100))
        val inner = pane.width - pane.insets.left - pane.insets.right

        layOut(columns, inner)

        val edges =
            columns.blocks
                .map { it.x - padding }
                .distinct()
                .sorted()
        assertEquals("the room of the scrollbar leaves two columns, not three", 2, edges.size)
        assertEquals(edges.drop(1), columns.separators().map { it.x })
    }

    // 440 pixels hold two columns of 220. Two short projects fit in the height, so there is no scrollbar and no room is left
    // out; the same width with columns that need scrolling leaves out the room of the scrollbar and holds one column.
    fun testTheRoomOfTheScrollbarIsLeftOutOnlyWhenTheColumnsInTheFullWidthNeedScrolling() {
        val short = columnsOfProjects(2)
        val tall = columnsOn(MutableStateFlow(listOf(alpha.copy(terminals = project(40).terminals), beta)))
        val shortPane = paneWithOpaqueBarAround(short)
        val tallPane = paneWithOpaqueBarAround(tall)

        assertEquals(2, usedColumns(shortPane, short, 2 * minColumn, 600))
        assertEquals(1, usedColumns(tallPane, tall, 2 * minColumn, 600))
        assertEquals("the room is left out, but two columns still fit", 2, usedColumns(tallPane, tall, 2 * minColumn + barRoom, 600))
        assertFalse(shortPane.verticalScrollBar.isVisible)
        assertTrue(tallPane.verticalScrollBar.isVisible)
    }

    // The columns that fit in the height of the pane get the whole width. When they need the scrollbar and it takes room, the
    // number of the columns is the one of the width without the room, and the scrollbar that appears changes nothing.
    fun testTheNumberOfColumnsDoesNotChangeWhenTheScrollbarAppears() {
        fun projectsWith(
            count: Int,
            terminalCount: Int,
            prefix: String,
        ) = (0 until count).map { index ->
            ProjectEntry(
                "/work/$prefix$index",
                "$prefix$index",
                "/work/$prefix$index",
                terminals = (1..terminalCount).map { TerminalEntry("$prefix$index-t$it", "tab $it", TerminalState.RUNNING) },
            )
        }
        val short = columnsOn(MutableStateFlow(projectsWith(3, 0, "s")))
        val tall = columnsOn(MutableStateFlow(projectsWith(8, 40, "t")))
        val shortPane = paneWithOpaqueBarAround(short)
        val tallPane = paneWithOpaqueBarAround(tall)

        for (width in (minColumn / 2)..(6 * minColumn) step 3) {
            val withoutBar = usedColumns(shortPane, short, width, 300)
            val withBar = usedColumns(tallPane, tall, width, 300)
            assertEquals("short, at $width", minOf(maxOf(width / minColumn, 1), 3), withoutBar)
            assertEquals("tall, at $width", minOf(maxOf((width - barRoom) / minColumn, 1), 8), withBar)
            assertEquals("a second pass changes nothing at $width", withBar, usedColumns(tallPane, tall, width, 300))
            assertEquals("a second pass changes nothing at $width", withoutBar, usedColumns(shortPane, short, width, 300))
        }
        assertFalse(shortPane.verticalScrollBar.isVisible)
        assertTrue("the tall view needs the scrollbar", tallPane.verticalScrollBar.isVisible)
    }

    fun testAProjectWithManyTerminalsHasABlockAsTallAsItsRows() {
        val many = (1..40).map { TerminalEntry("t$it", "tab $it", TerminalState.RUNNING) }
        val columns = columnsOn(MutableStateFlow(listOf(alpha.copy(terminals = many), beta)))

        layOut(columns, width = 2 * minColumn)

        val block = columns.blocks[0]
        assertEquals(41, block.rows.size)
        assertTrue(block.height >= 41 * block.rows[0].preferredSize.height)
        assertTrue(block.height > columns.blocks[1].height)
    }

    fun testTheViewTracksTheWidthOfItsViewportAndTheNumberOfColumnsChangesItsHeight() {
        val columns = columnsOfProjects(6)
        val viewport = JViewport()
        viewport.view = columns

        viewport.size = Dimension(6 * maxColumn, 300)
        val wide = columns.preferredSize
        viewport.size = Dimension(minColumn, 300)
        val narrow = columns.preferredSize

        assertTrue(columns.scrollableTracksViewportWidth)
        assertTrue("narrow ${narrow.height}, wide ${wide.height}", narrow.height > wide.height)
    }

    fun testTheViewFillsAViewportThatIsTallerThanTheColumnsAndScrollsOtherwise() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        val viewport = JViewport()
        viewport.view = columns

        viewport.size = Dimension(2 * minColumn, 10 * minColumn)
        assertTrue(columns.scrollableTracksViewportHeight)
        viewport.size = Dimension(2 * minColumn, JBUI.scale(20))
        assertFalse(columns.scrollableTracksViewportHeight)
    }
}
