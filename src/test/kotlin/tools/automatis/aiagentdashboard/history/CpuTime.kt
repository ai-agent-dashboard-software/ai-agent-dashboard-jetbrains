package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertTrue
import java.lang.management.ManagementFactory
import java.time.Duration

/**
 * Runs [read] and fails when this thread needed far more processor time than a read that goes through the file once. It measures the
 * processor time of the thread and not the time on the clock, so other programs that keep the computer busy do not fail the test. The limit
 * is wide on purpose: it is there for a read whose cost grows with the square of the store, not for a slow computer.
 */
internal fun <T> withoutExcessiveWork(read: () -> T): T {
    val threads = ManagementFactory.getThreadMXBean()
    // Without the measurement both readings are -1, and the limit would hold for any read.
    assertTrue("this JVM does not measure the processor time", threads.isCurrentThreadCpuTimeSupported && threads.isThreadCpuTimeEnabled)
    val started = threads.currentThreadCpuTime
    val result = read()
    val used = Duration.ofNanos(threads.currentThreadCpuTime - started)
    assertTrue("the read used $used of processor time", used < LIMIT)
    return result
}

private val LIMIT: Duration = Duration.ofSeconds(10)
