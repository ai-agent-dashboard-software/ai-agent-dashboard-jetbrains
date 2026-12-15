package tools.automatis.aiagentdashboard

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.EmptyIcon
import com.intellij.util.ui.JBUI
import java.awt.Color
import java.awt.Component
import java.awt.GradientPaint
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.Icon
import kotlin.math.hypot
import kotlin.math.pow

/** The colour of a project from its icon: the nine colours of the palette, the white letters, the icon of the project's own, and a grey or empty icon. */
class ProjectIconColourTest : BasePlatformTestCase() {
    // The icon of a project as the IDE draws it: a rounded square with a gradient from the colour of the project at the top right to a second colour at
    // the bottom left, and a white letter.
    private class ProjectLikeIcon(
        private val start: Color,
        private val end: Color,
    ) : Icon {
        override fun getIconWidth() = 20

        override fun getIconHeight() = 20

        override fun paintIcon(
            c: Component?,
            g: Graphics,
            x: Int,
            y: Int,
        ) {
            val g2 = g.create() as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.paint = GradientPaint((x + 20).toFloat(), y.toFloat(), start, x.toFloat(), (y + 20).toFloat(), end)
            g2.fillRoundRect(x, y, 20, 20, 8, 8)
            g2.color = Color.WHITE
            g2.fillRect(x + 7, y + 5, 2, 10)
            g2.fillRect(x + 7, y + 5, 6, 2)
            g2.fillRect(x + 11, y + 5, 2, 6)
            g2.fillRect(x + 7, y + 9, 6, 2)
            g2.dispose()
        }
    }

    // An icon of its own: [parts] are rectangles in the colours, in a square of 16.
    private class DrawnIcon(
        private val parts: List<Pair<Color, java.awt.Rectangle>>,
    ) : Icon {
        override fun getIconWidth() = 16

        override fun getIconHeight() = 16

        override fun paintIcon(
            c: Component?,
            g: Graphics,
            x: Int,
            y: Int,
        ) {
            for ((colour, area) in parts) {
                g.color = colour
                g.fillRect(x + area.x, y + area.y, area.width, area.height)
            }
        }
    }

    private val palette =
        listOf(
            "E08855" to "E9806F",
            "B08B14" to "BB7F19",
            "A1A359" to "87AA59",
            "3B92B8" to "6183EC",
            "3574F0" to "7A64F0",
            "C84D8F" to "A956CF",
            "955AE0" to "A84DE0",
            "24A394" to "279CCD",
            "5FAD65" to "3D968B",
        ).map { (start, end) -> Color(start.toInt(16)) to Color(end.toInt(16)) }

    private fun hex(c: Color) = "#%06X".format(c.rgb and 0xFFFFFF)

    fun testTheCardOfTheColourOfTheIconIsThatOfTheColourOfThePaletteUpToADifferenceThatIsHardlySeen() {
        val panel = Color(0xF7F8FA)
        for ((start, end) in palette) {
            val sampled = ProjectIconColour.fromIcon(ProjectLikeIcon(start, end))!!
            val wanted = PanelTints.tint(panel, start)
            val got = PanelTints.tint(panel, sampled)
            println(
                "ICON ${hex(
                    start,
                )} ${hex(end)} sampled ${hex(sampled)} card ${hex(got)} wanted ${hex(wanted)} deltaE76 ${deltaE(wanted, got)}",
            )
            assertTrue("${hex(start)}: ${hex(wanted)} against ${hex(got)}", deltaE(wanted, got) <= 4.5)
        }
    }

    fun testTheWhiteLettersAndTheTransparentCornersDoNotTurnTheColourGreyAndTheColourIsStrong() {
        val sampled = ProjectIconColour.fromIcon(ProjectLikeIcon(Color(0x3574F0), Color(0x7A64F0)))!!

        val chroma = hypot(sampled.red - sampled.green.toDouble(), sampled.blue - sampled.green.toDouble())
        assertTrue("strong: ${hex(sampled)}", chroma > 60)
        assertTrue("blue: ${hex(sampled)}", sampled.blue > sampled.red && sampled.blue > sampled.green)
    }

    fun testAnIconOfTheProjectsOwnGivesItsDominantColourWhateverTheOtherColourIs() {
        val blueWithRedStripe =
            DrawnIcon(
                listOf(
                    Color(0x2D6BE0) to java.awt.Rectangle(0, 0, 16, 16),
                    Color(0xE03030) to java.awt.Rectangle(0, 12, 16, 4),
                    Color.WHITE to java.awt.Rectangle(5, 3, 3, 8),
                ),
            )

        val sampled = ProjectIconColour.fromIcon(blueWithRedStripe)!!

        assertTrue(hex(sampled), sampled.blue > sampled.red + 40)
    }

    fun testAnIconThatHasItsColourAwayFromTheTopRightStillGivesIt() {
        val onlyBottomLeft = DrawnIcon(listOf(Color(0x2DA84A) to java.awt.Rectangle(0, 8, 8, 8)))

        val sampled = ProjectIconColour.fromIcon(onlyBottomLeft)!!

        assertTrue(hex(sampled), sampled.green > sampled.red + 40)
    }

    fun testAGreyAnEmptyAndAWhiteIconGiveNoColour() {
        val grey = DrawnIcon(listOf(Color(0x8C8C8C) to java.awt.Rectangle(0, 0, 16, 16), Color.WHITE to java.awt.Rectangle(5, 3, 3, 8)))
        val white = DrawnIcon(listOf(Color.WHITE to java.awt.Rectangle(0, 0, 16, 16)))

        assertNull(ProjectIconColour.fromIcon(grey))
        assertNull(ProjectIconColour.fromIcon(white))
        assertNull(ProjectIconColour.fromIcon(EmptyIcon.create(16)))
        assertNull(ProjectIconColour.fromIcon(EmptyIcon.ICON_0))
    }

    fun testTheIconOfTheProjectOfTheIdeGivesAColourOnceTheIdeHasMadeIt() {
        var colour: Color? = null
        repeat(100) {
            if (colour != null) return@repeat
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            colour = ProjectIconColour.of(project)
            if (colour == null) Thread.sleep(50)
        }

        assertNotNull("the icon of the project has a colour", colour)
    }

    private fun linear(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }

    private fun deltaE(
        a: Color,
        b: Color,
    ): Double {
        fun lab(c: Color): Triple<Double, Double, Double> {
            val r = linear(c.red)
            val g = linear(c.green)
            val bl = linear(c.blue)
            val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * bl) / 0.95047
            val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * bl
            val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * bl) / 1.08883

            fun f(t: Double) = if (t > 216.0 / 24389) Math.cbrt(t) else (24389.0 / 27 * t + 16) / 116
            return Triple(116 * f(y) - 16, 500 * (f(x) - f(y)), 200 * (f(y) - f(z)))
        }
        val (l1, a1, b1) = lab(a)
        val (l2, a2, b2) = lab(b)
        return hypot(hypot(l1 - l2, a1 - a2), b1 - b2)
    }
}
