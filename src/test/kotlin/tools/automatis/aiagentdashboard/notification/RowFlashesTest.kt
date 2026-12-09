package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState

/** Who flashes when: the pure rules of the flash of a row, with a clock that the test sets and an IDE that is active or not at will. */
class RowFlashesTest {
    private var now = 1_000L
    private var active = true
    private var enabled = true
    private val flashes = RowFlashes({ now }, { active }, { enabled })
    private val parent: Disposable = Disposer.newDisposable("RowFlashesTest")
    private var changes = 0
    private val a = TerminalTarget("p", "a")
    private val b = TerminalTarget("p", "b")

    init {
        flashes.onChanged(parent) { changes++ }
    }

    @After
    fun end() {
        Disposer.dispose(parent)
    }

    private fun strengthOf(target: TerminalTarget): Float? = flashes.levels().firstOrNull { it.target == target }?.strength

    // The user asks for a terminal by the plugin, and the window of its project is raised: what waits for his return is not for this one.
    @Test
    fun `a navigation to a terminal consumes the flashes that wait for the return of the user, and only that terminal flashes`() {
        val c = TerminalTarget("q", "c")
        active = false
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.call(b, AgentState.FINISHED)
        flashes.call(c, AgentState.FAILED)

        flashes.navigating("q", "c")
        active = true
        flashes.ideActivated()

        assertEquals("only the terminal that the user asked for", listOf(c), flashes.levels().map { it.target })
    }

    @Test
    fun `a plain return of the user plays every flash that waits, as before`() {
        active = false
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.call(b, AgentState.FINISHED)

        active = true
        flashes.ideActivated()

        assertEquals(listOf(a, b), flashes.levels().map { it.target })
    }

    @Test
    fun `a flash that is due after the navigation behaves as before, and a navigation without a terminal drops all that wait`() {
        active = false
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.navigating("p", null)
        flashes.call(b, AgentState.FINISHED)

        active = true
        flashes.ideActivated()

        assertEquals("the one that came after the navigation", listOf(b), flashes.levels().map { it.target })
    }

    @Test
    fun `the strength rises fast to the peak and falls to nothing, smoothly, once`() {
        val peak = RowFlashStyle.RISE_MILLIS
        val end = RowFlashStyle.RISE_MILLIS + RowFlashStyle.FADE_MILLIS

        assertEquals(0f, RowFlashStyle.strength(0), 0f)
        assertEquals(1f, RowFlashStyle.strength(peak), 0f)
        assertEquals(0f, RowFlashStyle.strength(end), 0f)
        assertEquals(0f, RowFlashStyle.strength(end + 5_000), 0f)
        assertEquals(0f, RowFlashStyle.strength(-1), 0f)
        val rising = (0..peak).map { RowFlashStyle.strength(it) }
        val falling = (peak..end).map { RowFlashStyle.strength(it) }
        assertEquals(rising, rising.sorted())
        assertEquals(falling, falling.sortedDescending())
        for (millis in 0..end) assertTrue("$millis", RowFlashStyle.strength(millis) in 0f..1f)
    }

    @Test
    fun `the strength falls without a jump at the peak and at the end`() {
        val end = RowFlashStyle.RISE_MILLIS + RowFlashStyle.FADE_MILLIS
        // No step of 10 ms changes the strength by more than a quarter, so there is no blink anywhere in the curve.
        for (millis in 0 until end step 10) {
            assertTrue("$millis", Math.abs(RowFlashStyle.strength(millis + 10) - RowFlashStyle.strength(millis)) < 0.25f)
        }
    }

    @Test
    fun `the peak is the strongest the flash gets, and its opacity is the named level of the theme`() {
        flashes.call(a, AgentState.YOUR_TURN)
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(1f, strengthOf(a)!!, 0f)
        assertEquals(Math.round(RowFlashStyle.PEAK_ALPHA_LIGHT * 255), RowFlashStyle.alpha(1f, bright = true))
        assertEquals(Math.round(RowFlashStyle.PEAK_ALPHA_DARK * 255), RowFlashStyle.alpha(1f, bright = false))
        assertEquals(0, RowFlashStyle.alpha(0f, bright = true))
    }

    @Test
    fun `a call while the IDE is active starts the flash at once, and it is gone after its time`() {
        flashes.call(a, AgentState.YOUR_TURN)
        assertTrue(flashes.isPlaying())
        assertEquals(AgentState.YOUR_TURN, flashes.levels().single().state)

        now += RowFlashStyle.RISE_MILLIS + RowFlashStyle.FADE_MILLIS - 1
        assertTrue(flashes.isPlaying())
        now += 1
        assertFalse(flashes.isPlaying())
        assertEquals(emptyList<RowFlashes.Level>(), flashes.levels())
    }

    @Test
    fun `a call while the IDE is not active waits and plays when the user returns`() {
        active = false
        flashes.call(a, AgentState.FAILED)
        assertFalse(flashes.isPlaying())
        now += 60_000

        active = true
        flashes.ideActivated()

        assertTrue(flashes.isPlaying())
        assertEquals(0f, strengthOf(a)!!, 0f)
        now += RowFlashStyle.RISE_MILLIS
        assertEquals(1f, strengthOf(a)!!, 0f)
    }

    @Test
    fun `several waiting flashes play together, each row once`() {
        active = false
        flashes.call(a, AgentState.YOUR_TURN)
        now += 5_000
        flashes.call(b, AgentState.FAILED)
        now += 5_000

        active = true
        flashes.ideActivated()
        now += RowFlashStyle.RISE_MILLIS

        assertEquals(2, flashes.levels().size)
        assertEquals(strengthOf(a), strengthOf(b))
        now += RowFlashStyle.RISE_MILLIS + RowFlashStyle.FADE_MILLIS
        assertEquals(emptyList<RowFlashes.Level>(), flashes.levels())

        // A second return plays nothing: the waiting flashes were played.
        flashes.ideActivated()
        assertFalse(flashes.isPlaying())
    }

    @Test
    fun `a terminal that left the waiting set while the IDE was away does not flash on return`() {
        active = false
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.call(b, AgentState.YOUR_TURN)

        flashes.end(a)
        active = true
        flashes.ideActivated()

        assertEquals(listOf(b), flashes.levels().map { it.target })
    }

    @Test
    fun `a flash ends at once when its terminal leaves the waiting set`() {
        flashes.call(a, AgentState.YOUR_TURN)
        flashes.call(b, AgentState.YOUR_TURN)

        flashes.end(a)

        assertEquals(listOf(b), flashes.levels().map { it.target })
    }

    @Test
    fun `a new call for the same terminal restarts the flash, also with another state`() {
        flashes.call(a, AgentState.YOUR_TURN)
        now += RowFlashStyle.RISE_MILLIS + 700
        val late = strengthOf(a)!!

        flashes.call(a, AgentState.FAILED)

        assertEquals(0f, strengthOf(a)!!, 0f)
        assertEquals(AgentState.FAILED, flashes.levels().single().state)
        now += RowFlashStyle.RISE_MILLIS
        assertTrue(strengthOf(a)!! > late)
    }

    @Test
    fun `a call while the IDE is away replaces the flash that played before`() {
        flashes.call(a, AgentState.YOUR_TURN)
        active = false

        flashes.call(a, AgentState.FAILED)

        assertFalse("the flash that played is dropped, the new one waits", flashes.isPlaying())
        active = true
        flashes.ideActivated()
        assertEquals(AgentState.FAILED, flashes.levels().single().state)
    }

    @Test
    fun `the listeners hear a flash that starts or ends, and not a call that changes nothing`() {
        flashes.call(a, AgentState.YOUR_TURN)
        assertEquals(1, changes)

        flashes.end(b)
        flashes.ideActivated()
        assertEquals(1, changes)

        flashes.end(a)
        assertEquals(2, changes)

        active = false
        flashes.call(b, AgentState.YOUR_TURN)
        assertEquals(2, changes)
        active = true
        flashes.ideActivated()
        assertEquals(3, changes)
    }

    @Test
    fun `a flash that ran out is not an active flash any more and costs nothing`() {
        flashes.call(a, AgentState.YOUR_TURN)
        now += RowFlashStyle.RISE_MILLIS + RowFlashStyle.FADE_MILLIS

        assertFalse(flashes.isPlaying())
        assertEquals(emptyList<RowFlashes.Level>(), flashes.levels())
    }

    @Test
    fun `a listener ends with its owner`() {
        val owner = Disposer.newDisposable("owner")
        var heard = 0
        flashes.onChanged(owner) { heard++ }
        flashes.call(a, AgentState.YOUR_TURN)
        assertEquals(1, heard)

        Disposer.dispose(owner)
        flashes.call(b, AgentState.YOUR_TURN)

        assertEquals(1, heard)
    }

    @Test
    fun `a state that does not wait has no colour and is not flashed`() {
        flashes.call(a, AgentState.WORKING)

        assertFalse(flashes.isPlaying())
    }

    @Test
    fun `nothing flashes while the setting is off, and turning it off stops a flash that plays at once`() {
        flashes.call(a, AgentState.YOUR_TURN)
        now += 100
        assertTrue(flashes.isPlaying())
        val before = changes

        enabled = false
        assertFalse(flashes.isPlaying())
        assertEquals(emptyList<RowFlashes.Level>(), flashes.levels())
        flashes.settingsChanged()

        assertEquals("the rows are told, to look again", before + 1, changes)
        flashes.call(b, AgentState.FAILED)
        assertEquals(emptyList<RowFlashes.Level>(), flashes.levels())

        // A flash that was dropped does not come back when the setting is turned on again.
        enabled = true
        assertFalse(flashes.isPlaying())
    }

    @Test
    fun `a call that waits for the return of the user is dropped when the setting is turned off`() {
        active = false
        flashes.call(a, AgentState.YOUR_TURN)

        enabled = false
        flashes.settingsChanged()
        enabled = true
        active = true
        flashes.ideActivated()

        assertFalse(flashes.isPlaying())
    }

    @Test
    fun `a locating flash plays once in its own kind and the end of a wait does not end it`() {
        flashes.call(a, AgentState.FINISHED)
        flashes.locate(a)
        now += RowFlashStyle.RISE_MILLIS

        val levels = flashes.levels()
        assertEquals(listOf(false, true), levels.map { it.locating })
        assertEquals(listOf(AgentState.FINISHED, AgentState.NONE), levels.map { it.state })

        // The click that locates the terminal also gives it the focus, which ends the flash of its wait.
        flashes.end(a)
        assertEquals(listOf(true), flashes.levels().map { it.locating })
        assertTrue(flashes.isPlaying())

        now += RowFlashStyle.TOTAL_MILLIS
        assertEquals(emptyList<RowFlashes.Level>(), flashes.levels())
        assertFalse(flashes.isPlaying())
    }

    @Test
    fun `a locating flash plays at once even while the IDE is not active, tells the rows, and starts again with a new call`() {
        active = false
        val before = changes

        flashes.locate(a)

        assertEquals(before + 1, changes)
        assertEquals(1, flashes.levels().size)
        now += 1_000
        flashes.locate(a)
        assertEquals("a new call starts it again", 0f, strengthOf(a)!!, 0f)
    }

    @Test
    fun `a locating flash follows the setting of the flashes`() {
        enabled = false
        flashes.locate(a)
        assertEquals(emptyList<RowFlashes.Level>(), flashes.levels())
        assertFalse(flashes.isPlaying())

        enabled = true
        flashes.locate(a)
        assertTrue(flashes.isPlaying())
        enabled = false
        flashes.settingsChanged()
        assertEquals("turning the flashes off drops it", emptyList<RowFlashes.Level>(), flashes.levels())
    }
}
