package tools.automatis.aiagentdashboard.kimi

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import tools.automatis.aiagentdashboard.hooks.HookOutcome
import tools.automatis.aiagentdashboard.hooks.HookRefusal
import tools.automatis.aiagentdashboard.hooks.HookStatus
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

class KimiHookInstallerTest {
    private lateinit var root: Path
    private lateinit var home: Path
    private lateinit var installer: KimiHookInstaller

    private val config get() = home.resolve("config.toml")
    private val script get() = home.resolve("ai-agent-dashboard").resolve("state-hook.sh")

    @Before
    fun setUp() {
        assumeTrue(!System.getProperty("os.name").startsWith("Windows"))
        root = Files.createTempDirectory("tmp_kimi_installer")
        home = root.resolve(".kimi-code")
        installer = KimiHookInstaller { home }
    }

    @After
    fun tearDown() {
        root.toFile().deleteRecursively()
    }

    private fun kimiInstalled(configText: String? = "default_model = \"k\"\n") {
        Files.createDirectories(home)
        if (configText != null) Files.writeString(config, configText)
    }

    private fun files() =
        Files.walk(root).use { stream ->
            stream
                .filter {
                    Files.isRegularFile(it)
                }.map { root.relativize(it).toString() }
                .sorted()
                .toList()
        }

    @Test
    fun withoutKimiNothingIsCreated() {
        assertEquals(HookStatus.NOT_INSTALLED, installer.status())
        assertEquals(HookOutcome.NotInstalled, installer.add())
        assertEquals(HookOutcome.NotInstalled, installer.remove())

        assertFalse(Files.exists(home))
    }

    @Test
    fun addWritesTheScriptAndTheBlockAndKeepsTheOwnEntries() {
        val own = "default_model = \"k\"\n\n[[hooks]]\nevent = \"Notification\"\ncommand = \"say done\"\n"
        kimiInstalled(own)

        assertEquals(HookStatus.NOT_ADDED, installer.status())
        assertEquals(HookOutcome.Done, installer.add())

        assertEquals(HookStatus.ADDED, installer.status())
        val text = Files.readString(config)
        assertTrue(text.startsWith(own))
        assertTrue(text.contains("exec /bin/sh '${script.toAbsolutePath()}'"))
        assertEquals(KimiHookScript.text, Files.readString(script))
        assertEquals(listOf(".kimi-code/ai-agent-dashboard/state-hook.sh", ".kimi-code/config.toml"), files())
    }

    @Test
    fun addCreatesTheConfigFileWhenOnlyTheDirectoryExists() {
        kimiInstalled(null)

        assertEquals(HookOutcome.Done, installer.add())

        assertTrue(KimiConfigBlock.isPresent(Files.readString(config)))
    }

    @Test
    fun addTwiceDoesNotChangeTheFile() {
        kimiInstalled()
        installer.add()
        val once = Files.readString(config)

        assertEquals(HookOutcome.Nothing, installer.add())

        assertEquals(once, Files.readString(config))
    }

    @Test
    fun addAlsoGivesBackAScriptThatWasDeleted() {
        kimiInstalled()
        installer.add()
        Files.delete(script)

        assertEquals(HookOutcome.Done, installer.add())

        assertTrue(Files.exists(script))
    }

    @Test
    fun removeOfAFileThatIsNotTextLeavesTheScriptSoThatTheHookKeepsWorking() {
        kimiInstalled()
        installer.add()
        Files.write(config, byteArrayOf(0x61, 0xff.toByte(), 0x0a))

        assertEquals(HookOutcome.Refused(HookRefusal.NOT_TEXT), installer.remove())

        assertTrue(Files.exists(script))
        assertEquals(HookStatus.UNKNOWN, installer.status())
    }

    @Test
    fun removeDeletesTheBlockAndTheScriptAndGivesBackTheFile() {
        val own = "default_model = \"k\"\n[[hooks]]\nevent = \"Stop\"\ncommand = \"x\"\n"
        kimiInstalled(own)
        installer.add()

        assertEquals(HookOutcome.Done, installer.remove())

        assertEquals(own, Files.readString(config))
        assertEquals(listOf(".kimi-code/config.toml"), files())
        assertFalse(Files.exists(script.parent))
        assertEquals(HookStatus.NOT_ADDED, installer.status())
    }

    @Test
    fun removeKeepsTheDirectoryThatHoldsOtherFiles() {
        kimiInstalled()
        installer.add()
        Files.writeString(script.parent.resolve("mine.txt"), "x")

        installer.remove()

        assertTrue(Files.exists(script.parent.resolve("mine.txt")))
        assertFalse(Files.exists(script))
    }

    @Test
    fun removeWithoutABlockSucceedsQuietly() {
        kimiInstalled()

        assertEquals(HookOutcome.Nothing, installer.remove())
    }

    @Test
    fun aBlockThatTheUserRemovedByHandLeavesAnInertScriptThatRemoveCleans() {
        kimiInstalled("a = 1\n")
        installer.add()
        Files.writeString(config, "a = 1\n")

        assertEquals(HookStatus.NOT_ADDED, installer.status())
        installer.remove()

        assertFalse(Files.exists(script))
    }

    @Test
    fun aFileThatIsNotUtf8IsNotTouched() {
        kimiInstalled(null)
        val bytes = byteArrayOf(0x61, 0x3d, 0xff.toByte(), 0x0a)
        Files.write(config, bytes)

        assertEquals(HookOutcome.Refused(HookRefusal.NOT_TEXT), installer.add())

        assertTrue(bytes.contentEquals(Files.readAllBytes(config)))
        assertFalse(Files.exists(script))
    }

    @Test
    fun otherHooksOfTheFileAndAFileThatIsNotTomlAreRefusedAndTheFileStays() {
        kimiInstalled("hooks = []\n")
        assertEquals(HookOutcome.Refused(HookRefusal.OTHER_HOOKS), installer.add())
        assertEquals("hooks = []\n", Files.readString(config))

        Files.writeString(config, "a = \"open\n")
        assertEquals(HookStatus.UNKNOWN, installer.status())
        assertEquals(HookOutcome.Refused(HookRefusal.UNREADABLE), installer.add())
        assertEquals(HookOutcome.Refused(HookRefusal.UNREADABLE), installer.remove())
        assertEquals("a = \"open\n", Files.readString(config))
        assertFalse(Files.exists(script))
    }

    @Test
    fun aReadOnlyFileIsNotChanged() {
        kimiInstalled()
        Files.setPosixFilePermissions(config, PosixFilePermissions.fromString("r--------"))
        assumeTrue(!Files.isWritable(config))

        assertEquals(HookOutcome.Refused(HookRefusal.READ_ONLY), installer.add())

        assertEquals("default_model = \"k\"\n", Files.readString(config))
        assertFalse(Files.exists(script))
    }

    @Test
    fun theModeOfTheFileIsKept() {
        kimiInstalled()
        Files.setPosixFilePermissions(config, PosixFilePermissions.fromString("rw-------"))

        installer.add()

        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(config)))
    }

    @Test
    fun aSymbolicLinkToTheFileKeepsBeingALinkAndTheTargetIsEdited() {
        kimiInstalled(null)
        val target = root.resolve("dotfiles").resolve("kimi.toml")
        Files.createDirectories(target.parent)
        Files.writeString(target, "a = 1\n")
        Files.createSymbolicLink(config, target)

        installer.add()

        assertTrue(Files.isSymbolicLink(config))
        assertTrue(KimiConfigBlock.isPresent(Files.readString(target)))
    }

    @Test
    fun noTemporaryFileIsLeftBehind() {
        kimiInstalled()
        installer.add()
        installer.remove()
        installer.add()

        assertEquals(listOf(".kimi-code/ai-agent-dashboard/state-hook.sh", ".kimi-code/config.toml"), files())
    }

    @Test
    fun theHomeOfKimiThatIsAFileIsNoKimi() {
        Files.writeString(root.resolve(".kimi-code"), "x")

        assertEquals(HookStatus.NOT_INSTALLED, installer.status())
    }

    @Test
    fun noHomeAtAllIsNoKimi() {
        assertEquals(HookStatus.NOT_INSTALLED, KimiHookInstaller { null }.status())
    }

    // The copy that a program that rewrote the file left without its comments, and the copy that the plugin added after it.
    private fun twiceHeld(): String {
        val own = "default_model = \"k\"\n\n[[hooks]]\nevent = \"Notification\"\ncommand = \"say done\"\n"
        val block = KimiConfigBlock.block(script.toAbsolutePath().toString(), "\n")
        val bare = block.lines().filter { !it.startsWith("#") }.joinToString("\n")
        return own + "\n" + bare + "[providers]\nx = 1\n\n" + block
    }

    @Test
    fun aFileThatHoldsTheHooksTwiceIsRepairedByTheNextAddAndKeepsEverythingElse() {
        kimiInstalled(twiceHeld())

        assertEquals(HookStatus.ADDED, installer.status())
        assertEquals(HookOutcome.Done, installer.add())

        val text = Files.readString(config)
        assertEquals(KimiEvent.entries.size, Regex("state-hook\\.sh").findAll(text).count())
        assertTrue(
            text.startsWith(
                "default_model = \"k\"\n\n[[hooks]]\nevent = \"Notification\"\ncommand = \"say done\"\n\n[providers]\nx = 1\n\n# BEGIN",
            ),
        )
        assertEquals(HookOutcome.Nothing, installer.add())
    }

    @Test
    fun aFileThatHoldsTheHooksTwiceLosesBothCopiesOnTheRemove() {
        kimiInstalled(twiceHeld())

        assertEquals(HookOutcome.Done, installer.remove())

        assertEquals(
            "default_model = \"k\"\n\n[[hooks]]\nevent = \"Notification\"\ncommand = \"say done\"\n\n[providers]\nx = 1\n",
            Files.readString(config),
        )
        assertEquals(HookStatus.NOT_ADDED, installer.status())
    }

    @Test
    fun aFileThatIsRightAlreadyIsNotWrittenEvenWhenItIsReadOnlyOrHasNoComments() {
        kimiInstalled()
        installer.add()
        val bare =
            Files
                .readString(config)
                .lines()
                .filter { !it.startsWith("#") }
                .joinToString("\n")
        Files.writeString(config, bare)
        val old =
            java.nio.file.attribute.FileTime
                .fromMillis(1_000_000_000_000L)
        Files.setLastModifiedTime(config, old)
        Files.setPosixFilePermissions(config, PosixFilePermissions.fromString("r--------"))

        assertEquals(HookOutcome.Nothing, installer.add())

        assertEquals(old, Files.getLastModifiedTime(config))
        assertEquals(bare, Files.readString(config))
    }

    private fun withFormat(
        text: String,
        format: Int?,
    ): String {
        val without = text.lines().filterNot { it.startsWith("# hook-format:") }
        return if (format ==
            null
        ) {
            without.joinToString("\n")
        } else {
            (listOf(without.first(), "# hook-format: $format") + without.drop(1)).joinToString("\n")
        }
    }

    @Test
    fun filesOfANewerFormatAreNeverReplacedByAnOlderPlugin() {
        kimiInstalled()
        installer.add()
        val newerScript = withFormat(KimiHookScript.text, KimiHookScript.FORMAT + 1) + "# a feature of the newer plugin\n"
        Files.writeString(script, newerScript)
        // A list of events that the newer plugin wrote: ours without one of the entries.
        val newerConfig =
            Files
                .readString(
                    config,
                ).replaceFirst(
                    Regex("\\[\\[hooks\\]\\]\\nevent = \"[A-Za-z]+\"\\n(matcher = [^\\n]*\\n)?command = [^\\n]*\\ntimeout = 5\\n\\n"),
                    "",
                )
        Files.writeString(config, newerConfig)

        assertEquals(HookStatus.ADDED, installer.status())
        assertFalse(installer.isOutdated())
        assertEquals(HookOutcome.Nothing, installer.add())

        assertEquals(newerScript, Files.readString(script))
        assertEquals(newerConfig, Files.readString(config))
    }

    @Test
    fun filesWithoutANumberOrWithALowerOneAreOutdatedAndWrittenAgain() {
        kimiInstalled()
        installer.add()
        val current = Files.readString(config)
        assertFalse(installer.isOutdated())

        for (old in listOf(withFormat(KimiHookScript.text, null), withFormat(KimiHookScript.text, 1))) {
            Files.writeString(script, old)
            assertTrue(installer.isOutdated())
            assertEquals(HookOutcome.Done, installer.add())
            assertFalse(installer.isOutdated())
            assertEquals(KimiHookScript.text, Files.readString(script))
            assertEquals(current, Files.readString(config))
        }
    }

    @Test
    fun anOlderBlockWithFewerEventsIsBroughtUpWithTheScript() {
        kimiInstalled()
        installer.add()
        val current = Files.readString(config)
        val older =
            current.replaceFirst(
                Regex("\\[\\[hooks\\]\\]\\nevent = \"[A-Za-z]+\"\\n(matcher = [^\\n]*\\n)?command = [^\\n]*\\ntimeout = 5\\n\\n"),
                "",
            )
        Files.writeString(config, older)
        Files.writeString(script, withFormat(KimiHookScript.text, null))

        assertTrue(installer.isOutdated())
        assertEquals(HookOutcome.Done, installer.add())

        assertEquals(current, Files.readString(config))
        assertEquals(KimiHookScript.text, Files.readString(script))
    }

    @Test
    fun currentFilesAreNotOutdatedAndAreNotWrittenAgain() {
        kimiInstalled()
        installer.add()
        val written = files().map { it to Files.getLastModifiedTime(root.resolve(it)) }

        repeat(3) {
            assertFalse(installer.isOutdated())
            assertEquals(HookOutcome.Nothing, installer.add())
        }

        assertEquals(written, files().map { it to Files.getLastModifiedTime(root.resolve(it)) })
    }

    @Test
    fun nothingIsOutdatedWhenKimiIsNotInstalled() {
        assertFalse(installer.isOutdated())
        assertFalse(Files.exists(home))
    }
}
