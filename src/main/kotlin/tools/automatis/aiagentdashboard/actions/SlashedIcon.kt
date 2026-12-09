package tools.automatis.aiagentdashboard.actions

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import java.awt.BasicStroke
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon

/**
 * Crosses [icon], painted at ([x], [y]), out by a diagonal line from its bottom left to its top right corner. The line is painted in the colour of the text with a gap of the
 * background on both of its sides, so that it reads in every theme. The one place of the crossed-out icons of the title: the list of the queue button and the bell of the mute button
 * look the same.
 */
internal fun paintSlash(
    c: Component?,
    g: Graphics2D,
    icon: Icon,
    x: Int,
    y: Int,
) {
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    val near = JBUI.scale(2)
    val x1 = x + near
    val y1 = y + icon.iconHeight - near
    val x2 = x + icon.iconWidth - near
    val y2 = y + near
    g.color = c?.background ?: JBColor.background()
    g.stroke = BasicStroke(JBUI.scale(3).toFloat())
    g.drawLine(x1, y1, x2, y2)
    g.color = c?.foreground ?: JBColor.foreground()
    g.stroke = BasicStroke(JBUI.scale(1).toFloat())
    g.drawLine(x1, y1, x2, y2)
}

/** The [base] icon crossed out, see [paintSlash]. It has the size of [base]. */
internal class SlashedIcon(
    val base: Icon,
) : Icon {
    override fun getIconWidth(): Int = base.iconWidth

    override fun getIconHeight(): Int = base.iconHeight

    override fun paintIcon(
        c: Component?,
        g: Graphics,
        x: Int,
        y: Int,
    ) {
        base.paintIcon(c, g, x, y)
        val g2 = g.create() as Graphics2D
        try {
            paintSlash(c, g2, base, x, y)
        } finally {
            g2.dispose()
        }
    }
}
