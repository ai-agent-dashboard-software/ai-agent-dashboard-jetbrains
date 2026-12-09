package tools.automatis.aiagentdashboard

import com.intellij.ide.dnd.DnDEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.JBUI
import tools.automatis.aiagentdashboard.model.AiAgentDashboardHiddenProjects
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.NamedProject
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.model.newTestModel
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import javax.swing.JPanel

/**
 * What the drag and drop of a project does: how it starts, what it shows while it goes, and what the drop does in the columns. The
 * tests lay the components out and call the handlers of the drag and drop directly; they never paint a component and never press the
 * mouse. Where a dragged project goes is the business of [AiAgentDashboardColumnsDropTest].
 */
class AiAgentDashboardProjectDropTest : BasePlatformTestCase() {
    private val shell = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val agent = TerminalEntry("t2", "claude", TerminalState.RUNNING)
    private val alpha = ProjectEntry("/work/alpha", "alpha", "/work/alpha", terminals = listOf(shell, agent))
    private val beta = ProjectEntry("/work/beta", "beta", "/work/beta")
    private val gamma = ProjectEntry("/work/gamma", "gamma", "/work/gamma", hidden = true)
    private lateinit var model: AiAgentDashboardModel

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
        // The tests are about the blocks of the projects: the Queue block is on by default and has its own tests.
        service<AiAgentDashboardSettings>().showQueue = false
        model = newTestModel(testRootDisposable)
    }

    override fun tearDown() {
        try {
            service<AiAgentDashboardSettings>().showQueue = true
        } finally {
            super.tearDown()
        }
    }

    private fun settle() {
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    private fun layOut(
        component: Container,
        width: Int = 1000,
    ) {
        component.size = Dimension(width, 600)

        fun layOutTree(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layOutTree)
        }
        layOutTree(component)
    }

    private fun dragAndDropOver(
        place: DropPosition?,
        moved: MutableList<Pair<String, String?>>,
        shown: List<ProjectEntry> = listOf(alpha, gamma),
    ): RowDragAndDrop {
        val component = JPanel()
        component.size = Dimension(300, 300)
        return RowDragAndDrop(
            component,
            Disposer.newDisposable(testRootDisposable, "drag and drop"),
            { x, _ -> shown.getOrNull(x) },
            { _, _ -> null },
            { place },
            { _, _ -> null },
            { id, beforeId -> moved.add(id to beforeId) },
            { _, _, _ -> error("a project is not dropped as a terminal") },
        ) {}
    }

    fun testADragStartsOnAProjectRowThatIsNotHiddenAndNowhereElse() {
        val dragAndDrop = dragAndDropOver(null, mutableListOf(), shown = listOf(alpha, gamma))

        assertEquals(alpha.id, (dragAndDrop.startOf(Point(0, 0))!!.attachedObject as DraggedProject).id)
        assertNull("a hidden project is not dragged", dragAndDrop.startOf(Point(1, 0)))
        assertNull("no project row is there", dragAndDrop.startOf(Point(2, 0)))
    }

    fun testWhileDraggingTheLineOfThePlaceIsShownAndTheDropIsPossible() {
        val line = Rectangle(3, 40, 200, 2)
        val dragAndDrop = dragAndDropOver(DropPosition(beta.id, line), mutableListOf())
        val event = FakeDragEvent(DraggedProject(alpha.id), Point(5, 5))

        assertTrue(dragAndDrop.update(event.event))

        assertEquals(true, event.dropPossible)
        assertEquals(DnDEvent.DropTargetHighlightingType.FILLED_RECTANGLE, event.highlightingType)
        assertFalse(event.highlighterHidden)
        // The place is given in the coordinates of the component; the platform converts it to the window.
        assertEquals(line.location, event.highlighted!!.point.originalPoint)
        assertEquals(line.size, event.highlighted!!.dimension)
    }

    fun testWhereTheProjectCannotGoTheDropIsNotPossibleAndNoLineIsShown() {
        val dragAndDrop = dragAndDropOver(null, mutableListOf())
        val event = FakeDragEvent(DraggedProject(alpha.id), Point(5, 5))

        assertFalse(dragAndDrop.update(event.event))

        assertEquals(false, event.dropPossible)
        assertNull(event.highlighted)
        assertTrue(event.highlighterHidden)
    }

    fun testSomethingElseThatIsDraggedOverTheComponentIsNotAccepted() {
        val moved = mutableListOf<Pair<String, String?>>()
        val dragAndDrop = dragAndDropOver(DropPosition(beta.id, Rectangle(0, 0, 10, 2)), moved)
        val event = FakeDragEvent(alpha.id, Point(5, 5))

        assertFalse(dragAndDrop.update(event.event))
        dragAndDrop.drop(event.event)

        assertEquals(false, event.dropPossible)
        assertNull(event.highlighted)
        assertEquals(emptyList<Pair<String, String?>>(), moved)
    }

    fun testTheDropMovesTheDraggedProjectBeforeTheProjectOfThePlace() {
        val moved = mutableListOf<Pair<String, String?>>()
        val dragAndDrop = dragAndDropOver(DropPosition(beta.id, Rectangle(0, 0, 10, 2)), moved)

        dragAndDrop.drop(FakeDragEvent(DraggedProject(alpha.id), Point(5, 5)).event)

        assertEquals(listOf(alpha.id to beta.id), moved)
    }

    fun testTheDropOnThePlaceAtTheEndMovesTheDraggedProjectLast() {
        val moved = mutableListOf<Pair<String, String?>>()
        val dragAndDrop = dragAndDropOver(DropPosition(null, Rectangle(0, 0, 10, 2)), moved)

        dragAndDrop.drop(FakeDragEvent(DraggedProject(alpha.id), Point(5, 5)).event)

        assertEquals(listOf<Pair<String, String?>>(alpha.id to null), moved)
    }

    fun testADropWhereTheProjectCannotGoMovesNothing() {
        val moved = mutableListOf<Pair<String, String?>>()
        val dragAndDrop = dragAndDropOver(null, moved)

        dragAndDrop.drop(FakeDragEvent(DraggedProject(alpha.id), Point(5, 5)).event)

        assertEquals(emptyList<Pair<String, String?>>(), moved)
    }

    private fun openProjects(vararg ids: String): AiAgentDashboardModel {
        model.projectClosed(project)
        ids.forEach { model.projectOpened(NamedProject(project, it)) }
        return model
    }

    private fun columnsOf(
        ids: Array<String>,
        hidden: String? = null,
        // Three columns at every UI scale: the width that makes a column is scaled, so a fixed width is three columns at a
        // scale of 1 and one column at a scale of 2.
        width: Int = 3 * JBUI.scale(230),
    ): AiAgentDashboardColumns {
        openProjects(*ids)
        hidden?.let {
            // The hidden projects are kept by an application service that the tests share.
            Disposer.register(testRootDisposable) { service<AiAgentDashboardHiddenProjects>().setHidden(it, false) }
            model.setHidden(it, true)
        }
        val panel =
            AiAgentDashboardPanel(
                model,
                ids.first(),
                Disposer.newDisposable(testRootDisposable, "panel parent"),
                navigateToTerminal = { _, _ -> },
            )
        settle()
        // A headless test has no pointer, and the columns ask for it when the panel is resized.
        panel.columns.pointerLocation = { null }
        layOut(panel, width)
        return panel.columns
    }

    fun testDroppingAProjectReordersTheBlocksAndKeepsThem() {
        val columns = columnsOf(arrayOf("/drop/alpha", "/drop/beta", "/drop/gamma"))
        val before = columns.blocks.toList()
        val beta = before[1]

        // The right half of beta: alpha goes after it.
        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject("/drop/alpha"), Point(beta.x + beta.width * 3 / 4, beta.y + 2)).event)
        settle()

        assertEquals(listOf("/drop/beta", "/drop/alpha", "/drop/gamma"), columns.blocks.map { it.key })
        assertSame(before[1], columns.blocks[0])
        assertSame(before[0], columns.blocks[1])
        assertSame(before[2], columns.blocks[2])
    }

    fun testDroppingAProjectOnTheRightOfTheLastProjectMovesItLast() {
        val columns = columnsOf(arrayOf("/drop/alpha", "/drop/beta", "/drop/gamma"), hidden = "/drop/gamma")
        val beta = columns.blocks.last()

        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject("/drop/alpha"), Point(beta.x + beta.width - 5, beta.y + 2)).event)
        settle()

        assertEquals(listOf("/drop/beta", "/drop/alpha"), columns.blocks.map { it.key })
    }

    fun testDroppingAProjectInTheBlankAreaOfTheColumnsMovesItLastAndTheLastProjectStaysWhereItIs() {
        val columns = columnsOf(arrayOf("/drop/alpha", "/drop/beta", "/drop/gamma"))
        val alpha = columns.blocks[0]
        val blank = Point(alpha.x + 5, alpha.y + alpha.height + JBUI.scale(60))

        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject("/drop/gamma"), blank).event)
        settle()
        assertEquals(listOf("/drop/alpha", "/drop/beta", "/drop/gamma"), model.projects.value.map { it.id })

        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject("/drop/alpha"), blank).event)
        settle()
        assertEquals(listOf("/drop/beta", "/drop/gamma", "/drop/alpha"), columns.blocks.map { it.key })
    }

    fun testDroppingAProjectOnItsOwnPlaceChangesNothing() {
        val columns = columnsOf(arrayOf("/drop/alpha", "/drop/beta", "/drop/gamma"))
        val before = model.projects.value
        val beta = columns.blocks[1]

        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject("/drop/beta"), Point(beta.x + 5, beta.y + 2)).event)
        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject("/drop/beta"), Point(beta.x + beta.width - 5, beta.y + 2)).event)
        // The right half of alpha is the place before beta, the left half of gamma the place after it.
        val alpha = columns.blocks[0]
        columns.dragAndDrop.drop(FakeDragEvent(DraggedProject("/drop/beta"), Point(alpha.x + alpha.width - 5, alpha.y + 2)).event)
        settle()

        assertEquals(before, model.projects.value)
        assertEquals(listOf("/drop/alpha", "/drop/beta", "/drop/gamma"), columns.blocks.map { it.key })
    }
}
