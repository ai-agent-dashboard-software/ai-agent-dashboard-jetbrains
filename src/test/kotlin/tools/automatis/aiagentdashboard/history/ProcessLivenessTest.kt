package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The check that the process of a live marker still runs. */
class ProcessLivenessTest {
    private val pid = ProcessHandle.current().pid()
    private val started: Instant? =
        ProcessHandle
            .current()
            .info()
            .startInstant()
            .orElse(null)

    @Test
    fun aRunningProcessIsAlive() {
        assertTrue(ProcessLiveness.SYSTEM.isAlive(pid, null))
    }

    @Test
    fun theStartTimeMustMatchWithinTwoSeconds() {
        val start = started ?: return
        assertTrue(ProcessLiveness.SYSTEM.isAlive(pid, start))
        assertTrue(ProcessLiveness.SYSTEM.isAlive(pid, start.plusSeconds(1)))
        assertFalse("another process of the same pid", ProcessLiveness.SYSTEM.isAlive(pid, start.plusSeconds(60)))
        assertFalse(ProcessLiveness.SYSTEM.isAlive(pid, start.minusSeconds(3600)))
    }

    @Test
    fun aProcessThatHasEndedIsNotAlive() {
        val process = ProcessBuilder("sh", "-c", "exit 0").start()
        process.waitFor()
        assertFalse(ProcessLiveness.SYSTEM.isAlive(process.pid(), null))
        assertFalse(ProcessLiveness.SYSTEM.isAliveAt(process.pid(), Instant.now()))
    }

    @Test
    fun aMarkerMayBeWrittenAfterTheProcessStarted() {
        val start = started ?: return
        assertTrue(ProcessLiveness.SYSTEM.isAliveAt(pid, start.plusSeconds(30)))
        assertFalse("the process started after the marker was written", ProcessLiveness.SYSTEM.isAliveAt(pid, start.minusSeconds(60)))
    }
}
