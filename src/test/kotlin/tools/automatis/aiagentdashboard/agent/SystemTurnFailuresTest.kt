package tools.automatis.aiagentdashboard.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.ProcessId
import java.nio.file.Path
import java.time.Instant

/** The reader of this machine reads the directories that the properties name, which the tests of the plugin point at directories that do not exist. */
class SystemTurnFailuresTest {
    private val process = ProcessId(1, Instant.EPOCH)

    @Test
    fun theTestsReadNoFileOfTheUserBecauseThePropertiesNameDirectoriesThatDoNotExist() {
        for (property in listOf(SystemTurnFailures.GROK_PROPERTY, SystemTurnFailures.CODEX_PROPERTY)) {
            val directory = System.getProperty(property)
            assertNotNull("the build sets $property for the tests", directory)
            assertFalse(Path.of(directory).toFile().exists())
        }
    }

    @Test
    fun anAgentWithoutAReaderNeverFailsAndGrokAndCodexFindNothingThere() {
        val reader = SystemTurnFailures.create()

        for (harness in listOf("grok", "codex", "claude-code", "unknown")) {
            assertFalse(harness, reader.failed(harness, process, 0, 0))
        }
    }
}
