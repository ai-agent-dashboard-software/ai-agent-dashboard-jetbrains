package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.JBUI
import tools.automatis.aiagentdashboard.StateColours
import tools.automatis.aiagentdashboard.model.AgentState
import java.awt.Color
import java.awt.Component
import java.awt.Rectangle
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.JLayeredPane
import javax.swing.JPanel
import javax.swing.JRootPane

class LayeredPaneFrameTest : BasePlatformTestCase() {
    // A window of the IDE: its layered pane holds the strips of the frame.
    private class Window {
        val root = JRootPane()

        fun pane(): JPanel = JPanel().also { root.contentPane.add(it) }

        // What the frame put into the layered pane above its content.
        fun strips(): List<Component> = root.layeredPane.components.filter { root.layeredPane.getLayer(it) == JLayeredPane.PALETTE_LAYER }
    }

    private fun frame() = LayeredPaneFrame(testRootDisposable)

    // The blue frame of one pane, or none, as the focus asks for it.
    private fun LayeredPaneFrame.show(pane: Component?) = show(listOfNotNull(pane?.let { PaneFrame(it, FrameKind.FOCUS) }))

    fun testTheFramedPaneGetsFourStripsInTheLayeredPaneOfItsWindow() {
        val window = Window()

        frame().show(window.pane())

        assertEquals(4, window.strips().size)
    }

    fun testAnotherPaneTakesTheFrameAndTheFirstOneLosesIt() {
        val window = Window()
        val frame = frame()

        frame.show(window.pane())
        frame.show(window.pane())

        assertEquals(4, window.strips().size)
    }

    fun testTheSamePaneTwiceKeepsTheSameStrips() {
        val window = Window()
        val pane = window.pane()
        val frame = frame()

        frame.show(pane)
        val strips = window.strips()
        frame.show(pane)

        assertEquals(strips, window.strips())
    }

    fun testNoPaneRemovesTheStrips() {
        val window = Window()
        val frame = frame()
        frame.show(window.pane())

        frame.show(null)

        assertTrue(window.strips().isEmpty())
    }

    fun testTheDisposalOfTheParentRemovesTheStrips() {
        val window = Window()
        val parent = Disposer.newDisposable(testRootDisposable, "parent")
        LayeredPaneFrame(parent).show(window.pane())

        Disposer.dispose(parent)

        assertTrue(window.strips().isEmpty())
    }

    fun testAPaneOutsideAWindowGetsNoStrips() {
        val window = Window()
        val frame = frame()

        frame.show(JPanel())
        frame.show(window.pane())
        frame.show(JPanel())

        assertTrue(window.strips().isEmpty())
    }

    fun testAPaneThatIsNotShownGetsNoVisibleStrip() {
        val window = Window()
        val pane = window.pane().also { it.setBounds(0, 0, 40, 30) }

        frame().show(pane)

        // The window of the test is never shown, as a tool window that was hidden.
        assertTrue(window.strips().none { it.isVisible })
    }

    fun testTheStripsLetEveryMouseEventThrough() {
        val window = Window()
        frame().show(window.pane())

        window.strips().forEach {
            it.setBounds(0, 0, 10, 10)
            assertFalse(it.contains(5, 5))
        }
    }

    fun testTheFrameIsTheFourEdgesInsideTheBox() {
        val box = Rectangle(10, 20, 100, 50)

        val edges = edgeBounds(box, 2)

        assertEquals(
            listOf(
                Rectangle(10, 20, 100, 2),
                Rectangle(10, 68, 100, 2),
                Rectangle(10, 22, 2, 46),
                Rectangle(108, 22, 2, 46),
            ),
            edges,
        )
    }

    fun testTheFrameOfATinyPaneStaysInsideIt() {
        val box = Rectangle(0, 0, 3, 3)

        edgeBounds(box, 8).forEach { assertTrue("$it is outside $box", box.contains(it) || it.isEmpty) }
    }

    fun testSeveralPanesHaveFramesAtOnceAndEachGetsFourStrips() {
        val window = Window()
        val first = window.pane()
        val second = window.pane()

        frame().show(listOf(PaneFrame(first, FrameKind.YOUR_TURN), PaneFrame(second, FrameKind.FAILED)))

        assertEquals(8, window.strips().size)
    }

    fun testAFrameThatStaysKeepsItsStripsWhenAnotherOneComesAndGoes() {
        val window = Window()
        val first = window.pane()
        val second = window.pane()
        val frame = frame()

        frame.show(listOf(PaneFrame(first, FrameKind.YOUR_TURN)))
        val strips = window.strips()
        frame.show(listOf(PaneFrame(first, FrameKind.YOUR_TURN), PaneFrame(second, FrameKind.FAILED)))
        assertTrue(window.strips().containsAll(strips))
        frame.show(listOf(PaneFrame(first, FrameKind.YOUR_TURN)))

        assertEquals(strips, window.strips())
    }

    fun testAPaneThatChangesItsKindKeepsItsStripsAndPaintsTheNewColour() {
        val window = Window()
        val pane = window.pane().also { it.setBounds(0, 0, 40, 30) }
        val frame = frame()

        frame.show(listOf(PaneFrame(pane, FrameKind.FOCUS)))
        val strips = window.strips()
        frame.show(listOf(PaneFrame(pane, FrameKind.FAILED)))

        assertEquals(strips, window.strips())
        assertEquals(StateColours.of(AgentState.FAILED), paintedColour(strips.first()))
    }

    fun testEveryKindPaintsItsOwnColour() {
        val window = Window()
        val frame = frame()

        for (
        (kind, expected) in
        mapOf(
            FrameKind.FOCUS to JBUI.CurrentTheme.DefaultTabs.underlineColor(),
            FrameKind.YOUR_TURN to StateColours.of(AgentState.YOUR_TURN),
            FrameKind.FAILED to StateColours.of(AgentState.FAILED),
            FrameKind.FINISHED to StateColours.of(AgentState.FINISHED),
        )
        ) {
            frame.show(listOf(PaneFrame(window.pane(), kind)))
            assertEquals("$kind", expected, paintedColour(window.strips().last()))
        }
    }

    private fun paintedColour(strip: Component): Color {
        val image = BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            (strip as JComponent).setSize(4, 4)
            strip.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return Color(image.getRGB(1, 1), true)
    }

    fun testAPaneThatLeavesTheListLosesOnlyItsOwnStrips() {
        val window = Window()
        val first = window.pane()
        val second = window.pane()
        val frame = frame()
        frame.show(listOf(PaneFrame(first, FrameKind.YOUR_TURN), PaneFrame(second, FrameKind.FAILED)))

        frame.show(listOf(PaneFrame(second, FrameKind.FAILED)))

        assertEquals(4, window.strips().size)
    }

    fun testTheDisposalRemovesTheStripsOfEveryPane() {
        val window = Window()
        val parent = Disposer.newDisposable(testRootDisposable, "parent")
        LayeredPaneFrame(parent).show(listOf(PaneFrame(window.pane(), FrameKind.YOUR_TURN), PaneFrame(window.pane(), FrameKind.FAILED)))

        Disposer.dispose(parent)

        assertTrue(window.strips().isEmpty())
    }
}
