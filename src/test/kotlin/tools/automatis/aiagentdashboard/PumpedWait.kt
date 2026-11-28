package tools.automatis.aiagentdashboard

import com.intellij.testFramework.PlatformTestUtil
import org.junit.Assert.assertTrue
import java.util.concurrent.TimeUnit

/**
 * Waits for [condition] on the event dispatch thread, the thread of a platform test, by running the events of the IDE queue until it holds.
 * The wait is bounded, and it never sleeps: a task that the code under test queued for the event dispatch thread runs while the test waits.
 */
internal fun waitFor(
    what: String,
    seconds: Long = 30,
    condition: () -> Boolean,
) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
    while (!condition()) {
        assertTrue("timed out after $seconds seconds waiting for $what", System.nanoTime() < deadline)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        Thread.yield()
    }
}
