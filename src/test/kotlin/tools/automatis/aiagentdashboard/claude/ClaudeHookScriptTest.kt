package tools.automatis.aiagentdashboard.claude

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Runs the real hook script with payloads of the shape that Claude Code writes to the standard input of a hook. */
class ClaudeHookScriptTest {
    private lateinit var dir: Path
    private lateinit var script: Path
    private lateinit var state: Path

    @Before
    fun setUp() {
        assumeTrue(!System.getProperty("os.name").startsWith("Windows"))
        dir = Files.createTempDirectory("tmp_claude_script")
        script = dir.resolve("state-hook.sh")
        Files.writeString(script, ClaudeHookScript.text)
        state = dir.resolve("state")
    }

    @After
    fun tearDown() {
        if (this::dir.isInitialized) dir.toFile().deleteRecursively()
    }

    private data class Run(
        val code: Int,
        val output: String,
    )

    private fun run(
        payload: String,
        shell: String = "/bin/sh",
        stateFile: String? = state.toString(),
    ): Run {
        val builder = ProcessBuilder(shell, script.toString()).redirectErrorStream(true)
        builder.environment().remove(ClaudeHookScript.STATE_VARIABLE)
        if (stateFile != null) builder.environment()[ClaudeHookScript.STATE_VARIABLE] = stateFile
        val process = builder.start()
        try {
            process.outputStream.use { it.write(payload.toByteArray()) }
        } catch (_: java.io.IOException) {
            // A script that exits without reading its input (no variable) closes the pipe; Claude Code writes to such a hook all the same.
        }
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        check(process.waitFor(20, TimeUnit.SECONDS))
        return Run(process.exitValue(), output)
    }

    private fun lines(): List<String> = if (Files.exists(state)) Files.readAllLines(state) else emptyList()

    private fun shells() = listOf("/bin/sh", "/bin/dash", "/bin/bash").filter { Files.isExecutable(Path.of(it)) }

    private val failure =
        """{"session_id":"s1","transcript_path":"/t","cwd":"/work","prompt_id":"p","effort":{"level":"high"},""" +
            """"hook_event_name":"StopFailure","error":"server_error","last_assistant_message":"API Error: Connection refused"}"""

    @Test
    fun writesTheProcessAndTheEventAndNothingElseOfThePayload() {
        val run = run(failure)

        assertEquals(Run(0, ""), run)
        val written = lines().single().split(' ')
        assertEquals(listOf("StopFailure"), written.drop(1))
        assertEquals(true, written[0].all(Char::isDigit))
        assertFalse(Files.readString(state).contains("server_error"))
        assertFalse(Files.readString(state).contains("Connection"))
    }

    @Test
    fun theProcessIsTheParentOfTheScript() {
        // The test starts the script, so the parent of the script is this JVM.
        run(failure)

        assertEquals(ProcessHandle.current().pid(), lines().single().substringBefore(' ').toLong())
    }

    @Test
    fun aFailureOfASubagentWritesNothing() {
        run(failure.replace("\"cwd\"", "\"agent_id\":\"a1\",\"agent_type\":\"general\",\"cwd\""))

        assertEquals(emptyList<String>(), lines())
    }

    @Test
    fun aTextThatQuotesTheNameOfTheFieldDoesNotHideAFailureOfTheMainAgent() {
        run(failure.replace("API Error: Connection refused", "\\\"agent_id\\\":\\\"x\\\""))

        assertEquals(1, lines().size)
    }

    @Test
    fun anEventThatIsNotAFailureWritesNothing() {
        run("""{"hook_event_name":"Stop","last_assistant_message":"done"}""")
        run("""{"hook_event_name":"UserPromptSubmit","prompt":"x"}""")
        run("not json")
        run("")

        assertEquals(emptyList<String>(), lines())
    }

    @Test
    fun withoutTheVariableTheScriptDoesNothingAndPrintsNothing() {
        val run = run(failure, stateFile = null)

        assertEquals(Run(0, ""), run)
        assertEquals(emptyList<String>(), lines())
    }

    @Test
    fun aStateFileThatCannotBeWrittenIsSilentAndSucceeds() {
        val run = run(failure, stateFile = dir.resolve("missing/file").toString())

        assertEquals(Run(0, ""), run)
    }

    @Test
    fun linesAreAppended() {
        run(failure)
        run(failure)

        assertEquals(2, lines().size)
    }

    @Test
    fun everyLineOfTheScriptIsAcceptedByTheParserOfTheReader() {
        for (shell in shells()) {
            Files.deleteIfExists(state)
            run(failure, shell)

            assertEquals(shell, listOf(ClaudeHookLine(ProcessHandle.current().pid())), lines().map { ClaudeHookLine.parse(it) })
        }
    }
}
