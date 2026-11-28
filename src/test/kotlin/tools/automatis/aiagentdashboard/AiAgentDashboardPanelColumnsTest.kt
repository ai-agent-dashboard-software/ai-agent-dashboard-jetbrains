package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.ui.NewUI
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import javax.swing.JScrollPane

/** The panel holds the columns, the only layout, in a scroll pane, and every panel of the model has its own columns. */
internal class AiAgentDashboardPanelColumnsTest : ColumnsTestCase() {
    private val withTerminal =
        ProjectEntry("/work/one", "one", "/work/one", terminals = listOf(TerminalEntry("t1", "bash", TerminalState.RUNNING)))
    private val without = ProjectEntry("/work/two", "two", "/work/two")

    private fun panelOn(
        flow: MutableStateFlow<List<ProjectEntry>>,
        parent: Disposable = Disposer.newDisposable(testRootDisposable, "panel parent"),
    ): AiAgentDashboardPanel {
        val panel = AiAgentDashboardPanel(model, withTerminal.id, parent, flow)
        settle()
        return panel
    }

    fun testThePanelHoldsTheColumnsInAScrollPaneAndTheOneTimeMessageOutsideIt() {
        val panel = panelOn(MutableStateFlow(listOf(withTerminal, without)))

        val scrollPane = panel.components.filterIsInstance<JScrollPane>().single()
        assertEquals(listOf<java.awt.Component>(panel.onboarding, scrollPane), panel.components.toList())
        assertSame(panel.columns, scrollPane.viewport.view)
        assertEquals(listOf(listOf(withTerminal, withTerminal.terminals[0]), listOf(without)), itemsOf(panel.columns))
    }

    fun testEveryPanelHasItsOwnColumnsAndEveryOneFollowsTheList() {
        val flow = MutableStateFlow(listOf(withTerminal))
        val first = panelOn(flow)
        val second = panelOn(flow)

        flow.value = listOf(withTerminal, without)
        settle()

        assertNotSame(first.columns, second.columns)
        assertEquals(2, first.columns.blocks.size)
        assertEquals(2, second.columns.blocks.size)
    }

    fun testDisposingThePanelDisposesTheColumnsToo() {
        val parent = Disposer.newDisposable(testRootDisposable, "panel parent")
        val flow = MutableStateFlow(listOf(withTerminal))
        val columns = panelOn(flow, parent).columns

        Disposer.dispose(parent)
        flow.value = listOf(withTerminal, without)
        settle()

        assertEquals("the columns are not updated any more", 1, columns.blocks.size)
        assertFalse(columns.pointer.gestureListener in columns.mouseMotionListeners)
        assertFalse(columns.hoverListener in columns.mouseMotionListeners)
    }

    // The new UI draws no line under the title of a tool window like this one, and the classic UI draws one itself.
    fun testTheNewUiGetsALineUnderTheTitleAndTheClassicUiGetsNone() {
        val panel = panelOn(MutableStateFlow(listOf(withTerminal)))

        val lineHeight = panel.insets.top

        if (NewUI.isEnabled()) assertEquals(JBUI.scale(1), lineHeight) else assertEquals(0, lineHeight)
        assertEquals(0, panel.insets.left + panel.insets.right + panel.insets.bottom)
    }
}
