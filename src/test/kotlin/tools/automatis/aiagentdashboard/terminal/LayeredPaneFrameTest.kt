package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.Component
import java.awt.Rectangle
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
}
