package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import tools.automatis.aiagentdashboard.notification.FrameFlashStyle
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
 * Draws thin frames over components, one for each framed component: four strips for each, one for each edge, that lie in the layered
 * pane of the window that holds the component, above its content. The strips are children of the layered pane with their own bounds,
 * so nothing is added to the component or to its parent, and the layout and the size of the terminals are the same with the frames and without them.
 * The colour of a frame is the colour of its [FrameKind] at the moment of the paint.
 *
 * Swing paints a strip above the content whenever the content under it repaints (the layered pane has overlapping children, so a repaint
 * of the terminal starts at the layered pane), and a strip is no part of the content, so a terminal never paints over it. The strips let
 * every mouse event through.
 *
 * The strips follow the component when the component or a container above it moves or changes its size, are hidden while the component is
 * not shown (a tool window that was hidden leaves nothing behind), and go to the layered pane of the new window when the component moves
 * to another window. They are removed when the component is not framed any more, and when [parent] is disposed.
 *
 * This is not a painter of the glass pane of the IDE: its glass pane becomes visible only when a mouse listener is added to it or removed
 * from it, and a painter that was added meanwhile is not drawn until then.
 */
internal class LayeredPaneFrame(
    parent: Disposable,
) : FrameSurface {
    private val framings = LinkedHashMap<JComponent, Framing>()

    init {
        Disposer.register(parent) { show(emptyList()) }
    }

    override fun show(frames: List<PaneFrame>) {
        val wanted = LinkedHashMap<JComponent, PaneFrame>()
        for (frame in frames) (frame.pane as? JComponent)?.let { wanted[it] = frame }
        val gone = framings.keys.filter { it !in wanted }
        for (pane in gone) framings.remove(pane)?.release()
        for ((pane, frame) in wanted) {
            val known = framings[pane]
            if (known != null) {
                known.kind = frame.kind
                // A pane that lost its window and has one again gets its strips back.
                if (!known.attached) known.attach()
                known.glow = frame.glow
                continue
            }
            val framing = Framing(pane, frame.kind)
            if (framing.attach()) {
                framings[pane] = framing
                framing.glow = frame.glow
            }
        }
    }

    // The frame of one component: its strips, its place in a layered pane and the listeners that keep the strips at the component.
    private class Framing(
        private val target: JComponent,
        kind: FrameKind,
    ) {
        private var layer: JLayeredPane? = null
        private val strips = List(EDGES) { Strip(kind) }

        // The bands of the glow exist only while the frame flashes: they are added to the layered pane when the flash starts and removed when it ends.
        private var glows: List<Glow> = emptyList()

        var kind: FrameKind = kind
            set(value) {
                if (field == value) return
                field = value
                strips.forEach { it.kind = value }
                glows.forEach { it.kind = value }
            }

        /** The strength of the flash of the frame from 0 to 1; 0 is no flash and no band. */
        var glow: Float = 0f
            set(value) {
                if (field == value) return
                field = value
                val layered = layer
                if (value <= 0f || layered == null) {
                    removeGlows()
                    return
                }
                if (glows.isEmpty()) {
                    // After the strips, so that the line of the frame stays over its glow: the first strip of a layer is the one on top.
                    glows = GlowEdge.entries.map { Glow(it, kind) }
                    glows.forEach { layered.add(it, JLayeredPane.PALETTE_LAYER as Any) }
                    place()
                }
                glows.forEach { it.strength = value }
            }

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

        val attached: Boolean get() = layer != null

        /** Puts the strips into the layered pane of the window of the component. False when the component has no window. */
        fun attach(): Boolean {
            val layered = target.rootPane?.layeredPane
            if (layered == null) {
                LOG.debug("The pane to frame has no window: ${target.javaClass.name}")
                return false
            }
            layer = layered
            // The layer is the constraint, an Integer object: as an Int it would be the index of the strip, and the layer would be the default one.
            strips.forEach { layered.add(it, JLayeredPane.PALETTE_LAYER as Any) }
            target.addComponentListener(follow)
            target.addHierarchyBoundsListener(followAncestors)
            target.addHierarchyListener(followShowing)
            place()
            LOG.debug("Frame $kind on ${target.javaClass.name} ${target.width}x${target.height}, showing=${target.isShowing}")
            return true
        }

        // Takes the strips away from the layered pane, and the listeners from the component.
        fun release() {
            target.removeComponentListener(follow)
            target.removeHierarchyBoundsListener(followAncestors)
            target.removeHierarchyListener(followShowing)
            layer?.let { layered ->
                val area = strips.fold(Rectangle()) { all, strip -> if (strip.parent === layered) all.union(strip.bounds) else all }
                removeGlows()
                strips.forEach(layered::remove)
                layered.repaint(area)
            }
            layer = null
            glow = 0f
        }

        private fun removeGlows() {
            val layered = layer ?: return
            if (glows.isEmpty()) return
            val area = glows.fold(Rectangle()) { all, band -> if (band.parent === layered) all.union(band.bounds) else all }
            glows.forEach(layered::remove)
            glows = emptyList()
            layered.repaint(area)
        }

        private fun place() {
            // The component moved to another window, for example the tool window was floated: its layered pane is another one.
            if (target.rootPane?.layeredPane !== layer) {
                release()
                LOG.debug("The framed pane changed its window")
                attach()
                return
            }
            val layered = layer ?: return
            val shown = target.isShowing && target.width > 0 && target.height > 0
            val box = if (shown) SwingUtilities.convertRectangle(target.parent, target.bounds, layered) else Rectangle()
            val edges = edgeBounds(box, JBUI.scale(THICKNESS))
            strips.forEachIndexed { i, strip ->
                strip.isVisible = shown
                strip.bounds = edges[i]
            }
            if (glows.isNotEmpty()) {
                val bands = FrameGlow.bounds(box, JBUI.scale(FrameFlashStyle.GLOW_WIDTH))
                glows.forEachIndexed { i, band ->
                    band.isVisible = shown
                    band.bounds = bands[i]
                }
            }
        }
    }

    // One band of the glow of a flashing frame: it paints the colour of the frame with the strength of the flash and is no target of the mouse.
    private class Glow(
        private val edge: GlowEdge,
        kind: FrameKind,
    ) : JComponent() {
        var kind: FrameKind = kind
            set(value) {
                field = value
                repaint()
            }

        var strength: Float = 0f
            set(value) {
                field = value
                repaint()
            }

        init {
            isOpaque = false
            isVisible = false
        }

        override fun contains(
            x: Int,
            y: Int,
        ) = false

        override fun paintComponent(g: Graphics) {
            FrameGlow.paint(g, edge, width, height, kind.colour(), strength)
        }
    }

    // One strip of a frame: it fills its bounds and is no target of the mouse.
    private class Strip(
        kind: FrameKind,
    ) : JComponent() {
        var kind: FrameKind = kind
            set(value) {
                field = value
                repaint()
            }

        init {
            isOpaque = true
            isVisible = false
        }

        override fun contains(
            x: Int,
            y: Int,
        ) = false

        override fun paintComponent(g: Graphics) {
            g.color = kind.colour()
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
