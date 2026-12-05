package tools.automatis.aiagentdashboard

import com.intellij.testFramework.PlatformTestUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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

/**
 * Runs [block], which can wait for a call that [PlatformCall][tools.automatis.aiagentdashboard.terminal.PlatformCall] queued for the event
 * dispatch thread, on the thread of a platform test: the events of the IDE queue run while the test waits, and a failure of [block] is thrown.
 */
internal fun <T> runPumped(
    what: String = "the call to end",
    seconds: Long = 30,
    block: suspend () -> T,
): T {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    try {
        val result = scope.async { block() }
        waitFor(what, seconds) { result.isCompleted }
        return runBlocking { result.await() }
    } finally {
        scope.cancel()
    }
}
