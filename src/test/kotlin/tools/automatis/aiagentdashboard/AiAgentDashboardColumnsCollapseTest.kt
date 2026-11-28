package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.EmptyIcon
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.Point
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/** Collapsing and expanding in the columns: the arrow, the clicks, and the state that the tree shares. */
internal class AiAgentDashboardColumnsCollapseTest : ColumnsTestCase() {
    private fun arrowOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ) = SwingUtilities.convertPoint(row, row.width - row.ipad.right + arrowPlaceWidth() / 2, row.height / 2, columns)

    private fun nameOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ) = SwingUtilities.convertPoint(row, row.width / 2, row.height / 2, columns)

    private fun click(
        columns: AiAgentDashboardColumns,
        point: Point,
        clickCount: Int = 1,
    ) = columns.pointer.pressAndRelease(released(columns, point), clickCount)

    private fun headerOf(
        columns: AiAgentDashboardColumns,
        block: Int,
    ) = columns.blocks[block].header

    fun testACollapsedProjectIsOneRowWithTheArrowAndTheGreyNumberOfItsTerminals() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        val header = headerOf(columns, 0)
        assertEquals(Arrow.EXPANDED, header.arrow)
        assertEquals("alpha", textOf(header))

        model.setProjectCollapsed(alpha.id, true)
        settle()

        assertEquals(listOf(listOf(alpha), listOf(beta)), itemsOf(columns))
        assertSame("the header keeps its component", header, headerOf(columns, 0))
        assertEquals(Arrow.COLLAPSED, header.arrow)
        assertEquals(
            listOf("alpha" to SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES, " 2" to SimpleTextAttributes.GRAYED_ATTRIBUTES),
            fragmentsOf(header),
        )
        assertEquals("the other project is as before", "beta", textOf(headerOf(columns, 1)))

        model.setProjectCollapsed(alpha.id, false)
        settle()

        assertEquals(listOf(listOf(alpha, shell, agent), listOf(beta)), itemsOf(columns))
        assertEquals(Arrow.EXPANDED, header.arrow)
        assertEquals("alpha", textOf(header))
    }

    fun testAProjectWithoutTerminalsHasNoArrowAndNoNumberAndAClickOnItsPlaceOnlyBringsItsWindowToTheFront() {
        val columns = columnsOn(MutableStateFlow(listOf(beta)))
        layOut(columns)
        val header = headerOf(columns, 0)

        click(columns, nameOf(columns, header))
        click(columns, nameOf(columns, header), clickCount = 2)

        assertEquals(Arrow.NONE, header.arrow)
        assertEquals("beta", textOf(header))
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        assertEquals(listOf(beta.id, beta.id), raised)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
    }

    fun testAClickOnTheArrowTogglesTheProjectInTheModelAndNavigatesNowhere() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        val header = headerOf(columns, 0)

        click(columns, arrowOf(columns, header))
        assertEquals(setOf(alpha.id), model.collapsedProjects.value)
        settle()
        assertEquals(Arrow.COLLAPSED, header.arrow)

        layOut(columns)
        click(columns, arrowOf(columns, header))
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        settle()
        assertEquals(Arrow.EXPANDED, header.arrow)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testADoubleClickOnTheProjectRowDoesNotToggleIt() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        layOut(columns)
        val point = nameOf(columns, headerOf(columns, 0))

        click(columns, point, clickCount = 1)
        click(columns, point, clickCount = 2)

        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        assertEquals(Arrow.EXPANDED, headerOf(columns, 0).arrow)
    }

    fun testEveryClickOnTheArrowTogglesWhateverItsClickCount() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        layOut(columns)
        val point = arrowOf(columns, headerOf(columns, 0))

        click(columns, point, clickCount = 1)
        assertEquals(setOf(alpha.id), model.collapsedProjects.value)
        click(columns, point, clickCount = 2)
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        click(columns, point, clickCount = 3)
        assertEquals(setOf(alpha.id), model.collapsedProjects.value)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testEveryClickOnTheArrowOfTheHiddenBlockTogglesWhateverItsClickCount() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, gamma)))
        layOut(columns)
        val point = arrowOf(columns, headerOf(columns, 1))

        click(columns, point, clickCount = 1)
        assertTrue(model.hiddenGroupExpanded.value)
        click(columns, point, clickCount = 2)
        assertFalse(model.hiddenGroupExpanded.value)
        click(columns, point, clickCount = 3)
        assertTrue(model.hiddenGroupExpanded.value)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testAClickWithAModifierKeyOrAnotherButtonDoesNotToggle() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        layOut(columns)
        val point = arrowOf(columns, headerOf(columns, 0))

        columns.pointer.pressAndRelease(released(columns, point, modifiers = java.awt.event.InputEvent.SHIFT_DOWN_MASK), 1)
        columns.pointer.pressAndRelease(released(columns, point, button = MouseEvent.BUTTON3), 1)

        assertEquals(emptySet<String>(), model.collapsedProjects.value)
    }

    fun testTwoColumnsOfTwoWindowsShowTheSameState() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val first = columnsOn(flow)
        val second = columnsOn(flow)
        layOut(first)

        click(first, arrowOf(first, headerOf(first, 0)))
        settle()

        assertEquals(listOf(listOf(alpha), listOf(beta)), itemsOf(second))
    }

    fun testTheHiddenBlockHasTheArrowAndUsesTheStateOfTheHiddenGroup() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, gamma)))
        layOut(columns)
        val header = headerOf(columns, 1)
        assertEquals(Arrow.COLLAPSED, header.arrow)
        assertFalse(model.hiddenGroupExpanded.value)

        click(columns, arrowOf(columns, header))
        settle()

        assertTrue(model.hiddenGroupExpanded.value)
        assertEquals(Arrow.EXPANDED, header.arrow)
        assertEquals(listOf(HiddenGroup, gamma), columns.blocks[1].rows.map { it.item })

        layOut(columns)
        click(columns, arrowOf(columns, header))
        settle()
        assertFalse(model.hiddenGroupExpanded.value)
        assertEquals(listOf(HiddenGroup), columns.blocks[1].rows.map { it.item })

        layOut(columns)
        click(columns, nameOf(columns, header), clickCount = 1)
        click(columns, nameOf(columns, header), clickCount = 2)
        assertFalse("a double click on the row does not toggle", model.hiddenGroupExpanded.value)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    // The icon of a row is painted at the left padding of the row, and its text after the icon and the gap.
    private fun textStartOf(row: ColumnRow) = row.ipad.left + row.icon.iconWidth + row.iconTextGap

    // The arrow is at the right edge of a header row, so the icon and the name start at the left edge of the block, in the
    // same place whatever the state of the arrow.
    fun testTheIconStartsAtTheLeftEdgeWhateverTheStateOfTheArrow() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta, gamma)))
        model.setProjectCollapsed(alpha.id, true)
        settle()
        val collapsedLeft = headerOf(columns, 0).ipad.left
        model.setProjectCollapsed(alpha.id, false)
        settle()
        val headers = columns.blocks.map { it.header }

        assertEquals("the arrow takes no room at the left", listOf(collapsedLeft), headers.map { it.ipad.left }.distinct())
        val projectHeaders = headers.dropLast(1)
        assertEquals("every project header has the same icon size", 1, projectHeaders.map { it.icon.iconWidth }.distinct().size)
    }

    // The icon of a terminal row is exactly under the first letter of the name of its project row.
    fun testTheIconOfATerminalRowIsUnderTheFirstLetterOfTheNameOfTheProject() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        val header = headerOf(columns, 0)

        assertTrue("the project icon is wider than the padding", header.icon.iconWidth > 0)
        assertEquals(textStartOf(header), rowOf(columns, 0, 1).ipad.left)
        assertEquals(rowOf(columns, 0, 1).ipad.left, rowOf(columns, 0, 2).ipad.left)
        assertTrue("the icon is not under the project icon", rowOf(columns, 0, 1).ipad.left > header.ipad.left + header.icon.iconWidth)
    }

    // The folder of the Hidden group is not as wide as a project icon, and the rows of the Hidden block follow it.
    fun testTheIconOfAHiddenProjectRowIsUnderTheFirstLetterOfHidden() {
        model.setHiddenGroupExpanded(true)
        val columns = columnsOn(MutableStateFlow(listOf(alpha, gamma, delta)))
        val hiddenHeader = headerOf(columns, 1)

        assertEquals(HiddenGroup, hiddenHeader.item)
        assertEquals(
            listOf(gamma, delta),
            columns.blocks[1]
                .rows
                .drop(1)
                .map { it.item },
        )
        for (row in columns.blocks[1].rows.drop(1)) assertEquals(textStartOf(hiddenHeader), row.ipad.left)
        assertEquals("the Hidden header starts at the left edge too", headerOf(columns, 0).ipad.left, hiddenHeader.ipad.left)
    }

    // The indent is the one of the icon and the gap of the header as they are, so it follows another icon, as the IDE gives it
    // at another scale, and a collapsed and expanded project.
    fun testTheRowsFollowTheIconOfTheHeaderWhenItsWidthChanges() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        val header = headerOf(columns, 0)

        header.icon = EmptyIcon.create(header.icon.iconWidth + 9)
        header.updateUI()
        assertEquals(textStartOf(header), rowOf(columns, 0, 1).ipad.left)
        assertEquals(textStartOf(header), rowOf(columns, 0, 2).ipad.left)

        model.setProjectCollapsed(alpha.id, true)
        settle()
        model.setProjectCollapsed(alpha.id, false)
        settle()
        assertEquals("a new row of the block is aligned too", textStartOf(headerOf(columns, 0)), rowOf(columns, 0, 1).ipad.left)
    }

    // The text of a header row is cut before the arrow, so a long name does not run under it. A header without an arrow keeps
    // the room for the text, and nothing else moves.
    fun testTheTextOfAHeaderWithAnArrowStopsBeforeTheArrowAndAHeaderWithoutOneKeepsItsRoom() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        val withArrow = headerOf(columns, 0)
        val without = headerOf(columns, 1)

        assertEquals(Arrow.EXPANDED, withArrow.arrow)
        assertEquals(Arrow.NONE, without.arrow)
        assertEquals(arrowPlaceWidth(), withArrow.ipad.right - without.ipad.right)
        assertEquals(withArrow.ipad.left, without.ipad.left)

        model.setProjectCollapsed(alpha.id, true)
        settle()
        assertEquals("a collapsed project keeps its arrow", arrowPlaceWidth(), withArrow.ipad.right - without.ipad.right)
    }

    fun testTheArrowIsAtTheRightEdgeOfTheRowAndOnlyThereDoesAClickToggleWithoutNavigating() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        layOut(columns)
        val header = headerOf(columns, 0)

        assertTrue(header.arrowContains(header.width - header.ipad.right + arrowPlaceWidth() / 2))
        assertFalse("not at the left", header.arrowContains(header.ipad.left + 1))
        assertFalse("not on the name", header.arrowContains(header.width / 2))
        assertFalse("not in the padding after the arrow", header.arrowContains(header.width - 1))
    }

    // The icon width of the arrow is scaled by the platform, so only the gap at the edge is scaled once: the text is cut where
    // the arrow area starts, the arrow area ends at the gap, and a click is on the arrow only inside the area.
    fun testTheArrowAreaIsScaledOnceSoTheTextCutThePaintingAndTheClickAgreeAtAnotherScale() {
        val scale = JBUIScale.scale(1f)
        JBUIScale.setUserScaleFactorForTest(scale * 1.5f)
        Disposer.register(testRootDisposable) { JBUIScale.setUserScaleFactorForTest(scale) }

        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        val header = headerOf(columns, 0)
        val without = headerOf(columns, 1)
        val gap = JBUI.scale(6)
        assertTrue("the scale is set", gap > 6)

        val area = header.arrowArea()
        assertEquals("the text is cut where the arrow starts", header.width - header.ipad.right, area.first)
        assertEquals("the arrow is as wide as the platform gives", arrowPlaceWidth(), area.last + 1 - area.first)
        assertEquals("the gap after the arrow is scaled once", gap, header.width - (area.last + 1))
        assertEquals("a header without an arrow keeps that gap", gap, without.ipad.right)
        assertTrue(header.arrowContains(area.first))
        assertTrue(header.arrowContains(area.last))
        assertFalse(header.arrowContains(area.first - 1))
        assertFalse(header.arrowContains(area.last + 1))
    }

    fun testTheArrowHasNoContextMenuAndTheRestOfTheRowHas() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        layOut(columns)
        val header = headerOf(columns, 0)
        val onArrow = arrowOf(columns, header)
        val onName = nameOf(columns, header)

        assertNull(columns.projectAt(onArrow.x, onArrow.y))
        assertEquals(alpha, columns.projectAt(onName.x, onName.y))

        fun requested(point: Point): Boolean {
            val handler = columns.mouseListeners.filterIsInstance<PopupHandler>().single()
            val event =
                MouseEvent(columns, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, point.x, point.y, 1, true, MouseEvent.BUTTON3)
            val refusal = runCatching { handler.mousePressed(event) }.exceptionOrNull() ?: return false
            assertEquals("component must be shown on the screen", refusal.message!!.substringBefore(" ("))
            return true
        }
        assertFalse(requested(onArrow))
        assertTrue(requested(onName))
    }
}
