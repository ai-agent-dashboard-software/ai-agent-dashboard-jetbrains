package tools.automatis.aiagentdashboard

import com.intellij.ide.ui.IdeUiService
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.util.Disposer
import com.intellij.ui.PopupHandler
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.event.InputEvent
import java.awt.event.MouseEvent

/**
 * Real mouse presses and releases dispatched to the columns of the panel, which the click listener of the platform turns into clicks.
 * What the panel does with the click is proved in [AiAgentDashboardPanelNavigationTest] without events.
 */
internal class AiAgentDashboardPanelClickTest : ColumnsTestCase() {
    // The blocks are alpha with its terminal, beta, and the Hidden group (collapsed).
    private fun withTheColumns(test: (AiAgentDashboardColumns) -> Unit) {
        val columns = columnsOn(MutableStateFlow(EveryKindOfRow.entries))
        layOut(columns, 600)
        // A headless test cannot show a popup menu, and on macOS a Ctrl-click asks for one on a project row.
        columns.mouseListeners.filterIsInstance<PopupHandler>().forEach(columns::removeMouseListener)
        test(columns)
    }

    // Presses and releases at the middle of the row. A call with a count of two sends a second press and release right
    // after the first.
    private fun click(
        columns: AiAgentDashboardColumns,
        block: Int,
        row: Int,
        count: Int = 1,
        modifiers: Int = 0,
        releaseOffset: Int = 0,
    ) {
        val point = centerOf(columns, rowOf(columns, block, row))
        // The click listener of the platform counts clicks by time and keeps the last one of any view, so every call
        // gets a time far from the one before, also across the tests.
        clock += 10_000
        for (clickNumber in 1..count) {
            val time = clock + 10 * clickNumber
            columns.dispatchEvent(
                MouseEvent(
                    columns,
                    MouseEvent.MOUSE_PRESSED,
                    time,
                    modifiers or InputEvent.BUTTON1_DOWN_MASK,
                    point.x,
                    point.y,
                    clickNumber,
                    false,
                    MouseEvent.BUTTON1,
                ),
            )
            columns.dispatchEvent(
                MouseEvent(
                    columns,
                    MouseEvent.MOUSE_RELEASED,
                    time + 1,
                    modifiers,
                    point.x + releaseOffset,
                    point.y,
                    clickNumber,
                    false,
                    MouseEvent.BUTTON1,
                ),
            )
        }
    }

    fun testAClickOnATerminalRowNavigatesOnce() =
        withTheColumns { columns ->
            click(columns, 0, 1)

            assertEquals(listOf(EveryKindOfRow.alpha.id to "t1"), navigated)
        }

    fun testEachClickOfADoubleClickOnATerminalRowNavigates() =
        withTheColumns { columns ->
            click(columns, 0, 1, count = 2)

            assertEquals(listOf(EveryKindOfRow.alpha.id to "t1", EveryKindOfRow.alpha.id to "t1"), navigated)
        }

    fun testAClickOnAProjectRowSwitchesToItsFirstTerminalOrBringsItsWindowToTheFront() =
        withTheColumns { columns ->
            click(columns, 0, 0)
            click(columns, 1, 0)

            assertEquals(listOf(EveryKindOfRow.alpha.id to "t1"), navigated)
            assertEquals(listOf(EveryKindOfRow.beta.id), raised)
        }

    fun testAClickWithAModifierKeyDoesNotNavigate() =
        withTheColumns { columns ->
            click(columns, 0, 1, modifiers = InputEvent.CTRL_DOWN_MASK)
            click(columns, 0, 1, modifiers = InputEvent.SHIFT_DOWN_MASK)
            click(columns, 0, 0, modifiers = InputEvent.CTRL_DOWN_MASK)

            assertEquals(emptyList<Pair<String, String>>(), navigated)
            assertEquals(emptyList<String>(), raised)
        }

    fun testADragDoesNotNavigate() =
        withTheColumns { columns ->
            click(columns, 0, 1, releaseOffset = 40)

            assertEquals(emptyList<Pair<String, String>>(), navigated)
        }

    // The columns have no selection: only the terminal that has the keyboard focus is marked, and no click gives a row that mark.
    fun testNoRowIsMarkedAfterAClickOnEveryKindOfRow() =
        withTheColumns { columns ->
            for (modifiers in listOf(0, InputEvent.CTRL_DOWN_MASK, InputEvent.SHIFT_DOWN_MASK)) {
                for (block in columns.blocks.indices) {
                    for (row in columns.blocks[block].rows.indices) {
                        click(columns, block, row, modifiers = modifiers)

                        assertEquals(emptyList<ColumnRow>(), columns.blocks.flatMap { it.rows }.filter { it.marked })
                    }
                }
            }
        }

    // The context-menu key makes the platform ask the data context of the focused component for the point of the menu and
    // send a popup trigger there. The panel gives a point that no row contains, so no project is found and no popup
    // is requested.
    fun testTheContextMenuKeyFindsNoRowAtThePointThatThePanelGives() {
        val panel =
            AiAgentDashboardPanel(
                model,
                EveryKindOfRow.alpha.id,
                Disposer.newDisposable(testRootDisposable, "panel parent"),
                MutableStateFlow(EveryKindOfRow.entries),
            )
        settle()
        layOut(panel.columns, 600)

        val point = IdeUiService.getInstance().createUiDataContext(panel.columns).getData(PlatformDataKeys.CONTEXT_MENU_POINT)!!

        assertNull(panel.columns.projectAt(point.x, point.y))
        assertNull(panel.columns.terminalAt(point.x, point.y))
        // A popup that was requested would refuse to show on a view that is not on the screen: nothing is thrown.
        for (id in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED)) {
            panel.columns.dispatchEvent(
                MouseEvent(panel.columns, id, System.currentTimeMillis(), 0, point.x, point.y, 1, true, MouseEvent.BUTTON3),
            )
        }
    }

    private companion object {
        var clock = 1_000_000L
    }
}
