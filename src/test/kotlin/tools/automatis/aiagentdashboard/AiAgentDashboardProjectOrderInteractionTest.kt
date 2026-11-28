package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import tools.automatis.aiagentdashboard.model.NamedProject
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import javax.swing.JPanel

/**
 * How the drag and drop of the project rows and the other things that the pointer does on them live together: the click on a project
 * row, the arrow, the mark of the focused terminal and the layout of the blocks. The tests call the handlers directly; they never paint
 * a component and never press the mouse.
 */
internal class AiAgentDashboardProjectOrderInteractionTest : ColumnsTestCase() {
    private val first = "/order/alpha"
    private val second = "/order/beta"
    private val third = "/order/gamma"
    private val agentView = JPanel()

    // The blocks are alpha with bash and claude, beta with bash, and gamma.
    override fun setUp() {
        super.setUp()
        model.projectClosed(project)
        listOf(first, second, third).forEach { model.projectOpened(NamedProject(project, it)) }
        settle()
        model.setTerminals(NamedProject(project, first), listOf(shell, agent))
        model.setTerminals(NamedProject(project, second), listOf(shell))
        model.terminalHeldBy = { if (it === agentView) TerminalTarget(first, agent.id) else null }
        settle()
    }

    private fun panelOn(width: Int = 1000): AiAgentDashboardPanel {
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
        panel.size = Dimension(width, 600)

        fun layOutAll(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layOutAll)
        }
        layOutAll(panel)
        return panel
    }

    private fun order() = model.projects.value.map { it.id }

    private fun markedBlocks(columns: AiAgentDashboardColumns) =
        columns.blocks
            .filter { block ->
                block.rows.any {
                    it.marked
                }
            }.map { it.key }

    fun testADragOfAProjectBlockReordersAndDoesNotNavigateButAPlainClickNavigatesAndDoesNotDrag() {
        val columns = panelOn().columns
        val gesture = columns.pointer.gestureListener
        val click = columns.pointer.clickListener
        val onAlpha = centerOf(columns, columns.blocks[0].header)
        val gamma = columns.blocks[2]

        gesture.mousePressed(pressed(columns, onAlpha))
        gesture.mouseDragged(dragged(columns, Point(onAlpha.x + 40, onAlpha.y + 60)))
        assertEquals(first, (columns.dragAndDrop.startOf(onAlpha)!!.attachedObject as DraggedProject).id)
        gesture.mouseDragged(dragged(columns, onAlpha))
        click.onClick(released(columns, onAlpha), 1)
        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject(first), Point(gamma.x + gamma.width * 3 / 4, gamma.y + 2)).event)
        settle()

        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
        assertEquals(listOf(second, third, first), order())
        assertEquals(listOf(second, third, first), columns.blocks.map { it.key })

        // A plain click on the header of the first block, which now shows beta, switches to beta, and the order stays.
        val onFirstBlock = centerOf(columns, columns.blocks[0].header)
        gesture.mousePressed(pressed(columns, onFirstBlock))
        click.onClick(released(columns, onFirstBlock), 1)
        assertEquals(listOf(second to shell.id), navigated)
        assertEquals(listOf(second, third, first), order())
    }

    // The blocks of a column are one under the other, and a block is its rows and the room under the header: no line. The gap between
    // two blocks of a column belongs to the block above it.
    fun testTheDropPositionsOfTheColumnsFollowTheHeightsOfTheBlocksThatHaveNoLineUnderTheHeader() {
        val columns = panelOn(width = 2 * JBUI.scale(230)).columns
        val blocks = columns.blocks
        assertEquals("two columns", 2, blocks.map { it.x }.distinct().size)
        val thickness = JBUI.scale(DROP_LINE_THICKNESS)

        for (block in blocks) {
            val room = block.rows.getOrNull(1)?.let { it.y - block.header.height } ?: 0
            assertEquals("the block is its rows and the room under the header", block.rows.sumOf { it.height } + room, block.height)
            val atHeader = columns.projectDropPositionAt(Point(block.x + 2, block.y + block.header.height / 2))!!
            val atLastRow = columns.projectDropPositionAt(Point(block.x + 2, block.y + block.height - 1))!!
            assertEquals("the header and the last row are one block", atHeader.beforeId, atLastRow.beforeId)
            assertEquals(block.key, atHeader.beforeId)
            assertEquals(block.y, atHeader.line.y)
            assertEquals("the line is as tall as the block", block.height, atHeader.line.height)
            assertEquals(block.x - thickness / 2, atHeader.line.x)
        }
        for (column in blocks.groupBy { it.x }.values) {
            for ((upper, lower) in column.zipWithNext()) {
                assertEquals(upper.key, columns.projectDropPositionAt(Point(upper.x + 2, lower.y - 1))!!.beforeId)
                assertEquals(lower.key, columns.projectDropPositionAt(Point(lower.x + 2, lower.y))!!.beforeId)
            }
        }
    }

    fun testTheMarkOfTheFocusedTerminalStaysOnTheSameTerminalWhenTheProjectsAreReordered() {
        val columns = panelOn().columns
        model.focusOwnerChanged(agentView)
        settle()

        assertEquals(listOf(first), markedBlocks(columns))

        // The drop moves alpha after beta.
        val middle = columns.blocks[1]
        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject(first), Point(middle.x + middle.width * 3 / 4, middle.y + 2)).event)
        settle()
        assertEquals(listOf(second, first, third), order())
        assertEquals(listOf(first), markedBlocks(columns))
        assertEquals(
            agent,
            columns.blocks[1]
                .rows
                .single { it.marked }
                .item,
        )
        assertEquals(TerminalTarget(first, agent.id), model.focusedTerminal.value)

        model.moveProject(first, null)
        settle()
        assertEquals(listOf(second, third, first), order())
        assertEquals(
            agent,
            columns.blocks[2]
                .rows
                .single { it.marked }
                .item,
        )
        assertEquals(listOf(first), markedBlocks(columns))
    }
}
