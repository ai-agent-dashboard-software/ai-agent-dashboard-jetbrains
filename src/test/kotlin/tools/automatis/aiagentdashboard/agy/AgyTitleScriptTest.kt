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
        state: Path? = null,
    ): Run {
        val builder = ProcessBuilder("/bin/sh", script.toString()).directory(directory.toFile())
        path?.let { builder.environment()["PATH"] = it }
        builder.environment().remove("AI_AGENT_DASHBOARD_AGY_STATE")
        state?.let { builder.environment()["AI_AGENT_DASHBOARD_AGY_STATE"] = it.toString() }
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

    private val one = "c013292f-9053-4790-8310-accb0583f22f"
    private val two = "e4d6cdf2-ba54-4049-a34b-c30e02002614"

    private fun withConversation(
        id: String?,
        state: String = "working",
    ): String =
        "{\"cwd\":\"/work/project\",\"session_id\":\"s1\"" + (id?.let { ",\"conversation_id\":\"$it\"" } ?: "") +
            ",\"agent_state\":\"$state\"}\n"

    private fun lines(state: Path): List<String> = if (Files.exists(state)) Files.readAllLines(state) else emptyList()

    @Test
    fun theConversationOfTheTerminalIsWrittenToItsStateFileOnce() {
        val state = directory.resolve("state")

        repeat(3) { run(withConversation(one), state = state) }

        val written = lines(state)
        assertEquals(1, written.size)
        val fields = written.single().split(' ')
        assertEquals(4, fields.size)
        assertEquals("Conversation", fields[1])
        assertEquals(one, fields[2])
        assertTrue(
            "the process ids and the time are numbers",
            fields[0].split(',').all { it.all(Char::isDigit) } && fields[3].all(Char::isDigit),
        )
    }

    @Test
    fun theLineIsOfTheFormatThatThePluginParsesAndNamesTheProcessAboveTheScript() {
        val state = directory.resolve("state")
        run(withConversation(one), state = state)

        val line = AgyHookLine.parse(lines(state).single())

        assertEquals(AgyEvent.Conversation, line?.event)
        assertEquals(one, line?.callId)
        // The test starts the script as a child of this JVM: its parent is the first process id of the line.
        assertEquals(ProcessHandle.current().pid(), line?.processes?.first())
    }

    @Test
    fun aConversationThatChangedIsWrittenAgainAndASwitchBackToo() {
        val state = directory.resolve("state")

        run(withConversation(one), state = state)
        run(withConversation(two), state = state)
        run(withConversation(two, "idle"), state = state)
        run(withConversation(one, "idle"), state = state)

        assertEquals(listOf(one, two, one), lines(state).map { it.split(' ')[2] })
    }

    @Test
    fun withoutAConversationOrWithOneThatIsNoIdNothingIsWritten() {
        val state = directory.resolve("state")

        run(withConversation(null), state = state)
        run(withConversation(""), state = state)
        run(withConversation("not-an-id"), state = state)
        run(withConversation("c013292f-9053-4790-8310-accb0583f22f; echo x"), state = state)
        run(withConversation("C013292F-9053-4790-8310-ACCB0583F22F"), state = state)

        assertEquals(emptyList<String>(), lines(state))
    }

    @Test
    fun withoutAStateFileOfTheTerminalNothingIsWritten() {
        val result = run(withConversation(one))

        assertEquals(AgyTitles.WORKING + "\n", result.out)
        assertEquals(listOf("title.sh"), Files.list(directory).use { stream -> stream.map { it.fileName.toString() }.toList() })
    }

    @Test
    fun theTitleIsTheSameWithAndWithoutTheLine() {
        val state = directory.resolve("state")

        assertEquals(AgyTitles.WORKING + "\n", run(withConversation(one), state = state).out)
        assertEquals(AgyTitles.IDLE + "\n", run(withConversation(one, "idle"), state = state).out)
        assertEquals("", run(withConversation(one), state = state).err)
    }

    @Test
    fun aStateFileThatCannotBeWrittenDoesNotBreakTheTitle() {
        val result = run(withConversation(one), state = directory.resolve("no-such-directory").resolve("state"))

        assertEquals(AgyTitles.WORKING + "\n", result.out)
        assertEquals("", result.err)
        assertEquals(0, result.exit)
    }

    @Test
    fun theLineOfAnotherProcessDoesNotHideTheConversationOfThisOne() {
        val state = directory.resolve("state")
        Files.writeString(state, "99999 Conversation $one 1764000000\n")

        run(withConversation(one), state = state)

        assertEquals(2, lines(state).size)
    }
}
