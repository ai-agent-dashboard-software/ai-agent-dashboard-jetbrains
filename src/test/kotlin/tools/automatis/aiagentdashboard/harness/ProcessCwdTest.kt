package tools.automatis.aiagentdashboard.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/** The working directory of a process, as the system tells it. */
class ProcessCwdTest {
    private val self = ProcessId(ProcessHandle.current().pid(), Instant.now())

    @Test
    fun theFolderOfThisProcessIsKnown() {
        assertEquals(Path.of("").toAbsolutePath().toRealPath(), ProcessCwd.of(self))
    }

    @Test
    fun aProcessThatDoesNotExistHasNoFolder() {
        assertNull(ProcessCwd.of(ProcessId(Int.MAX_VALUE.toLong() - 1, Instant.now())))
    }

    @Test
    fun anInterruptWhileTheSystemProgramRunsEndsItAndKeepsTheInterruptWithoutAnException() {
        val viaProgram =
            !Files.isSymbolicLink(Path.of("/proc", self.pid.toString(), "cwd")) && Files.isExecutable(Path.of("/usr/sbin/lsof"))
        assumeTrue("the folder is asked from lsof only where there is no /proc", viaProgram)
        Thread.currentThread().interrupt()
        try {
            assertNull(ProcessCwd.of(self))
            assertTrue("the interrupt is kept for the caller", Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        assertNotNull(ProcessCwd.of(self))
    }
}
