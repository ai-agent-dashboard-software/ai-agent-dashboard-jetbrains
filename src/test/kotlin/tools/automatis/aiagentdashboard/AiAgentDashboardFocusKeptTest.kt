package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import tools.automatis.aiagentdashboard.model.AgentState
import java.awt.Component
import java.awt.event.MouseEvent
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JRootPane
import javax.swing.MenuElement
import javax.swing.MenuSelectionManager

/**
 * In Focus Mode a working terminal is listed while it has the keyboard focus, and it stays listed while the focus is inside an
 * AI Agent Dashboard panel, so that a press on its row does not remove the row that the user came from.
 */
internal class AiAgentDashboardFocusKeptTest : FocusViewTestCase() {
    private val workingView = JPanel()
    private val secondWorkingView = JPanel()
    private val editor = JPanel()

    // Both terminals work, so only the keyboard focus lists them.
    private val secondWorking = other.copy(agentState = AgentState.WORKING)

    override fun setUp() {
        super.setUp()
        model.terminalHeldBy = { component ->
            when (component) {
                workingView -> workingTarget
                secondWorkingView -> otherTarget
                else -> null
            }
        }
    }

    private fun focus(component: Component?) {
        model.focusOwnerChanged(component)
        settle()
    }

    private fun focusModePanel(): AiAgentDashboardPanel {
        model.setFocusMode(true)
        publish(projectA, projectB.copy(terminals = listOf(secondWorking)))
        return showPanel()
    }

    private val usual = listOf(idleTarget)

    fun testTheWorkingTerminalThatHasTheFocusIsListedAndStaysListedWhileTheFocusIsInThePanel() {
        val panel = focusModePanel()
        assertEquals("only the usual rule lists", usual, listed(panel))
        focus(workingView)
        layOut(panel)
        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
        val row = rowObjectOf(panel, workingTarget)
        val changes = countStructureChanges(panel)

        focus(surfaceOf(panel))
        layOut(panel)

        assertNull("the focus mark goes, the terminal does not have the focus", model.focusedTerminal.value)
        assertEquals(workingTarget, model.listedForFocus.value)
        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
        assertSame("the same row", row, rowObjectOf(panel, workingTarget))
        assertEquals("nothing was added, removed or moved", 0, changes())

        focus(workingView)
        layOut(panel)
        assertEquals(workingTarget, model.focusedTerminal.value)
        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
        assertSame(row, rowObjectOf(panel, workingTarget))

        focus(editor)
        layOut(panel)
        assertEquals("the focus went to the editor", usual, listed(panel))
        assertNull(model.listedForFocus.value)
    }

    fun testTheFocusThatGoesToTheEditorDirectlyRemovesTheRowAtOnce() {
        val panel = focusModePanel()
        focus(workingView)
        layOut(panel)

        focus(editor)
        layOut(panel)

        assertEquals(usual, listed(panel))
    }

    fun testTheFocusThatGoesThroughNullBetweenTwoOwnersKeepsTheRowAtEveryStep() {
        val panel = focusModePanel()
        focus(workingView)
        layOut(panel)
        val changes = countStructureChanges(panel)

        // The focus manager reports old owner, null, new owner.
        focus(null)
        assertEquals("null while the IDE has a focused window decides nothing", workingTarget, model.listedForFocus.value)
        assertNull(model.focusedTerminal.value)
        layOut(panel)
        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
        focus(surfaceOf(panel))
        layOut(panel)

        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
        assertEquals(0, changes())
    }

    // Nobody has the focus while the IDE is not the active application: the row stays until a component gets it.
    fun testANullOwnerDecidesNothingAboutTheListedTerminalAndOnlyTheNextOwnerDoes() {
        val panel = focusModePanel()
        focus(workingView)

        focus(null)
        layOut(panel)
        assertNull(model.focusedTerminal.value)
        assertEquals(listOf(idleTarget, workingTarget), listed(panel))

        focus(editor)
        layOut(panel)
        assertEquals(usual, listed(panel))
    }

    fun testTheFocusThatGoesToAnotherTerminalListsThatOneAndNotTheOldOne() {
        val panel = focusModePanel()
        focus(workingView)
        layOut(panel)
        assertEquals(listOf(idleTarget, workingTarget), listed(panel))

        focus(secondWorkingView)
        layOut(panel)

        assertEquals(listOf(idleTarget, otherTarget), listed(panel))
        assertEquals(otherTarget, model.listedForFocus.value)
    }

    fun testTheFocusThatGoesIntoThePanelOfAnotherWindowKeepsTheTerminalListedInEveryWindow() {
        val first = focusModePanel()
        val second = showPanel()
        focus(workingView)
        layOut(first)
        layOut(second)

        focus(surfaceOf(second))
        layOut(first)
        layOut(second)

        assertEquals(listOf(idleTarget, workingTarget), listed(first))
        assertEquals(listOf(idleTarget, workingTarget), listed(second))
        focus(editor)
        layOut(first)
        layOut(second)
        assertEquals(usual, listed(first))
        assertEquals(usual, listed(second))
    }

    // The popup of a row is a JPopupMenu with the panel as its invoker. A focusable popup makes the menu keyboard helper of Swing move the
    // focus to the root pane of the window, which is above the panel, and the helper gives it back when the menu closes. The selected
    // path of the menu selection manager is set directly, as JPopupMenu.setVisible does, and nothing is shown.
    private fun menuFrom(invoker: Component): JPopupMenu {
        val menu =
            object : JPopupMenu() {
                override fun getInvoker(): Component = invoker
            }
        return menu
    }

    // The root pane of the window that holds the panel: the one that the menu keyboard helper of Swing gives the focus to.
    private fun windowOf(panel: AiAgentDashboardPanel): JRootPane = JRootPane().also { it.contentPane.add(panel) }

    // The menu selection manager is the one of the application, so the path is cleared when the test ends.
    private fun openMenu(vararg path: MenuElement) {
        Disposer.register(testRootDisposable) { MenuSelectionManager.defaultManager().clearSelectedPath() }
        MenuSelectionManager.defaultManager().setSelectedPath(path)
    }

    fun testTheRootPaneThatTakesTheFocusWhileAMenuOfThePanelIsActiveKeepsTheRow() {
        val panel = focusModePanel()
        focus(workingView)
        layOut(panel)
        val rootPane = windowOf(panel)
        val menu = menuFrom(surfaceOf(panel))
        openMenu(menu)

        // The press moves the focus to the panel, the menu opens and the focus goes to the root pane.
        focus(surfaceOf(panel))
        focus(rootPane)
        layOut(panel)

        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
        assertNull(model.focusedTerminal.value)
        // The menu closes and the focus returns to the terminal that had it.
        MenuSelectionManager.defaultManager().clearSelectedPath()
        focus(workingView)
        layOut(panel)
        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
        assertEquals(workingTarget, model.focusedTerminal.value)
    }

    fun testTheRootPaneWhileASubMenuOfAMenuOfThePanelIsActiveKeepsTheRow() {
        val panel = focusModePanel()
        focus(workingView)
        val rootPane = windowOf(panel)
        val menu = menuFrom(surfaceOf(panel))
        val sub = JMenu("Sub")
        menu.add(sub)
        openMenu(menu, sub, sub.popupMenu)

        focus(rootPane)
        layOut(panel)

        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
    }

    // Only the root pane of the window of the invoker is where Swing parks the focus for the menu. A real owner decides at once, also
    // while the menu is open: an editor, another tool window, the component of another window.
    fun testAnotherOwnerWhileAMenuOfThePanelIsActiveRemovesTheRowAtOnce() {
        val panel = focusModePanel()
        focus(workingView)
        openMenu(menuFrom(surfaceOf(panel)))

        focus(editor)
        layOut(panel)

        assertEquals(usual, listed(panel))
    }

    fun testTheRootPaneOfAnotherWindowWhileAMenuOfThePanelIsActiveRemovesTheRow() {
        val panel = focusModePanel()
        windowOf(panel)
        focus(workingView)
        openMenu(menuFrom(surfaceOf(panel)))

        focus(JRootPane())
        layOut(panel)

        assertEquals(usual, listed(panel))
    }

    // The menu closes and Swing cannot give the focus back, for example because the component is not there any more: no focus event
    // comes, and the root pane keeps the focus. Nothing is decided, as for a null owner, and the next real owner decides.
    fun testAMenuThatClosesWhileTheRootPaneKeepsTheFocusDecidesNothingAndTheNextRealOwnerDoes() {
        val panel = focusModePanel()
        focus(workingView)
        val rootPane = windowOf(panel)
        openMenu(menuFrom(surfaceOf(panel)))
        focus(surfaceOf(panel))
        focus(rootPane)

        MenuSelectionManager.defaultManager().clearSelectedPath()
        layOut(panel)

        assertEquals(listOf(idleTarget, workingTarget), listed(panel))
        focus(editor)
        layOut(panel)
        assertEquals(usual, listed(panel))
    }

    fun testAMenuOfAnotherComponentIsNotTheMenuOfThePanelAndTheFocusToTheEditorRemovesTheRow() {
        val panel = focusModePanel()
        focus(workingView)
        openMenu(menuFrom(JPanel()))

        focus(JRootPane())
        layOut(panel)

        assertEquals("a menu of something else does not keep the row", usual, listed(panel))
        focus(workingView)
        openMenu(menuFrom(JPanel()))
        focus(editor)
        layOut(panel)
        assertEquals(usual, listed(panel))
    }

    fun testTheMainMenuBarIsNotAMenuOfThePanel() {
        val panel = focusModePanel()
        focus(workingView)
        val bar = JMenuBar()
        val menu = JMenu("File")
        bar.add(menu)
        openMenu(bar, menu)

        focus(JRootPane())
        layOut(panel)

        assertEquals(usual, listed(panel))
    }

    // The menu is closed and the focus has not come back: the root pane is not a place where the user works, so the next real owner
    // decides, and the row is gone at once.
    fun testTheRootPaneWithoutAnActiveMenuIsAnOwnerOutsideThePanelAndRemovesTheRow() {
        val panel = focusModePanel()
        focus(workingView)

        focus(JRootPane())
        layOut(panel)

        assertEquals(usual, listed(panel))
    }

    fun testWithoutFocusModeNothingChangesWhenTheFocusMoves() {
        model.setFocusMode(false)
        val panel = showPanel()
        val changes = countStructureChanges(panel)
        val row = rowObjectOf(panel, workingTarget)

        for (owner in listOf(workingView, surfaceOf(panel), null, editor, secondWorkingView)) {
            focus(owner)
            layOut(panel)
        }

        assertEquals(listOf(idleTarget, workingTarget, otherTarget), listed(panel))
        assertSame(row, rowObjectOf(panel, workingTarget))
        assertEquals(0, changes())
    }

    fun testAClickOnTheKeptRowStillSwitchesWhenTheFocusEntersThePanelBetweenPressAndRelease() {
        val panel = focusModePanel()
        focus(workingView)
        layOut(panel)
        val point = centerOf(rowBounds(panel, workingTarget)!!)

        press(panel, point)
        // The press gives the focus to the panel.
        focus(surfaceOf(panel))
        layOut(panel)
        pointerOf(panel).clickListener.onClick(mouse(surfaceOf(panel), MouseEvent.MOUSE_RELEASED, point), 1)

        assertEquals(listOf(projectA.id to working.id), navigated)
    }

    fun testADragOfTheKeptRowStartsAfterTheFocusEnteredThePanel() {
        val panel = focusModePanel()
        focus(workingView)
        layOut(panel)
        val point = centerOf(rowBounds(panel, workingTarget)!!)
        assertNotNull(dragStartAt(panel, point))

        focus(surfaceOf(panel))
        layOut(panel)

        assertEquals(workingTarget, terminalAt(panel, point))
        assertNotNull("the row is where it was, and a drag starts on it", dragStartAt(panel, point))
    }

    fun testTheWorkIconOfTheProjectDoesNotChangeWhileTheFocusMoves() {
        val panel = focusModePanel()
        val summary = flow.value.first { it.id == projectA.id }.focusSummary
        assertEquals(AgentState.WORKING, summary)

        for (owner in listOf(workingView, surfaceOf(panel), editor)) {
            focus(owner)
            layOut(panel)
            assertEquals(summary, flow.value.first { it.id == projectA.id }.focusSummary)
        }
    }
}
