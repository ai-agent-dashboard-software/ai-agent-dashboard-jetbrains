package tools.automatis.aiagentdashboard.kimi

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Runs the real hook script with payloads of the shape that Kimi Code writes to the standard input of a hook. */
class KimiHookScriptTest {
    private lateinit var dir: Path
    private lateinit var script: Path
    private lateinit var state: Path

    @Before
    fun setUp() {
        assumeTrue(!System.getProperty("os.name").startsWith("Windows"))
        dir = Files.createTempDirectory("tmp_kimi_script")
        script = dir.resolve("state-hook.sh")
        Files.writeString(script, KimiHookScript.text)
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
        builder.environment().remove(KimiHookScript.STATE_VARIABLE)
        if (stateFile != null) builder.environment()[KimiHookScript.STATE_VARIABLE] = stateFile
        val process = builder.start()
        try {
            process.outputStream.use { it.write(payload.toByteArray()) }
        } catch (_: java.io.IOException) {
            // A script that exits without reading its input (no variable) closes the pipe; Kimi Code writes to such a hook all the same.
        }
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        check(process.waitFor(20, TimeUnit.SECONDS))
        return Run(process.exitValue(), output)
    }

    private fun lines(): List<String> = if (Files.exists(state)) Files.readAllLines(state) else emptyList()

    private fun shells() = listOf("/bin/sh", "/bin/dash", "/bin/bash").filter { Files.isExecutable(Path.of(it)) }

    @Test
    fun writesTheEventTheTurnAndNothingElseOfAPrompt() {
        val payload =
            """{"hook_event_name":"TurnStarted","session_id":"s1","cwd":"/work","turn_id":12,"origin_kind":"user",""" +
                """"prompt":[{"type":"text","text":"secret \"hook_event_name\":\"Stop\" and \"turn_id\":99"}]}"""

        val run = run(payload)

        assertEquals(Run(0, ""), run)
        val written = lines().single().split(' ')
        assertEquals(listOf("TurnStarted", "12", "-"), written.drop(1))
        assertEquals(true, written[0].all(Char::isDigit))
        assertFalse(Files.readString(state).contains("secret"))
    }

    @Test
    fun theToolNameIsWrittenForTheEventsOfATool() {
        run(
            """{"hook_event_name":"PreToolUse","session_id":"s1","tool_name":"AskUserQuestion","tool_input":{"tool_name":"Other"},"tool_call_id":"c"}""",
        )
        run("""{"hook_event_name":"PostToolUse","tool_name":"ExitPlanMode","tool_output":"private"}""")

        assertEquals(listOf("PreToolUse - AskUserQuestion", "PostToolUse - ExitPlanMode"), lines().map { it.substringAfter(' ') })
    }

    @Test
    fun theTurnOfTheTerminalEventsAndOfThePermissionIsWritten() {
        run("""{"hook_event_name":"Stop","turn_id":7,"usage":{"turn_id":3}}""")
        run("""{"hook_event_name":"Interrupt","turn_id":8,"reason":"cancelled"}""")
        run(
            """{"hook_event_name":"PermissionRequest","id":"a","agent_id":"b","turn_id":9,"tool_name":"Bash","tool_input":{"command":"rm"}}""",
        )
        run("""{"hook_event_name":"SubagentStart","agent_name":"x","prompt":"p"}""")
        run("""{"hook_event_name":"SessionEnd"}""")

        assertEquals(
            listOf("Stop 7 -", "Interrupt 8 -", "PermissionRequest 9 -", "SubagentStart - -", "SessionEnd - -"),
            lines().map { it.substringAfter(' ') },
        )
    }

    @Test
    fun aToolNameWithOddCharactersIsNotWritten() {
        run("""{"hook_event_name":"PreToolUse","tool_name":"a b;rm"}""")

        assertEquals(listOf("PreToolUse - -"), lines().map { it.substringAfter(' ') })
    }

    @Test
    fun anEventThatIsNotReportedWritesNothing() {
        run("""{"hook_event_name":"UserPromptSubmit","prompt":"x"}""")
        run("""{"hook_event_name":"SessionStart"}""")
        run("not json")
        run("")

        assertEquals(emptyList<String>(), lines())
    }

    @Test
    fun withoutTheVariableTheScriptDoesNothingAndPrintsNothing() {
        val run = run("""{"hook_event_name":"TurnStarted","turn_id":1}""", stateFile = null)

        assertEquals(Run(0, ""), run)
        assertEquals(emptyList<String>(), lines())
    }

    @Test
    fun aStateFileThatCannotBeWrittenIsSilentAndSucceeds() {
        val run = run("""{"hook_event_name":"TurnStarted","turn_id":1}""", stateFile = dir.resolve("missing/file").toString())

        assertEquals(Run(0, ""), run)
    }

    @Test
    fun linesAreAppended() {
        run("""{"hook_event_name":"TurnStarted","turn_id":1}""")
        run("""{"hook_event_name":"Stop","turn_id":1}""")

        assertEquals(listOf("TurnStarted 1 -", "Stop 1 -"), lines().map { it.substringAfter(' ') })
    }

    @Test
    fun everyLineOfTheScriptIsAcceptedByTheParserOfTheReader() {
        for (shell in shells()) {
            Files.deleteIfExists(state)
            run("""{"hook_event_name":"PreToolUse","tool_name":"AskUserQuestion"}""", shell)
            run("""{"hook_event_name":"TurnStarted","turn_id":4}""", shell)

            assertEquals(shell, listOf(KimiEvent.PreToolUse, KimiEvent.TurnStarted), lines().map { KimiHookLine.parse(it)?.event })
        }
    }
}
