package tools.automatis.aiagentdashboard.hooks

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.kimi.KimiHookInstaller
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.nio.file.Files

class HookOfferTest {
    private val kimiHarness = Harness("kimi-code", "Kimi Code")
    private val agyHarness = Harness("antigravity-cli", "Antigravity")
    private val codex = Harness("codex", "Codex")
    private val alerts = RecordingAlerts()
    private val consent = MemoryConsent()
    private val kimi = FakeInstaller(HookAgent.KIMI_CODE)
    private val agy = FakeInstaller(HookAgent.ANTIGRAVITY)
    private val projects = MutableStateFlow<List<ProjectEntry>>(emptyList())
    private val commands = HookCommands(alerts, consent)

    private fun offer(vararg installers: HookInstalling) = HookOffer(projects, installers.toList(), alerts, consent, commands)

    private val offer = offer(kimi, agy)

    private fun snapshot(vararg harnesses: Harness?): List<ProjectEntry> =
        listOf(
            ProjectEntry(
                "p",
                "Project",
                "/p",
                harnesses.mapIndexed { index, harness ->
                    TerminalEntry(
                        "t$index",
                        "tab",
                        TerminalState.RUNNING,
                        harness,
                        if (harness ==
                            null
                        ) {
                            AgentState.NONE
                        } else {
                            AgentState.IDLE
                        },
                    )
                },
            ),
        )

    private fun HookOffer.see(vararg harnesses: Harness?) = evaluate(snapshot(*harnesses))

    @Test
    fun oneQuestionNamesTheInstalledAgentsThatLackTheHookWhenOneOfThemRuns() {
        offer.see(kimiHarness)

        assertEquals(listOf("offer:kimi-code+antigravity-cli"), alerts.events)
        assertEquals(listOf(HookAgent.KIMI_CODE, HookAgent.ANTIGRAVITY), alerts.offered)
    }

    @Test
    fun anAgentThatIsNotInstalledIsNotNamedAndIsNeverTouched() {
        agy.status = HookStatus.NOT_INSTALLED

        offer.see(kimiHarness)

        assertEquals(listOf("offer:kimi-code"), alerts.events)
        alerts.onAdd()
        assertEquals(0, agy.adds)
    }

    @Test
    fun anAgentThatHasItsHookIsNotNamed() {
        kimi.status = HookStatus.ADDED

        offer.see(agyHarness)

        assertEquals(listOf("offer:antigravity-cli"), alerts.events)
    }

    @Test
    fun noQuestionWhenNoAgentIsInstalledOrAllHaveTheirHook() {
        kimi.status = HookStatus.NOT_INSTALLED
        agy.status = HookStatus.NOT_INSTALLED
        offer.see(kimiHarness)
        kimi.status = HookStatus.ADDED
        agy.status = HookStatus.ADDED
        offer(kimi, agy).see(kimiHarness)

        assertEquals(emptyList<String>(), alerts.events)
    }

    @Test
    fun noQuestionWhenTheStatusOfAnAgentIsUnknown() {
        kimi.status = HookStatus.UNKNOWN
        agy.status = HookStatus.UNKNOWN

        offer.see(kimiHarness, agyHarness)

        assertEquals(emptyList<String>(), alerts.events)
    }

    @Test
    fun noQuestionForAnotherAgentOrNoAgent() {
        offer.see(codex, null)

        assertEquals(emptyList<String>(), alerts.events)
    }

    @Test
    fun noQuestionWhenTheUserSaidDontAskAgain() {
        consent.declined = true

        offer.see(kimiHarness)

        assertEquals(emptyList<String>(), alerts.events)
    }

    @Test
    fun theQuestionIsMadeOncePerRunAndNotOnEverySnapshot() {
        offer.see(kimiHarness)
        offer.see(kimiHarness, codex)
        offer.see(codex)
        offer.see(agyHarness)

        assertEquals(listOf("offer:kimi-code+antigravity-cli"), alerts.events)
    }

    @Test
    fun addHookAddsToAllNamedAgentsRemembersTheAgreementAndTellsOnce() {
        offer.see(kimiHarness)

        alerts.onAdd()

        assertEquals(1, kimi.adds)
        assertEquals(1, agy.adds)
        assertEquals(listOf("offer:kimi-code+antigravity-cli", "added:kimi-code+antigravity-cli"), alerts.events)
        assertTrue(consent.agreed)
        assertFalse(consent.declined)
    }

    @Test
    fun anAddThatOneAgentRefusesTellsWhyAndStillAddsTheOther() {
        agy.outcome = HookOutcome.Refused(HookRefusal.COMMAND_FAILED)
        offer.see(kimiHarness)

        alerts.onAdd()

        assertEquals(listOf("offer:kimi-code+antigravity-cli", "refused:antigravity-cli:COMMAND_FAILED", "added:kimi-code"), alerts.events)
    }

    @Test
    fun dontAskAgainIsRememberedAndAddsNothing() {
        offer.see(kimiHarness)

        alerts.onNever()

        assertTrue(consent.declined)
        assertFalse(consent.agreed)
        assertEquals(0, kimi.adds + agy.adds)
        assertEquals(listOf("offer:kimi-code+antigravity-cli"), alerts.events)
    }

    @Test
    fun aHookThatTheUserRemovedIsNotOfferedAgain() {
        consent.removed += "antigravity-cli"

        offer.see(kimiHarness)

        assertEquals(listOf("offer:kimi-code"), alerts.events)
        alerts.onAdd()
        assertEquals(0, agy.adds)
    }

    @Test
    fun noQuestionWhenTheOnlyAgentThatLacksTheHookWasRemovedByTheUser() {
        kimi.status = HookStatus.ADDED
        consent.removed += "antigravity-cli"

        offer.see(agyHarness)

        assertEquals(emptyList<String>(), alerts.events)
    }

    @Test
    fun afterTheAgreementAnAgentThatAppearsLaterGetsItsHookWithoutAQuestion() {
        consent.agreed = true
        kimi.status = HookStatus.ADDED
        agy.status = HookStatus.NOT_INSTALLED
        offer.see(kimiHarness)
        agy.status = HookStatus.NOT_ADDED

        offer.see(codex)
        offer.see(agyHarness)

        assertEquals(listOf("added:antigravity-cli"), alerts.events)
        assertEquals(1, agy.adds)
        assertEquals(0, kimi.adds)
    }

    @Test
    fun afterTheAgreementAHookThatTheUserRemovedStaysRemoved() {
        consent.agreed = true
        consent.removed += "antigravity-cli"

        offer.see(agyHarness)

        assertEquals(0, agy.adds)
        assertEquals(listOf("added:kimi-code"), alerts.events)
    }

    @Test
    fun afterTheAgreementANotInstalledAgentIsNeverTouched() {
        consent.agreed = true
        agy.status = HookStatus.NOT_INSTALLED

        offer.see(agyHarness)

        assertEquals(0, agy.adds)
    }

    @Test
    fun afterTheAgreementTheUserIsNotAskedEvenWhenTheyChoseNeverBefore() {
        consent.agreed = true
        consent.declined = true

        offer.see(kimiHarness)

        assertFalse(alerts.events.any { it.startsWith("offer") })
        assertEquals(1, kimi.adds)
    }

    @Test
    fun theCommandsOfTheSettingsPageAddAndRemoveAndRememberWhatTheUserWants() {
        commands.addAsked(listOf(kimi))
        commands.remove(kimi)

        assertEquals(listOf("added:kimi-code", "removed:kimi-code"), alerts.events)
        assertTrue(consent.isRemovedByUser("kimi-code"))

        commands.addAsked(listOf(kimi))

        assertFalse(consent.isRemovedByUser("kimi-code"))
    }

    @Test
    fun notInstalledTellsNothingFromTheCommandsButTheReason() {
        kimi.outcome = HookOutcome.NotInstalled

        commands.addAsked(listOf(kimi))

        assertEquals(listOf("refused:kimi-code:NOT_INSTALLED"), alerts.events)
    }

    @Test
    fun anAddThatFindsTheHookAlreadyThereTellsItIsAdded() {
        kimi.outcome = HookOutcome.Nothing

        commands.add(listOf(kimi))

        assertEquals(listOf("added:kimi-code"), alerts.events)
    }

    @Test
    fun aHookThatIsAddedIsBroughtUpToDateAndOneThatIsNotIsLeftAlone() {
        kimi.status = HookStatus.ADDED
        agy.status = HookStatus.NOT_ADDED

        offer.keepCurrent()

        assertEquals(1, kimi.adds)
        assertEquals(0, agy.adds)
        assertEquals(emptyList<String>(), alerts.events)
    }

    @Test
    fun theStartRepairsAKimiFileThatHoldsTheHooksTwiceWithoutAWord() {
        val root = Files.createTempDirectory("tmp_offer_twice")
        try {
            val home = root.resolve(".kimi-code")
            Files.createDirectories(home)
            val config = home.resolve("config.toml")
            Files.writeString(config, "a = 1\n")
            val installer = KimiHookInstaller { home }
            installer.add()
            val block = Files.readString(config).removePrefix("a = 1\n\n")
            val withoutComments = block.lines().filter { !it.startsWith("#") }.joinToString("\n")
            Files.writeString(config, "a = 1\n\n" + withoutComments + block)
            val hooks = { Regex("state-hook\\.sh").findAll(Files.readString(config)).count() }
            assertEquals(24, hooks())

            offer(installer).keepCurrent()

            assertEquals(12, hooks())
            assertEquals("a = 1\n\n" + block, Files.readString(config))
            assertEquals(emptyList<String>(), alerts.events)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun theNamesAreReadAsAPhrase() {
        assertEquals("", joinNames(emptyList()))
        assertEquals("Kimi Code", joinNames(listOf("Kimi Code")))
        assertEquals("Kimi Code and Antigravity", joinNames(listOf("Kimi Code", "Antigravity")))
        assertEquals("A, B and C", joinNames(listOf("A", "B", "C")))
    }
}
