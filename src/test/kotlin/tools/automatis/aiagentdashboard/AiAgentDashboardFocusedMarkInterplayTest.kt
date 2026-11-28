package tools.automatis.aiagentdashboard

import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import javax.swing.JPanel
import kotlin.math.abs

/**
 * The terminal that has the keyboard focus is listed in Focus Mode, and the rows have the mark of their harness at the right edge,
 * in the line of the place where the arrow of a project row would stand, which has none in the mode. The two must not disturb each
 * other: the row of the focused terminal has its mark where every row has it, a focus move that adds or removes that row moves nothing
 * else sideways, the icon of work of the project row stands in the line of the marks, and the row of a focused terminal without a
 * harness ends at the same edge and has no mark.
 */
internal class AiAgentDashboardFocusedMarkInterplayTest : ColumnsTestCase() {
    private fun terminal(
        id: String,
        state: AgentState,
    ) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, claude, state)

    private val bareShell = TerminalEntry("a3", "tab a3", TerminalState.RUNNING)

    // One agent works, which will have the focus; another works; one is idle; and a bareShell. The project row shows the icon of work.
    private val project =
        ProjectEntry(
            "/work/one",
            "one",
            "/work/one",
            terminals =
                listOf(
                    terminal("a1", AgentState.WORKING),
                    terminal("a2", AgentState.IDLE),
                    bareShell,
                    terminal("a5", AgentState.WORKING),
                ),
        )

    private val views = listOf("a1", "a2", "a3", "a5").associateWith { JPanel() }
    private val editor = JPanel()

    override fun setUp() {
        super.setUp()
        val held = views.entries.associate { (id, view) -> view to TerminalTarget(project.id, id) }
        model.terminalHeldBy = { held[it] }
        model.setFocusMode(true)
    }

    private fun focus(id: String?) {
        model.focusOwnerChanged(if (id == null) editor else views.getValue(id))
        settle()
    }

    private fun columnsAt(width: Int): AiAgentDashboardColumns {
        val columns = columnsOn(MutableStateFlow(listOf(project)))
        layOut(columns, width)
        return columns
    }

    private fun ids(columns: AiAgentDashboardColumns): List<String> =
        columns.blocks
            .single()
            .rows
            .drop(1)
            .map { (it.item as TerminalEntry).id }

    private fun rowOf(
        columns: AiAgentDashboardColumns,
        id: String,
    ): ColumnRow =
        columns.blocks
            .single()
            .rows
            .first { (it.item as? TerminalEntry)?.id == id }

    // The places that must not move sideways when a row comes or goes.
    private fun places(columns: AiAgentDashboardColumns): List<Any> {
        val block = columns.blocks.single()
        val header = block.header
        return listOf(header.summaryLeft(), header.arrowArea(), header.ipad.right) +
            block.rows
                .drop(1)
                .map { it.markLeft() to it.ipad.right }
                .distinct()
    }

    fun testTheRowOfTheFocusedWorkingTerminalHasItsMarkWhereEveryRowHasItAndNothingElseMovesSidewaysAtEveryWidthAndScale() {
        for (factor in listOf(1f, 1.5f)) {
            val base = JBUIScale.scale(1f)
            JBUIScale.setUserScaleFactorForTest(base * factor)
            try {
                for (width in listOf(330, 220)) {
                    val what = "scale $factor, width $width"
                    val columns = columnsAt(JBUI.scale(width))
                    assertEquals(what, listOf("a2"), ids(columns))
                    val before = places(columns)
                    val markLeft = rowOf(columns, "a2").markLeft()

                    focus("a1")
                    layOut(columns, JBUI.scale(width))

                    assertEquals(what, listOf("a1", "a2"), ids(columns))
                    val focused = rowOf(columns, "a1")
                    assertEquals("$what: the mark of the focused row", markLeft, focused.markLeft())
                    assertSame(what, HarnessMarks.icon(claude), focused.markIcon())
                    assertEquals(what, before, places(columns))
                    assertEquals(what, AgentState.WORKING, focused.agentIcon.state)
                    assertTrue("$what: the focus mark", focused.marked)

                    // The icon of work of the project row stands in the place of the arrow, which the mode does not show, and so in the
                    // line of the marks of the rows below, which are on different rows.
                    val header = columns.blocks.single().header
                    assertEquals(what, Arrow.NONE, header.arrow)
                    assertEquals(what, AgentState.WORKING, header.summary)
                    val summaryCentre = header.summaryLeft() + header.summaryWidth() / 2
                    val markCentre = focused.markLeft() + HarnessMarks.width(focused.markScale) / 2
                    assertTrue("$what: the icon of work at $summaryCentre, the marks at $markCentre", abs(summaryCentre - markCentre) <= 1)

                    focus(null)
                    layOut(columns, JBUI.scale(width))
                    assertEquals(what, before, places(columns))
                    assertEquals(what, listOf("a2"), ids(columns))
                }
            } finally {
                JBUIScale.setUserScaleFactorForTest(base)
            }
        }
    }

    fun testAFocusedTerminalWithoutAHarnessIsListedHasNoMarkAndEndsAtTheSameEdge() {
        val columns = columnsAt(JBUI.scale(330))
        val idle = rowOf(columns, "a2")

        focus("a3")
        layOut(columns, JBUI.scale(330))

        assertEquals(listOf("a2", "a3"), ids(columns).sorted())
        val row = rowOf(columns, "a3")
        assertNull("no mark", row.markIcon())
        assertEquals(idle.markLeft(), row.markLeft())
        assertEquals("the same right edge for the text", idle.ipad.right, row.ipad.right)
        assertTrue(row.marked)
        assertNull(row.toolTip)
    }

    fun testTheToolTipAndTheAccessibleDescriptionOfTheFocusedRowAreThoseOfAnyRow() {
        val columns = columnsAt(JBUI.scale(330))
        val other = rowOf(columns, "a2")

        focus("a1")
        layOut(columns, JBUI.scale(330))

        val focused = rowOf(columns, "a1")
        assertEquals("Claude Code", focused.toolTip)
        assertEquals(other.toolTip, focused.toolTip)
        assertEquals("Claude Code", focused.accessibleContext.accessibleDescription)
        assertEquals(other.accessibleContext.accessibleDescription, focused.accessibleContext.accessibleDescription)
    }

    fun testAClickAtTheRightEdgeOfTheProjectRowInTheColumnsStaysABodyClickWhileTheFocusedRowIsListed() {
        val columns = columnsAt(JBUI.scale(330))
        focus("a1")
        layOut(columns, JBUI.scale(330))
        val header = columns.blocks.single().header

        assertEquals(Arrow.NONE, header.arrow)
        assertFalse("no arrow at the right edge", header.arrowContains(header.width - header.ipad.right))
    }
}
