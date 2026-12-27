package tools.automatis.aiagentdashboard.notification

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

/** Who flashes when: the pure rules of the flash of a blue frame, with a clock that the test sets and an IDE that is active or not at will. */
class FrameFlashesTest {
    private var now = 1_000L
    private var active = true
    private var enabled = true
    private val flashes = FrameFlashes({ now }, { active }, { enabled })
    private val parent: Disposable = Disposer.newDisposable("FrameFlashesTest")
    private var changes = 0
    private val a = TerminalTarget("p", "a")
    private val b = TerminalTarget("p", "b")
    private val other = TerminalTarget("q", "a")

    init {
        flashes.onChanged(parent) { changes++ }
    }

    @After
    fun end() {
        Disposer.dispose(parent)
    }

    @Test
    fun `a request flashes when its frame is visible, and not before a request`() {
        flashes.update("p", listOf(a))
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())

        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(mapOf(a to 1f), flashes.levels())
    }

    @Test
    fun `a request waits for the frame, which shows late, and then plays from that moment`() {
        flashes.opened(a)
        flashes.update("p", emptyList())
        now += 1_500
        flashes.update("p", emptyList())
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertTrue(flashes.isActive("p"))

        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, flashes.levels().getValue(a), 0f)
    }

    @Test
    fun `a request that waited too long is dropped and a later frame does not flash`() {
        flashes.opened(a)
        now += FrameFlashStyle.WAIT_MILLIS + 1
        assertFalse(flashes.isActive("p"))

        flashes.update("p", listOf(a))

        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertFalse(flashes.isActive("p"))
    }

    @Test
    fun `nothing plays in a window that is in the background, and it plays when the IDE is active again`() {
        active = false
        flashes.opened(a)
        flashes.update("p", listOf(a))
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())

        now += 500
        active = true
        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, flashes.levels().getValue(a), 0f)
    }

    @Test
    fun `the flash ends when the frame stays away, and a later return does not flash again`() {
        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += 200
        assertEquals(setOf(a), flashes.levels().keys)

        flashes.update("p", emptyList())
        now += FrameFlashStyle.LEAVE_MILLIS
        flashes.update("p", emptyList())

        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertFalse(flashes.isActive("p"))
        // The focus that comes back later does not flash: the request was used.
        flashes.update("p", listOf(a))
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
    }

    @Test
    fun `a short pass of the focus through something else neither ends nor restarts the flash`() {
        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += 400
        val before = flashes.levels().getValue(a)

        // The focus is in another component, or in none, for less than the time that it must rest elsewhere.
        flashes.update("p", emptyList())
        now += FrameFlashStyle.LEAVE_MILLIS - 1
        flashes.update("p", emptyList())
        assertTrue("the flash still plays", flashes.isActive("p"))
        flashes.update("p", listOf(a))
        now += 1

        val after = flashes.levels().getValue(a)
        assertEquals(
            "the clock went on: it is the same flash, not a new one",
            RowFlashStyle.strength(400 + FrameFlashStyle.LEAVE_MILLIS),
            after,
            0f,
        )
        assertTrue("$after is not stronger than $before, so it did not restart", after < before)
    }

    @Test
    fun `every pass has the whole time, and a pass that is long enough counts from its own start`() {
        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += 100
        flashes.update("p", emptyList())
        now += FrameFlashStyle.LEAVE_MILLIS - 1
        flashes.update("p", listOf(a))
        now += 100
        flashes.update("p", emptyList())
        now += FrameFlashStyle.LEAVE_MILLIS - 1
        flashes.update("p", emptyList())
        assertTrue("the second pass started again from nothing", flashes.isActive("p"))

        now += 1
        flashes.update("p", emptyList())

        assertFalse(flashes.isActive("p"))
    }

    @Test
    fun `the flash runs out after its time and the state is forgotten`() {
        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += FrameFlashStyle.TOTAL_MILLIS - 1
        assertTrue(flashes.isActive("p"))

        now += 1
        assertFalse(flashes.isActive("p"))
        flashes.update("p", listOf(a))

        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
    }

    @Test
    fun `a repeated request restarts the flash and never stacks`() {
        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += 1_000
        val late = flashes.levels().getValue(a)

        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += 10

        assertEquals(1, flashes.levels().size)
        assertTrue(flashes.levels().getValue(a) < late)
        now += RowFlashStyle.RISE_MILLIS - 10
        assertEquals(1f, flashes.levels().getValue(a), 0f)
    }

    @Test
    fun `a terminal without a request does not flash, and the other projects are not touched`() {
        flashes.opened(a)
        flashes.opened(other)
        flashes.update("p", listOf(a, b))
        now += 10

        assertEquals(setOf(a), flashes.levels().keys)
        // The frame of the project p sees nothing of the request of q, which waits for its own frame.
        assertTrue(flashes.isActive("q"))
        flashes.update("q", listOf(other))
        now += 10
        assertEquals(setOf(a, other), flashes.levels().keys)
        flashes.update("p", emptyList())
        now += FrameFlashStyle.LEAVE_MILLIS
        flashes.update("p", emptyList())
        assertEquals(setOf(other), flashes.levels().keys)
    }

    @Test
    fun `clear drops the requests and the flashes of a project, and only of that project`() {
        flashes.opened(a)
        flashes.opened(b)
        flashes.opened(other)
        flashes.update("p", listOf(a))

        flashes.clear("p")

        assertFalse(flashes.isActive("p"))
        assertTrue(flashes.isActive("q"))
    }

    @Test
    fun `the listeners are told of a request and of an end, and are gone with their parent`() {
        flashes.opened(a)
        flashes.clear("p")
        val seen = changes
        assertEquals(2, seen)

        flashes.clear("p")
        assertEquals("nothing ended, nothing is told", seen, changes)

        Disposer.dispose(parent)
        flashes.opened(a)
        assertEquals(seen, changes)
    }

    @Test
    fun `the glow is strongest at the line, weaker inwards, nothing outside the band, and nothing without strength`() {
        val width = 14
        val alphas = (0 until width).map { FrameFlashStyle.alpha(it, width, 1f) }

        assertEquals(Math.round(FrameFlashStyle.PEAK_ALPHA * 255), alphas.first())
        assertEquals(alphas, alphas.sortedDescending())
        assertEquals(0, FrameFlashStyle.alpha(width, width, 1f))
        assertEquals(0, FrameFlashStyle.alpha(-1, width, 1f))
        assertEquals(0, FrameFlashStyle.alpha(0, width, 0f))
        assertEquals(0, FrameFlashStyle.alpha(0, 0, 1f))
    }

    @Test
    fun `the flash has the time and the curve of the flash of a row`() {
        assertEquals(RowFlashStyle.TOTAL_MILLIS, FrameFlashStyle.TOTAL_MILLIS)
        assertEquals(RowFlashStyle.FRAME_MILLIS, FrameFlashStyle.FRAME_MILLIS)
    }

    // The flash of a call: the frame of the state that the notifier announced, by the rule of the flash of the row.

    private fun shownAs(
        target: TerminalTarget,
        state: AgentState,
    ) = mapOf(target to state)

    private fun callStrength(target: TerminalTarget): Float? = flashes.callLevels()[target]?.strength

    @Test
    fun `a call flashes the frame of its state once, when that frame is visible`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.update("p", emptyList(), shownAs(a, AgentState.YOUR_TURN))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, callStrength(a)!!, 0f)
        assertEquals(AgentState.YOUR_TURN, flashes.callLevels().getValue(a).state)
        assertEquals("the blue flash is another one", emptyMap<TerminalTarget, Float>(), flashes.levels())

        now += FrameFlashStyle.TOTAL_MILLIS
        flashes.update("p", emptyList(), shownAs(a, AgentState.YOUR_TURN))
        assertNull(callStrength(a))
        assertFalse(flashes.isActive("p"))
    }

    @Test
    fun `a frame that is only drawn again, or comes back, does not flash again`() {
        flashes.call(a, AgentState.FAILED)
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))
        now += FrameFlashStyle.TOTAL_MILLIS
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))

        // The focus left and the frame came back, the tab changed, the layout and the theme changed: the frame is drawn again and again.
        flashes.update("p", emptyList(), emptyMap())
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))
        now += 100
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))

        assertNull(callStrength(a))
        assertFalse(flashes.isActive("p"))
    }

    @Test
    fun `a flash that plays goes on with its own clock while its frame is away, and is not stopped or restarted`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.update("p", emptyList(), shownAs(a, AgentState.YOUR_TURN))
        now += 400

        flashes.update("p", emptyList(), emptyMap())
        now += 600
        flashes.update("p", emptyList(), shownAs(a, AgentState.YOUR_TURN))

        assertEquals(RowFlashStyle.strength(1_000), callStrength(a)!!, 0f)
    }

    @Test
    fun `a call waits for a frame that is not visible, as long as the agent waits, and plays when the frame shows`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.update("p", emptyList(), emptyMap())
        now += 10 * FrameFlashStyle.WAIT_MILLIS
        flashes.update("p", emptyList(), emptyMap())
        assertNull(callStrength(a))
        assertFalse("a call that waits needs no looking every picture", flashes.isActive("p"))

        flashes.update("p", emptyList(), shownAs(a, AgentState.YOUR_TURN))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, callStrength(a)!!, 0f)
    }

    @Test
    fun `a navigation to a terminal drops the calls that wait in its window, and only the terminal of the user flashes`() {
        val c = TerminalTarget("p", "c")
        active = false
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.call(b, AgentState.FAILED)
        flashes.call(c, AgentState.YOUR_TURN)
        flashes.call(other, AgentState.FAILED)

        flashes.navigating("p", "c")
        active = true
        flashes.ideActivated()
        flashes.update(
            "p",
            emptyList(),
            shownAs(a, AgentState.YOUR_TURN) + shownAs(b, AgentState.FAILED) + shownAs(c, AgentState.YOUR_TURN),
        )
        now += RowFlashStyle.RISE_MILLIS

        assertEquals("only the terminal that the user asked for", setOf(c), flashes.callLevels().keys)
        flashes.update("q", emptyList(), shownAs(other, AgentState.FAILED))
        now += RowFlashStyle.RISE_MILLIS
        assertEquals("the call of another window waits for its window", setOf(c, other), flashes.callLevels().keys)
    }

    @Test
    fun `a plain return of the user plays every call that waits in the window, as before`() {
        active = false
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.call(b, AgentState.FAILED)

        active = true
        flashes.ideActivated()
        flashes.update("p", emptyList(), shownAs(a, AgentState.YOUR_TURN) + shownAs(b, AgentState.FAILED))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(setOf(a, b), flashes.callLevels().keys)
    }

    @Test
    fun `a call that is due after the navigation is not dropped by it`() {
        flashes.navigating("p", "a")
        flashes.call(b, AgentState.FAILED)
        flashes.update("p", emptyList(), shownAs(b, AgentState.FAILED))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(setOf(b), flashes.callLevels().keys)
    }

    @Test
    fun `a call waits for the return of the user when the IDE is in the background, as the row does`() {
        active = false
        flashes.call(a, AgentState.FAILED)
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))
        now += 5_000
        assertNull(callStrength(a))
        val before = changes

        active = true
        flashes.ideActivated()
        assertEquals("the frames are told to look", before + 1, changes)
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, callStrength(a)!!, 0f)
    }

    @Test
    fun `the frame of another state than the call does not flash it, and a new call flashes anew in its own state`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))
        assertNull(callStrength(a))
        flashes.update("p", emptyList(), shownAs(a, AgentState.YOUR_TURN))
        now += 1_000
        val late = callStrength(a)!!

        // The agent asked, and now it failed.
        flashes.call(a, AgentState.FAILED)
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))
        now += 10

        val again = flashes.callLevels().getValue(a)
        assertEquals(AgentState.FAILED, again.state)
        assertTrue("${again.strength} < $late: it started again", again.strength < late)
    }

    @Test
    fun `the end of the notifier drops a call that waits and a flash that plays, and the flash after a click stays`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.call(b, AgentState.YOUR_TURN)
        flashes.update("p", emptyList(), shownAs(b, AgentState.YOUR_TURN))
        flashes.opened(a)
        flashes.update("p", listOf(a), shownAs(b, AgentState.YOUR_TURN))
        now += 200

        flashes.end(a)
        flashes.end(b)
        flashes.update("p", listOf(a), mapOf(a to AgentState.YOUR_TURN, b to AgentState.YOUR_TURN))

        assertEquals(emptyMap<TerminalTarget, FrameFlashes.CallLevel>(), flashes.callLevels())
        assertEquals("the terminal got the focus by the click: that flash is its own", setOf(a), flashes.levels().keys)
    }

    @Test
    fun `two terminals flash at the same time, each in its own state`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.call(b, AgentState.FAILED)
        flashes.update("p", emptyList(), mapOf(a to AgentState.YOUR_TURN, b to AgentState.FAILED))
        now += 200

        assertEquals(mapOf(a to AgentState.YOUR_TURN, b to AgentState.FAILED), flashes.callLevels().mapValues { it.value.state })
    }

    @Test
    fun `a call of a state that does not wait makes no flash, and it ends the flash of an earlier call of the terminal`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.update("p", emptyList(), shownAs(a, AgentState.YOUR_TURN))
        now += 100

        flashes.call(a, AgentState.IDLE)
        flashes.call(b, AgentState.WORKING)
        flashes.update("p", emptyList(), mapOf(a to AgentState.YOUR_TURN, b to AgentState.WORKING))

        assertEquals(emptyMap<TerminalTarget, FrameFlashes.CallLevel>(), flashes.callLevels())
    }

    @Test
    fun `a call of a finished agent flashes its frame, and a failure after it starts the flash again`() {
        flashes.call(a, AgentState.FINISHED)
        flashes.update("p", emptyList(), shownAs(a, AgentState.FINISHED))
        now += RowFlashStyle.RISE_MILLIS
        assertEquals(AgentState.FINISHED, flashes.callLevels().getValue(a).state)
        assertEquals(1f, callStrength(a)!!, 0f)

        flashes.call(a, AgentState.FAILED)
        flashes.update("p", emptyList(), shownAs(a, AgentState.FAILED))
        now += 10

        assertEquals(AgentState.FAILED, flashes.callLevels().getValue(a).state)
        assertEquals(RowFlashStyle.strength(10), callStrength(a)!!, 0.0001f)
    }

    @Test
    fun `the calls of another project are not played by the frames of this one`() {
        flashes.call(other, AgentState.YOUR_TURN)
        flashes.update("p", emptyList(), shownAs(other, AgentState.YOUR_TURN))
        assertNull(callStrength(other))
        assertFalse(flashes.isActive("p"))

        flashes.update("q", emptyList(), shownAs(other, AgentState.YOUR_TURN))
        now += RowFlashStyle.RISE_MILLIS
        assertEquals(1f, callStrength(other)!!, 0f)
        flashes.clear("q")
        assertNull(callStrength(other))
    }

    @Test
    fun `nothing flashes while the setting is off, and turning it off stops what plays at once`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.opened(b)
        flashes.update("p", listOf(b), shownAs(a, AgentState.YOUR_TURN))
        now += 200
        assertEquals(1, flashes.callLevels().size)
        assertEquals(1, flashes.levels().size)
        val before = changes

        enabled = false
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertEquals(emptyMap<TerminalTarget, FrameFlashes.CallLevel>(), flashes.callLevels())
        assertFalse(flashes.isActive("p"))
        flashes.settingsChanged()
        assertEquals("the frames are told, to look again", before + 1, changes)

        flashes.call(a, AgentState.FAILED)
        flashes.opened(b)
        enabled = true
        flashes.update("p", listOf(b), shownAs(a, AgentState.FAILED))
        now += 200
        assertEquals("what was dropped does not come back", emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertEquals(emptyMap<TerminalTarget, FrameFlashes.CallLevel>(), flashes.callLevels())
    }

    // The flash after a switch to another project: the blue frame of the terminal that has the focus in the new window.

    @Test
    fun `a switch to a project flashes the blue frame that shows in it, once`() {
        flashes.switchedTo("p")
        assertTrue("a request that waits makes the frames look every picture", flashes.isActive("p"))
        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, flashes.levels().getValue(a), 0f)
        now += FrameFlashStyle.TOTAL_MILLIS
        flashes.update("p", listOf(a))
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        // The frame is there again, drawn again: the request was used.
        flashes.update("p", listOf(a))
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
    }

    @Test
    fun `a switch waits for the focus to arrive in a terminal, and gives up when it does not come`() {
        flashes.switchedTo("p")
        flashes.update("p", emptyList())
        now += 1_500
        flashes.update("p", emptyList())
        assertTrue(flashes.isActive("p"))
        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS
        assertEquals(1f, flashes.levels().getValue(a), 0f)
    }

    @Test
    fun `a switch whose focus lands in the editor flashes nothing, and a later click into a terminal does not`() {
        flashes.switchedTo("p")
        flashes.update("p", emptyList())
        now += FrameFlashStyle.WAIT_MILLIS + 1
        flashes.update("p", emptyList())
        assertFalse(flashes.isActive("p"))

        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
    }

    @Test
    fun `a switch does not play in a window in the background`() {
        active = false
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())

        active = true
        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, flashes.levels().getValue(a), 0f)
    }

    @Test
    fun `a switch to one project is not played by the frames of another project`() {
        flashes.switchedTo("q")
        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertFalse(flashes.isActive("p"))

        flashes.update("q", listOf(other))
        now += RowFlashStyle.RISE_MILLIS
        assertEquals(setOf(other), flashes.levels().keys)
    }

    @Test
    fun `a switch with a click on a notification is one flash, whichever request comes first`() {
        // The notifier asks before it raises the window, the window asks when it is active: both are waiting when the frame shows.
        flashes.opened(a)
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        now += 400
        val first = flashes.levels().getValue(a)

        flashes.update("p", listOf(a))
        now += 100

        assertEquals("the same flash goes on", RowFlashStyle.strength(500), flashes.levels().getValue(a), 0f)
        assertTrue(first > 0f)
    }

    @Test
    fun `the request of a click that comes after the flash of the switch started does not restart it`() {
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        now += 300

        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += 100

        assertEquals(RowFlashStyle.strength(400), flashes.levels().getValue(a), 0f)
    }

    @Test
    fun `a click that comes long after the flash of a switch is a new action and restarts it`() {
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        now += FrameFlashStyle.SAME_ACTION_MILLIS + 100
        flashes.update("p", listOf(a))

        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += 10

        assertEquals("a new flash, from its start", RowFlashStyle.strength(10), flashes.levels().getValue(a), 0f)
    }

    @Test
    fun `a switch that comes after the flash of a click started does not restart it either`() {
        flashes.opened(a)
        flashes.update("p", listOf(a))
        now += 300

        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        now += 100

        assertEquals(RowFlashStyle.strength(400), flashes.levels().getValue(a), 0f)
    }

    // The window comes to the front with the focus still in the terminal that had it before (a), and the focus moves to the terminal that the user
    // asked for (b) a moment later: the flash belongs to b, never to a.

    @Test
    fun `a click on a notification flashes its terminal and not the one that has the focus while the window comes up`() {
        flashes.opened(b)
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        now += 100
        flashes.update("p", listOf(b))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(setOf(b), flashes.levels().keys)
    }

    @Test
    fun `a click on a row of another project flashes its terminal and not the one that has the focus while the window comes up`() {
        flashes.clicked(b)
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        now += 100
        flashes.update("p", listOf(b))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(setOf(b), flashes.levels().keys)
        // A flash of the terminal that was passed through does not come back later.
        now += FrameFlashStyle.TOTAL_MILLIS
        flashes.update("p", listOf(b))
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
    }

    @Test
    fun `a click on a row of another project flashes its terminal when the focus is there at once`() {
        flashes.clicked(b)
        flashes.switchedTo("p")
        flashes.update("p", listOf(b))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, flashes.levels().getValue(b), 0f)
    }

    @Test
    fun `a click on a row without a switch of the window flashes nothing, and the click is forgotten after the wait`() {
        flashes.clicked(b)
        flashes.update("p", listOf(b))
        now += RowFlashStyle.RISE_MILLIS
        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertFalse(flashes.isActive("p"))

        // The user comes to the project by another way later: the old click does not choose the terminal.
        now += FrameFlashStyle.WAIT_MILLIS + 1
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(setOf(a), flashes.levels().keys)
    }

    @Test
    fun `a click on a row and the switch of another project do not mix`() {
        flashes.clicked(other)
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(setOf(a), flashes.levels().keys)
    }

    @Test
    fun `a click on a row flashes nothing while the setting is off`() {
        enabled = false
        flashes.clicked(b)
        flashes.switchedTo("p")
        enabled = true
        flashes.update("p", listOf(b))

        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
    }

    @Test
    fun `nothing flashes after a switch while the setting is off, and turning it off drops a switch that waits`() {
        enabled = false
        flashes.switchedTo("p")
        flashes.update("p", listOf(a))
        assertFalse(flashes.isActive("p"))
        enabled = true

        flashes.switchedTo("p")
        enabled = false
        flashes.settingsChanged()
        enabled = true
        flashes.update("p", listOf(a))

        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
        assertFalse(flashes.isActive("p"))
    }

    @Test
    fun `clear drops a switch that waits, and the listeners are told of a switch`() {
        val before = changes
        flashes.switchedTo("p")
        assertEquals(before + 1, changes)

        flashes.clear("p")
        flashes.update("p", listOf(a))

        assertEquals(emptyMap<TerminalTarget, Float>(), flashes.levels())
    }

    // Two projects: every switch gives the frame of the new terminal a full flash from its start, and the flash of the terminal that was left ends.

    private val inA = TerminalTarget("A", "t")
    private val inB = TerminalTarget("B", "t")

    // The user comes to a project: its window is active and the focus is in its terminal, whose blue frame is visible there, and in no other project.
    private fun comesTo(
        project: String,
        terminal: TerminalTarget,
        other: TerminalTarget,
    ) {
        flashes.switchedTo(project)
        flashes.update(other.projectId, emptyList())
        flashes.update(project, listOf(terminal))
    }

    private fun strengthIn(target: TerminalTarget): Float = flashes.levels()[target] ?: 0f

    @Test
    fun `a switch to another project while the flash of the old one still fades gives the new frame a full flash from its start`() {
        comesTo("A", inA, inB)
        now += 500
        assertEquals(RowFlashStyle.strength(500), strengthIn(inA), 0f)

        comesTo("B", inB, inA)
        now += RowFlashStyle.RISE_MILLIS

        assertEquals("the new frame is at its peak after the rise", 1f, strengthIn(inB), 0f)
        assertEquals("the flash of the terminal that was left ended at once", 0f, strengthIn(inA), 0f)
    }

    @Test
    fun `A to B to A to B within a second and a half gives every arrival a full flash`() {
        comesTo("A", inA, inB)
        now += 400
        comesTo("B", inB, inA)
        now += 400
        comesTo("A", inA, inB)
        now += 400
        // The third arrival: B again, while its first flash is still within the time of the same action.
        comesTo("B", inB, inA)
        now += 10

        assertEquals("B flashes from its start, not from the flash of 800 ms ago", RowFlashStyle.strength(10), strengthIn(inB), 0f)
        assertEquals(0f, strengthIn(inA), 0f)
        now += RowFlashStyle.RISE_MILLIS - 10
        assertEquals(1f, strengthIn(inB), 0f)
    }

    @Test
    fun `a brief loss of the focus does not keep the flash of the old project alive in the new one`() {
        comesTo("A", inA, inB)
        now += 200

        // The user leaves A for B and is back in A within the time that a brief loss of the focus is allowed.
        comesTo("B", inB, inA)
        now += 100
        comesTo("A", inA, inB)
        now += 10

        assertEquals("A flashes from its start again", RowFlashStyle.strength(10), strengthIn(inA), 0f)
        assertEquals("B has no flash any more", 0f, strengthIn(inB), 0f)
    }

    @Test
    fun `the flash of the terminal that was left does not start again when the user returns after it ended`() {
        comesTo("A", inA, inB)
        now += 100
        comesTo("B", inB, inA)
        now += FrameFlashStyle.TOTAL_MILLIS + 100
        flashes.update("B", listOf(inB))
        assertEquals(0f, strengthIn(inB), 0f)

        // Not a switch: the frame of A is visible again, for example after the focus came back inside the same project.
        flashes.update("A", listOf(inA))

        assertEquals(0f, strengthIn(inA), 0f)
    }

    @Test
    fun `the click on a notification and the window change that it causes are one flash, but a later return is a new one`() {
        // The click asks before the window is raised, the window change asks when it is active: one arrival in B.
        flashes.opened(inB)
        flashes.switchedTo("B")
        flashes.update("B", listOf(inB))
        now += 300
        flashes.update("B", listOf(inB))
        assertEquals(RowFlashStyle.strength(300), strengthIn(inB), 0f)

        comesTo("A", inA, inB)
        now += 300
        // Back to B within the time of the same action: another arrival, so a new flash.
        comesTo("B", inB, inA)
        now += 10

        assertEquals(RowFlashStyle.strength(10), strengthIn(inB), 0f)
    }

    @Test
    fun `a request for another project than the last arrival is a new action even when its terminal still flashes`() {
        flashes.opened(inB)
        flashes.update("B", listOf(inB))
        now += 200
        comesTo("A", inA, inB)
        now += 100

        // The notification of the terminal in B is clicked again: it is a click, which restarts the flash.
        flashes.opened(inB)
        flashes.update("B", listOf(inB))
        now += 10

        assertEquals(RowFlashStyle.strength(10), strengthIn(inB), 0f)
    }
}
