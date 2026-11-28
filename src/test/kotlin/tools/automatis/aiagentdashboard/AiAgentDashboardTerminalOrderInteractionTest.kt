package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import tools.automatis.aiagentdashboard.model.NamedProject
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * How the drag and drop of the terminal rows and the other things that the pointer does on them live together, with the model that
 * keeps the order: the click on a terminal row and on a project row, the mark of the focused terminal and the filter. The tests call
 * the handlers directly; they never paint a component and never press the mouse.
 */
internal class AiAgentDashboardTerminalOrderInteractionTest : ColumnsTestCase() {
    private val first = "/order/alpha"
    private val second = "/order/beta"
    private val build = TerminalEntry("t3", "build", TerminalState.RUNNING, claude)
    private val betaShell = TerminalEntry("u1", "zsh", TerminalState.RUNNING)
    private val agentView = JPanel()

    // The blocks are alpha with bash, claude and build, and beta with zsh. The order of the projects is by name.
    override fun setUp() {
        super.setUp()
        model.projectClosed(project)
        listOf(first, second).forEach { model.projectOpened(NamedProject(project, it)) }
        settle()
        model.setTerminals(NamedProject(project, first), listOf(shell, agent, build))
        model.setTerminals(NamedProject(project, second), listOf(betaShell))
        model.terminalHeldBy = { if (it === agentView) TerminalTarget(first, agent.id) else null }
        settle()
    }

    private fun panelOn(): AiAgentDashboardPanel {
        val panel =
            AiAgentDashboardPanel(
                model,
                first,
                Disposer.newDisposable(testRootDisposable, "panel parent"),
                navigateToTerminal = { projectId, terminalId -> navigated.add(projectId to terminalId) },
                navigateToProject = { raised.add(it) },
            )
        settle()
        // A headless test has no pointer, and the columns ask for it when the panel is resized.
        panel.columns.pointerLocation = { null }
        panel.size = Dimension(1000, 600)

        fun layOutAll(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layOutAll)
        }
        layOutAll(panel)
        return panel
    }

    private fun alphaOrder(): List<String> =
        model.projects.value
            .first { it.id == first }
            .terminals
            .map { it.id }

    private fun pointer(
        source: Component,
        id: Int,
        point: Point,
    ) = MouseEvent(source, id, 0, InputEvent.BUTTON1_DOWN_MASK, point.x, point.y, 1, false, MouseEvent.BUTTON1)

    private fun upperPartOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ) = SwingUtilities.convertPoint(row, row.width / 2, 1, columns)

    fun testADragOfATerminalRowReordersKeepsTheRowsAndDoesNotNavigateButAPlainClickNavigatesAndDoesNotDrag() {
        val columns = panelOn().columns
        val gesture = columns.pointer.gestureListener
        val click = columns.pointer.clickListener
        val onBuild = centerOf(columns, rowOf(columns, 0, 3))
        val rows = columns.blocks[0].rows.associateBy { it.key }

        gesture.mousePressed(pressed(columns, onBuild))
        gesture.mouseDragged(dragged(columns, Point(onBuild.x + 30, onBuild.y - 60)))
        val carried = columns.dragAndDrop.startOf(onBuild)!!.attachedObject as DraggedTerminal
        assertEquals(TerminalTarget(first, build.id), TerminalTarget(carried.projectId, carried.terminalId))
        gesture.mouseDragged(dragged(columns, onBuild))
        click.onClick(released(columns, onBuild), 1)
        columns.dragAndDrop.drop(FakeDragEvent(carried, upperPartOf(columns, rowOf(columns, 0, 1))).event)
        settle()

        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(listOf("t3", "t1", "t2"), alphaOrder())
        assertEquals(
            listOf("t3", "t1", "t2"),
            columns.blocks[0]
                .rows
                .drop(1)
                .map { (it.item as TerminalEntry).id },
        )
        assertEquals("the rows move, they are not made again", rows.values.toSet(), columns.blocks[0].rows.toSet())

        val onSecondRow = centerOf(columns, rowOf(columns, 0, 2))
        gesture.mousePressed(pressed(columns, onSecondRow))
        click.onClick(released(columns, onSecondRow), 1)
        assertEquals(listOf(first to "t1"), navigated)
    }

    fun testEveryWindowShowsTheOrderThatADropInOneOfThemGave() {
        val columns = panelOn().columns
        val otherWindow = panelOn().columns

        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(first, shell.id), upperPartOf(columns, rowOf(columns, 0, 3))).event)
        settle()

        assertEquals(listOf("t2", "t1", "t3"), alphaOrder())
        assertEquals(
            listOf("t2", "t1", "t3"),
            columns.blocks[0]
                .rows
                .drop(1)
                .map { (it.item as TerminalEntry).id },
        )
        assertEquals(
            listOf("t2", "t1", "t3"),
            otherWindow.blocks[0]
                .rows
                .drop(1)
                .map { (it.item as TerminalEntry).id },
        )
    }

    fun testTheMarkOfTheFocusedTerminalStaysOnTheSameTerminalWhenTheTerminalsAreReordered() {
        val columns = panelOn().columns
        model.focusOwnerChanged(agentView)
        settle()
        assertEquals(
            agent,
            columns.blocks[0]
                .rows
                .single { it.marked }
                .item,
        )

        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(first, build.id), upperPartOf(columns, rowOf(columns, 0, 1))).event)
        settle()

        assertEquals(listOf("t3", "t1", "t2"), alphaOrder())
        assertEquals(
            agent,
            columns.blocks[0]
                .rows
                .single { it.marked }
                .item,
        )
        assertEquals(3, columns.blocks[0].rows.indexOf(columns.blocks[0].rows.single { it.marked }))
        assertEquals(TerminalTarget(first, agent.id), model.focusedTerminal.value)
    }

    fun testAClickOnAProjectRowGoesToTheFirstTerminalInTheOrderOfTheUser() {
        model.moveTerminal(first, build.id, shell.id)
        settle()
        val columns = panelOn().columns

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.blocks[0].header)), 1)

        assertEquals(listOf(first to build.id), navigated)
    }

    fun testADropOnTheOwnPlaceOrOutsideTheTerminalRowsOfTheProjectChangesNothing() {
        val columns = panelOn().columns
        val published = model.projects.value
        val claudeRow = rowOf(columns, 0, 2)

        // The upper part of the row of the dragged terminal, the lower part of the row above it, and other rows.
        for (point in listOf(
            upperPartOf(columns, claudeRow),
            SwingUtilities.convertPoint(rowOf(columns, 0, 1), 10, rowOf(columns, 0, 1).height - 1, columns),
            centerOf(columns, columns.blocks[0].header),
            centerOf(columns, columns.blocks[1].header),
            centerOf(columns, rowOf(columns, 1, 1)),
        )) {
            columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(first, agent.id), point).event)
        }
        settle()

        assertSame(published, model.projects.value)
        assertEquals(listOf("t1", "t2", "t3"), alphaOrder())
    }

    fun testADropOfAProjectStillMovesTheProjectAmongTheProjects() {
        val columns = panelOn().columns

        // The blank area below the blocks is the place after the last project.
        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject(first), Point(5, columns.height - 1)).event)
        settle()

        assertEquals(listOf(second, first), model.projects.value.map { it.id })
        assertEquals(listOf("t1", "t2", "t3"), alphaOrder())
    }
}
