package tools.automatis.aiagentdashboard

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.scale.JBUIScale
import tools.automatis.aiagentdashboard.harness.Harness
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import kotlin.math.abs

/**
 * The mark as the icon of a notification. The balloon of the platform paints the icon with its top at the top of the line of the
 * title (`BalloonLayoutConfiguration`: the icon offset and the top space of the title are the same number), and a standard icon is 16
 * pixels high, so the icon must be that high and its mark in the middle of it, or the mark sits above the middle of the title.
 */
internal class HarnessMarkIconTest : BasePlatformTestCase() {
    private var systemScale = 1f
    private var userScale = 1f

    override fun setUp() {
        super.setUp()
        systemScale = JBUIScale.sysScale()
        userScale = JBUIScale.scale(1f)
    }

    override fun tearDown() {
        try {
            JBUIScale.setSystemScaleFactor(systemScale)
            JBUIScale.setUserScaleFactorForTest(userScale)
        } finally {
            super.tearDown()
        }
    }

    private fun at(
        system: Float,
        user: Float = 1f,
    ) {
        JBUIScale.setSystemScaleFactor(system)
        JBUIScale.setUserScaleFactorForTest(user)
    }

    private class Extent(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    )

    // The icon painted at (0, 0) of an image that is its box in device pixels, and the box of the pixels that are not transparent.
    private fun paintedExtent(
        icon: HarnessMarkIcon,
        scale: Float,
    ): Pair<BufferedImage, Extent> {
        val image = BufferedImage(Math.round(icon.iconWidth * scale), Math.round(icon.iconHeight * scale), BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics() as Graphics2D
        try {
            g.scale(scale.toDouble(), scale.toDouble())
            icon.paintIcon(null, g, 0, 0)
        } finally {
            g.dispose()
        }
        var left = image.width
        var top = image.height
        var right = -1
        var bottom = -1
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                if (image.getRGB(x, y) ushr 24 == 0) continue
                left = minOf(left, x)
                top = minOf(top, y)
                right = maxOf(right, x)
                bottom = maxOf(bottom, y)
            }
        }
        return image to Extent(left, top, right, bottom)
    }

    fun testTheBoxIsAsHighAsAStandardIconAndAsWideAsTheMark() {
        at(1f)
        val icon = HarnessMarkIcon(HarnessMarks.icon(claude))

        assertEquals(16, icon.iconHeight)
        assertEquals(HarnessMarks.width(), icon.iconWidth)
        assertEquals(21, icon.iconWidth)
    }

    fun testTheBoxFollowsTheScaleOfTheIde() {
        at(1f, 1.25f)
        val icon = HarnessMarkIcon(HarnessMarks.icon(claude))

        assertEquals(JBUIScale.scale(16), icon.iconHeight)
        assertTrue(icon.iconHeight >= HarnessMarks.height())
    }

    fun testTheMarkIsCentredInTheBoxAndAtItsLeftEdge() {
        for (scale in listOf(1f, 1.5f, 2f, 3f)) {
            at(scale)
            for (harness in listOf(claude, kimi)) {
                val icon = HarnessMarkIcon(HarnessMarks.icon(harness))
                val (image, extent) = paintedExtent(icon, scale)

                assertEquals("left at $scale", 0, extent.left)
                assertTrue("not wider than the box at $scale", extent.right < image.width)
                // The space above and below the dots, in device pixels, differs by at most one pixel.
                val above = extent.top
                val below = image.height - 1 - extent.bottom
                assertTrue("above $above, below $below at $scale", abs(above - below) <= 1)
                // The middle of the dots is the middle of the box.
                assertTrue("centre at $scale", abs((extent.top + extent.bottom + 1) - image.height) <= 1)
            }
        }
    }

    fun testTheMiddleOfTheMarkIsTheMiddleOfAStandardIcon() {
        // The box of the old icon was as high as the mark: in a balloon that puts the top of both at the top of the title, the mark of
        // 13 pixels has its middle at 6.5 and the middle of a standard icon is 8; the new box has them equal.
        at(1f)
        val icon = HarnessMarkIcon(HarnessMarks.icon(claude))
        val (_, extent) = paintedExtent(icon, 1f)

        assertEquals(1, extent.top)
        assertEquals(13, extent.bottom - extent.top + 1)
        assertEquals(icon.iconHeight / 2.0, (extent.top + extent.bottom + 1) / 2.0, 0.51)
    }

    private val claude = Harness("claude-code", "Claude Code")
    private val kimi = Harness("kimi-code", "Kimi Code")
}
