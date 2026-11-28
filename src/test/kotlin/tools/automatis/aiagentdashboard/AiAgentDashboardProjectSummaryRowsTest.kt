package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import javax.swing.JComponent
import javax.swing.SwingUtilities

/**
 * The state that the row of a collapsed project shows after its name and its grey number: where the icon stands,
 * what its arrival, change and going cost, and what a click on it does. The tests ask for the repaint and call
 * the handlers; they never paint.
 */
internal class AiAgentDashboardProjectSummaryRowsTest : ColumnsTestCase() {
    // Long enough to be cut in the widest column at any scale of the IDE, whose width the test names as 330 unscaled pixels: the font of a
    // test does not grow with the scale as the column does, so the name grows until it is wider than that width. The name is bounded to
    // 256 units by the cut.
    private val longName
        get() =
            textWiderThan(
                "pinecone-gallery-the-game-with-a-very-long-name-and-then-it-goes-on-for-a-good-while-more-and-more-and-more",
                JBUI.scale(330),
            )

    private fun terminalsIn(vararg states: AgentState) =
        states.mapIndexed { index, state ->
            TerminalEntry("t$index", "tab $index", TerminalState.RUNNING, claude.takeIf { state != AgentState.NONE }, state)
        }

    private fun projectWith(
        vararg states: AgentState,
        name: String = "mine",
        hidden: Boolean = false,
    ) = ProjectEntry("/work/$name", name, "/work/$name", terminals = terminalsIn(*states), hidden = hidden)

    private fun collapse(
        project: ProjectEntry,
        collapsed: Boolean = true,
    ) {
        model.setProjectCollapsed(project.id, collapsed)
        settle()
    }

    private fun headerOf(columns: AiAgentDashboardColumns): ColumnRow = rowOf(columns, 0, 0)

    // What is shown and when.

    fun testACollapsedProjectShowsTheMostImportantStateOfItsTerminalsInTheColumns() {
        val project = projectWith(AgentState.WORKING, AgentState.FINISHED, AgentState.IDLE)
        collapse(project)

        val columns = columnsOn(MutableStateFlow(listOf(project)))

        assertEquals(AgentState.FINISHED, headerOf(columns).summary)
    }

    fun testAnExpandedProjectShowsNoSummaryAndItsTerminalsShowTheirOwnIcons() {
        val project = projectWith(AgentState.WORKING, AgentState.YOUR_TURN)

        val columns = columnsOn(MutableStateFlow(listOf(project)))

        assertEquals(AgentState.NONE, headerOf(columns).summary)
        assertEquals(AgentState.YOUR_TURN, (rowOf(columns, 0, 2).icon as ColumnRow.AgentIcon).state)
    }

    fun testAProjectWhoseTerminalsAreAllIdleOrWithoutAHarnessShowsNothingWhenItIsCollapsed() {
        val project = projectWith(AgentState.IDLE, AgentState.NONE, AgentState.IDLE)
        collapse(project)

        val columns = columnsOn(MutableStateFlow(listOf(project)))

        assertEquals(AgentState.NONE, headerOf(columns).summary)
    }

    fun testHiddenProjectsAndTheHiddenGroupAreSilent() {
        val hidden = projectWith(AgentState.YOUR_TURN, name = "secret", hidden = true)
        val project = projectWith(AgentState.WORKING)
        collapse(project)
        model.setHiddenGroupExpanded(true)

        val columns = columnsOn(MutableStateFlow(listOf(project, hidden)))

        assertEquals(AgentState.WORKING, headerOf(columns).summary)
        val hiddenBlock = columns.blocks.last()
        assertEquals(HiddenGroup, hiddenBlock.header.item)
        assertEquals(listOf(AgentState.NONE, AgentState.NONE), hiddenBlock.rows.map { it.summary })
    }

    fun testAnotherTerminalRowNeverShowsASummary() {
        val project = projectWith(AgentState.YOUR_TURN, AgentState.WORKING)

        val columns = columnsOn(MutableStateFlow(listOf(project)))

        assertEquals(
            listOf(AgentState.NONE, AgentState.NONE, AgentState.NONE),
            columns.blocks
                .single()
                .rows
                .map { it.summary },
        )
    }

    // What a change costs.

    fun testAChangeOfTheSummaryRepaintsOnlyTheRowOfTheProjectAndAsksForNoLayout() {
        val flow = MutableStateFlow(listOf(projectWith(AgentState.IDLE, AgentState.WORKING)))
        collapse(flow.value.single())
        val columns = columnsInScrollPaneOn(flow)
        val header = headerOf(columns)
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(projectWith(AgentState.YOUR_TURN, AgentState.WORKING))
        settle()

        assertEquals(listOf<JComponent>(header), requests.dirty)
        assertEquals("no layout", emptyList<JComponent>(), requests.invalid)
        assertEquals(AgentState.YOUR_TURN, header.summary)
    }

    fun testAChangeOfAStateThatLeavesTheSummaryAsItIsRepaintsNothingInTheColumns() {
        val flow = MutableStateFlow(listOf(projectWith(AgentState.YOUR_TURN, AgentState.IDLE)))
        collapse(flow.value.single())
        val columns = columnsInScrollPaneOn(flow)
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(projectWith(AgentState.YOUR_TURN, AgentState.WORKING))
        settle()

        assertEquals(emptyList<JComponent>(), requests.dirty)
        assertEquals(emptyList<JComponent>(), requests.invalid)
        assertEquals(AgentState.YOUR_TURN, headerOf(columns).summary)
    }

    fun testAChangeInAnotherProjectDoesNotTouchTheRowOfAProject() {
        val mine = projectWith(AgentState.YOUR_TURN)
        val flow = MutableStateFlow(listOf(mine, projectWith(AgentState.IDLE, name = "zeta")))
        collapse(mine)
        collapse(flow.value[1])
        val columns = columnsInScrollPaneOn(flow)
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(mine, projectWith(AgentState.WORKING, name = "zeta"))
        settle()

        assertEquals(listOf<JComponent>(rowOf(columns, 1, 0)), requests.dirty)
    }

    fun testTheSummaryDoesNotChangeThePreferredSizeOfTheRowOrTheBlock() {
        val flow = MutableStateFlow(listOf(projectWith(AgentState.IDLE)))
        collapse(flow.value.single())
        val columns = columnsInScrollPaneOn(flow)
        val header = headerOf(columns)
        val rowSize = header.preferredSize
        val blockSize = columns.blocks.single().preferredSize

        for (state in AgentState.entries) {
            flow.value = listOf(projectWith(state))
            settle()

            assertEquals(state.name, rowSize, header.preferredSize)
            assertEquals(state.name, blockSize, columns.blocks.single().preferredSize)
        }
    }

    fun testExpandingAProjectTakesTheSummaryAwayAndRepaintsOnlyRowsThatAreStillInTheView() {
        val project = projectWith(AgentState.YOUR_TURN)
        val flow = MutableStateFlow(listOf(project))
        collapse(project)
        val columns = columnsInScrollPaneOn(flow)
        val header = headerOf(columns)
        val requests = recordRepaintRequests()
        quiet(requests)

        collapse(project, collapsed = false)

        assertEquals(AgentState.NONE, header.summary)
        assertSame("the row stays", header, headerOf(columns))
        assertTrue("no repaint of a row that left the view", requests.dirty.all { SwingUtilities.isDescendingFrom(it, columns) })
    }

    // Where the icon stands.

    private fun widthOf(
        row: ColumnRow,
        texts: List<String>,
    ): Int {
        val attributes = fragmentsOf(row).map { it.second }
        return texts.indices.sumOf { index ->
            row.getFontMetrics((row.font ?: UIUtil.getLabelFont()).deriveFont(attributes[index].fontStyle)).stringWidth(texts[index])
        }
    }

    private fun assertTheRoomIsKept(
        what: String,
        row: ColumnRow,
    ) {
        val gap = row.iconTextGap
        val textEnd = row.textLeft() + widthOf(row, row.shownText())
        val iconStart = row.summaryLeft()
        val iconEnd = iconStart + row.summaryWidth()
        assertTrue("$what: the icon has a width", row.summaryWidth() > 0)
        assertTrue("$what: the text ends at $textEnd, a gap of $gap before the icon at $iconStart", textEnd + gap <= iconStart)
        assertTrue(
            "$what: the icon ends at $iconEnd, a gap of $gap before the arrow at ${row.arrowArea().first}",
            iconEnd + gap <= row.arrowArea().first,
        )
    }

    private fun longCollapsed(): ProjectEntry {
        val project = projectWith(AgentState.YOUR_TURN, AgentState.WORKING, name = longName)
        collapse(project)
        return project
    }

    // The width is in unscaled pixels, as the widths of the columns are, so the test holds at any scale of the IDE.
    private fun headerAt(
        project: ProjectEntry,
        width: Int,
    ): ColumnRow {
        val columns = columnsOn(MutableStateFlow(listOf(project)))
        layOut(columns, JBUI.scale(width))
        return headerOf(columns)
    }

    fun testTheTextEndsBeforeTheIconAndTheIconBeforeTheArrowAtEveryWidth() {
        val project = longCollapsed()

        for (width in listOf(330, 220, 130)) assertTheRoomIsKept("at $width", headerAt(project, width))
    }

    fun testTheTextEndsBeforeTheIconAndTheIconBeforeTheArrowAtAnotherScale() {
        val scale = JBUIScale.scale(1f)
        JBUIScale.setUserScaleFactorForTest(scale * 1.5f)
        Disposer.register(testRootDisposable) { JBUIScale.setUserScaleFactorForTest(scale) }
        val project = longCollapsed()

        for (width in listOf(330, 220, 130)) assertTheRoomIsKept("at $width, scaled", headerAt(project, width))
    }

    fun testTheNameIsCutAndTheGreyNumberStaysWhereTheIconTakesItsRoom() {
        val project = longCollapsed()

        for (width in listOf(330, 220)) {
            val shown = headerAt(project, width).shownText()

            assertEquals("at $width", 2, shown.size)
            assertTrue("at $width: ${shown[0]}", shown[0].endsWith("…"))
            assertEquals("at $width", " 2", shown[1])
        }
    }

    fun testTheIconTakesRoomOutOfTheTextAndOnlyWhileItIsShown() {
        val shown = longCollapsed()
        val withIcon = headerAt(shown, 220)
        val without = headerAt(projectWith(AgentState.IDLE, AgentState.IDLE, name = longName), 220)

        assertTrue(widthOf(withIcon, withIcon.shownText()) < widthOf(without, without.shownText()))
        assertEquals(0, without.summaryWidth())
    }

    fun testARowThatFitsItsTextWithTheIconShowsItWholeAndTheIconStaysAfterItAtTheArrow() {
        val project = projectWith(AgentState.YOUR_TURN, name = "mine")
        collapse(project)

        val row = headerAt(project, 330)

        assertEquals(listOf("mine", " 1"), row.shownText())
        assertTheRoomIsKept("a short name", row)
    }

    fun testAClickOnTheIconIsAClickOnTheProjectRowAndAClickOnTheArrowStillOnlyToggles() {
        val project = projectWith(AgentState.YOUR_TURN, AgentState.IDLE)
        collapse(project)
        val columns = columnsOn(MutableStateFlow(listOf(project)))
        layOut(columns)
        val header = headerOf(columns)

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, header)), 1)
        val onTheName = navigated.toList()
        navigated.clear()
        val iconCenter = SwingUtilities.convertPoint(header, header.summaryLeft() + header.summaryWidth() / 2, header.height / 2, columns)
        columns.pointer.pressAndRelease(released(columns, iconCenter), 1)

        assertEquals(listOf(project.id to "t0"), onTheName)
        assertEquals(onTheName, navigated)
        assertEquals("the icon is part of the project row", project, columns.projectAt(iconCenter.x, iconCenter.y))
        assertFalse(header.arrowContains(header.summaryLeft() + header.summaryWidth() / 2))
    }

    fun testTheIconDoesNotMoveTheArrowAreaOrTheAlignmentOfTheTerminalRows() {
        val project = projectWith(AgentState.IDLE, AgentState.YOUR_TURN)
        val flow = MutableStateFlow(listOf(project))
        val columns = columnsOn(flow)
        layOut(columns)
        val arrowBefore = headerOf(columns).arrowArea()
        val indentBefore = rowOf(columns, 0, 1).ipad.left

        collapse(project)
        layOut(columns)
        collapse(project, collapsed = false)
        layOut(columns)

        assertEquals(arrowBefore, headerOf(columns).arrowArea())
        assertEquals(indentBefore, rowOf(columns, 0, 1).ipad.left)
    }

    fun testTheIconOfAWorkingSummaryIsTheAnimatedIconOfTheRows() {
        assertSame(AiAgentDashboardIcons.terminal(AgentState.WORKING), AiAgentDashboardIcons.terminal(AgentState.WORKING))
        assertTrue(AiAgentDashboardIcons.terminal(AgentState.WORKING) is AnimatedIcon)
    }
}
