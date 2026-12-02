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
    fun otherHooksOfTheFileAndDamagedBlocksAreRefusedAndTheFileStays() {
        kimiInstalled("hooks = []\n")
        assertEquals(HookOutcome.Refused(HookRefusal.OTHER_HOOKS), installer.add())
        assertEquals("hooks = []\n", Files.readString(config))

        Files.writeString(config, "${KimiConfigBlock.BEGIN}\n")
        assertEquals(HookOutcome.Refused(HookRefusal.DAMAGED_BLOCK), installer.add())
        assertEquals(HookOutcome.Refused(HookRefusal.DAMAGED_BLOCK), installer.remove())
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
}
