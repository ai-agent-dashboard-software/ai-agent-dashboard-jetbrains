package tools.automatis.aiagentdashboard

import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import javax.swing.SwingUtilities
import kotlin.math.abs

/**
 * The place of the arrow of a project row in the columns, in Focus Mode and without it. The mode lists no arrow, so the row reserves
 * no room for one: the state icon of the project row stands where the arrow would stand, in the line of the marks of the terminal rows
 * below it, the name may use the room that the arrow would take, and nothing at the right edge of the row is the arrow. Without the
 * mode the arrow, its room and the place of the icon before it are as they were.
 */
internal class AiAgentDashboardFocusArrowSlotTest : ColumnsTestCase() {
    private val working = TerminalEntry("t1", "busy", TerminalState.RUNNING, claude, AgentState.WORKING)
    private val waiting = TerminalEntry("t2", "your turn", TerminalState.RUNNING, claude, AgentState.YOUR_TURN)
    private val idle = TerminalEntry("t3", "idle", TerminalState.RUNNING, claude, AgentState.IDLE)

    // The terminal that works is not listed in Focus Mode, so the project row shows the icon of work, and the terminal that waits is
    // listed and has its mark.
    private val project = ProjectEntry("/work/one", "one", "/work/one", terminals = listOf(working, waiting, idle))

    private fun columnsAt(
        width: Int,
        entry: ProjectEntry = project,
    ): AiAgentDashboardColumns {
        val columns = columnsOn(MutableStateFlow(listOf(entry)))
        layOut(columns, width)
        return columns
    }

    private fun ColumnRow.markCentre(): Int = markLeft() + HarnessMarks.width(markScale) / 2

    private fun ColumnRow.summaryCentre(): Int = summaryLeft() + summaryWidth() / 2

    private fun AiAgentDashboardColumns.markCentreOfTheFirstTerminalRow(): Int =
        blocks
            .single()
            .rows[1]
            .markCentre()

    fun testInFocusModeTheProjectRowHasNoArrowAndReservesNoRoomForIt() {
        model.setFocusMode(true)
        val header = columnsAt(JBUI.scale(330)).blocks.single().header
        val withoutTerminals = columnsAt(JBUI.scale(330), project.copy(terminals = emptyList())).blocks.single().header

        assertEquals(Arrow.NONE, header.arrow)
        assertEquals("the same room at the right edge as a row that never has an arrow", withoutTerminals.ipad.right, header.ipad.right)
    }

    fun testARowWithoutAnArrowHasNoArrowAreaAndTheIconAndTheMarksStandWhereTheArrowStoodWithoutTheMode() {
        val shown = columnsAt(JBUI.scale(330)).blocks.single().header
        // The views follow the model, so the arrow is read while it is shown.
        val arrowCentre = shown.arrowArea().first + arrowPlaceWidth() / 2
        assertEquals(arrowPlaceWidth(), shown.arrowArea().count())

        model.setFocusMode(true)
        val columns = columnsAt(JBUI.scale(330))
        val header = columns.blocks.single().header
        val terminal = columns.blocks.single().rows[1]
        val withoutTerminals = columnsAt(JBUI.scale(330), project.copy(terminals = emptyList())).blocks.single().header

        for (row in listOf(header, terminal, withoutTerminals)) {
            assertTrue("no arrow area: ${row.arrowArea()}", row.arrowArea().isEmpty())
        }
        assertTrue("the icon is centred where the arrow stood", abs(header.summaryCentre() - arrowCentre) <= 1)
        assertTrue("the marks are centred where the arrow stood", abs(terminal.markCentre() - arrowCentre) <= 1)
    }

    fun testInFocusModeTheStateIconOfTheProjectRowStandsInTheLineOfTheMarksOfTheTerminalRows() {
        model.setFocusMode(true)
        val columns = columnsAt(JBUI.scale(330))
        val header = columns.blocks.single().header

        assertEquals(AgentState.WORKING, header.summary)
        assertSame(
            HarnessMarks.icon(claude),
            columns.blocks
                .single()
                .rows[1]
                .markIcon(),
        )
        val markCentre = columns.markCentreOfTheFirstTerminalRow()
        assertTrue(
            "the icon stands at ${header.summaryCentre()}, the marks at $markCentre",
            abs(header.summaryCentre() - markCentre) <= 1,
        )
        assertTrue("the icon is inside the row", header.summaryLeft() >= 0 && header.summaryLeft() + header.summaryWidth() <= header.width)
    }

    private fun textEndOf(row: ColumnRow) = row.textLeft() + row.getFontMetrics(row.font).stringWidth(row.shownText().joinToString(""))

    fun testInFocusModeTheNameMayUseTheRoomThatTheArrowTookAndStillEndsBeforeTheIcon() {
        val name = textWiderThan("one", JBUI.scale(330))
        val long = project.copy(name = name)
        model.setProjectCollapsed(long.id, true)
        val collapsed = columnsAt(JBUI.scale(330), long).blocks.single().header
        val endWithTheArrow = textEndOf(collapsed)
        model.setProjectCollapsed(long.id, false)
        model.setFocusMode(true)
        val header = columnsAt(JBUI.scale(330), long).blocks.single().header

        assertTrue("a long name is cut", header.shownText().joinToString("").length < name.length)
        assertTrue("the text ends a gap before the icon", textEndOf(header) + header.iconTextGap <= header.summaryLeft())
        assertTrue("the text ends further right than before the arrow", textEndOf(header) > endWithTheArrow)
    }

    fun testInFocusModeNothingAtTheRightEdgeOfTheProjectRowIsAnArrow() {
        model.setFocusMode(true)
        val columns = columnsAt(JBUI.scale(330))
        val header = columns.blocks.single().header

        for (x in 0 until header.width) {
            assertFalse("x $x", header.arrowContains(x))
            val point = SwingUtilities.convertPoint(header, x, header.height / 2, columns)
            assertEquals("x $x is the project row", project, columns.projectAt(point.x, point.y))
        }
    }

    fun testInFocusModeAClickWhereTheArrowWasAndOnTheIconSwitchesToTheFirstListedTerminal() {
        model.setFocusMode(true)
        val columns = columnsAt(JBUI.scale(330))
        val header = columns.blocks.single().header

        for (x in listOf(header.width - 1, columns.markCentreOfTheFirstTerminalRow(), header.summaryCentre())) {
            navigated.clear()
            val point = SwingUtilities.convertPoint(header, x, header.height / 2, columns)
            columns.pointer.pressAndRelease(released(columns, point), 1)

            assertEquals("x $x", listOf(project.id to "t2"), navigated)
            assertEquals(emptySet<String>(), model.collapsedProjects.value)
        }
    }

    fun testTheToolTipOfTheProjectRowIsTheSameAtEveryPointOfTheRowInFocusMode() {
        model.setFocusMode(true)
        val columns = columnsAt(JBUI.scale(330))
        val header = columns.blocks.single().header
        val tips =
            listOf(1, header.summaryCentre(), header.width - 1).map {
                val point = SwingUtilities.convertPoint(header, it, header.height / 2, columns)
                columns.getToolTipText(released(columns, point))
            }

        assertEquals(1, tips.distinct().size)
    }

    // The columns share the model, so a row is read before the model changes again.
    private fun assertTheArrowHasItsRoomAndItsArea(
        header: ColumnRow,
        arrow: Arrow,
    ) {
        val withoutArrow = columnsAt(JBUI.scale(330), project.copy(terminals = emptyList())).blocks.single().header
        assertEquals(arrow, header.arrow)
        assertEquals(arrowPlaceWidth(), header.ipad.right - withoutArrow.ipad.right)
        assertEquals(header.width - header.ipad.right until header.width - withoutArrow.ipad.right, header.arrowArea())
        assertTrue(header.arrowContains(header.arrowArea().first))
        assertTrue(header.arrowContains(header.arrowArea().last))
        assertFalse(header.arrowContains(header.arrowArea().first - 1))
    }

    fun testWithoutTheModeTheArrowKeepsItsRoomItsAreaAndTheIconStandsBeforeIt() {
        val expanded = columnsAt(JBUI.scale(330)).blocks.single()
        assertTheArrowHasItsRoomAndItsArea(expanded.header, Arrow.EXPANDED)
        val arrowCentre = expanded.header.arrowArea().first + arrowPlaceWidth() / 2
        assertTrue("the marks stand under the arrow", abs(expanded.rows[1].markCentre() - arrowCentre) <= 1)

        model.setProjectCollapsed(project.id, true)
        val collapsed = columnsAt(JBUI.scale(330)).blocks.single().header
        assertTheArrowHasItsRoomAndItsArea(collapsed, Arrow.COLLAPSED)
        assertEquals(AgentState.YOUR_TURN, collapsed.summary)
        assertEquals(
            "the icon ends a gap before the arrow",
            collapsed.arrowArea().first - collapsed.iconTextGap,
            collapsed.summaryLeft() + collapsed.summaryWidth(),
        )
    }
}
