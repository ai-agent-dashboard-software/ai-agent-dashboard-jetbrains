package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

/**
 * A click acts on the row that the press was on. The rows change between press and release when a
 * terminal closes or stops being listed, so a release can find another row under the pointer, and then nothing happens; a row that
 * moves between press and release is still the row that was pressed.
 */
internal class AiAgentDashboardPressedRowTest : ColumnsTestCase() {
    private fun terminal(
        id: String,
        state: AgentState = AgentState.IDLE,
    ) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, claude, state)

    private fun projectOf(
        name: String,
        vararg terminals: TerminalEntry,
    ) = ProjectEntry("/work/$name", name, "/work/$name", terminals = terminals.toList())

    // Focus Mode is on in the tests that remove a row by a state: an agent that works is not listed.
    private fun twoProjects(
        firstState: AgentState = AgentState.IDLE,
        secondState: AgentState = AgentState.IDLE,
    ) = listOf(projectOf("one", terminal("a1", firstState)), projectOf("two", terminal("b1", secondState)))

    // One column, so that the block below stands where the rows above it were when they go.
    private fun columnsOnOneColumn(flow: MutableStateFlow<List<ProjectEntry>>): AiAgentDashboardColumns =
        columnsOn(flow).also { layOut(it, 200) }

    private fun press(
        source: Component,
        point: Point,
    ) = MouseEvent(
        source,
        MouseEvent.MOUSE_PRESSED,
        System.currentTimeMillis(),
        InputEvent.BUTTON1_DOWN_MASK,
        point.x,
        point.y,
        1,
        false,
        MouseEvent.BUTTON1,
    )

    private fun AiAgentDashboardColumns.pressOnRow(
        block: Int,
        row: Int,
    ): Point = centerOf(this, rowOf(this, block, row)).also { pointer.gestureListener.mousePressed(pressed(this, it)) }

    private fun AiAgentDashboardColumns.releaseAt(point: Point) = pointer.clickListener.onClick(released(this, point), 1)

    private fun AiAgentDashboardColumns.arrowOf(block: Int): Point {
        val row = rowOf(this, block, 0)
        return SwingUtilities.convertPoint(row, row.arrowArea().first + arrowPlaceWidth() / 2, row.height / 2, this)
    }

    fun testTheRowThatStopsBeingListedBetweenPressAndReleaseDoesNotSwitchToTheRowThatTakesItsPlace() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(twoProjects())
        val columns = columnsOnOneColumn(flow)
        val point = columns.pressOnRow(0, 1)

        flow.value = twoProjects(firstState = AgentState.WORKING)
        settle()
        layOut(columns, 200)
        assertEquals("two stands where a1 stood", "/work/two", columns.projectAt(point.x, point.y)?.id)
        columns.releaseAt(point)

        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testTheRowThatStaysClicksAsBeforeAlsoWhenTheStateOfAnotherRowChangesBetweenPressAndRelease() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(twoProjects())
        val columns = columnsOnOneColumn(flow)
        val point = columns.pressOnRow(0, 1)

        flow.value = twoProjects(secondState = AgentState.FINISHED)
        settle()
        layOut(columns, 200)
        columns.releaseAt(point)

        assertEquals(listOf("/work/one" to "a1"), navigated)
    }

    fun testAProjectRowThatMovesBetweenPressAndReleaseIsStillTheRowThatWasPressed() {
        model.setFocusMode(true)
        val flow = MutableStateFlow(twoProjects())
        val columns = columnsOnOneColumn(flow)
        columns.pressOnRow(1, 0)

        flow.value = twoProjects(firstState = AgentState.WORKING)
        settle()
        layOut(columns, 200)
        columns.releaseAt(centerOf(columns, rowOf(columns, 1, 0)))

        assertEquals(listOf("/work/two" to "b1"), navigated)
    }

    fun testAReleaseOnAnotherRowThanThePressDoesNothingAlsoWithoutAChangeOfTheRows() {
        val columns = columnsOnOneColumn(MutableStateFlow(twoProjects()))
        columns.pressOnRow(0, 1)

        columns.releaseAt(centerOf(columns, rowOf(columns, 1, 0)))

        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
    }

    fun testAPressOnTheArrowOfOneProjectAndAReleaseOnTheRowOfAnotherToggleNothing() {
        val columns = columnsOnOneColumn(MutableStateFlow(twoProjects()))
        columns.pointer.gestureListener.mousePressed(pressed(columns, columns.arrowOf(0)))

        columns.releaseAt(columns.arrowOf(1))

        assertEquals(emptySet<String>(), model.collapsedProjects.value)
    }

    // The bug that a guard on the arrow once caused: a fast series of clicks on the arrow must toggle at every click.
    fun testEveryFastClickOnTheArrowTogglesWithoutTheViewHavingCaughtUp() {
        val columns = columnsOnOneColumn(MutableStateFlow(twoProjects()))
        val point = columns.arrowOf(0)

        for (expected in listOf(setOf("/work/one"), emptySet(), setOf("/work/one"))) {
            columns.pointer.gestureListener.mousePressed(pressed(columns, point))
            columns.releaseAt(point)
            assertEquals(expected, model.collapsedProjects.value)
        }
    }

    fun testEveryPressAndReleaseOnTheSameRowClicksAlsoWhenTheyFollowEachOtherFast() {
        val columns = columnsOnOneColumn(MutableStateFlow(twoProjects()))

        repeat(3) {
            val point = columns.pressOnRow(0, 1)
            columns.releaseAt(point)
        }

        assertEquals(List(3) { "/work/one" to "a1" }, navigated)
    }

    // The arrow and the body of a project row are two things: a row that loses or gains its arrow between press and release is not
    // what was pressed.

    private fun AiAgentDashboardColumns.arrowPlaceOf(block: Int): Point {
        val row = rowOf(this, block, 0)
        return SwingUtilities.convertPoint(row, row.width - JBUI.scale(6) - arrowPlaceWidth() / 2, row.height / 2, this)
    }

    fun testTheArrowThatGoesBetweenPressAndReleaseTurnsTheClickIntoNothingAndNotIntoAClickOnTheBody() {
        val only = projectOf("only", terminal("o1"))
        val flow = MutableStateFlow(listOf(only))
        val columns = columnsOnOneColumn(flow)
        val arrow = columns.arrowOf(0)
        columns.pointer.gestureListener.mousePressed(pressed(columns, arrow))

        flow.value = listOf(only.copy(terminals = emptyList()))
        settle()
        layOut(columns, 200)
        assertEquals("the row stays and loses its arrow", Arrow.NONE, rowOf(columns, 0, 0).arrow)
        columns.releaseAt(arrow)

        assertEquals(emptyList<String>(), raised)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
        assertFalse(model.hiddenGroupExpanded.value)
    }

    fun testTheArrowThatComesBetweenPressAndReleaseTurnsTheClickIntoNothingAlso() {
        val empty = projectOf("empty")
        val flow = MutableStateFlow(listOf(empty))
        val columns = columnsOnOneColumn(flow)
        val place = columns.arrowPlaceOf(0)
        columns.pointer.gestureListener.mousePressed(pressed(columns, place))

        flow.value = listOf(empty.copy(terminals = listOf(terminal("e1"))))
        settle()
        layOut(columns, 200)
        assertEquals("the row has its arrow under the pointer", Arrow.EXPANDED, rowOf(columns, 0, 0).arrow)
        assertTrue(rowOf(columns, 0, 0).arrowContains(SwingUtilities.convertPoint(columns, place, rowOf(columns, 0, 0)).x))
        columns.releaseAt(place)

        assertEquals(emptyList<String>(), raised)
        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
    }

    fun testInFocusModeTheWholeRowOfAProjectIsItsBodyAlsoWhereTheArrowWouldBe() {
        model.setFocusMode(true)
        val columns = columnsOnOneColumn(MutableStateFlow(twoProjects()))
        val place = columns.arrowPlaceOf(0)
        // The row shows no arrow and keeps no room for one.
        assertEquals(Arrow.NONE, rowOf(columns, 0, 0).arrow)
        assertFalse(rowOf(columns, 0, 0).arrowContains(SwingUtilities.convertPoint(columns, place, rowOf(columns, 0, 0)).x))

        columns.pointer.gestureListener.mousePressed(pressed(columns, place))
        columns.releaseAt(place)

        assertEquals(listOf("/work/one" to "a1"), navigated)
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
    }

    fun testAReleaseWithoutAPressDoesNothing() {
        val columns = columnsOnOneColumn(MutableStateFlow(twoProjects()))

        columns.releaseAt(centerOf(columns, rowOf(columns, 0, 1)))
        columns.releaseAt(columns.arrowOf(0))

        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
    }

    fun testAPressOnEmptySpaceAndAReleaseOnARowDoNothing() {
        val columns = columnsOnOneColumn(MutableStateFlow(twoProjects()))
        val below = Point(5, columns.height - 1)
        assertNull(columns.rowAt(below.x, below.y))
        columns.pointer.gestureListener.mousePressed(pressed(columns, below))

        columns.releaseAt(centerOf(columns, rowOf(columns, 0, 1)))

        assertEquals(emptyList<Pair<String, String>>(), navigated)
    }

    // The arrow callback is for the arrow only: an arrow click calls it once with the row, a body click never calls it.
    fun testTheArrowCallbackIsCalledOnceForAnArrowClickAndNeverForABodyClick() {
        val asked = mutableListOf<String>()
        val arrowed = mutableListOf<Any>()
        val panel = javax.swing.JPanel()
        val behaviour =
            RowPointerBehaviour(
                panel,
                Disposer.newDisposable(testRootDisposable, "pointer"),
                { x, _ -> PressedRow(if (x < 10) RowPart.ARROW else RowPart.BODY, "/work/one") },
                { _, _ -> null },
                { _, _ -> null },
                { false },
                { null },
                { projectId, terminalId -> asked.add("$projectId $terminalId") },
                { projectId -> asked.add(projectId) },
                { row -> arrowed.add(row) },
            )

        behaviour.pressAndRelease(MouseEvent(panel, MouseEvent.MOUSE_RELEASED, 0, 0, 5, 5, 1, false, MouseEvent.BUTTON1), 1)
        behaviour.pressAndRelease(MouseEvent(panel, MouseEvent.MOUSE_RELEASED, 0, 0, 50, 5, 1, false, MouseEvent.BUTTON1), 1)

        assertEquals(listOf<Any>("/work/one"), arrowed)
        assertEquals("the body click found no project to switch to", emptyList<String>(), asked)
    }
}
