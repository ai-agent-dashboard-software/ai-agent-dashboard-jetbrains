package tools.automatis.aiagentdashboard.terminal

import tools.automatis.aiagentdashboard.notification.FrameFlashStyle
import java.awt.Color
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle

/** The four sides of a frame. */
internal enum class GlowEdge { TOP, BOTTOM, LEFT, RIGHT }

/**
 * The glow of a flashing frame: along each side a band of the colour of the frame, inside the line, strongest at the line and fading inwards
 * ([FrameFlashStyle.alpha]). The bands are as long as their sides, so they overlap in the corners, where the glow is a little stronger: no seam.
 */
internal object FrameGlow {
    /** The bounds of the bands inside [box], each at most [width] thick, in the order of [GlowEdge]. The bands stay inside the box. */
    fun bounds(
        box: Rectangle,
        width: Int,
    ): List<Rectangle> {
        val band = maxOf(0, minOf(width, box.width / 2, box.height / 2))
        return listOf(
            Rectangle(box.x, box.y, box.width, band),
            Rectangle(box.x, box.y + box.height - band, box.width, band),
            Rectangle(box.x, box.y, band, box.height),
            Rectangle(box.x + box.width - band, box.y, band, box.height),
        )
    }

    /** Paints the band of [edge] into a component of the size [width] x [height], whose thickness is the depth of the glow. */
    fun paint(
        g: Graphics,
        edge: GlowEdge,
        width: Int,
        height: Int,
        colour: Color,
        strength: Float,
    ) {
        val horizontal = edge == GlowEdge.TOP || edge == GlowEdge.BOTTOM
        val depth = if (horizontal) height else width
        val g2 = g.create() as Graphics2D
        try {
            for (step in 0 until depth) {
                val alpha = FrameFlashStyle.alpha(step, depth, strength)
                if (alpha <= 0) continue
                g2.color = Color(colour.red, colour.green, colour.blue, alpha)
                when (edge) {
                    GlowEdge.TOP -> g2.fillRect(0, step, width, 1)
                    GlowEdge.BOTTOM -> g2.fillRect(0, height - 1 - step, width, 1)
                    GlowEdge.LEFT -> g2.fillRect(step, 0, 1, height)
                    GlowEdge.RIGHT -> g2.fillRect(width - 1 - step, 0, 1, height)
                }
            }
        } finally {
            g2.dispose()
        }
    }
}
