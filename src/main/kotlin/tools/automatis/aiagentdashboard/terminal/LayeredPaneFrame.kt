package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import java.awt.Component
import java.awt.Graphics
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyBoundsAdapter
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import javax.swing.JComponent
import javax.swing.JLayeredPane
import javax.swing.SwingUtilities

/**
 * Draws a thin frame in the colour of the tab underline of the theme over a component: four strips, one for each edge, that lie in the
 * layered pane of the window that holds the component, above its content. The strips are children of the layered pane with their own bounds,
 * so nothing is added to the component or to its parent, and the layout and the size of the terminals are the same with the frame and without it.
 *
 * Swing paints a strip above the content whenever the content under it repaints (the layered pane has overlapping children, so a repaint
 * of the terminal starts at the layered pane), and a strip is no part of the content, so a terminal never paints over it. The strips let
 * every mouse event through.
 *
 * The strips follow the component when the component or a container above it moves or changes its size, are hidden while the component is
 * not shown (a tool window that was hidden leaves nothing behind), and go to the layered pane of the new window when the component moves
 * to another window. They are removed when another component is framed, when there is none, and when [parent] is disposed.
 *
 * This is not a painter of the glass pane of the IDE: its glass pane becomes visible only when a mouse listener is added to it or removed
 * from it, and a painter that was added meanwhile is not drawn until then.
 */
internal class LayeredPaneFrame(
    parent: Disposable,
) : FrameSurface {
    private var target: JComponent? = null
    private var layer: JLayeredPane? = null
    private val strips = List(EDGES) { Strip() }

    private val follow =
        object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) = place()

            override fun componentMoved(e: ComponentEvent) = place()

            override fun componentShown(e: ComponentEvent) = place()

            override fun componentHidden(e: ComponentEvent) = place()
        }

    private val followAncestors =
        object : HierarchyBoundsAdapter() {
            override fun ancestorMoved(e: HierarchyEvent) = place()

            override fun ancestorResized(e: HierarchyEvent) = place()
        }

    private val followShowing =
        HierarchyListener { e -> if (e.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) place() }

    init {
        Disposer.register(parent) { release() }
    }

    override fun show(pane: Component?) {
        val next = pane as? JComponent
        if (next === target) return
        release()
        if (next == null) return
        val layered = next.rootPane?.layeredPane
        if (layered == null) {
            LOG.debug("The pane to frame has no window: ${next.javaClass.name}")
            return
        }
        target = next
        layer = layered
        // The layer is the constraint, an Integer object: as an Int it would be the index of the strip, and the layer would be the default one.
        strips.forEach { layered.add(it, JLayeredPane.PALETTE_LAYER as Any) }
        next.addComponentListener(follow)
        next.addHierarchyBoundsListener(followAncestors)
        next.addHierarchyListener(followShowing)
        place()
        LOG.debug("Frame on ${next.javaClass.name} ${next.width}x${next.height}, showing=${next.isShowing}")
    }

    // Takes the strips away from the layered pane, and the listeners from the component.
    private fun release() {
        target?.let {
            it.removeComponentListener(follow)
            it.removeHierarchyBoundsListener(followAncestors)
            it.removeHierarchyListener(followShowing)
        }
        layer?.let { layered ->
            val area = strips.fold(Rectangle()) { all, strip -> if (strip.parent === layered) all.union(strip.bounds) else all }
            strips.forEach(layered::remove)
            layered.repaint(area)
        }
        target = null
        layer = null
    }

    private fun place() {
        val framed = target ?: return
        // The component moved to another window, for example the tool window was floated: its layered pane is another one.
        if (framed.rootPane?.layeredPane !== layer) {
            release()
            LOG.debug("The framed pane changed its window")
            show(framed)
            return
        }
        val layered = layer ?: return
        val shown = framed.isShowing && framed.width > 0 && framed.height > 0
        val box = if (shown) SwingUtilities.convertRectangle(framed.parent, framed.bounds, layered) else Rectangle()
        val edges = edgeBounds(box, JBUI.scale(THICKNESS))
        strips.forEachIndexed { i, strip ->
            strip.isVisible = shown
            strip.bounds = edges[i]
        }
    }

    // One strip of the frame: it fills its bounds and is no target of the mouse.
    private class Strip : JComponent() {
        init {
            isOpaque = true
            isVisible = false
        }

        override fun contains(
            x: Int,
            y: Int,
        ) = false

        override fun paintComponent(g: Graphics) {
            g.color = JBUI.CurrentTheme.DefaultTabs.underlineColor()
            g.fillRect(0, 0, width, height)
        }
    }

    private companion object {
        const val THICKNESS = 2
        const val EDGES = 4
        val LOG = logger<LayeredPaneFrame>()
    }
}

/**
 * The bounds of the four strips of a frame inside [box], each [thickness] wide: the top, the bottom, the left and the right one. The frame
 * stays inside the box, also when the box is smaller than two strips; the left and the right strip lie between the top and the bottom one.
 */
internal fun edgeBounds(
    box: Rectangle,
    thickness: Int,
): List<Rectangle> {
    val edge = minOf(thickness, box.width / 2, box.height / 2)
    return listOf(
        Rectangle(box.x, box.y, box.width, edge),
        Rectangle(box.x, box.y + box.height - edge, box.width, edge),
        Rectangle(box.x, box.y + edge, edge, box.height - 2 * edge),
        Rectangle(box.x + box.width - edge, box.y + edge, edge, box.height - 2 * edge),
    )
}
