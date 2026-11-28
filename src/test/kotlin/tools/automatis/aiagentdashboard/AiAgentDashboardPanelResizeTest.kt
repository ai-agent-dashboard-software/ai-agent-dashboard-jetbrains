package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.event.ComponentEvent
import javax.swing.JScrollPane
import javax.swing.SwingUtilities

/** The panel asks the columns to lay themselves out again when the scroll pane that holds them changes its width. */
internal class AiAgentDashboardPanelResizeTest : ColumnsTestCase() {
    // The number of the columns follows the width of the scroll pane, and a change of that width does not always change the
    // width of the view, for example when the scroll pane gets narrower by the room of the scrollbar and the scrollbar goes.
    fun testAChangeOfTheWidthOfTheScrollPaneAsksTheColumnsForALayout() {
        val panel =
            AiAgentDashboardPanel(model, alpha.id, Disposer.newDisposable(testRootDisposable, "panel"), MutableStateFlow(listOf(alpha)))
        settle()
        val columns = panel.columns
        val scrollPane = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, columns) as JScrollPane
        val requests = recordRepaintRequests()

        scrollPane.componentListeners.forEach { it.componentResized(ComponentEvent(scrollPane, ComponentEvent.COMPONENT_RESIZED)) }

        assertTrue(columns in requests.invalid)
        assertFalse("the scroll pane itself is not asked for anything", scrollPane in requests.invalid)
    }
}
