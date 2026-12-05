package tools.automatis.aiagentdashboard.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The arguments of a process that the JDK reports, for the process that the id and the start time name and for no other. */
class ProcessArgumentsTest {
    private val self = ProcessHandle.current()

    @Test
    fun theArgumentsOfARunningProcessAreRead() {
        val process = ProcessId(self.pid(), self.info().startInstant().orElse(null))

        assertEquals(
            self
                .info()
                .arguments()
                .map { it.toList() }
                .orElse(emptyList()),
            ProcessArguments.of(process),
        )
    }

    @Test
    fun aProcessThatDoesNotExistHasNoArguments() {
        assertTrue(ProcessArguments.of(ProcessId(Long.MAX_VALUE - 1, null)).isEmpty())
    }

    @Test
    fun anIdThatAnotherProcessUsesNowHasNoArgumentsOfTheProcessThatHadItBefore() {
        val process = ProcessId(self.pid(), Instant.parse("2001-01-01T00:00:00Z"))

        assertTrue(ProcessArguments.of(process).isEmpty())
    }
}
