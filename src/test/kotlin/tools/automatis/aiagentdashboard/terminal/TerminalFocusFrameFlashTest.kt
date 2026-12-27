package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.notification.FrameFlashStyle
import tools.automatis.aiagentdashboard.notification.FrameFlashes
import tools.automatis.aiagentdashboard.notification.RowFlashStyle
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeEvent
import javax.swing.JPanel

/**
 * The flash of the blue frame in the frame of the terminals: when it starts, when it ends, and that nothing runs while nothing flashes. The clock
 * and the job that looks every picture are the test's.
 */
class TerminalFocusFrameFlashTest {
    private class Surface : FrameSurface {
        var frames: List<PaneFrame> = emptyList()

        override fun show(frames: List<PaneFrame>) {
            this.frames = frames
        }

        fun glowOf(pane: Component): Float? = frames.firstOrNull { it.pane === pane }?.glow
    }

    private class Split(
        name: String,
    ) {
        val view = JPanel()
        val pane = JPanel().also { it.add(view) }
        val terminal = FakeTerminal(name).also { it.view = view }
    }

    private class Looks {
        var task: (() -> Boolean)? = null
        var started = 0
        var closed = 0

        fun repeat(task: () -> Boolean): AutoCloseable {
            started++
            this.task = task
            return AutoCloseable { closed++ }
        }

        /** One picture: the job runs the task, and ends when the task says so. */
        fun picture() {
            val current = task ?: return
            if (!current()) task = null
        }
    }

    private var now = 10_000L
    private var ideActive = true
    private var flashesOn = true
    private val flashes = FrameFlashes({ now }, { ideActive }, { flashesOn })
    private val window = JPanel()
    private val source = FakeTerminalSource()
    private val surface = Surface()
    private val looks = Looks()
    private val parent: Disposable = Disposer.newDisposable("TerminalFocusFrameFlashTest")
    private var focus: Component? = null
    private var enabled = true
    private val tasks = mutableListOf<Runnable>()
    private val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    private val listenersBefore = focusManager.getPropertyChangeListeners("permanentFocusOwner").toList()
    private val windowListenersBefore = focusManager.getPropertyChangeListeners("focusedWindow").toList()
    private var windowFocused = true
    private val ids = mutableMapOf<TerminalHandle, String>()
    private val states = mutableMapOf<TerminalHandle, AgentState>()
    private val notShown = mutableSetOf<Component>()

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
            { null },
            flashes,
            "p",
            { handle -> ids[handle]?.let { TerminalTarget("p", it) } },
            { true },
            looks::repeat,
            windowFocused = { windowFocused },
        )

    @After
    fun end() {
        Disposer.dispose(parent)
    }

    // The time of the wait is over at the next run of the tasks.
    private fun afterWindowLoss(task: () -> Unit): AutoCloseable {
        tasks += Runnable(task)
        return AutoCloseable { }
    }

    private fun split(name: String): Split =
        Split(name).also {
            window.add(it.pane)
            ids[it.terminal] = name
        }

    private fun target(name: String) = TerminalTarget("p", name)

    private fun runTasks() {
        while (tasks.isNotEmpty()) tasks.removeAt(0).run()
    }

    private fun focusMoves(to: Component?) {
        focus = to
        val listener = focusManager.getPropertyChangeListeners("permanentFocusOwner").single { it !in listenersBefore }
        listener.propertyChange(PropertyChangeEvent(focusManager, "permanentFocusOwner", null, to))
    }

    // The user goes to another application or comes back: the permanent focus owner stays.
    private fun userIsInTheIde(inIde: Boolean) {
        ideActive = inIde
        windowFocused = inIde
        val listener = focusManager.getPropertyChangeListeners("focusedWindow").single { it !in windowListenersBefore }
        listener.propertyChange(PropertyChangeEvent(focusManager, "focusedWindow", null, null))
        runTasks()
    }

    private fun twoSplits(): Pair<Split, Split> {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        frame.start()
        return left to right
    }

    @Test
    fun `the blue frame of the opened terminal flashes, plays out and settles to the plain frame`() {
        val (left, _) = twoSplits()
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)

        now += RowFlashStyle.RISE_MILLIS
        looks.picture()
        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)

        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertEquals(FrameKind.FOCUS, surface.frames.single { it.pane === left.pane }.kind)
        assertNull("the job ended by itself", looks.task)
    }

    @Test
    fun `the request waits for the focus, which comes after the window`() {
        val (left, _) = twoSplits()
        flashes.opened(target("left"))
        runTasks()
        now += 100
        looks.picture()
        assertTrue("the job looks while the request waits", looks.task != null)

        now += 1_200
        focusMoves(left.view)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `it gives up when the terminal does not get the focus in time, and nothing runs after that`() {
        val (left, _) = twoSplits()
        flashes.opened(target("left"))
        runTasks()

        now += FrameFlashStyle.WAIT_MILLIS + 1
        looks.picture()
        assertNull(looks.task)
        focusMoves(left.view)
        looks.picture()

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertFalse(flashes.isActive("p"))
    }

    @Test
    fun `an ordinary change of the focus does not flash`() {
        val (left, right) = twoSplits()

        focusMoves(left.view)
        focusMoves(right.view)

        assertEquals(0f, surface.glowOf(right.pane)!!, 0f)
        assertEquals(0, looks.started)
    }

    @Test
    fun `it ends when the focus rests in another terminal, and the glow is not drawn meanwhile`() {
        val (left, right) = twoSplits()
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 300
        looks.picture()
        assertTrue(surface.glowOf(left.pane)!! > 0f)

        focusMoves(right.view)

        assertEquals(FrameKind.FOCUS, surface.frames.single().kind)
        assertEquals(0f, surface.frames.single().glow, 0f)
        assertNull(surface.glowOf(left.pane))
        now += FrameFlashStyle.LEAVE_MILLIS
        looks.picture()
        assertNull("the job ended: the flash is over", looks.task)
        focusMoves(left.view)
        assertEquals("the flash does not come back", 0f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `a brief pass of the focus through another component or through nothing does not end or restart it`() {
        val (left, right) = twoSplits()
        val editor = JPanel().also { window.add(it) }
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 300
        looks.picture()
        val before = surface.glowOf(left.pane)!!

        // The window comes to the front: the focus goes through the editor, through nothing and through the other split.
        focusMoves(editor)
        now += 60
        looks.picture()
        focusMoves(null)
        now += 60
        looks.picture()
        focusMoves(right.view)
        now += 60
        looks.picture()
        focusMoves(left.view)
        now += 20
        looks.picture()

        val after = surface.glowOf(left.pane)!!
        assertTrue("the flash goes on: it is weaker by the time, not restarted ($after after $before)", after in 0.001f..before)
        assertEquals(RowFlashStyle.strength(300 + 200), after, 0.0001f)
        assertEquals("the job ran on without a second one", 1, looks.started)
    }

    @Test
    fun `a terminal whose agent still asks gets its flash, in blue, when the click focuses it`() =
        flashesAfterTheClick(AgentState.YOUR_TURN)

    @Test
    fun `a terminal whose agent failed gets its flash, in blue, when the click focuses it`() = flashesAfterTheClick(AgentState.FAILED)

    @Test
    fun `a terminal whose agent finished gets its flash, in blue, when the click focuses it`() = flashesAfterTheClick(AgentState.FINISHED)

    // The usual case: the agent still waits, so before the click the terminal wears the frame of its state, and the focus turns it blue.
    private fun flashesAfterTheClick(state: AgentState) {
        val (left, right) = twoSplits()
        states[left.terminal] = state
        states[right.terminal] = state
        frame.refresh()
        assertEquals(listOf(kindOf(state), kindOf(state)), surface.frames.map { it.kind })
        flashes.opened(target("left"))
        runTasks()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)

        focusMoves(left.view)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        val frames = surface.frames.associateBy { it.pane }
        assertEquals(FrameKind.FOCUS, frames.getValue(left.pane).kind)
        assertEquals(1f, frames.getValue(left.pane).glow, 0f)
        assertEquals("the other terminal keeps its state frame", kindOf(state), frames.getValue(right.pane).kind)
        assertEquals(0f, frames.getValue(right.pane).glow, 0f)

        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        assertEquals(FrameKind.FOCUS, surface.frames.single { it.pane === left.pane }.kind)
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        // The state frame comes back when the focus leaves, and it does not flash.
        focusMoves(right.view)
        assertEquals(kindOf(state), surface.frames.single { it.pane === left.pane }.kind)
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
    }

    private fun kindOf(state: AgentState) =
        when (state) {
            AgentState.FAILED -> FrameKind.FAILED
            AgentState.FINISHED -> FrameKind.FINISHED
            else -> FrameKind.YOUR_TURN
        }

    @Test
    fun `it ends when the terminal closes`() {
        val (left, right) = twoSplits()
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 300
        looks.picture()

        left.terminal.close()
        notShown += left.view
        runTasks()
        looks.picture()
        assertNull(surface.glowOf(left.pane))

        now += FrameFlashStyle.LEAVE_MILLIS
        looks.picture()
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertNull(surface.glowOf(right.pane))
    }

    @Test
    fun `it ends when the frames are turned off, and a request is dropped`() {
        val (left, _) = twoSplits()
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 300
        looks.picture()

        enabled = false
        frame.refresh()

        assertEquals(emptyList<PaneFrame>(), surface.frames)
        assertFalse(flashes.isActive("p"))
        enabled = true
        frame.refresh()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `a single terminal has no blue frame and so no flash`() {
        val only = split("only")
        source.existing(only.terminal)
        frame.start()
        flashes.opened(target("only"))
        runTasks()

        focusMoves(only.view)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(emptyList<PaneFrame>(), surface.frames)
        assertTrue(surface.frames.none { it.glow > 0f })
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
    }

    @Test
    fun `it does not play in a window in the background`() {
        val (left, _) = twoSplits()
        ideActive = false
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)

        ideActive = true
        now += 100
        looks.picture()
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `a click on a notification from another application flashes the terminal once, when its window has the focus`() {
        val (left, _) = twoSplits()
        focusMoves(left.view)
        userIsInTheIde(false)
        assertNull("no blue frame while the user is elsewhere", surface.glowOf(left.pane))

        flashes.opened(target("left"))
        runTasks()
        now += 200
        looks.picture()
        assertNull("the request waits for the window", surface.glowOf(left.pane))

        // The application can be active before a window of it has the focus: the flash is not spent on a frame that does not show.
        ideActive = true
        now += 100
        looks.picture()
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())

        userIsInTheIde(true)
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()
        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)

        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertNull("the job ended by itself", looks.task)
        assertEquals("one job, one flash", 1, looks.started)
    }

    @Test
    fun `coming back to the same project from another application shows the blue frame without a flash`() {
        val (left, _) = twoSplits()
        focusMoves(left.view)
        userIsInTheIde(false)
        assertNull(surface.glowOf(left.pane))
        now += 5_000

        userIsInTheIde(true)
        now += RowFlashStyle.RISE_MILLIS
        frame.refresh()

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertEquals(0, looks.started)
    }

    @Test
    fun `a flash that the user leaves for another application does not come back with him`() {
        val (left, _) = twoSplits()
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 300
        looks.picture()
        assertTrue(surface.glowOf(left.pane)!! > 0f)

        userIsInTheIde(false)
        now += FrameFlashStyle.LEAVE_MILLIS
        looks.picture()
        assertNull("the job ended: the flash is over", looks.task)
        userIsInTheIde(true)

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `a pane that is not laid out yet does not start the flash`() {
        val unseen = mutableSetOf<Component>()
        val local =
            TerminalFocusFrame(
                source,
                surface,
                parent,
                ::afterWindowLoss,
                { focus },
                { true },
                { tasks += it },
                { enabled },
                { states[it] ?: AgentState.NONE },
                { null },
                flashes,
                "p",
                { handle -> ids[handle]?.let { TerminalTarget("p", it) } },
                { it !in unseen },
                looks::repeat,
                windowFocused = { windowFocused },
            )
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        unseen += left.pane
        local.start()
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 50
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)

        unseen.clear()
        local.refresh()
        now += RowFlashStyle.RISE_MILLIS

        local.refresh()
        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `a repeated request restarts it`() {
        val (left, _) = twoSplits()
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 1_200
        looks.picture()
        val late = surface.glowOf(left.pane)!!

        flashes.opened(target("left"))
        runTasks()
        now += 10
        looks.picture()

        assertTrue(surface.glowOf(left.pane)!! < late)
        // The new flash started with the request, 10 ms ago.
        now += RowFlashStyle.RISE_MILLIS - 10
        looks.picture()
        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
        assertEquals("one job, never a second one", 1, looks.started)
    }

    @Test
    fun `the disposal ends the job, drops what is asked and clears the frames`() {
        val (left, _) = twoSplits()
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 300
        looks.picture()

        Disposer.dispose(parent)

        assertEquals(1, looks.closed)
        assertEquals("the listener of the frame is gone", 0, flashes.listenerCount)
        assertFalse(flashes.isActive("p"))
        assertEquals(emptyList<PaneFrame>(), surface.frames)
    }

    @Test
    fun `no job runs and nothing is asked while nothing flashes`() {
        val (left, right) = twoSplits()
        focusMoves(left.view)
        focusMoves(right.view)
        frame.refresh()

        assertEquals(0, looks.started)
        assertNull(looks.task)
    }

    // The flash of a call: the frame of the state of an agent that called the user, in its own colour.

    private fun asking(
        split: Split,
        state: AgentState = AgentState.YOUR_TURN,
    ) {
        states[split.terminal] = state
    }

    /** The agent of the terminal calls the user: the state is published, and then the notifier announces it. */
    private fun calls(
        split: Split,
        state: AgentState,
    ) {
        asking(split, state)
        flashes.call(target(ids.getValue(split.terminal)), state)
        runTasks()
    }

    @Test
    fun `a call flashes the yellow frame once in its colour, and then the frame is plain`() {
        val (left, right) = twoSplits()

        calls(left, AgentState.YOUR_TURN)
        assertEquals(FrameKind.YOUR_TURN, surface.frames.single { it.pane === left.pane }.kind)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
        assertEquals("the terminal that did not call has no frame and no flash", null, surface.glowOf(right.pane))
        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertNull("the job ended by itself", looks.task)
    }

    @Test
    fun `a call flashes the red frame in its colour`() {
        val (left, _) = twoSplits()

        calls(left, AgentState.FAILED)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(FrameKind.FAILED, surface.frames.single { it.pane === left.pane }.kind)
        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `a frame that comes back, or is drawn again, does not flash again`() {
        val (left, right) = twoSplits()
        calls(left, AgentState.YOUR_TURN)
        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        looks.picture()
        val started = looks.started

        // The user goes to the terminal and leaves it: the blue frame, then the yellow one again; a new tab, a new layout, a refresh.
        focusMoves(left.view)
        focusMoves(right.view)
        frame.refresh()
        frame.refresh()

        assertEquals(FrameKind.YOUR_TURN, surface.frames.single { it.pane === left.pane }.kind)
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertEquals(started, looks.started)
    }

    @Test
    fun `a frame that is there when the frames start does not flash`() {
        val left = split("left")
        val right = split("right")
        source.existing(left.terminal, right.terminal)
        states[left.terminal] = AgentState.FAILED
        frame.start()

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertEquals(0, looks.started)
    }

    @Test
    fun `a call that comes with another state flashes anew in the new colour`() = failsWhileItFlashes(AgentState.YOUR_TURN)

    @Test
    fun `a finished agent that turns out to have failed flashes anew in red`() = failsWhileItFlashes(AgentState.FINISHED)

    private fun failsWhileItFlashes(first: AgentState) {
        val (left, _) = twoSplits()
        calls(left, first)
        now += 1_000
        looks.picture()
        val late = surface.glowOf(left.pane)!!

        calls(left, AgentState.FAILED)
        now += 10
        looks.picture()

        val after = surface.frames.single { it.pane === left.pane }
        assertEquals(FrameKind.FAILED, after.kind)
        assertTrue("${after.glow} < $late: it started again", after.glow in 0.0001f..late)
        assertTrue(after.glow < late)
    }

    @Test
    fun `a call whose frame is not visible waits, and flashes when it shows, as the row waits for its return`() {
        val (left, _) = twoSplits()
        notShown += left.view
        calls(left, AgentState.YOUR_TURN)
        now += 5_000
        frame.refresh()
        assertEquals("a call that waits runs no job", 0, looks.started)

        notShown -= left.view
        frame.refresh()
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `a call does not play in a window in the background, and plays when the user returns`() {
        val (left, _) = twoSplits()
        ideActive = false
        calls(left, AgentState.YOUR_TURN)
        now += RowFlashStyle.RISE_MILLIS
        frame.refresh()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)

        ideActive = true
        flashes.ideActivated()
        runTasks()
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
    }

    // The application is active again a moment before a window of it has the focus.
    private fun ideBecomesActive() {
        ideActive = true
        flashes.ideActivated()
        runTasks()
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()
    }

    @Test
    fun `a call of the pane that keeps the focus does not play before the window is back, and the pane turns blue without a flash`() =
        returnsToThePaneThatCalled(AgentState.YOUR_TURN)

    @Test
    fun `a finished agent in the pane that keeps the focus does not flash at the return either`() =
        returnsToThePaneThatCalled(AgentState.FINISHED)

    private fun returnsToThePaneThatCalled(state: AgentState) {
        val (left, _) = twoSplits()
        focusMoves(left.view)
        userIsInTheIde(false)
        calls(left, state)
        assertEquals(kindOf(state), surface.frames.single().kind)
        assertEquals(0f, surface.frames.single().glow, 0f)

        ideBecomesActive()
        assertEquals("the window has no focus yet", kindOf(state), surface.frames.single().kind)
        assertEquals(0f, surface.frames.single().glow, 0f)
        assertEquals("no flash began", 0, looks.started)

        userIsInTheIde(true)
        // The notifier sees that the terminal has the focus.
        flashes.end(target("left"))
        runTasks()
        now += RowFlashStyle.RISE_MILLIS
        frame.refresh()
        assertEquals(FrameKind.FOCUS, surface.frames.single().kind)
        assertEquals(0f, surface.frames.single().glow, 0f)
        assertEquals(0, looks.started)
    }

    @Test
    fun `a call of another pane that waited while the user was away flashes once when the window is back`() =
        returnsToAnotherPaneThatCalled(AgentState.FAILED)

    @Test
    fun `a finished agent in another pane flashes once when the window is back`() = returnsToAnotherPaneThatCalled(AgentState.FINISHED)

    private fun returnsToAnotherPaneThatCalled(state: AgentState) {
        val (left, right) = twoSplits()
        focusMoves(left.view)
        userIsInTheIde(false)
        calls(right, state)
        now += 60_000
        ideBecomesActive()
        assertEquals("the flash waits for the window", 0f, surface.glowOf(right.pane)!!, 0f)

        userIsInTheIde(true)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()
        assertEquals(kindOf(state), surface.frames.single { it.pane === right.pane }.kind)
        assertEquals(1f, surface.glowOf(right.pane)!!, 0f)
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)

        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        frame.refresh()
        assertEquals(0f, surface.glowOf(right.pane)!!, 0f)
        assertNull(looks.task)
        assertEquals("one flash", 1, looks.started)
    }

    @Test
    fun `a call that waits plays also when the window has the focus before the application is active`() {
        val (left, right) = twoSplits()
        focusMoves(left.view)
        userIsInTheIde(false)
        calls(right, AgentState.YOUR_TURN)

        userIsInTheIde(true)
        ideActive = false
        // The event of the window came first, and the application is active after it.
        frame.refresh()
        ideBecomesActive()

        assertEquals(1f, surface.glowOf(right.pane)!!, 0f)
    }

    @Test
    fun `a flash of a call that plays when the user leaves goes on with its clock and does not play again at the return`() {
        val (left, right) = twoSplits()
        focusMoves(left.view)
        calls(right, AgentState.YOUR_TURN)
        now += 500
        userIsInTheIde(false)
        assertEquals(RowFlashStyle.strength(500), surface.glowOf(right.pane)!!, 0.0001f)

        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        assertEquals(0f, surface.glowOf(right.pane)!!, 0f)
        assertNull("the job ended", looks.task)

        userIsInTheIde(true)
        now += RowFlashStyle.RISE_MILLIS
        frame.refresh()
        assertEquals(0f, surface.glowOf(right.pane)!!, 0f)
        assertEquals(1, looks.started)
    }

    @Test
    fun `the blue flash that plays when the user leaves does not go over to the frame of the state`() {
        val (left, _) = twoSplits()
        asking(left, AgentState.FINISHED)
        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += 300
        looks.picture()
        assertTrue(surface.glowOf(left.pane)!! > 0f)

        userIsInTheIde(false)

        assertEquals(PaneFrame(left.pane, FrameKind.FINISHED), surface.frames.single())
    }

    @Test
    fun `a call of a finished agent flashes its grey frame once, and then the frame is plain`() {
        val (left, _) = twoSplits()

        calls(left, AgentState.FINISHED)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()
        assertEquals(PaneFrame(left.pane, FrameKind.FINISHED, glow = 1f), surface.frames.single())

        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        frame.refresh()
        assertEquals(PaneFrame(left.pane, FrameKind.FINISHED), surface.frames.single())
        assertEquals("one flash", 1, looks.started)
        assertNull("the job ended by itself", looks.task)
    }

    @Test
    fun `the flash of a finished agent ends when the user looks, and its frame goes with the state`() {
        val (left, _) = twoSplits()
        calls(left, AgentState.FINISHED)
        now += 300
        looks.picture()
        assertTrue(surface.glowOf(left.pane)!! > 0f)

        // The user looked: the agent is idle, so the terminal left the waiting set, and the notifier ends the flash.
        states[left.terminal] = AgentState.IDLE
        flashes.end(target("left"))
        runTasks()
        looks.picture()

        assertEquals(emptyList<PaneFrame>(), surface.frames)
        assertNull(looks.task)
    }

    @Test
    fun `a call ends at once when the notifier ends it, for example when the terminal gets the focus`() {
        val (left, _) = twoSplits()
        calls(left, AgentState.YOUR_TURN)
        now += 300
        looks.picture()
        assertTrue(surface.glowOf(left.pane)!! > 0f)

        flashes.end(target("left"))
        runTasks()
        looks.picture()

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertNull(looks.task)
    }

    @Test
    fun `two terminals flash at the same time, each in its own colour`() {
        val (left, right) = twoSplits()
        asking(left, AgentState.YOUR_TURN)
        asking(right, AgentState.FAILED)
        flashes.call(target("left"), AgentState.YOUR_TURN)
        flashes.call(target("right"), AgentState.FAILED)
        runTasks()
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        val frames = surface.frames.associateBy { it.pane }
        assertEquals(FrameKind.YOUR_TURN, frames.getValue(left.pane).kind)
        assertEquals(FrameKind.FAILED, frames.getValue(right.pane).kind)
        assertEquals(1f, frames.getValue(left.pane).glow, 0f)
        assertEquals(1f, frames.getValue(right.pane).glow, 0f)
        assertEquals("one job for both", 1, looks.started)
    }

    @Test
    fun `a lone terminal flashes its state frame around the tool window content`() {
        val only = split("only")
        source.existing(only.terminal)
        frame.start()

        calls(only, AgentState.FAILED)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(FrameKind.FAILED, surface.frames.single().kind)
        assertEquals(1f, surface.frames.single().glow, 0f)
    }

    @Test
    fun `turning the flashes off stops a flash that plays at once, and the frames stay`() {
        val (left, _) = twoSplits()
        calls(left, AgentState.YOUR_TURN)
        now += 300
        looks.picture()
        assertTrue(surface.glowOf(left.pane)!! > 0f)

        flashesOn = false
        flashes.settingsChanged()
        runTasks()

        assertEquals(FrameKind.YOUR_TURN, surface.frames.single { it.pane === left.pane }.kind)
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        looks.picture()
        assertNull(looks.task)
        flashesOn = true
        calls(left, AgentState.FAILED)
        flashesOn = false
        frame.refresh()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `with the flashes off a click on a notification does not flash the blue frame either`() {
        val (left, _) = twoSplits()
        flashesOn = false

        flashes.opened(target("left"))
        runTasks()
        focusMoves(left.view)
        now += RowFlashStyle.RISE_MILLIS
        frame.refresh()

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertEquals(0, looks.started)
    }

    // The flash after a switch to the project of the terminals.

    @Test
    fun `a switch to the project flashes the blue frame of the terminal that has the focus`() {
        val (left, right) = twoSplits()
        flashes.switchedTo("p")
        runTasks()
        assertNull("no terminal has the focus yet, so there is no blue frame", surface.glowOf(left.pane))

        focusMoves(left.view)
        now += RowFlashStyle.RISE_MILLIS
        looks.picture()

        assertEquals(1f, surface.glowOf(left.pane)!!, 0f)
        assertNull("the other terminal has no frame", surface.glowOf(right.pane))
        now += FrameFlashStyle.TOTAL_MILLIS
        looks.picture()
        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertNull(looks.task)
    }

    @Test
    fun `a switch whose focus lands in the editor flashes nothing, and a click into a terminal later does not`() {
        val (left, _) = twoSplits()
        val editor = JPanel().also { window.add(it) }
        flashes.switchedTo("p")
        runTasks()
        focusMoves(editor)
        now += 500
        looks.picture()

        now += FrameFlashStyle.WAIT_MILLIS
        looks.picture()
        assertNull("the job ended: the request was given up", looks.task)
        focusMoves(left.view)
        now += RowFlashStyle.RISE_MILLIS
        frame.refresh()

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
    }

    @Test
    fun `a switch to another project does not flash the terminals of this one`() {
        val (left, _) = twoSplits()
        flashes.switchedTo("q")
        runTasks()

        focusMoves(left.view)
        now += RowFlashStyle.RISE_MILLIS
        frame.refresh()

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertEquals(0, looks.started)
    }

    @Test
    fun `a switch and a click on a notification are one flash that the two requests do not restart`() {
        val (left, _) = twoSplits()
        flashes.opened(target("left"))
        flashes.switchedTo("p")
        runTasks()
        focusMoves(left.view)
        now += 300
        looks.picture()
        val first = surface.glowOf(left.pane)!!

        // The window comes to the front a moment later and the switch asks again.
        flashes.switchedTo("p")
        runTasks()
        now += 100
        looks.picture()

        assertEquals(RowFlashStyle.strength(300), first, 0.0001f)
        assertEquals("the same flash goes on", RowFlashStyle.strength(400), surface.glowOf(left.pane)!!, 0.0001f)
        assertEquals("one job", 1, looks.started)
    }

    @Test
    fun `a change of the focus between terminals of one project flashes nothing`() {
        val (left, right) = twoSplits()
        focusMoves(left.view)
        focusMoves(right.view)
        focusMoves(left.view)

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertEquals(0, looks.started)
    }

    @Test
    fun `with the flashes off a switch flashes nothing`() {
        val (left, _) = twoSplits()
        flashesOn = false

        flashes.switchedTo("p")
        runTasks()
        focusMoves(left.view)
        now += RowFlashStyle.RISE_MILLIS
        frame.refresh()

        assertEquals(0f, surface.glowOf(left.pane)!!, 0f)
        assertEquals(0, looks.started)
    }
}
