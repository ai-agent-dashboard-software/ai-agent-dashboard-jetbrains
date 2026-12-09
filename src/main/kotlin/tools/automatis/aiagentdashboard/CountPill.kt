package tools.automatis.aiagentdashboard

import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import kotlin.math.max

/**
 * The pill with a number that the plugin shows where something waits for the user: a fully rounded pill of the colour of links, [HEIGHT] unscaled pixels high, with the
 * number in white bold type, as wide as its number and [PADDING] on each side and at least as wide as it is high. The one look of the badge of the Queue header, the number of the
 * hidden projects that wait on the button of the title, and the rows of the popup of the hidden projects.
 */
internal object CountPill {
    /** Unscaled pixels: the height of the pill, the room inside it at each side of the number, and the size of the number. */
    const val HEIGHT = 16
    const val PADDING = 5
    const val FONT_SIZE = 11f

    /** The font of the number: [base] small and bold. */
    fun font(base: Font): Font = base.deriveFont(Font.BOLD, JBUIScale.scale(FONT_SIZE))

    /** The size of the pill of [number], with [base] the font of the component that paints it. */
    fun size(
        component: Component,
        number: String,
        base: Font,
    ): Dimension {
        val high = JBUI.scale(HEIGHT)
        return Dimension(max(high, component.getFontMetrics(font(base)).stringWidth(number) + 2 * JBUI.scale(PADDING)), high)
    }

    /** Paints the pill of [number] with the top left corner at ([x], [y]), [size] being what [size] gave, with smooth edges. */
    fun paint(
        g: Graphics,
        x: Int,
        y: Int,
        size: Dimension,
        number: String,
        base: Font,
    ) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g2.color = JBUI.CurrentTheme.Link.Foreground.ENABLED
            g2.fillRoundRect(x, y, size.width, size.height, size.height, size.height)
            g2.font = font(base)
            g2.color = Color.WHITE
            val metrics = g2.fontMetrics
            g2.drawString(
                number,
                x + (size.width - metrics.stringWidth(number)) / 2,
                y + (size.height - metrics.height) / 2 + metrics.ascent,
            )
        } finally {
            g2.dispose()
        }
    }
}
