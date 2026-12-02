package tools.automatis.aiagentdashboard.agy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Runs the real hook script with payloads of the shape that the documentation of Antigravity gives for a hook, in the shells of this machine. */
class AgyHookScriptTest {
    private lateinit var dir: Path
    private lateinit var script: Path
    private lateinit var state: Path

    @Before
    fun setUp() {
        assumeTrue(!System.getProperty("os.name").startsWith("Windows"))
        dir = Files.createTempDirectory("tmp_agy_hook_script")
        script = dir.resolve("state-hook.sh")
        Files.writeString(script, AgyHookScript.text)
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
        event: String,
        payload: String,
        shell: String = "/bin/sh",
        stateFile: String? = state.toString(),
    ): Run {
        val builder = ProcessBuilder(shell, script.toString(), event).redirectErrorStream(true)
        builder.environment().remove(AgyHookScript.STATE_VARIABLE)
        if (stateFile != null) builder.environment()[AgyHookScript.STATE_VARIABLE] = stateFile
        val process = builder.start()
        try {
            process.outputStream.use { it.write(payload.toByteArray()) }
        } catch (_: java.io.IOException) {
            // Antigravity writes the payload to the hook whether or not the hook reads it.
        }
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        check(process.waitFor(20, TimeUnit.SECONDS))
        return Run(process.exitValue(), output)
    }

    private fun lines(): List<String> = if (Files.exists(state)) Files.readAllLines(state) else emptyList()

    private fun shells() = listOf("/bin/sh", "/bin/dash", "/bin/bash", "/bin/zsh").filter { Files.isExecutable(Path.of(it)) }

    private val pre =
        """{"toolCall":{"id":"toolu_01","name":"ask_question","args":{"questions":""" +
            """[{"question":"Which secret \"toolCall\":{\"id\":\"evil\"}?","options":["a","b"]}]}},""" +
            """"stepIdx":19,"hookEventName":"PreToolUse","cwd":"/work","conversationId":"c","lastUserInput":"private prompt"}"""

    @Test
    fun thePreEventAnswersAllowAndWritesTheEventTheCallIdAndNothingOfTheQuestion() {
        val run = run("pre", pre)

        assertEquals(Run(0, "{\"decision\":\"allow\"}\n"), run)
        val written = lines().single().split(' ')
        assertEquals(4, written.size)
        assertEquals(listOf("PreToolUse", "toolu_01"), written.subList(1, 3))
        assertTrue(written[3].all(Char::isDigit))
        assertTrue(written[0].split(',').all { it.all(Char::isDigit) })
        val text = Files.readString(state)
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("evil"))
        assertFalse(text.contains("private"))
    }

    @Test
    fun thePostEventAnswersAnEmptyObject() {
        val run =
            run("post", """{"toolCall":{"id":"toolu_01","name":"ask_question","args":{}},"stepIdx":20,"hookEventName":"PostToolUse"}""")

        assertEquals(Run(0, "{}\n"), run)
        assertEquals(listOf("PostToolUse", "toolu_01"), lines().single().split(' ').subList(1, 3))
    }

    @Test
    fun aPayloadThatIsSpacedOrOnSeveralLinesGivesTheSameId() {
        run("pre", "{\n  \"toolCall\": {\n    \"id\": \"call-7\",\n    \"name\": \"ask_question\"\n  }\n}\n")

        assertEquals(listOf("PreToolUse", "call-7"), lines().single().split(' ').subList(1, 3))
    }

    @Test
    fun withoutAnIdOrWithAnOddOneTheIdIsADash() {
        run("pre", """{"stepIdx":1,"toolCall":{"name":"ask_question","args":{"id":"x"}}}""")
        run("pre", """{"toolCall":{"id":"a b;rm","name":"ask_question"}}""")
        run("pre", """{"toolCall":{"id":"${"x".repeat(65)}"}}""")
        run("pre", "not json")
        run("post", "")

        assertEquals(
            listOf("PreToolUse -", "PreToolUse -", "PreToolUse -", "PreToolUse -", "PostToolUse -"),
            lines().map {
                it.split(' ').subList(1, 3).joinToString(" ")
            },
        )
    }

    @Test
    fun anEventThatIsNotOursWritesNothingAndAnswersAnEmptyObject() {
        val run = run("stop", """{"hookEventName":"Stop"}""")

        assertEquals(Run(0, "{}\n"), run)
        assertEquals(emptyList<String>(), lines())
    }

    @Test
    fun withoutTheVariableTheScriptWritesNothingAndStillAnswers() {
        assertEquals(Run(0, "{\"decision\":\"allow\"}\n"), run("pre", pre, stateFile = null))
        assertEquals(Run(0, "{}\n"), run("post", pre, stateFile = null))
        assertEquals(emptyList<String>(), lines())
    }

    @Test
    fun aStateFileThatCannotBeWrittenIsSilentAndStillAnswers() {
        val run = run("pre", pre, stateFile = dir.resolve("missing/file").toString())

        assertEquals(Run(0, "{\"decision\":\"allow\"}\n"), run)
    }

    @Test
    fun linesAreAppended() {
        run("pre", pre)
        run("post", pre)

        assertEquals(listOf("PreToolUse", "PostToolUse"), lines().map { it.split(' ')[1] })
    }

    @Test
    fun theProcessesAreTheParentOfTheScriptAndThoseAboveItAndTheShellOfTheTerminalIsAmongThem() {
        // The test is the parent of the shell that runs the script, as Antigravity is the parent of its hook: its id is in the line, and the
        // ids that follow are those of the processes above it.
        val builder = ProcessBuilder("/bin/sh", "-c", "/bin/sh '$script' pre; echo \$\$ > '${dir.resolve("shell")}'")
        builder.environment()[AgyHookScript.STATE_VARIABLE] = state.toString()
        val process = builder.redirectInput(ProcessBuilder.Redirect.from(java.io.File("/dev/null"))).start()
        process.inputStream.readBytes()
        check(process.waitFor(20, TimeUnit.SECONDS))

        val shell = Files.readString(dir.resolve("shell")).trim().toLong()
        val processes = AgyHookLine.parse(lines().single())!!.processes
        assertEquals(shell, processes.first())
        assertTrue(processes.contains(ProcessHandle.current().pid()))
        assertTrue(processes.size in 2..7)
    }

    @Test
    fun everyLineOfTheScriptIsAcceptedByTheParserOfTheReader() {
        for (shell in shells()) {
            Files.deleteIfExists(state)
            run("pre", pre, shell)
            run("post", pre, shell)

            assertEquals(shell, listOf(AgyEvent.PreToolUse, AgyEvent.PostToolUse), lines().map { AgyHookLine.parse(it)?.event })
            assertEquals(shell, listOf("toolu_01", "toolu_01"), lines().map { AgyHookLine.parse(it)?.callId })
        }
    }
}
