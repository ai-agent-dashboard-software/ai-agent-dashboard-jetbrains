package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.newTestModel
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.awt.AWTEvent
import java.awt.Dimension
import java.awt.event.InputMethodEvent
import java.awt.event.MouseEvent
import java.awt.im.InputContext
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ToolTipManager

/**
 * What the panel leaves behind in Swing, in the JDK and in the platform. A reference from there to a component of the plugin keeps
 * the class loader of the plugin in memory after an update without a restart.
 */
class AiAgentDashboardUnloadTest : BasePlatformTestCase() {
    private val alpha = ProjectEntry("/work/alpha", "alpha", "/work/alpha")

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
    }

    fun testTheToolTipManagerLetsGoOfTheColumnsOfThePanelWhenItsDisposableIsDisposed() {
        val parent = parent()
        val panel = AiAgentDashboardPanel(newTestModel(testRootDisposable), alpha.id, parent, MutableStateFlow(listOf(alpha)))

        assertTrue(toolTipManagersOf(panel.columns).isNotEmpty())

        Disposer.dispose(parent)

        assertEquals(emptyList<Any>(), toolTipManagersOf(panel.columns))
    }

    // The manager lists itself among the mouse motion listeners of a component that the pointer entered, and unregisterComponent
    // does not remove it from there. It is removed only when the manager clears its tracking of that component, which is what the
    // next test looks at. What the manager does with a pending tooltip is in ToolTipTrackingTest.
    fun testTheToolTipManagerStopsTrackingTheColumnsWhenTheirDisposableIsDisposed() {
        val parent = parent()
        val columns = columnsOn(parent)
        pointerMovesInto(columns)
        assertTrue("the manager tracks the columns", ToolTipManager.sharedInstance() in columns.mouseMotionListeners)

        Disposer.dispose(parent)

        assertEquals(emptyList<Any>(), toolTipManagersOf(columns))
    }

    // A component that has input methods on becomes the client of the input method of the platform when it gets the focus, and the
    // platform can keep it after a temporary loss of the focus. The tests send an input method event up to the input context of the
    // window of the component, which is how the platform learns of a component, and see whether the component lets it through.
    fun testTheColumnsTakeNoPartInInputMethods() {
        val columns =
            AiAgentDashboardColumns(
                alpha.id,
                newTestModel(testRootDisposable),
                MutableStateFlow(listOf(alpha)),
                { _, _ -> },
                {},
                { _, _ -> },
                { _, _, _ -> },
                parent(),
            )

        assertTrue("the check sees a component that has input methods", reachesInputContext(JPanel()))
        assertFalse(reachesInputContext(columns))
    }

    // A headless test has no pointer, and asking Swing for it throws. The view asks when it gets mouse events.
    private fun columnsOn(parent: Disposable) =
        AiAgentDashboardColumns(
            alpha.id,
            newTestModel(testRootDisposable),
            MutableStateFlow(listOf(alpha)),
            { _, _ -> },
            {},
            { _, _ -> },
            { _, _, _ -> },
            parent,
        ).also { it.pointerLocation = { null } }

    private fun toolTipManagersOf(component: JComponent) =
        (component.mouseListeners.toList() + component.mouseMotionListeners).filter { it is ToolTipManager }

    private fun mouseEvent(
        component: JComponent,
        id: Int,
    ) = MouseEvent(component, id, System.currentTimeMillis(), 0, 5, 5, 0, false)

    // The pointer enters the component and moves in it, as the toolkit reports it to the listeners of the component.
    private fun pointerMovesInto(component: JComponent) {
        component.size = Dimension(200, 100)
        component.dispatchEvent(mouseEvent(component, MouseEvent.MOUSE_ENTERED))
        component.dispatchEvent(mouseEvent(component, MouseEvent.MOUSE_MOVED))
    }

    private fun parent() = Disposer.newDisposable(testRootDisposable, "parent of the view")

    private fun reachesInputContext(component: JComponent): Boolean {
        val received = mutableListOf<AWTEvent>()
        val context =
            object : InputContext() {
                override fun dispatchEvent(event: AWTEvent) {
                    received += event
                }
            }
        val window =
            object : JPanel() {
                override fun getInputContext(): InputContext = context
            }
        window.add(component)

        component.dispatchEvent(InputMethodEvent(component, InputMethodEvent.INPUT_METHOD_TEXT_CHANGED, null, 0, null, null))

        return received.isNotEmpty()
    }
}
