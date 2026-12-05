package tools.automatis.aiagentdashboard.agy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import tools.automatis.aiagentdashboard.hooks.FakeAgy
import tools.automatis.aiagentdashboard.hooks.HookOutcome
import tools.automatis.aiagentdashboard.hooks.HookRefusal
import tools.automatis.aiagentdashboard.hooks.HookStatus
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class AgyHookInstallerTest {
    private lateinit var root: Path
    private lateinit var bin: Path
    private lateinit var geminiHome: Path
    private lateinit var program: Path

    private val plugin get() = geminiHome.resolve("config/plugins/ai-agent-dashboard")

    @Before
    fun setUp() {
        assumeTrue(!System.getProperty("os.name").startsWith("Windows"))
        root = Files.createTempDirectory("tmp_agy_installer")
        bin = root.resolve("bin")
        geminiHome = root.resolve(".gemini")
        program = FakeAgy.install(bin, geminiHome)
    }

    @After
    fun tearDown() {
        root.toFile().deleteRecursively()
    }

    private fun installer(
        executable: Path? = program,
        run: (List<String>) -> Int? = tools.automatis.aiagentdashboard.agy.AgyCommand::run,
    ) = AgyHookInstaller(executable = { executable }, home = { geminiHome }, run = run)

    @Test
    fun withoutAProgramAgyIsNotInstalledAndNothingIsEverDone() {
        val installer = installer(executable = null)

        assertEquals(HookStatus.NOT_INSTALLED, installer.status())
        assertEquals(HookOutcome.NotInstalled, installer.add())
        assertEquals(HookOutcome.NotInstalled, installer.remove())
        assertFalse(Files.exists(geminiHome))
        assertEquals(emptyList<String>(), FakeAgy.calls(bin))
    }

    @Test
    fun withoutAHomeThePluginIsUnknown() {
        val installer = AgyHookInstaller(executable = { program }, home = { null })

        assertEquals(HookStatus.UNKNOWN, installer.status())
        assertEquals(HookOutcome.Refused(HookRefusal.IO_ERROR), installer.add())
        assertEquals(HookOutcome.Nothing, installer.remove())
    }

    @Test
    fun addInstallsThePluginWithTheCommandOfAntigravityAndStatusSaysAdded() {
        val installer = installer()
        assertEquals(HookStatus.NOT_ADDED, installer.status())

        assertEquals(HookOutcome.Done, installer.add())

        assertEquals(HookStatus.ADDED, installer.status())
        val calls = FakeAgy.calls(bin)
        assertEquals(1, calls.size)
        assertTrue(calls.single().startsWith("plugin install "))
        for ((name, text) in AgyHookPlugin.files) assertEquals(name, text, Files.readString(plugin.resolve(name)))
    }

    @Test
    fun theDirectoryThatIsInstalledFromIsDeletedAgain() {
        val directories = mutableListOf<Path>()
        val installer =
            installer(run = { command ->
                directories.add(Path.of(command.last()))
                AgyCommand.run(command)
            })

        installer.add()

        assertEquals(1, directories.size)
        assertFalse(Files.exists(directories.single()))
    }

    @Test
    fun addTwiceInstallsOnce() {
        val installer = installer()
        installer.add()

        assertEquals(HookOutcome.Nothing, installer.add())

        assertEquals(1, FakeAgy.calls(bin).size)
    }

    @Test
    fun aPluginThatIsOutOfDateIsInstalledAgain() {
        val installer = installer()
        installer.add()
        Files.writeString(plugin.resolve("scripts/state-hook.sh"), "#!/bin/sh\nold\n")

        assertEquals(HookStatus.ADDED, installer.status())
        assertEquals(HookOutcome.Done, installer.add())

        assertEquals(AgyHookScript.text, Files.readString(plugin.resolve("scripts/state-hook.sh")))
        assertEquals(2, FakeAgy.calls(bin).size)
    }

    @Test
    fun removeUninstallsThePluginWithTheCommandOfAntigravity() {
        val installer = installer()
        installer.add()

        assertEquals(HookOutcome.Done, installer.remove())

        assertEquals(HookStatus.NOT_ADDED, installer.status())
        assertFalse(Files.exists(plugin))
        assertEquals("plugin uninstall ai-agent-dashboard", FakeAgy.calls(bin).last())
    }

    @Test
    fun removeWithoutThePluginRunsNothing() {
        val installer = installer()

        assertEquals(HookOutcome.Nothing, installer.remove())

        assertEquals(emptyList<String>(), FakeAgy.calls(bin))
    }

    @Test
    fun aPluginOfTheUserWithTheSameNameIsNeverReplacedOrRemoved() {
        Files.createDirectories(plugin)
        Files.writeString(plugin.resolve("plugin.json"), "{\"name\":\"ai-agent-dashboard\",\"description\":\"mine\"}")
        val installer = installer()

        assertEquals(HookStatus.UNKNOWN, installer.status())
        assertEquals(HookOutcome.Refused(HookRefusal.NAME_TAKEN), installer.add())
        assertEquals(HookOutcome.Refused(HookRefusal.NAME_TAKEN), installer.remove())

        assertEquals(emptyList<String>(), FakeAgy.calls(bin))
        assertTrue(Files.readString(plugin.resolve("plugin.json")).contains("mine"))
    }

    @Test
    fun aCommandThatFailsOrDoesNotEndIsRefused() {
        assertEquals(HookOutcome.Refused(HookRefusal.COMMAND_FAILED), installer(run = { 1 }).add())
        assertEquals(HookOutcome.Refused(HookRefusal.COMMAND_FAILED), installer(run = { null }).add())
        assertEquals(HookStatus.NOT_ADDED, installer().status())

        val installer = installer()
        installer.add()
        assertEquals(HookOutcome.Refused(HookRefusal.COMMAND_FAILED), installer(run = { null }).remove())
        assertEquals(HookStatus.ADDED, installer.status())
    }

    @Test
    fun aCommandThatSucceedsButLeavesNoPluginIsRefused() {
        assertEquals(HookOutcome.Refused(HookRefusal.COMMAND_FAILED), installer(run = { 0 }).add())
    }

    @Test
    fun theProgramIsFoundOnThePathAndInTheUsualPlacesAndNotWhenItIsNotExecutable() {
        val home = root.resolve("home")
        val local = Files.createDirectories(home.resolve(".local/bin"))
        val other = Files.createDirectories(root.resolve("other"))
        assertNull(AgyExecutable.find(listOf(other.toString()), home.toString()))

        Files.writeString(local.resolve("agy"), "#!/bin/sh\n")
        assertNull("a file that is not executable is no program", AgyExecutable.find(listOf(other.toString()), home.toString()))
        local.resolve("agy").toFile().setExecutable(true)
        assertEquals(local.resolve("agy"), AgyExecutable.find(listOf(other.toString()), home.toString()))

        Files.copy(program, other.resolve("agy"))
        other.resolve("agy").toFile().setExecutable(true)
        assertEquals("the path comes first", other.resolve("agy"), AgyExecutable.find(listOf("", other.toString()), home.toString()))
    }

    @Test
    fun aChosenPathThatIsGoneDoesNotHideTheAgyThatTheSearchFindsSoItsHookCanBeRemoved() {
        val found = root.resolve("found-agy")

        assertEquals(found, AgyExecutable.resolve("/gone/agy", { null }, { found }))
        assertEquals(
            "a usable choice stands before the search",
            program,
            AgyExecutable.resolve(program.toString(), { Path.of(it) }, { found }),
        )
        assertEquals("no choice: the search", found, AgyExecutable.resolve(null, { null }, { found }))
        assertNull("nothing chosen and nothing found", AgyExecutable.resolve("/gone/agy", { null }, { null }))
    }

    @Test
    fun theHookScriptIsInstalledWithTheCommandsOfTheDocumentation() {
        val hooks = AgyHookPlugin.files.getValue("hooks.json")

        assertTrue(hooks.contains("\"matcher\":\"^ask_question\$\""))
        assertEquals(2, Regex("\"matcher\"").findAll(hooks).count())
        assertTrue(hooks.contains("\"command\":\"/bin/sh ./scripts/state-hook.sh pre\""))
        assertTrue(hooks.contains("\"command\":\"/bin/sh ./scripts/state-hook.sh post\""))
        assertFalse("no other event is hooked", Regex("SessionStart|PreInvocation|PostInvocation").containsMatchIn(hooks))
    }

    @Test
    fun theStopHookHasNoMatcherAndItsHandlerStandsDirectlyUnderTheEvent() {
        val hooks = AgyHookPlugin.files.getValue("hooks.json")

        assertTrue(
            hooks.contains(
                "\"Stop\":[{\"type\":\"command\",\"command\":\"/bin/sh ./scripts/state-hook.sh stop\",\"timeout\":5}]",
            ),
        )
        assertEquals("the matchers are those of the question tool", 2, Regex("\"matcher\"").findAll(hooks).count())
        assertEquals(1, Regex("\"Stop\"").findAll(hooks).count())
    }

    // The real program, when this machine has one, under a home directory that is a throwaway: the files of the plugin are valid for it, it installs
    // them where this class looks, and it removes them. It never sees the real home of the person who runs the test.
    @Test
    fun theRealAntigravityAcceptsInstallsAndRemovesThePluginInAThrowawayHome() {
        val real = System.getProperty("user.home")?.let { Path.of(it, ".local/bin/agy") }?.takeIf { Files.isExecutable(it) }
        assumeTrue("no agy on this machine", real != null)
        val throwaway = Files.createDirectories(root.resolve("throwaway"))
        val home = throwaway.resolve(".gemini")
        val inThrowawayHome: (List<String>) -> Int? = { command ->
            val builder = ProcessBuilder(command).redirectErrorStream(true)
            builder.environment()["HOME"] = throwaway.toString()
            val process = builder.start()
            process.inputStream.readBytes()
            if (process.waitFor(60, TimeUnit.SECONDS)) process.exitValue() else null
        }
        val installer = AgyHookInstaller(executable = { real }, home = { home }, run = inThrowawayHome)
        val staged = Files.createDirectories(root.resolve("staged"))
        for ((name, text) in AgyHookPlugin.files) {
            Files.createDirectories(staged.resolve(name).parent)
            Files.writeString(staged.resolve(name), text)
        }
        assertEquals("validation", 0, inThrowawayHome(listOf(real.toString(), "plugin", "validate", staged.toString())))

        assertEquals(HookOutcome.Done, installer.add())
        assertEquals(HookStatus.ADDED, installer.status())
        assertEquals(HookOutcome.Nothing, installer.add())
        assertNotNull(Files.readString(home.resolve("config/plugins/ai-agent-dashboard/hooks.json")))
        assertEquals(HookOutcome.Done, installer.remove())
        assertEquals(HookStatus.NOT_ADDED, installer.status())
    }

    private fun numbered(format: Int) = AgyHookScript.text.replace(Regex("(?m)^# hook-format: \\d+$"), "# hook-format: $format")

    @Test
    fun filesOfANewerFormatAreNeverReplacedByAnOlderPlugin() {
        val installer = installer()
        installer.add()
        val newer = numbered(AgyHookPlugin.FORMAT + 1) + "# a feature of the newer plugin\n"
        Files.writeString(plugin.resolve("scripts/state-hook.sh"), newer)
        val calls = FakeAgy.calls(bin).size

        assertEquals(HookStatus.ADDED, installer.status())
        assertFalse(installer.isOutdated())
        assertEquals(HookOutcome.Nothing, installer.add())

        assertEquals(newer, Files.readString(plugin.resolve("scripts/state-hook.sh")))
        assertEquals(calls, FakeAgy.calls(bin).size)
    }

    @Test
    fun filesWithoutANumberOrWithALowerOneAreOutdatedAndInstalledAgain() {
        val installer = installer()
        installer.add()
        assertFalse(installer.isOutdated())

        for (old in listOf(
            AgyHookScript.text
                .lines()
                .filterNot { it.startsWith("# hook-format:") }
                .joinToString("\n"),
            numbered(1),
        )) {
            Files.writeString(plugin.resolve("scripts/state-hook.sh"), old)
            assertTrue(installer.isOutdated())
            assertEquals(HookOutcome.Done, installer.add())
            assertFalse(installer.isOutdated())
            assertEquals(AgyHookScript.text, Files.readString(plugin.resolve("scripts/state-hook.sh")))
        }
    }

    @Test
    fun currentFilesAreNotOutdatedAndAreNotWrittenAgain() {
        val installer = installer()
        installer.add()
        val calls = FakeAgy.calls(bin).size

        repeat(3) {
            assertFalse(installer.isOutdated())
            assertEquals(HookOutcome.Nothing, installer.add())
        }

        assertEquals(calls, FakeAgy.calls(bin).size)
    }

    @Test
    fun nothingIsOutdatedWhenThePluginIsNotInstalledNotOursOrAgyIsAbsent() {
        assertFalse(installer().isOutdated())
        assertFalse(installer(executable = null).isOutdated())
        Files.createDirectories(plugin.resolve("scripts"))
        Files.writeString(plugin.resolve("plugin.json"), "{\"name\":\"ai-agent-dashboard\"}")
        Files.writeString(plugin.resolve("scripts/state-hook.sh"), "#!/bin/sh\n")
        assertFalse(installer().isOutdated())
    }

    @Test
    fun anOlderAndANewerPluginSharingTheHomeEndWithTheNewerFilesAndWriteOnlyOnce() {
        val newer = installer()
        newer.add()
        // The older plugin, at its start, writes its own files over ours: they have no number.
        Files.writeString(plugin.resolve("scripts/state-hook.sh"), "#!/bin/sh\n# the files of the older plugin\n")
        val before = FakeAgy.calls(bin).size

        repeat(4) {
            if (newer.isOutdated()) newer.add()
        }

        assertEquals(AgyHookScript.text, Files.readString(plugin.resolve("scripts/state-hook.sh")))
        assertEquals(before + 1, FakeAgy.calls(bin).size)
    }
}
