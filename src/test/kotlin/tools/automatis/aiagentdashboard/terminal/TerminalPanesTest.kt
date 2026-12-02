package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import javax.swing.JLabel
import javax.swing.JPanel

class TerminalPanesTest {
    // A split pane as the platform builds it: its tab row and its view in one container.
    private class Pane {
        val tabRow = JLabel("tabs")
        val view = JPanel()
        val box = JPanel().apply { add(tabRow) }.also { it.add(view) }
    }

    private fun splitter(vararg children: java.awt.Component) = JPanel().also { splitter -> children.forEach(splitter::add) }

    @Test
    fun `the focus in the view of a split frames the pane of that split with its tab row`() {
        val left = Pane()
        val right = Pane()
        splitter(left.box, right.box)

        assertSame(left.box, TerminalPanes.framed(listOf(left.view, right.view), left.view))
        assertSame(right.box, TerminalPanes.framed(listOf(left.view, right.view), right.view))
    }

    @Test
    fun `the focus inside a component of the view frames the pane`() {
        val left = Pane()
        val right = Pane()
        splitter(left.box, right.box)
        val inner = JLabel().also { left.view.add(it) }

        assertSame(left.box, TerminalPanes.framed(listOf(left.view, right.view), inner))
    }

    @Test
    fun `the focus in the tab row of a split frames that split`() {
        val left = Pane()
        val right = Pane()
        splitter(left.box, right.box)

        assertSame(right.box, TerminalPanes.framed(listOf(left.view, right.view), right.tabRow))
    }

    @Test
    fun `one terminal is never framed`() {
        val only = Pane()
        splitter(only.box)

        assertNull(TerminalPanes.framed(listOf(only.view), only.view))
    }

    @Test
    fun `the same view twice is one terminal`() {
        val only = Pane()
        splitter(only.box)

        assertNull(TerminalPanes.framed(listOf(only.view, only.view), only.view))
    }

    @Test
    fun `no terminal is framed while the focus is elsewhere or nowhere`() {
        val left = Pane()
        val right = Pane()
        val window = splitter(left.box, right.box)
        val editor = JPanel().also { window.add(it) }
        val elsewhere = JPanel()

        assertNull(TerminalPanes.framed(listOf(left.view, right.view), editor))
        assertNull(TerminalPanes.framed(listOf(left.view, right.view), elsewhere))
        assertNull(TerminalPanes.framed(listOf(left.view, right.view), null))
    }

    @Test
    fun `a split in a nested splitter gets its own pane`() {
        val first = Pane()
        val second = Pane()
        val third = Pane()
        val inner = splitter(second.box, third.box)
        splitter(first.box, inner)
        val views = listOf(first.view, second.view, third.view)

        assertSame(first.box, TerminalPanes.framed(views, first.view))
        assertSame(second.box, TerminalPanes.framed(views, second.view))
        assertSame(third.box, TerminalPanes.framed(views, third.view))
    }

    @Test
    fun `a tab row that is outside the pane leaves the view alone as the pane`() {
        val left = JPanel()
        val right = JPanel()
        splitter(JLabel("tabs"), splitter(left), splitter(right))

        assertSame(left.parent, TerminalPanes.framed(listOf(left, right), left))
    }
}
