package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.Color
import java.awt.Component
import java.awt.Rectangle
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.JLayeredPane
import javax.swing.JPanel
import javax.swing.JRootPane

/** The glow of a flashing frame: its bands exist only while the frame flashes, lie inside the pane and paint the colour of the frame. */
class LayeredPaneFrameGlowTest : BasePlatformTestCase() {
    private class Window {
        val root = JRootPane()

        fun pane(): JPanel = JPanel().also { root.contentPane.add(it) }

        fun layer(): List<Component> = root.layeredPane.components.filter { root.layeredPane.getLayer(it) == JLayeredPane.PALETTE_LAYER }
    }

    private fun frame() = LayeredPaneFrame(testRootDisposable)

    fun testAFrameThatDoesNotFlashHasNoBandsAndAFlashAddsFourAndEndsWithThem() {
        val window = Window()
        val pane = window.pane()
        val frame = frame()

        frame.show(listOf(PaneFrame(pane, FrameKind.FOCUS)))
        assertEquals(4, window.layer().size)

        frame.show(listOf(PaneFrame(pane, FrameKind.FOCUS, glow = 0.6f)))
        assertEquals(8, window.layer().size)

        frame.show(listOf(PaneFrame(pane, FrameKind.FOCUS, glow = 0.3f)))
        assertEquals("a change of the strength adds nothing", 8, window.layer().size)

        frame.show(listOf(PaneFrame(pane, FrameKind.FOCUS, glow = 0f)))
        assertEquals(4, window.layer().size)
    }

    fun testTheStripsOfTheLineStayOverTheBands() {
        val window = Window()
        val pane = window.pane()

        frame().show(listOf(PaneFrame(pane, FrameKind.FOCUS, glow = 1f)))

        val order = window.layer()
        val lastStrip = order.indexOfLast { (it as JComponent).isOpaque }
        val firstBand = order.indexOfFirst { !(it as JComponent).isOpaque }
        assertTrue("the opaque strips come first in the layer, which is on top", lastStrip < firstBand)
    }

    fun testAFrameThatEndsOrIsDisposedLeavesNoBand() {
        val window = Window()
        val pane = window.pane()
        val frame = frame()
        frame.show(listOf(PaneFrame(pane, FrameKind.FOCUS, glow = 1f)))

        frame.show(emptyList())
        assertTrue(window.layer().isEmpty())

        val parent = Disposer.newDisposable(testRootDisposable, "parent")
        LayeredPaneFrame(parent).show(listOf(PaneFrame(pane, FrameKind.FOCUS, glow = 1f)))
        assertEquals(8, window.layer().size)
        Disposer.dispose(parent)
        assertTrue(window.layer().isEmpty())
    }

    fun testTheBandsLetEveryMouseEventThrough() {
        val window = Window()
        frame().show(listOf(PaneFrame(window.pane(), FrameKind.FOCUS, glow = 1f)))

        window.layer().forEach {
            it.setBounds(0, 0, 10, 10)
            assertFalse(it.contains(5, 5))
        }
    }

    fun testTheBandsLieInsideTheBoxAndAFrameOfATinyPaneStaysInsideIt() {
        val box = Rectangle(10, 20, 100, 50)

        val bands = FrameGlow.bounds(box, 14)

        assertEquals(
            listOf(Rectangle(10, 20, 100, 14), Rectangle(10, 56, 100, 14), Rectangle(10, 20, 14, 50), Rectangle(96, 20, 14, 50)),
            bands,
        )
        val tiny = Rectangle(0, 0, 3, 3)
        FrameGlow.bounds(tiny, 14).forEach { assertTrue("$it is outside $tiny", tiny.contains(it) || it.isEmpty) }
    }

    fun testTheBandPaintsTheColourOfTheFrameStrongestAtTheLineAndNothingWithoutStrength() {
        val colour = Color(40, 120, 230)

        val strong = paintBand(GlowEdge.TOP, colour, 1f)
        val none = paintBand(GlowEdge.TOP, colour, 0f)

        val atLine = Color(strong.getRGB(10, 0), true)
        val inside = Color(strong.getRGB(10, 13), true)
        // The image keeps the colour with its opacity, which costs a unit in a channel.
        assertEquals(colour.red.toDouble(), atLine.red.toDouble(), 2.0)
        assertEquals(colour.green.toDouble(), atLine.green.toDouble(), 2.0)
        assertEquals(colour.blue.toDouble(), atLine.blue.toDouble(), 2.0)
        assertTrue("${atLine.alpha} > ${inside.alpha}", atLine.alpha > inside.alpha)
        assertTrue(atLine.alpha > 0)
        for (y in 0 until 14) assertEquals(0, Color(none.getRGB(10, y), true).alpha)
    }

    fun testEveryEdgeIsStrongestAtItsOwnSide() {
        val colour = Color(40, 120, 230)
        val image = { edge: GlowEdge -> paintBand(edge, colour, 1f) }

        val bottom = image(GlowEdge.BOTTOM)
        val left = image(GlowEdge.LEFT)
        val right = image(GlowEdge.RIGHT)

        assertTrue(Color(bottom.getRGB(10, 13), true).alpha > Color(bottom.getRGB(10, 0), true).alpha)
        assertTrue(Color(left.getRGB(0, 10), true).alpha > Color(left.getRGB(13, 10), true).alpha)
        assertTrue(Color(right.getRGB(13, 10), true).alpha > Color(right.getRGB(0, 10), true).alpha)
    }

    // A band of 14 pixels across and 40 along.
    private fun paintBand(
        edge: GlowEdge,
        colour: Color,
        strength: Float,
    ): BufferedImage {
        val horizontal = edge == GlowEdge.TOP || edge == GlowEdge.BOTTOM
        val width = if (horizontal) 40 else 14
        val height = if (horizontal) 14 else 40
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            FrameGlow.paint(g, edge, width, height, colour, strength)
        } finally {
            g.dispose()
        }
        return image
    }
}
