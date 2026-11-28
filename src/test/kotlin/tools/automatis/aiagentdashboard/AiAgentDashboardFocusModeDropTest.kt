package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.NamedProject
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import javax.swing.SwingUtilities

/**
 * The drag and drop of Focus Mode, with the model that keeps the order: a project row is dragged as before, and a terminal row is
 * dragged among the listed rows of its project with the rule of a filtered list, before the terminal under the line in the order
 * of all the terminals of the project.
 */
internal class AiAgentDashboardFocusModeDropTest : ColumnsTestCase() {
    private val first = "/focus/alpha"
    private val second = "/focus/beta"
    private val bare = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val asks = TerminalEntry("t2", "asks", TerminalState.RUNNING, claude, AgentState.YOUR_TURN)
    private val done = TerminalEntry("t3", "done", TerminalState.RUNNING, claude, AgentState.FINISHED)
    private val another = TerminalEntry("t4", "another", TerminalState.RUNNING, claude, AgentState.YOUR_TURN)
    private val working = TerminalEntry("u1", "works", TerminalState.RUNNING, claude, AgentState.WORKING)

    // The rows are alpha, asks, done, another and beta; bash is not listed, and the order of the projects is by name.
    override fun setUp() {
        super.setUp()
        model.projectClosed(project)
        listOf(first, second).forEach { model.projectOpened(NamedProject(project, it)) }
        settle()
        model.setTerminals(NamedProject(project, first), listOf(bare, asks, done, another))
        model.setTerminals(NamedProject(project, second), listOf(working))
        model.setFocusMode(true)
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

    private fun upperPartOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ) = SwingUtilities.convertPoint(row, row.width / 2, 1, columns)

    private fun lowerPartOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ) = SwingUtilities.convertPoint(row, row.width / 2, row.height - 1, columns)

    fun testATerminalGoesBeforeTheTerminalUnderTheLineInTheFullOrderOrLast() {
        val columns = panelOn().columns
        assertEquals(4, columns.blocks[0].rows.size)

        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(first, another.id), upperPartOf(columns, rowOf(columns, 0, 1))).event)
        settle()
        assertEquals(listOf("t1", "t4", "t2", "t3"), alphaOrder())

        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(first, another.id), lowerPartOf(columns, rowOf(columns, 0, 3))).event)
        settle()
        assertEquals(listOf("t1", "t2", "t3", "t4"), alphaOrder())
        assertEquals(
            listOf("t2", "t3", "t4"),
            columns.blocks[0]
                .rows
                .drop(1)
                .map { (it.item as TerminalEntry).id },
        )
    }

    fun testAProjectRowIsStillDraggedToAnotherPlaceAmongTheProjects() {
        val columns = panelOn().columns
        assertEquals(
            "two columns",
            2,
            columns.blocks
                .map { it.x }
                .distinct()
                .size,
        )
        // The blank area below the blocks is the place after the last project.
        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject(first), Point(5, columns.height - 1)).event)
        settle()
        assertEquals(listOf(second, first), model.projects.value.map { it.id })

        // The left half of the first block, which is the block of the project beta now, is the place before it.
        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject(first), SwingUtilities.convertPoint(columns.blocks[0], 1, 1, columns)).event)
        settle()
        assertEquals(listOf(first, second), model.projects.value.map { it.id })
        assertEquals("the order of the terminals is as it was", listOf("t1", "t2", "t3", "t4"), alphaOrder())
    }
}
