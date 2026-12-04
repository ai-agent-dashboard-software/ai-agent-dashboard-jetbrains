package tools.automatis.aiagentdashboard.window

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A project window for the tests. Showing or hiding tells the sync, as the events of the platform do. */
private class FakeView(
    var shown: Boolean? = false,
) : PanelView {
    var sync: PanelSync? = null
    override var docked = true
    override var hideAllActive = false
    override var closing = false
    override var specialMode = false
    var shows = 0
    var hides = 0
    override val visible: Boolean? get() = shown

    override fun show() {
        shows++
        shown = true
        sync?.changed(this)
    }

    override fun hide() {
        hides++
        shown = false
        sync?.changed(this)
    }

    /** The user shows or hides the panel: the platform changes the state and tells the sync, which does not show or hide anything itself. */
    fun user(shown: Boolean) {
        this.shown = shown
        sync?.changed(this)
    }

    /** "Hide All Tool Windows": hides the panel with the event, and keeps the layout to restore only after the loop. */
    fun hideAll() {
        shown = false
        sync?.changed(this)
        hideAllActive = true
    }

    /** The restore of the layout: shows the panel with the event, and takes the layout to restore back after it. */
    fun restoreAfterHideAll() {
        shown = true
        sync?.changed(this)
        hideAllActive = false
    }
}

class PanelSyncTest {
    private var enabled = true
    private val queue = ArrayDeque<Runnable>()
    private val sync = PanelSync({ enabled }, { queue.addLast(it) })

    private fun flush() {
        while (queue.isNotEmpty()) queue.removeFirst().run()
    }

    private fun window(shown: Boolean? = false): FakeView = FakeView(shown).also { it.sync = sync }

    private fun attached(shown: Boolean = false): FakeView = window(shown).also { sync.attach(it) }

    @Test
    fun `showing the panel in one window shows it in the others, and hiding hides it`() {
        val a = attached()
        val b = attached()
        val c = attached()

        a.user(true)
        flush()
        assertEquals(listOf(true, true, true), listOf(a.shown, b.shown, c.shown))

        c.user(false)
        flush()
        assertEquals(listOf(false, false, false), listOf(a.shown, b.shown, c.shown))
    }

    @Test
    fun `what the sync does is not told on, so each other window is shown once and nothing loops`() {
        val a = attached()
        val b = attached()
        val c = attached()

        a.user(true)
        flush()
        a.user(false)
        flush()

        assertEquals(listOf(1, 1), listOf(b.shows, c.shows))
        assertEquals(listOf(1, 1), listOf(b.hides, c.hides))
        assertEquals(0, a.shows + a.hides)
    }

    @Test
    fun `a burst of events is one check`() {
        val a = attached()
        attached()

        a.user(true)
        a.user(false)
        a.user(true)

        assertEquals(1, queue.size)
    }

    @Test
    fun `the change is judged after the event that reports it`() {
        val a = attached()
        val b = attached()

        a.user(true)

        assertFalse(b.shown!!)
        flush()
        assertTrue(b.shown!!)
    }

    @Test
    fun `with the setting off nothing is passed on, and turning it on changes no window at once`() {
        val a = attached()
        val b = attached()
        enabled = false

        a.user(true)
        flush()
        assertFalse(b.shown!!)

        enabled = true
        flush()
        assertFalse(b.shown!!)
        assertTrue(a.shown!!)

        a.user(false)
        flush()
        a.user(true)
        flush()
        assertTrue(b.shown!!)
    }

    @Test
    fun `Hide All Tool Windows in a window hides the panel there only`() {
        val a = attached(true)
        val b = attached(true)

        a.hideAll()
        flush()

        assertFalse(a.shown!!)
        assertTrue(b.shown!!)
        assertEquals(0, b.hides)
    }

    @Test
    fun `the restore after Hide All Tool Windows is not passed on either`() {
        val a = attached(true)
        val b = attached(true)
        a.hideAll()
        flush()
        // Meanwhile the user hides the panel in the other window; the one under Hide All is not a target.
        b.user(false)
        flush()
        assertFalse(a.shown!!)
        assertEquals(0, a.shows + a.hides)

        a.restoreAfterHideAll()
        flush()

        assertTrue(a.shown!!)
        assertFalse(b.shown!!)
        assertEquals(0, b.shows)
    }

    @Test
    fun `after the restore the next show of the user is passed on again`() {
        val a = attached(true)
        val b = attached(true)
        a.hideAll()
        flush()
        a.restoreAfterHideAll()
        flush()

        a.user(false)
        flush()

        assertFalse(b.shown!!)
    }

    @Test
    fun `a Hide All that ended without the panel back does not swallow the next show`() {
        val a = attached(true)
        val b = attached(false)
        a.hideAll()
        flush()
        // The layout to restore is gone (the platform dropped it), and the panel stays hidden.
        a.hideAllActive = false
        a.user(false)
        flush()

        a.user(true)
        flush()

        assertTrue(b.shown!!)
    }

    @Test
    fun `a window that closes does not hide the panel in the others`() {
        val a = attached(true)
        val b = attached(true)

        a.closing = true
        a.user(false)
        flush()

        assertTrue(b.shown!!)
        assertEquals(0, b.hides)
    }

    @Test
    fun `a window that closes is not shown or hidden by the others`() {
        val a = attached(true)
        val b = attached(true)
        a.closing = true

        b.user(false)
        flush()

        assertTrue(a.shown!!)
        assertEquals(0, a.hides)
    }

    @Test
    fun `a window whose panel is not docked and pinned is neither a source nor a target`() {
        val a = attached(false)
        val b = attached(false)
        val c = attached(false)
        c.docked = false

        a.user(true)
        flush()
        assertTrue(b.shown!!)
        assertFalse(c.shown!!)

        c.user(true)
        flush()
        assertEquals(0, a.hides + b.hides)
        c.user(false)
        flush()
        assertTrue(a.shown!!)
        assertTrue(b.shown!!)
    }

    @Test
    fun `distraction free mode or presentation mode in the source passes nothing on`() {
        val a = attached(true)
        val b = attached(true)
        a.specialMode = true

        a.user(false)
        flush()

        assertTrue(b.shown!!)
    }

    @Test
    fun `a new window takes the state of the others and does not pass on its own restored state`() {
        val a = attached(true)
        val b = attached(true)
        val opening = window(false)

        sync.attach(opening)
        flush()

        assertTrue(opening.shown!!)
        assertEquals(0, a.hides + b.hides + a.shows + b.shows)
    }

    @Test
    fun `a new window with the panel restored as shown hides it when the others hide it`() {
        val a = attached(false)
        val opening = window(true)

        sync.attach(opening)
        // The event of the restore may still arrive.
        opening.sync?.changed(opening)
        flush()

        assertFalse(opening.shown!!)
        assertFalse(a.shown!!)
        assertEquals(0, a.shows)
    }

    @Test
    fun `a late event of the restore with the state that the window already has is not passed on`() {
        val a = attached(false)
        val opening = window(false)
        sync.attach(opening)

        opening.sync?.changed(opening)
        flush()

        assertFalse(a.shown!!)
        assertEquals(0, a.shows)
    }

    @Test
    fun `the first window keeps its restored state, and then follows the user`() {
        val first = window(true)
        sync.attach(first)
        flush()
        assertTrue(first.shown!!)

        val second = attached(false)
        flush()
        assertTrue(second.shown!!)

        second.user(false)
        flush()
        assertFalse(first.shown!!)
    }

    @Test
    fun `a new window takes the state only of the windows that take part`() {
        val a = attached(true)
        a.docked = false
        val b = attached(false)
        b.closing = true
        val opening = window(false)

        sync.attach(opening)

        assertFalse(opening.shown!!)
        assertEquals(0, opening.shows)
    }

    @Test
    fun `with the setting off a new window keeps its restored state`() {
        attached(true)
        enabled = false
        val opening = window(false)

        sync.attach(opening)

        assertFalse(opening.shown!!)
    }

    @Test
    fun `a window whose tool window is not registered yet joins later, and takes the state of the others then`() {
        val a = attached(true)
        val opening = window(null)

        sync.attach(opening)
        opening.sync?.changed(opening)
        assertTrue(queue.isEmpty())

        opening.shown = false
        sync.attach(opening)
        flush()

        assertTrue(opening.shown!!)
        assertEquals(0, a.hides)
    }

    @Test
    fun `a window that left the sync neither passes on nor receives a change`() {
        val a = attached(false)
        val b = attached(false)
        sync.detach(b)

        a.user(true)
        flush()
        assertEquals(0, b.shows)

        b.user(true)
        flush()
        a.user(false)
        flush()
        assertTrue(b.shown!!)
        assertEquals(0, b.hides)
    }
}
