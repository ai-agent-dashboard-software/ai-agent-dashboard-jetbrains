package tools.automatis.aiagentdashboard.notification

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.model.AgentState
import java.awt.EventQueue
import java.lang.ref.WeakReference
import java.util.concurrent.FutureTask

/**
 * What the platform keeps of a system notification, the click callback: it must reach no object of the plugin once the notifier has
 * ended, because the platform keeps the callback until a notification of the IDE is clicked, 32 more come, or the IDE closes. The plugin
 * keeps no count of the callbacks: it holds them weakly and releases the ones that are still reachable at its end. No system
 * notification is made: the call of the platform is replaced.
 */
class WaitingSystemClickTest : BasePlatformTestCase() {
    private val alert = WaitingAlert("alpha", "claude", AgentState.YOUR_TURN)

    private class Shown(
        val name: String,
        val title: String,
        val text: String,
        val callback: Runnable,
    )

    private val shown = mutableListOf<Shown>()
    private val alerts =
        IdeWaitAlerts({ name, title, text, callback -> shown += Shown(name, title, text, callback) }, { it() })

    // The marker is referenced by the click only, so it lives as long as the click is reachable.
    private fun showWithMarker(): WeakReference<Any> {
        val marker = Any()
        alerts.showSystem(alert) { marker.hashCode() }
        return WeakReference(marker)
    }

    // Waits for all the references as a group: one collection is requested for each retry, up to a bound that all of them share.
    private fun collected(
        references: List<WeakReference<Any>>,
        retries: Int = 20,
    ): Boolean {
        repeat(retries) {
            System.gc()
            if (references.all { it.get() == null }) return true
            Thread.sleep(10)
        }
        return false
    }

    private fun collected(reference: WeakReference<Any>): Boolean = collected(listOf(reference))

    fun testThePlatformGetsTheTextsAndACallbackThatRunsTheClickOnce() {
        var clicks = 0

        alerts.showSystem(alert) { clicks++ }

        val system = shown.single()
        assertEquals("AI Agent Dashboard: agents that ask, finish or fail", system.name)
        assertEquals("alpha", system.title)
        assertEquals("Agent asks: claude", system.text)
        system.callback.run()
        system.callback.run()
        assertEquals("the callback is for one click", 1, clicks)
    }

    fun testTheCallbackThatThePlatformKeepsIsNotAnObjectOfThePlugin() {
        alerts.showSystem(alert) {}

        val callback = shown.single().callback
        assertSame("an object of the JDK", FutureTask::class.java, callback.javaClass)
        assertNull("loaded by the boot loader, not by the loader of the plugin", callback.javaClass.classLoader)
    }

    fun testTheClickIsReachableFromTheCallbackUntilItIsReleasedAndNotAfter() {
        val marker = showWithMarker()
        assertFalse("the click is kept while it can be used", collected(marker))

        alerts.releaseSystemClicks()

        assertTrue("nothing of the plugin is reachable from the callback that the platform still holds", collected(marker))
        assertNotNull(shown.single().callback)
    }

    fun testAClickThatRanIsReleasedToo() {
        val marker = showWithMarker()

        shown.single().callback.run()

        assertTrue(collected(marker))
    }

    fun testAReleasedCallbackDoesNothingWhenThePlatformRunsIt() {
        var clicks = 0
        alerts.showSystem(alert) { clicks++ }

        alerts.releaseSystemClicks()
        shown.single().callback.run()

        assertEquals(0, clicks)
    }

    fun testReleasingTwiceIsHarmless() {
        alerts.showSystem(alert) {}

        alerts.releaseSystemClicks()
        alerts.releaseSystemClicks()
    }

    // The platform does not show a system notification while the IDE is the active application and keeps no callback for it, and it keeps at
    // most 32 of the others. A plugin that counted its own attempts would release a callback that the platform still holds, and the click
    // on a notification that is on the screen would do nothing.
    fun testTheClickOfTheFirstNotificationStillWorksAfterMoreThanThirtyTwoOthersWereAskedFor() {
        var clicks = 0
        alerts.showSystem(alert) { clicks++ }
        val first = shown.single().callback
        repeat(40) { alerts.showSystem(alert) {} }

        first.run()

        assertEquals(1, clicks)
    }

    // The platform keeps the first callback and drops the others: the plugin must not keep the dropped ones, and must cancel the one that is
    // still held when it releases the clicks.
    fun testTheCallbacksThatThePlatformDroppedAreCollectedAndTheOneItHoldsIsCancelledOnRelease() {
        var held: FutureTask<*>? = null
        val dropped = mutableListOf<WeakReference<Any>>()
        var clicks = 0
        val own =
            IdeWaitAlerts({ _, _, _, callback ->
                if (held == null) held = callback as FutureTask<*> else dropped += WeakReference<Any>(callback)
            }, { it() })
        own.showSystem(alert) { clicks++ }
        repeat(500) { own.showSystem(alert) { clicks += 100 } }

        val allCollected = collected(dropped, retries = 100)

        assertTrue("a callback that nothing else holds is collected, so the set does not grow with the attempts", allCollected)
        val task = checkNotNull(held)
        assertFalse("nothing was released yet", task.isCancelled)
        own.releaseSystemClicks()
        assertTrue("the callback that is still held is cancelled", task.isCancelled)
        task.run()
        assertEquals("a click on it does nothing", 0, clicks)
    }

    fun testTheClickRunsOnTheEventDispatchThreadAlsoWhenThePlatformRunsItElsewhere() {
        var onEdt: Boolean? = null
        val real = IdeWaitAlerts({ _, _, _, callback -> shown += Shown("", "", "", callback) })
        real.showSystem(alert) { onEdt = EventQueue.isDispatchThread() }

        val thread = Thread(shown.single().callback)
        thread.start()
        thread.join()
        val deadline = System.nanoTime() + 10_000_000_000L
        while (onEdt == null && System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(5)
        }

        assertEquals(true, onEdt)
    }

    fun testTheClickRunsAtOnceOnTheEventDispatchThread() {
        var onEdt: Boolean? = null
        val real = IdeWaitAlerts({ _, _, _, callback -> shown += Shown("", "", "", callback) })
        real.showSystem(alert) { onEdt = EventQueue.isDispatchThread() }

        shown.single().callback.run()

        assertEquals(true, onEdt)
    }
}
