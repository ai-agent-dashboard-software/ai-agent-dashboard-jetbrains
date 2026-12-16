package tools.automatis.aiagentdashboard

import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import java.awt.event.MouseWheelEvent
import javax.swing.JViewport
import javax.swing.SwingUtilities

/**
 * The scroll pane of the projects. It is the platform's, and it scrolls only vertically; it differs in one thing: the scroll bar stands at the right edge of the
 * area of the projects, see [AiAgentDashboardColumns.projectAreaRight], and not at the right edge of the pane. While the Queue has a column of its own on the right, that
 * column is part of the view and stands at the right edge of the pane, and the bar of the projects stands next to it, so that it does not cover the bar of
 * the Queue, which is in the column.
 *
 * The viewport is always as wide as the pane. A bar that takes room makes a plain scroll pane narrow its viewport by the width of the bar, and the room would then
 * be at the right edge of the pane, not at the edge of the area; the view leaves the strip free itself, see [ColumnsLayout]. A bar that floats over the view takes none.
 */
internal class ProjectsScrollPane(
    private val columns: AiAgentDashboardColumns,
) : JBScrollPane(columns, VERTICAL_SCROLLBAR_AS_NEEDED, HORIZONTAL_SCROLLBAR_NEVER) {
    init {
        border = JBUI.Borders.empty()
        viewportBorder = JBUI.Borders.empty()
    }

    /**
     * The wheel. AWT gives a wheel event to the parents of a component only when the component takes no wheel events itself, so nothing under the pane takes them, and every event over
     * the view comes here. Over the column of the Queue, while the Queue has a column of its own, the Queue takes the event, see [AiAgentDashboardColumns.scrollQueueByWheel], and the
     * projects do not move; everywhere else the platform's pane handles it, with its own smooth scrolling.
     */
    override fun processMouseWheelEvent(event: MouseWheelEvent) {
        val inView = SwingUtilities.convertPoint(this, event.point, columns)
        if (!columns.scrollQueueByWheel(event, inView)) super.processMouseWheelEvent(event)
    }

    /**
     * The bar of the projects lies over the viewport, which is as wide as the pane, so the pane does not tile its children. The platform's pane assumes that a bar that takes room lies beside
     * the viewport, and says so; a repaint of a part of the view would then paint the viewport over the bar.
     */
    override fun isOptimizedDrawingEnabled(): Boolean = false

    override fun doLayout() {
        super.doLayout()
        // The platform's layout puts the bar before the viewport in the order of the children, which is painted after it, only for a bar that floats. A bar that takes room is beside the viewport in
        // its pane, and here it is over it.
        verticalScrollBar?.let { if (getComponentZOrder(it) > 0) setComponentZOrder(it, 0) }
        if (!componentOrientation.isLeftToRight) return
        val inner = insets
        val view: JViewport = viewport
        // The room of a bar that takes it is not taken from the viewport, see above.
        view.setBounds(inner.left, view.y, width - inner.left - inner.right, view.height)
        placeScrollBar()
    }

    /** Puts the scroll bar of the projects at the right edge of the area of the projects, where the view says it ends. A bar that is not shown stays where it is. */
    fun placeScrollBar() {
        val bar = verticalScrollBar ?: return
        if (!bar.isVisible || !componentOrientation.isLeftToRight) return
        val right = viewport.x + columns.projectAreaRight()
        bar.setBounds(right - bar.width, bar.y, bar.width, bar.height)
    }
}
