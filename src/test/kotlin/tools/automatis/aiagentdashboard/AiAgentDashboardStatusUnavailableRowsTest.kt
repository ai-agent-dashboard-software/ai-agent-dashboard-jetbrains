package tools.automatis.aiagentdashboard

import com.intellij.ui.SimpleTextAttributes
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState

/**
 * A terminal whose Claude Code status cannot be read any more says so: the grey text `Claude Code status unavailable` after its name, with a
 * compact form for a narrow column, and the same words in its tooltip. The state that the row shows does not change by it.
 */
internal class AiAgentDashboardStatusUnavailableRowsTest : ColumnsTestCase() {
    private val asking = agent.copy(agentState = AgentState.YOUR_TURN, statusUnavailable = true)

    private fun rowsAt(
        width: Int,
        terminal: TerminalEntry,
    ): List<ColumnRow> {
        val columns = columnsOn(MutableStateFlow(listOf(alpha.copy(terminals = listOf(terminal)))))
        layOut(columns, width)
        return columns.blocks.flatMap { it.rows }
    }

    fun testTheRowShowsTheWarningInGreyAfterTheNameAndKeepsTheState() {
        val row = rowsAt(1000, asking)[1]

        assertEquals(
            listOf(
                "claude" to SimpleTextAttributes.REGULAR_ATTRIBUTES,
                " Claude Code status unavailable" to SimpleTextAttributes.GRAYED_ATTRIBUTES,
            ),
            fragmentsOf(row),
        )
        assertEquals(AgentState.YOUR_TURN, (row.icon as ColumnRow.AgentIcon).state)
        assertEquals("Claude Code status unavailable", row.accessibleContext.accessibleDescription)
    }

    fun testARowWithAConfirmedStatusShowsNoWarning() {
        val row = rowsAt(1000, asking.copy(statusUnavailable = false))[1]

        assertEquals("claude", textOf(row))
        assertEquals("Claude Code", row.accessibleContext.accessibleDescription)
    }

    fun testTheWarningClearsWhenTheStatusReturns() {
        val flow = MutableStateFlow(listOf(alpha.copy(terminals = listOf(asking))))
        val columns = columnsOn(flow)
        layOut(columns)
        assertEquals("claude Claude Code status unavailable", textOf(rowOf(columns, 0, 1)))

        flow.value = listOf(alpha.copy(terminals = listOf(asking.copy(statusUnavailable = false))))
        settle()
        layOut(columns)

        assertEquals("claude", textOf(rowOf(columns, 0, 1)))
    }

    fun testANarrowColumnShowsTheCompactWordAndAWideOneTheFullWarning() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha.copy(terminals = listOf(asking)))))

        // One view is laid out again at each width: the text that a row shows depends only on its width, and the scan does not depend on the
        // scale or the font of the test.
        val shown =
            (1000 downTo 1).map { width ->
                layOut(columns, width)
                rowOf(columns, 0, 1).shownText()
            }

        assertTrue("the full warning fits somewhere", shown.any { it == listOf("claude", " Claude Code status unavailable") })
        assertTrue(
            "the compact warning is shown where the full one does not fit",
            shown.any { it == listOf("claude", " status unavailable") },
        )
        assertTrue("the name keeps its room", shown.none { it.size > 1 && it[0] != "claude" && it[1].contains("Claude Code") })
    }

    fun testTheNameOfTheTerminalIsNeverCutForTheWarning() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha.copy(terminals = listOf(asking)))))

        val shown =
            (1000 downTo 1).map { width ->
                layOut(columns, width)
                rowOf(columns, 0, 1).shownText()
            }

        // The warning is shown only with the whole name; where the name is cut, the row has no warning.
        assertTrue("the name is shown whole with the warning", shown.any { it == listOf("claude", " status unavailable") })
        assertTrue("a cut name has no warning", shown.none { it.size > 1 && it[0] != "claude" })
        assertTrue("the name is cut where it does not fit", shown.any { it.size == 1 && it[0] != "claude" })
    }

    fun testTheTooltipSaysItInPlaceOfTheNameOfTheHarness() {
        assertEquals("Claude Code status unavailable", RowPresentation.terminalToolTip(asking))
        assertEquals(
            "Claude Code status unavailable · Waiting 12m",
            RowPresentation.terminalToolTip(asking.copy(waitingSince = 1_000L), 1_000L + 12 * 60_000L),
        )
        assertEquals("Claude Code · Asks", RowPresentation.terminalToolTip(asking.copy(statusUnavailable = false)))
    }

    fun testATerminalThatIsNotRunningOrHasNoHarnessShowsNoWarning() {
        assertNull(RowPresentation.statusUnavailableText(asking.copy(state = TerminalState.EXITED)))
        assertNull(RowPresentation.statusUnavailableText(asking.copy(harness = null)))
    }

    fun testTheRowIsFilledAgainWhenOnlyTheWarningChanges() {
        assertTrue(RowPresentation.terminalRowChanged(agent, agent.copy(statusUnavailable = true)))
        assertFalse(RowPresentation.terminalRowChanged(agent, agent.copy(agentState = AgentState.YOUR_TURN)))
    }
}
