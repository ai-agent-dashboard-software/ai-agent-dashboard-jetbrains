package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.ui.SimpleTextAttributes
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.model.newTestModel
import tools.automatis.aiagentdashboard.window.TestProjectWindows

/** The mark of a project whose IDE window is minimized: the name in italic and the grey text after it. */
internal class AiAgentDashboardPanelMinimizedTest : ColumnsTestCase() {
    private fun panelOn(
        flow: MutableStateFlow<List<ProjectEntry>>,
        currentProjectId: String = alpha.id,
    ): AiAgentDashboardPanel {
        val parent = Disposer.newDisposable(testRootDisposable, "panel parent")
        val panel = AiAgentDashboardPanel(model, currentProjectId, parent, flow)
        settle()
        return panel
    }

    private fun rowsOf(panel: AiAgentDashboardPanel): List<ColumnRow> = panel.columns.blocks.flatMap { it.rows }

    fun testAMinimizedProjectHasItalicNameAndGreyMinimizedTextAfterTheLocationHint() {
        val first = ProjectEntry("/work/a/shop", "shop", "/work/a/shop", minimized = true)
        val second = ProjectEntry("/work/b/shop", "shop", "/work/b/shop")
        val panel = panelOn(MutableStateFlow(listOf(first, second)), currentProjectId = alpha.id)

        assertEquals(
            listOf(
                "shop" to SimpleTextAttributes.REGULAR_ITALIC_ATTRIBUTES,
                " /work/a/shop" to SimpleTextAttributes.GRAYED_ATTRIBUTES,
                " minimized" to SimpleTextAttributes.GRAYED_ATTRIBUTES,
            ),
            fragmentsOf(rowsOf(panel)[0]),
        )
    }

    fun testAMinimizedProjectWithoutAHintHasTheGreyTextRightAfterTheName() {
        val panel = panelOn(MutableStateFlow(listOf(alpha.copy(terminals = emptyList()), beta.copy(minimized = true))))

        assertEquals(
            listOf("beta" to SimpleTextAttributes.REGULAR_ITALIC_ATTRIBUTES, " minimized" to SimpleTextAttributes.GRAYED_ATTRIBUTES),
            fragmentsOf(rowsOf(panel)[1]),
        )
    }

    fun testAProjectThatIsNotMinimizedHasAnUprightNameAndNoText() {
        val panel = panelOn(MutableStateFlow(listOf(alpha.copy(terminals = emptyList()), beta)))

        assertEquals(listOf("beta" to SimpleTextAttributes.REGULAR_ATTRIBUTES), fragmentsOf(rowsOf(panel)[1]))
    }

    fun testTheCurrentProjectThatIsMinimizedIsBoldAndItalic() {
        val panel =
            panelOn(MutableStateFlow(listOf(alpha.copy(minimized = true, terminals = emptyList()), beta)), currentProjectId = alpha.id)

        val (name, attributes) = fragmentsOf(rowsOf(panel)[0]).first()
        assertEquals("alpha", name)
        assertEquals(SimpleTextAttributes.STYLE_BOLD or SimpleTextAttributes.STYLE_ITALIC, attributes.fontStyle)
    }

    fun testAHiddenProjectThatIsMinimizedShowsNoMark() {
        model.setHiddenGroupExpanded(true)
        val panel = panelOn(MutableStateFlow(listOf(alpha.copy(terminals = emptyList()), beta.copy(hidden = true, minimized = true))))

        assertEquals(listOf("beta" to SimpleTextAttributes.REGULAR_ATTRIBUTES), fragmentsOf(rowsOf(panel).last()))
    }

    // Only the row of the project changes: the rows of the terminal and of the other blocks stay as they are, in every panel. Both
    // panels show the same model.
    fun testAChangeOfTheFlagRefreshesOnlyTheProjectRowInEveryPanel() {
        val windows = TestProjectWindows()
        val windowsModel = newTestModel(testRootDisposable, windows)
        windowsModel.setTerminals(project, listOf(TerminalEntry("t1", "bash", TerminalState.RUNNING)))
        val panels =
            (1..2).map {
                AiAgentDashboardPanel(
                    windowsModel,
                    AiAgentDashboardModel.idOf(project),
                    Disposer.newDisposable(testRootDisposable, "panel $it"),
                )
            }
        settle()
        val rowsBefore = panels.map(::rowsOf)
        val terminalRowFragments = panels.map { fragmentsOf(rowsOf(it)[1]) }
        assertEquals(2, rowsBefore[0].size)
        assertFalse((rowsBefore[0][0].item as ProjectEntry).minimized)

        windows.minimize(project)
        settle()

        panels.forEachIndexed { index, panel ->
            val rows = rowsOf(panel)
            assertEquals(rowsBefore[index].map(System::identityHashCode), rows.map(System::identityHashCode))
            assertEquals(true, (rows[0].item as ProjectEntry).minimized)
            assertTrue(textOf(rows[0]).endsWith("minimized"))
            assertEquals(terminalRowFragments[index], fragmentsOf(rows[1]))
        }
    }
}
