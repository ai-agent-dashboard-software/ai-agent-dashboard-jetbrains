package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import tools.automatis.aiagentdashboard.model.AgentState
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeEvent
import java.beans.PropertyChangeListener
import javax.swing.JPanel

class TerminalFocusFrameTest {
    private class Surface : FrameSurface {
        val shown = mutableListOf<List<PaneFrame>>()
        val frames: List<PaneFrame> get() = shown.lastOrNull() ?: emptyList()

        // The pane with the blue frame, which is what the focus asks for.
        val current: Component? get() = frames.firstOrNull { it.kind == FrameKind.FOCUS }?.pane

        override fun show(frames: List<PaneFrame>) {
            shown.add(frames)
        }
    }

    // A split pane with its view, and the terminal that the view belongs to.
    private class Split(
        name: String,
    ) {
        val view = JPanel()
        val pane = JPanel().also { it.add(view) }
        val terminal = FakeTerminal(name).also { it.view = view }
    }

    private val window = JPanel()
    private val source = FakeTerminalSource()
    private val surface = Surface()
    private val parent: Disposable = Disposer.newDisposable("TerminalFocusFrameTest")
    private var focus: Component? = null
    private var enabled = true
    private val notShown = mutableSetOf<Component>()
    private val tasks = mutableListOf<Runnable>()
    private val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    private val listenersBefore = mutableListOf<PropertyChangeListener>()
    private val windowListenersBefore = mutableListOf<PropertyChangeListener>()
    private var windowFocused = true

    private val states = mutableMapOf<TerminalHandle, AgentState>()
    private var toolWindow: Component? = null

    private val frame =
        TerminalFocusFrame(
            source,
            surface,
            parent,
            ::afterWindowLoss,
            { focus },
            { it !in notShown },
            { tasks += it },
            { enabled },
            { states[it] ?: AgentState.NONE },
            { toolWindow },
            windowFocused = { windowFocused },
        )

    @Before
    fun rememberTheListenersOfTheFocusManager() {
        listenersBefore += focusManager.getPropertyChangeListeners("permanentFocusOwner")
        windowListenersBefore += focusManager.getPropertyChangeListeners("focusedWindow")
    }

    @After
    fun end() {
        Disposer.dispose(parent)
    }

    private fun split(name: String): Split = Split(name).also { window.add(it.pane) }

    // The waits after a loss of the focused window that were not closed; [waitsEnd] is the end of their time.
    private val waits = mutableListOf<() -> Unit>()

    private fun afterWindowLoss(task: () -> Unit): AutoCloseable {
        waits += task
        return AutoCloseable { waits -= task }
    }

    private fun waitsEnd() {
        while (waits.isNotEmpty()) waits.removeAt(0)()
    }

    private fun runTasks() {
        while (tasks.isNotEmpty()) tasks.removeAt(0).run()
    }

    private fun focusListener(): PropertyChangeListener =
        focusManager.getPropertyChangeListeners("permanentFocusOwner").single { it !in listenersBefore }

    private fun focusMoves(to: Component?) {
        focus = to
        focusListener().propertyChange(PropertyChangeEvent(focusManager, "permanentFocusOwner", null, to))
    }

    private fun windowListener(): PropertyChangeListener =
        focusManager.getPropertyChangeListeners("focusedWindow").single { it !in windowListenersBefore }

    // The system focus leaves the windows of the IDE or comes to one of them. AWT keeps the permanent focus owner, so [focus] does not change.
    private fun windowFocusChanges(focused: Boolean) {
        windowFocused = focused
        windowListener().propertyChange(PropertyChangeEvent(focusManager, "focusedWindow", null, null))
    }

    @Test
    fun `two splits with the focus in one frame the pane of that one`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()

        focusMoves(left.view)
        assertSame(left.pane, surface.current)

        focusMoves(right.view)
        assertSame(right.pane, surface.current)
    }

    @Test
    fun `the frame is gone when the focus leaves the terminals`() {
        val left = split("left")
        val right = split("right")
        val editor = JPanel().also { window.add(it) }
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)

        focusMoves(editor)
        assertNull(surface.current)

        focusMoves(right.view)
        focusMoves(null)
        assertNull(surface.current)
    }

    @Test
    fun `no frame is shown while the user has the frame turned off, and it comes back when it is turned on`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        enabled = false
        frame.start()

        focusMoves(left.view)
        assertNull(surface.current)

        enabled = true
        frame.refresh()
        assertSame(left.pane, surface.current)

        enabled = false
        frame.refresh()
        assertNull(surface.current)
    }

    @Test
    fun `one terminal has no frame`() {
        val only = split("only")
        source.existing(only.terminal)
        frame.start()

        focusMoves(only.view)

        assertNull(surface.current)
    }

    @Test
    fun `a terminal of the editor area is not a split of the tool window`() {
        val left = split("left")
        val inEditor = split("editor")
        inEditor.terminal.tabPosition = -1
        source.existing(left.terminal, inEditor.terminal)
        frame.start()

        focusMoves(left.view)

        assertNull(surface.current)
    }

    @Test
    fun `a terminal that is not shown, behind another tab of its split, is not counted`() {
        val left = split("left")
        val hidden = split("hidden")
        notShown += hidden.view
        source.existing(left.terminal, hidden.terminal)
        frame.start()

        focusMoves(left.view)

        assertNull(surface.current)
    }

    @Test
    fun `a terminal without a view is not counted`() {
        val left = split("left")
        val pending = FakeTerminal("restored")
        source.existing(left.terminal, pending)
        frame.start()

        focusMoves(left.view)

        assertNull(surface.current)
    }

    @Test
    fun `a split that appears frames the focused one at the next turn`() {
        val left = split("left")
        source.existing(left.terminal)
        frame.start()
        focusMoves(left.view)
        assertNull(surface.current)

        val right = split("right")
        source.appear(right.terminal)
        runTasks()

        assertSame(left.pane, surface.current)
    }

    @Test
    fun `an unsplit removes the frame`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)

        right.terminal.close()
        window.remove(right.pane)
        notShown += right.view
        runTasks()

        assertNull(surface.current)
    }

    @Test
    fun `a switch of the tab in a split shows the frame on the pane of the new view`() {
        val left = split("left")
        val right = split("right")
        val other = Split("other tab of right").also { it.terminal.tabPosition = 2 }
        source.existing(left.terminal, right.terminal, other.terminal)
        notShown += other.view
        frame.start()
        focusMoves(right.view)

        // The tab "other" replaces the tab "right" in the pane of the right split, and takes the focus.
        notShown += right.view
        notShown -= other.view
        right.pane.remove(right.view)
        right.pane.add(other.view)
        right.terminal.tabPosition = 1
        focusMoves(other.view)

        assertSame(right.pane, surface.current)
    }

    @Test
    fun `a change of the tool window is looked at once after the current event`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focus = left.view

        frame.refreshLater()
        frame.refreshLater()
        assertEquals(1, tasks.size)
        runTasks()

        assertSame(left.pane, surface.current)
        frame.refreshLater()
        assertEquals(1, tasks.size)
    }

    @Test
    fun `a hidden tool window removes the frame`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)

        notShown += left.view
        notShown += right.view
        frame.refresh()

        assertNull(surface.current)
    }

    @Test
    fun `the disposal removes the frame and every registration, and later events do nothing`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)
        val listener = focusListener()
        assertTrue(source.openRegistrations > 0)

        Disposer.dispose(parent)

        assertNull(surface.current)
        assertEquals(0, source.openRegistrations)
        assertEquals(listenersBefore, focusManager.getPropertyChangeListeners("permanentFocusOwner").toList())
        assertEquals(windowListenersBefore, focusManager.getPropertyChangeListeners("focusedWindow").toList())
        val shownBefore = surface.shown.size
        focus = left.view
        listener.propertyChange(PropertyChangeEvent(focusManager, "permanentFocusOwner", null, left.view))
        frame.refreshLater()
        runTasks()
        assertEquals(shownBefore, surface.shown.size)
    }

    @Test
    fun `a terminal that appears twice is watched once`() {
        val left = split("left")
        source.existing(left.terminal)
        frame.start()

        source.appear(left.terminal)
        source.appear(left.terminal)
        Disposer.dispose(parent)

        assertEquals(0, source.openRegistrations)
    }

    private fun kinds(): Map<Component, FrameKind> = surface.frames.associate { it.pane to it.kind }

    @Test
    fun `a pane whose agent asks is yellow and one whose agent failed is red, with no focus in the terminals`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.YOUR_TURN
        states[right.terminal] = AgentState.FAILED
        frame.start()

        assertEquals(mapOf(left.pane to FrameKind.YOUR_TURN, right.pane to FrameKind.FAILED), kinds())
    }

    @Test
    fun `a finished agent has a frame and a working one has none`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.FINISHED
        states[right.terminal] = AgentState.WORKING
        frame.start()

        assertEquals(mapOf(left.pane to FrameKind.FINISHED), kinds())
    }

    @Test
    fun `the focus turns the frame of a state blue, and it returns when the focus leaves`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.YOUR_TURN
        frame.start()

        focusMoves(left.view)
        assertEquals(mapOf(left.pane to FrameKind.FOCUS), kinds())

        focusMoves(right.view)
        assertEquals(mapOf(left.pane to FrameKind.YOUR_TURN, right.pane to FrameKind.FOCUS), kinds())
    }

    @Test
    fun `one terminal whose agent asks is framed around the tool window while the user is in the editor`() {
        val only = split("only")
        toolWindow = JPanel().also { it.add(window) }
        source.existing(only.terminal)
        states[only.terminal] = AgentState.YOUR_TURN
        frame.start()

        assertEquals(mapOf(toolWindow!! to FrameKind.YOUR_TURN), kinds())
    }

    @Test
    fun `one terminal that has the focus has no frame of any kind`() {
        val only = split("only")
        source.existing(only.terminal)
        states[only.terminal] = AgentState.YOUR_TURN
        frame.start()

        focusMoves(only.view)

        assertEquals(emptyMap<Component, FrameKind>(), kinds())
    }

    @Test
    fun `a frame of a state shows without any focus, as while the IDE is not the active application`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[right.terminal] = AgentState.FAILED
        frame.start()
        focusMoves(left.view)

        focusMoves(null)

        assertEquals(mapOf(right.pane to FrameKind.FAILED), kinds())
    }

    @Test
    fun `the blue frame goes when the window loses the system focus and returns with it, and the focus stays in the terminal`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)
        assertSame(left.pane, surface.current)

        windowFocusChanges(false)
        waitsEnd()
        assertEquals(emptyMap<Component, FrameKind>(), kinds())
        assertSame(left.view, focus)

        windowFocusChanges(true)
        runTasks()
        assertEquals(mapOf(left.pane to FrameKind.FOCUS), kinds())
    }

    @Test
    fun `while the window has no focus another waiting pane keeps its frame, and the pane with the focus gets the one of its state`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.FAILED
        states[right.terminal] = AgentState.YOUR_TURN
        frame.start()
        focusMoves(left.view)
        assertEquals(mapOf(left.pane to FrameKind.FOCUS, right.pane to FrameKind.YOUR_TURN), kinds())

        windowFocusChanges(false)
        waitsEnd()
        assertEquals(mapOf(left.pane to FrameKind.FAILED, right.pane to FrameKind.YOUR_TURN), kinds())

        windowFocusChanges(true)
        runTasks()
        assertEquals(mapOf(left.pane to FrameKind.FOCUS, right.pane to FrameKind.YOUR_TURN), kinds())
    }

    @Test
    fun `an agent that asks in the pane that keeps the focus gives it the yellow frame while the window has no focus`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)
        windowFocusChanges(false)
        waitsEnd()

        states[left.terminal] = AgentState.YOUR_TURN
        frame.refreshLater()
        runTasks()

        assertEquals(mapOf(left.pane to FrameKind.YOUR_TURN), kinds())
    }

    @Test
    fun `one terminal that keeps the focus has the frame of its state only while the window has no focus`() {
        val only = split("only")
        toolWindow = JPanel().also { it.add(window) }
        source.existing(only.terminal)
        states[only.terminal] = AgentState.FINISHED
        frame.start()
        focusMoves(only.view)
        assertEquals(emptyMap<Component, FrameKind>(), kinds())

        windowFocusChanges(false)
        waitsEnd()
        assertEquals(mapOf(toolWindow!! to FrameKind.FINISHED), kinds())

        windowFocusChanges(true)
        runTasks()
        assertEquals(emptyMap<Component, FrameKind>(), kinds())
    }

    @Test
    fun `during the time of a switch between two windows the pane that keeps the focus does not get the frame of its state`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.FINISHED
        frame.start()
        focusMoves(left.view)

        windowFocusChanges(false)
        runTasks()
        frame.refresh()
        assertEquals("the time is not over", mapOf(left.pane to FrameKind.FOCUS), kinds())

        waitsEnd()
        assertEquals(mapOf(left.pane to FrameKind.FINISHED), kinds())
    }

    @Test
    fun `with the frames off the pane that keeps the focus has no frame of its state while the window has no focus`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.FINISHED
        states[right.terminal] = AgentState.FINISHED
        frame.start()
        focusMoves(left.view)
        windowFocusChanges(false)
        waitsEnd()
        assertEquals(mapOf(left.pane to FrameKind.FINISHED, right.pane to FrameKind.FINISHED), kinds())

        enabled = false
        frame.refresh()

        assertEquals(emptyList<PaneFrame>(), surface.frames)
    }

    @Test
    fun `a switch between two windows of the IDE, which passes through no window, is looked at once and does not flicker`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)
        val shownBefore = surface.shown.size

        windowFocusChanges(false)
        windowFocusChanges(true)
        assertEquals("nothing is drawn inside the event", shownBefore, surface.shown.size)
        assertEquals(1, tasks.size)
        runTasks()

        assertEquals(shownBefore + 1, surface.shown.size)
        assertSame(left.pane, surface.current)
        assertEquals("the gain ends the wait", 0, waits.size)
    }

    @Test
    fun `the blue frame stays when other work runs between the loss and the gain of a switch between two windows of the IDE`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)
        val shownBefore = surface.shown.size

        windowFocusChanges(false)
        runTasks()
        // For example the picture of a flash, or an agent that changes its state.
        frame.refresh()
        frame.refreshLater()
        runTasks()
        windowFocusChanges(true)
        runTasks()

        val blue = surface.shown.drop(shownBefore).map { frames -> frames.singleOrNull { it.kind == FrameKind.FOCUS }?.pane }
        assertEquals(List(blue.size) { left.pane }, blue)
        assertEquals("the gain ends the wait", 0, waits.size)
    }

    @Test
    fun `the user who leaves the IDE again after a switch has a whole wait of its own`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)
        windowFocusChanges(false)
        windowFocusChanges(true)

        windowFocusChanges(false)
        windowFocusChanges(false)
        runTasks()
        assertSame(left.pane, surface.current)
        assertEquals("one wait, whatever the number of the events", 1, waits.size)

        waitsEnd()
        assertNull(surface.current)
    }

    @Test
    fun `the disposal ends the following of the focused window`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        focusMoves(left.view)
        val listener = windowListener()
        windowFocusChanges(false)
        assertEquals(1, waits.size)

        Disposer.dispose(parent)

        assertEquals("the disposal ends the wait", 0, waits.size)

        assertEquals(windowListenersBefore, focusManager.getPropertyChangeListeners("focusedWindow").toList())
        listener.propertyChange(PropertyChangeEvent(focusManager, "focusedWindow", null, null))
        assertEquals(0, tasks.size)
        assertEquals(0, waits.size)
    }

    @Test
    fun `without a seam the focused window of the focus manager decides`() {
        assertNull("the tests have no window", focusManager.focusedWindow)
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[right.terminal] = AgentState.YOUR_TURN
        focus = left.view

        TerminalFocusFrame(
            source,
            surface,
            parent,
            ::afterWindowLoss,
            { focus },
            { true },
            { tasks += it },
            { true },
            { states[it] ?: AgentState.NONE },
        ).start()

        assertEquals(mapOf(right.pane to FrameKind.YOUR_TURN), kinds())
    }

    @Test
    fun `a change of the state is shown at the next turn, and the frame goes when the agent works again`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        assertEquals(emptyMap<Component, FrameKind>(), kinds())

        states[left.terminal] = AgentState.YOUR_TURN
        frame.refreshLater()
        runTasks()
        assertEquals(mapOf(left.pane to FrameKind.YOUR_TURN), kinds())

        states[left.terminal] = AgentState.WORKING
        frame.refreshLater()
        runTasks()
        assertEquals(emptyMap<Component, FrameKind>(), kinds())
    }

    @Test
    fun `turning the frames off removes the frames of the states as well`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.YOUR_TURN
        frame.start()
        assertEquals(1, surface.frames.size)

        enabled = false
        frame.refresh()
        assertEquals(emptyList<PaneFrame>(), surface.frames)

        enabled = true
        frame.refresh()
        assertEquals(mapOf(left.pane to FrameKind.YOUR_TURN), kinds())
    }

    @Test
    fun `turning the frames off removes the yellow frame of a terminal that asks and the red frame of one that failed`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.YOUR_TURN
        states[right.terminal] = AgentState.FAILED
        frame.start()
        assertEquals(mapOf(left.pane to FrameKind.YOUR_TURN, right.pane to FrameKind.FAILED), kinds())

        enabled = false
        frame.refresh()
        assertEquals(emptyList<PaneFrame>(), surface.frames)

        enabled = true
        frame.refresh()
        assertEquals(mapOf(left.pane to FrameKind.YOUR_TURN, right.pane to FrameKind.FAILED), kinds())
    }

    @Test
    fun `a hidden tool window removes the frames of the states`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.YOUR_TURN
        frame.start()

        notShown += left.view
        notShown += right.view
        frame.refresh()

        assertEquals(emptyList<PaneFrame>(), surface.frames)
    }

    @Test
    fun `the disposal removes the frames of the states`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.YOUR_TURN
        frame.start()

        Disposer.dispose(parent)

        assertEquals(emptyList<PaneFrame>(), surface.frames)
    }
}
