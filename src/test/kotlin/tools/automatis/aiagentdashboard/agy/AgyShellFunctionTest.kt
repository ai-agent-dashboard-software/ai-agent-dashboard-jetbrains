package tools.automatis.aiagentdashboard.agy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The shell function `agy` that the plugin gives to the shells of the IDE terminal. A test runs a real shell that sources the script,
 * with a fake `agy` that writes the arguments that it gets to a file. A shell that the machine does not have is skipped.
 */
class AgyShellFunctionTest {
    private lateinit var directory: Path
    private lateinit var binDirectory: Path
    private lateinit var arguments: Path
    private lateinit var settings: Path

    @Before
    fun setUp() {
        assumeFalse("The function is for Unix shells", System.getProperty("os.name").lowercase().startsWith("windows"))
        directory = Files.createTempDirectory("tmp_agy_function")
        binDirectory = Files.createDirectory(directory.resolve("bin"))
        arguments = directory.resolve("arguments.txt")
        settings = directory.resolve("it's here").resolve("settings.json")
    }

    @After
    fun tearDown() {
        if (::directory.isInitialized) directory.toFile().deleteRecursively()
    }

    private fun fakeAgy(exitCode: Int = 0) {
        val file = binDirectory.resolve("agy")
        Files.writeString(file, "#!/bin/sh\nprintf '%s\\n' \"\$@\" > '$arguments'\nexit $exitCode\n")
        file.toFile().setExecutable(true)
    }

    private class Shell(
        val name: String,
        val command: List<String>,
        val wrapper: (Path) -> String,
        val extension: String,
        val statusVariable: String,
    )

    private val shells =
        listOf(
            Shell("bash", listOf("bash", "--norc", "--noprofile", "-c"), AgyScripts::posixWrapper, "sh", "\$?"),
            Shell("zsh", listOf("zsh", "-f", "-c"), AgyScripts::posixWrapper, "sh", "\$?"),
            Shell("fish", listOf("fish", "--no-config", "-c"), AgyScripts::fishWrapper, "fish", "\$status"),
        )

    private fun available(shell: Shell): Boolean =
        (System.getenv("PATH") ?: "").split(':').any { Files.isExecutable(Path.of(it, shell.command.first())) }

    private data class Result(
        val out: String,
        val err: String,
        val exit: Int,
    )

    private fun run(
        shell: Shell,
        body: String,
        withSystemPath: Boolean = true,
    ): Result {
        val wrapper = directory.resolve("wrapper." + shell.extension)
        Files.writeString(wrapper, shell.wrapper(settings))
        val builder = ProcessBuilder(shell.command + "source '$wrapper'; $body").directory(directory.toFile())
        val system = System.getenv("PATH").orEmpty()
        builder.environment()["PATH"] = if (withSystemPath) "$binDirectory:$system" else "/usr/bin:/bin"
        builder.environment()["HOME"] = directory.toString()
        val process = builder.start()
        process.outputStream.close()
        val out = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        val err = process.errorStream.readAllBytes().toString(Charsets.UTF_8)
        assertTrue(process.waitFor(20, TimeUnit.SECONDS))
        return Result(out, err, process.exitValue())
    }

    private fun eachShell(check: (Shell) -> Unit) {
        val present = shells.filter(::available)
        assumeTrue("None of the shells is installed", present.isNotEmpty())
        present.forEach(check)
    }

    private fun received(): List<String> = Files.readAllLines(arguments)

    @Test
    fun theFunctionPassesTheSettingsFileAndTheArgumentsOfTheUser() =
        eachShell { shell ->
            fakeAgy()

            val result = run(shell, "agy first 'second one' --flag")

            assertEquals(shell.name, "", result.err)
            assertEquals(shell.name, listOf("--settings", settings.toString(), "first", "second one", "--flag"), received())
        }

    @Test
    fun theFunctionPassesNoArgumentsAfterTheSettings() =
        eachShell { shell ->
            fakeAgy()

            run(shell, "agy")

            assertEquals(shell.name, listOf("--settings", settings.toString()), received())
        }

    @Test
    fun theFunctionLeavesTheArgumentsUntouchedWhenTheUserGivesTheirOwnSettings() =
        eachShell { shell ->
            fakeAgy()

            run(shell, "agy --settings /mine.json hello")
            assertEquals(shell.name, listOf("--settings", "/mine.json", "hello"), received())

            run(shell, "agy hello --settings=/mine.json")
            assertEquals(shell.name, listOf("hello", "--settings=/mine.json"), received())
        }

    @Test
    fun anArgumentThatOnlyContainsTheFlagIsNotTheFlag() =
        eachShell { shell ->
            fakeAgy()

            run(shell, "agy -p 'explain --settings to me'")

            assertEquals(shell.name, listOf("--settings", settings.toString(), "-p", "explain --settings to me"), received())
        }

    @Test
    fun theFunctionKeepsTheExitStatusOfTheProgram() =
        eachShell { shell ->
            fakeAgy(exitCode = 3)

            val result = run(shell, "agy; echo status=${shell.statusVariable}")

            assertEquals(shell.name, "status=3\n", result.out)
        }

    @Test
    fun withoutAgyOnThePathNothingIsDefinedAndNothingIsPrinted() =
        eachShell { shell ->
            val result = run(shell, "type agy > /dev/null 2>&1; echo found=${shell.statusVariable}", withSystemPath = false)

            assertEquals(shell.name, "found=1\n", result.out)
            assertEquals(shell.name, "", result.err)
            assertEquals(shell.name, 0, result.exit)
        }

    @Test
    fun anAliasOfTheUserIsLeftAlone() =
        eachShell { shell ->
            // fish has no aliases apart from functions, which the next test covers.
            if (shell.name == "fish") return@eachShell
            fakeAgy()

            // A bash that is not interactive ignores aliases unless it is told to use them; a terminal shell is interactive.
            val aliasing = if (shell.name == "bash") "shopt -s expand_aliases; " else ""

            val result = runWithPrelude(shell, aliasing + "alias agy='echo mine'", "command -v agy")

            assertEquals(shell.name, "", result.err)
            assertTrue(shell.name + ": " + result.out, result.out.startsWith("alias agy"))
        }

    @Test
    fun aFunctionOfTheUserIsLeftAlone() =
        eachShell { shell ->
            fakeAgy()
            val definition = if (shell.name == "fish") "function agy; echo mine; end" else "agy() { echo mine; }"

            val result = runWithPrelude(shell, definition, "agy x")

            assertEquals(shell.name, "mine\n", result.out)
            assertEquals(shell.name, "", result.err)
        }

    @Test
    fun sourcingTheScriptTwiceDoesNotWrapTheFunctionAgain() =
        eachShell { shell ->
            fakeAgy()

            val result = run(shell, "source '${directory.resolve("wrapper." + shell.extension)}'; agy x")

            assertEquals(shell.name, "", result.err)
            assertEquals(shell.name, listOf("--settings", settings.toString(), "x"), received())
        }

    private fun runWithPrelude(
        shell: Shell,
        prelude: String,
        body: String,
    ): Result {
        val wrapper = directory.resolve("wrapper." + shell.extension)
        Files.writeString(wrapper, shell.wrapper(settings))
        val builder = ProcessBuilder(shell.command + "$prelude; source '$wrapper'; $body").directory(directory.toFile())
        builder.environment()["PATH"] = "$binDirectory:" + System.getenv("PATH").orEmpty()
        builder.environment()["HOME"] = directory.toString()
        val process = builder.start()
        process.outputStream.close()
        val out = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        val err = process.errorStream.readAllBytes().toString(Charsets.UTF_8)
        assertTrue(process.waitFor(20, TimeUnit.SECONDS))
        return Result(out, err, process.exitValue())
    }
}
