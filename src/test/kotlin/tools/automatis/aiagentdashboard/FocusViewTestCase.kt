package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.ContainerAdapter
import java.awt.event.ContainerEvent
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.SwingUtilities

/**
 * What the tests of the terminals that Focus Mode lists for the keyboard focus share: they look at the columns of the panel. The entries
 * are two projects with terminals whose agents work and rest.
 */
internal abstract class FocusViewTestCase : ColumnsTestCase() {
    protected val idle = TerminalEntry("t1", "bash", TerminalState.RUNNING, claude, AgentState.IDLE)
    protected val working = TerminalEntry("t2", "build", TerminalState.RUNNING, claude, AgentState.WORKING)
    protected val other = TerminalEntry("b1", "other", TerminalState.RUNNING, claude, AgentState.IDLE)
    protected val projectA = ProjectEntry("/work/alpha", "alpha", "/work/alpha", terminals = listOf(idle, working))
    protected val projectB = ProjectEntry("/work/beta", "beta", "/work/beta", terminals = listOf(other))
    protected val idleTarget = TerminalTarget(projectA.id, idle.id)
    protected val workingTarget = TerminalTarget(projectA.id, working.id)
    protected val otherTarget = TerminalTarget(projectB.id, other.id)

    protected val flow = MutableStateFlow(listOf(projectA, projectB))

    /** Makes the panel, laid out. */
    protected fun showPanel(): AiAgentDashboardPanel = showPanelOn(Disposer.newDisposable(testRootDisposable, "panel parent"))

    protected fun showPanelOn(parent: Disposable): AiAgentDashboardPanel =
        newPanel(parent).also {
            // A headless test has no pointer, and asking Swing for it throws. The view asks when it is resized.
            it.columns.pointerLocation = { null }
            layOut(it)
        }

    protected fun surfaceOf(panel: AiAgentDashboardPanel): JComponent = panel.columns

    private fun rowOf(
        panel: AiAgentDashboardPanel,
        target: TerminalTarget,
    ): ColumnRow? =
        panel.columns.blocks.firstNotNullOfOrNull { block ->
            block.rows.firstOrNull {
                val entry = it.item as? TerminalEntry
                entry != null && target.matches((block.header.item as ProjectEntry).id, entry.id)
            }
        }

    /** The bounds of the row of the terminal, in the coordinates of the columns, or null when the panel shows no such row. */
    protected fun rowBounds(
        panel: AiAgentDashboardPanel,
        target: TerminalTarget,
    ): Rectangle? = rowOf(panel, target)?.let { SwingUtilities.convertRectangle(it.parent, it.bounds, panel.columns) }

    /** The terminals that the panel lists, as targets, in the order of the columns. */
    protected fun listed(panel: AiAgentDashboardPanel): List<TerminalTarget> =
        panel.columns.blocks.flatMap { block ->
            block.rows.mapNotNull { row ->
                (row.item as? TerminalEntry)?.let { TerminalTarget((block.header.item as ProjectEntry).id, it.id) }
            }
        }

    protected fun dragStartAt(
        panel: AiAgentDashboardPanel,
        point: Point,
    ): Any? = panel.columns.dragAndDrop.startOf(point)

    protected fun terminalAt(
        panel: AiAgentDashboardPanel,
        point: Point,
    ): TerminalTarget? = panel.columns.terminalAt(point.x, point.y)

    protected fun pointerOf(panel: AiAgentDashboardPanel): RowPointerBehaviour = panel.columns.pointer

    /** The component that the columns keep for the row of the terminal. Null when they show no such row. */
    protected fun rowObjectOf(
        panel: AiAgentDashboardPanel,
        target: TerminalTarget,
    ): Any? = rowOf(panel, target)

    /** Starts to count what the columns do to their structure, rows added, removed or moved, and returns the count. */
    protected fun countStructureChanges(panel: AiAgentDashboardPanel): () -> Int {
        var count = 0
        val listener =
            object : ContainerAdapter() {
                override fun componentAdded(event: ContainerEvent) {
                    count++
                }

                override fun componentRemoved(event: ContainerEvent) {
                    count++
                }
            }
        panel.columns.addContainerListener(listener)
        panel.columns.blocks.forEach { it.addContainerListener(listener) }
        return { count }
    }

    protected open fun newPanel(parent: Disposable): AiAgentDashboardPanel {
        val panel =
            AiAgentDashboardPanel(
                model,
                projectA.id,
                parent,
                flow,
                { projectId, terminalId -> navigated.add(projectId to terminalId) },
                { projectId -> raised.add(projectId) },
            )
        settle()
        return panel
    }

    protected fun layOut(panel: AiAgentDashboardPanel) {
        settle()
        layOutPanel(panel)
    }

    /** Sets the entries, as the tracker does after a terminal changed. */
    protected fun publish(vararg projects: ProjectEntry) {
        flow.value = projects.toList()
        settle()
    }

    /**
     * A press of the left button on the surface at [point], handed to the listeners that the pointer behaviour has there. The listener of
     * the plugin is called by itself, so that the test does not depend on the toolkit.
     */
    protected open fun press(
        panel: AiAgentDashboardPanel,
        point: Point,
    ) {
        pointerOf(panel).gestureListener.mousePressed(mouse(surfaceOf(panel), MouseEvent.MOUSE_PRESSED, point))
    }

    protected fun centerOf(rectangle: Rectangle) = Point(rectangle.x + rectangle.width / 2, rectangle.y + rectangle.height / 2)

    protected fun mouse(
        source: Component,
        id: Int,
        point: Point,
    ) = MouseEvent(
        source,
        id,
        System.currentTimeMillis(),
        if (id == MouseEvent.MOUSE_PRESSED) InputEvent.BUTTON1_DOWN_MASK else 0,
        point.x,
        point.y,
        1,
        false,
        MouseEvent.BUTTON1,
    )
}
