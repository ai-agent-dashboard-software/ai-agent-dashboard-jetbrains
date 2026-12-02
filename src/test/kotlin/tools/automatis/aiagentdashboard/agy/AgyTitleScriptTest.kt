package tools.automatis.aiagentdashboard.agy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import tools.automatis.aiagentdashboard.agent.AgyTitles
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** The title script that Antigravity CLI runs: the JSON of the state goes in, one line of title comes out. */
class AgyTitleScriptTest {
    private lateinit var directory: Path
    private lateinit var script: Path

    @Before
    fun setUp() {
        assumeFalse("The script is for Unix shells", System.getProperty("os.name").lowercase().startsWith("windows"))
        directory = Files.createTempDirectory("tmp_agy_title")
        script = directory.resolve("title.sh")
        Files.writeString(script, AgyScripts.TITLE)
    }

    @After
    fun tearDown() {
        if (::directory.isInitialized) directory.toFile().deleteRecursively()
    }

    private data class Run(
        val out: String,
        val err: String,
        val exit: Int,
    )

    private fun run(
        input: String,
        path: String? = null,
    ): Run {
        val builder = ProcessBuilder("/bin/sh", script.toString()).directory(directory.toFile())
        path?.let { builder.environment()["PATH"] = it }
        val process = builder.start()
        process.outputStream.use { it.write(input.toByteArray()) }
        val out = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        val err = process.errorStream.readAllBytes().toString(Charsets.UTF_8)
        assertTrue(process.waitFor(10, TimeUnit.SECONDS))
        return Run(out, err, process.exitValue())
    }

    private fun title(input: String): String = run(input).out

    private fun payload(
        state: String?,
        pending: String? = null,
    ): String {
        val fields = mutableListOf("\"cwd\":\"/work/project\"", "\"session_id\":\"s1\"")
        state?.let { fields += "\"agent_state\":\"$it\"" }
        pending?.let { fields += "\"tool_confirmation_pending\":$it" }
        fields += "\"terminal_width\":120"
        return fields.joinToString(",", "{", "}") + "\n"
    }

    @Test
    fun workingIsTheWorkingTitle() {
        assertEquals(AgyTitles.WORKING + "\n", title(payload("working")))
    }

    @Test
    fun idleIsTheIdleTitle() {
        assertEquals(AgyTitles.IDLE + "\n", title(payload("idle")))
    }

    @Test
    fun aToolThatRunsWithoutAConfirmationIsWork() {
        assertEquals(AgyTitles.WORKING + "\n", title(payload("tool_use")))
        assertEquals(AgyTitles.WORKING + "\n", title(payload("tool_use", "false")))
    }

    @Test
    fun aToolThatWaitsForAConfirmationIsAsking() {
        assertEquals(AgyTitles.ASKS + "\n", title(payload("tool_use", "true")))
    }

    @Test
    fun theConfirmationFlagCountsOnlyWithAToolInUse() {
        assertEquals(AgyTitles.IDLE + "\n", title(payload("idle", "true")))
        assertEquals(AgyTitles.WORKING + "\n", title(payload("working", "true")))
    }

    @Test
    fun theSignInAndTheLoadAreTheStartingTitle() {
        assertEquals(AgyTitles.STARTING + "\n", title(payload("authenticating")))
        assertEquals(AgyTitles.STARTING + "\n", title(payload("initializing")))
    }

    @Test
    fun aStateThatTheScriptDoesNotKnowIsRestingExceptWhenItIsMissing() {
        assertEquals(AgyTitles.IDLE + "\n", title(payload("reviewing")))
        assertEquals(AgyTitles.IDLE + "\n", title(payload("error")))
        assertEquals(AgyTitles.STARTING + "\n", title(payload(null)))
    }

    @Test
    fun spacesAroundTheColonAndPrettyPrintedJsonAreRead() {
        val spaced = "{\n  \"agent_state\" : \"tool_use\",\n  \"tool_confirmation_pending\" :  true\n}\n"

        assertEquals(AgyTitles.ASKS + "\n", title(spaced))
    }

    @Test
    fun theInputWithoutANewlineAtTheEndIsRead() {
        assertEquals(AgyTitles.WORKING + "\n", title("{\"agent_state\":\"working\"}"))
    }

    @Test
    fun theFirstStateInTheInputCounts() {
        assertEquals(AgyTitles.WORKING + "\n", title("{\"agent_state\":\"working\",\"x\":{\"agent_state\":\"idle\"}}"))
    }

    @Test
    fun aStateInsideAnEscapedStringIsNotAState() {
        val text = "{\"agent_state\":\"idle\",\"note\":\"say \\\"agent_state\\\":\\\"working\\\"\"}"

        assertEquals(AgyTitles.IDLE + "\n", title(text))
    }

    @Test
    fun emptyAndBrokenInputGivesTheStartingTitleAndExitsClean() {
        for (input in listOf("", "\n", "not json", "{", "\u0000\u0001")) {
            val result = run(input)
            assertEquals(input, AgyTitles.STARTING + "\n", result.out)
            assertEquals(input, 0, result.exit)
        }
    }

    @Test
    fun aHugeInputIsReadAndGivesAOneLineTitle() {
        val result = run("{\"agent_state\":\"working\",\"pad\":\"" + "x".repeat(2_000_000) + "\"}")

        assertEquals(AgyTitles.WORKING + "\n", result.out)
    }

    @Test
    fun theScriptPrintsNothingToTheErrorOutputAndWritesNoFile() {
        val result = run(payload("working") + payload("tool_use", "true"))

        assertEquals("", result.err)
        assertEquals(listOf("title.sh"), Files.list(directory).use { stream -> stream.map { it.fileName.toString() }.toList() })
    }

    @Test
    fun theScriptNeedsOnlyTheBasicToolsOfASystem() {
        val body = AgyScripts.TITLE
        val tools = Regex("""\b(python3?|jq|node|perl|ruby|awk)\b""")

        assertFalse(tools.containsMatchIn(body))
        assertTrue(body.startsWith("#!/bin/sh\n"))
    }

    @Test
    fun theScriptWorksWithOnlyTheSystemBinDirectories() {
        val result = run(payload("working"), path = "/usr/bin:/bin")

        assertEquals(AgyTitles.WORKING + "\n", result.out)
    }
}
