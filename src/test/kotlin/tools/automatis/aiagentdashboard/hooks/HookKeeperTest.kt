package tools.automatis.aiagentdashboard.hooks

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import tools.automatis.aiagentdashboard.agy.AgyHookInstaller
import tools.automatis.aiagentdashboard.kimi.KimiHookInstaller
import java.nio.file.Files
import java.nio.file.Path

class HookKeeperTest {
    private class Memory : HookMemory {
        var removal: HookRemoval? = null

        override fun removal() = removal

        override fun remember(removal: HookRemoval?) {
            this.removal = removal
        }
    }

    private var now = 1_000_000L
    private val memory = Memory()
    private val kimi = FakeInstaller(HookAgent.KIMI_CODE, HookStatus.ADDED)
    private val agy = FakeInstaller(HookAgent.ANTIGRAVITY, HookStatus.ADDED)

    private fun keeper(vararg installers: HookInstalling) = HookKeeper(installers.toList(), memory) { now }

    @Test
    fun anUnloadThatIsNotAnUpdateTakesTheHooksOutOfAllAgentsAndWritesDownWhichAndWhen() {
        keeper(kimi, agy).onUnload(isUpdate = false)

        assertEquals(1, kimi.removes)
        assertEquals(1, agy.removes)
        assertEquals(HookRemoval(now, setOf("kimi-code", "antigravity-cli")), memory.removal)
    }

    @Test
    fun anUnloadForAnUpdateKeepsTheHooks() {
        keeper(kimi, agy).onUnload(isUpdate = true)

        assertEquals(0, kimi.removes + agy.removes)
        assertNull(memory.removal)
    }

    @Test
    fun onlyTheHooksThatWereThereAreWrittenDown() {
        agy.status = HookStatus.NOT_ADDED
        agy.outcome = HookOutcome.Nothing

        keeper(kimi, agy).onUnload(isUpdate = false)

        assertEquals(HookRemoval(now, setOf("kimi-code")), memory.removal)
    }

    @Test
    fun withoutHooksAnUnloadStillCleansUpButWritesNothingDown() {
        kimi.status = HookStatus.NOT_ADDED
        kimi.outcome = HookOutcome.Nothing
        memory.removal = HookRemoval(5L, setOf("kimi-code"))

        keeper(kimi).onUnload(isUpdate = false)

        assertEquals(1, kimi.removes)
        assertNull(memory.removal)
    }

    @Test
    fun aRefusedRemovalOfOneAgentDoesNotStopTheOthersAndIsNotWrittenDown() {
        kimi.outcome = HookOutcome.Refused(HookRefusal.CHANGED_MEANWHILE)

        keeper(kimi, agy).onUnload(isUpdate = false)

        assertEquals(1, agy.removes)
        assertEquals(HookRemoval(now, setOf("antigravity-cli")), memory.removal)
    }

    @Test
    fun anAgentThatFailsWithAnExceptionDoesNotStopTheOthers() {
        val failing =
            object : HookInstalling by kimi {
                override fun remove(): HookOutcome = error("boom")
            }

        keeper(failing, agy).onUnload(isUpdate = false)

        assertEquals(1, agy.removes)
        assertEquals(HookRemoval(now, setOf("antigravity-cli")), memory.removal)
    }

    @Test
    fun aLoadSoonAfterTheUnloadPutsTheHooksBackThatWereTakenOut() {
        kimi.status = HookStatus.NOT_ADDED
        agy.status = HookStatus.NOT_ADDED
        memory.removal = HookRemoval(now, setOf("kimi-code"))
        now += 30_000

        keeper(kimi, agy).onLoad()

        assertEquals(1, kimi.adds)
        assertEquals(0, agy.adds)
        assertNull(memory.removal)
    }

    @Test
    fun aLoadAfterTheWindowLeavesTheHooksOut() {
        kimi.status = HookStatus.NOT_ADDED
        memory.removal = HookRemoval(now, setOf("kimi-code"))
        now += HookKeeper.WINDOW_MS + 1

        keeper(kimi).onLoad()

        assertEquals(0, kimi.adds)
        assertNull(memory.removal)
    }

    @Test
    fun aLoadAtTheEndOfTheWindowStillPutsTheHookBack() {
        kimi.status = HookStatus.NOT_ADDED
        memory.removal = HookRemoval(now, setOf("kimi-code"))
        now += HookKeeper.WINDOW_MS

        keeper(kimi).onLoad()

        assertEquals(1, kimi.adds)
    }

    @Test
    fun aClockThatWentBackLeavesTheHooksOut() {
        kimi.status = HookStatus.NOT_ADDED
        memory.removal = HookRemoval(now + 1, setOf("kimi-code"))

        keeper(kimi).onLoad()

        assertEquals(0, kimi.adds)
        assertNull(memory.removal)
    }

    @Test
    fun aLoadWithNothingWrittenDownDoesNothing() {
        kimi.status = HookStatus.NOT_ADDED

        keeper(kimi).onLoad()

        assertEquals(0, kimi.adds)
    }

    @Test
    fun aHookThatIsThereAlreadyOrCannotBeAddedIsNotTouched() {
        for (status in listOf(HookStatus.ADDED, HookStatus.NOT_INSTALLED, HookStatus.UNKNOWN)) {
            val installer = FakeInstaller(HookAgent.KIMI_CODE, status)
            memory.removal = HookRemoval(now, setOf("kimi-code"))

            keeper(installer).onLoad()

            assertEquals("$status", 0, installer.adds)
            assertNull(memory.removal)
        }
    }

    @Test
    fun theHooksAreWrittenDownOnlyOnceForAnUnloadAndLoad() {
        val keeper = keeper(kimi)

        keeper.onUnload(isUpdate = false)
        keeper.onLoad()
        keeper.onLoad()

        assertEquals(1, kimi.adds)
    }

    @Test
    fun aRemovalIsWrittenAsOneValueThatReadsBackAndAValueOfAnotherFormIsNoRemoval() {
        val removal = HookRemoval(5L, setOf("b", "a"))

        assertEquals("5:a,b", removal.encode())
        assertEquals(removal, HookRemoval.decode(removal.encode()))
        assertNull(HookRemoval.decode("x:a"))
        assertNull(HookRemoval.decode("5"))
        assertNull(HookRemoval.decode(null))
    }

    class WithFiles {
        private lateinit var root: Path
        private lateinit var kimiHome: Path
        private lateinit var geminiHome: Path
        private lateinit var program: Path

        @Before
        fun setUp() {
            assumeTrue(!System.getProperty("os.name").startsWith("Windows"))
            root = Files.createTempDirectory("tmp_hook_keeper")
            kimiHome = root.resolve(".kimi-code")
            Files.createDirectories(kimiHome)
            Files.writeString(kimiHome.resolve("config.toml"), "default_model = \"k\"\n")
            geminiHome = root.resolve(".gemini")
            program = FakeAgy.install(root.resolve("bin"), geminiHome)
        }

        @After
        fun tearDown() {
            root.toFile().deleteRecursively()
        }

        private fun installers(): List<HookInstalling> =
            listOf(KimiHookInstaller { kimiHome }, AgyHookInstaller(executable = { program }, home = { geminiHome }))

        @Test
        fun anUpdateInTwoStepsLeavesBothAgentsAsTheyWere() {
            val installers = installers()
            installers.forEach { it.add() }
            val before = Files.readString(kimiHome.resolve("config.toml"))
            val keeper = HookKeeper(installers, Memory())

            keeper.onUnload(isUpdate = false)
            assertEquals(listOf(HookStatus.NOT_ADDED, HookStatus.NOT_ADDED), installers.map { it.status() })
            keeper.onLoad()

            assertEquals(listOf(HookStatus.ADDED, HookStatus.ADDED), installers.map { it.status() })
            assertEquals(before, Files.readString(kimiHome.resolve("config.toml")))
            assertEquals(true, Files.exists(geminiHome.resolve("config/plugins/ai-agent-dashboard/hooks.json")))
        }

        @Test
        fun aDisableOrUninstallLeavesNothingInEitherAgent() {
            val installers = installers()
            installers.forEach { it.add() }

            HookKeeper(installers, Memory()).onUnload(isUpdate = false)

            assertEquals("default_model = \"k\"\n", Files.readString(kimiHome.resolve("config.toml")))
            assertEquals(false, Files.exists(kimiHome.resolve("ai-agent-dashboard")))
            assertEquals(false, Files.exists(geminiHome.resolve("config/plugins/ai-agent-dashboard")))
        }
    }
}
