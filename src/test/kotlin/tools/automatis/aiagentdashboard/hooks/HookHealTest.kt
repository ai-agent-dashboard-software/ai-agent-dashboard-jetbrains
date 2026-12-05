package tools.automatis.aiagentdashboard.hooks

import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState

/** A hook that goes while its agent runs (another IDE unloaded the plugin and took it out of the shared home) is put back, silently. */
class HookHealTest {
    private val kimiHarness = Harness("kimi-code", "Kimi Code")
    private val agyHarness = Harness("antigravity-cli", "Antigravity")
    private val alerts = RecordingAlerts()
    private val consent = MemoryConsent().apply { agreed = true }
    private val kimi = FakeInstaller(HookAgent.KIMI_CODE, HookStatus.ADDED)
    private val agy = FakeInstaller(HookAgent.ANTIGRAVITY, HookStatus.ADDED)
    private var now = 1_000_000L
    private val offer =
        HookOffer(
            MutableStateFlow(emptyList()),
            listOf(kimi, agy),
            alerts,
            consent,
            HookCommands(alerts, consent),
            clock = { now },
        )

    private fun snapshot(vararg harnesses: Harness): List<ProjectEntry> =
        listOf(
            ProjectEntry(
                "p",
                "Project",
                "/p",
                harnesses.mapIndexed { index, harness ->
                    TerminalEntry("t$index", "tab", TerminalState.RUNNING, harness, AgentState.IDLE)
                },
            ),
        )

    private fun see(vararg harnesses: Harness) = offer.evaluate(snapshot(*harnesses))

    // The agent runs with its hook in place, and a later snapshot finds the hook gone.
    private fun runningThenGone(
        agent: FakeInstaller,
        harness: Harness,
    ) {
        see(harness)
        agent.adds = 0
        agent.status = HookStatus.NOT_ADDED
        now += HookOffer.HEAL_INTERVAL_MS
    }

    @Test
    fun aHookThatGoesWhileItsAgentRunsIsPutBackWithoutATellingBalloon() {
        runningThenGone(kimi, kimiHarness)

        see(kimiHarness)

        assertEquals(1, kimi.adds)
        assertEquals(HookStatus.ADDED, kimi.status)
        assertEquals(emptyList<String>(), alerts.events)
    }

    @Test
    fun aHookThatTheUserRemovedIsNotPutBack() {
        runningThenGone(kimi, kimiHarness)
        consent.setRemovedByUser("kimi-code", true)

        see(kimiHarness)

        assertEquals(0, kimi.adds)
        assertEquals(HookStatus.NOT_ADDED, kimi.status)
    }

    @Test
    fun nothingIsPutBackWithoutTheAgreementOrAfterDontAskAgain() {
        runningThenGone(kimi, kimiHarness)
        consent.agreed = false
        see(kimiHarness)
        consent.agreed = true
        consent.declined = true
        see(kimiHarness)

        assertEquals(0, kimi.adds)
    }

    @Test
    fun onlyTheHookOfAnAgentThatRunsIsPutBack() {
        runningThenGone(kimi, kimiHarness)
        agy.adds = 0
        agy.status = HookStatus.NOT_ADDED

        see(kimiHarness)

        assertEquals(1, kimi.adds)
        assertEquals(0, agy.adds)
    }

    @Test
    fun nothingIsPutBackWhenNoAgentRuns() {
        see(kimiHarness)
        kimi.adds = 0
        kimi.status = HookStatus.NOT_ADDED
        now += HookOffer.HEAL_INTERVAL_MS

        offer.evaluate(emptyList())

        assertEquals(0, kimi.adds)
    }

    @Test
    fun anAgentThatIsNotInstalledOrNotKnownIsNeverTouched() {
        see(kimiHarness)
        kimi.adds = 0
        now += HookOffer.HEAL_INTERVAL_MS
        kimi.status = HookStatus.NOT_INSTALLED
        see(kimiHarness)
        now += HookOffer.HEAL_INTERVAL_MS
        kimi.status = HookStatus.UNKNOWN
        see(kimiHarness)

        assertEquals(0, kimi.adds)
    }

    @Test
    fun theCheckIsMadeAtMostOnceInAnInterval() {
        runningThenGone(kimi, kimiHarness)
        kimi.outcome = HookOutcome.Refused(HookRefusal.CHANGED_MEANWHILE)

        see(kimiHarness)
        see(kimiHarness)
        now += HookOffer.HEAL_INTERVAL_MS - 1
        see(kimiHarness)
        assertEquals(1, kimi.adds)

        now += 1
        see(kimiHarness)
        assertTrue(kimi.adds == 2)
    }

    @Test
    fun aHookThatCannotBePutBackIsLeftAloneWithoutATellingBalloon() {
        runningThenGone(kimi, kimiHarness)
        kimi.outcome = HookOutcome.Refused(HookRefusal.OTHER_HOOKS)

        see(kimiHarness)

        assertEquals(emptyList<String>(), alerts.events)
    }

    // Another IDE with an older version of the plugin wrote its files over ours: the next look while the agent runs puts ours back, once.
    @Test
    fun filesThatAnOlderPluginWroteAreBroughtUpToDateWhileTheAgentRuns() {
        see(agyHarness)
        agy.adds = 0
        agy.outdated = true
        now += HookOffer.HEAL_INTERVAL_MS

        see(agyHarness)
        now += HookOffer.HEAL_INTERVAL_MS
        see(agyHarness)
        now += HookOffer.HEAL_INTERVAL_MS
        see(agyHarness)

        assertEquals(1, agy.adds)
        assertEquals(emptyList<String>(), alerts.events)
    }

    @Test
    fun filesThatAreCurrentOrNewerAreNeverWritten() {
        see(kimiHarness, agyHarness)
        kimi.adds = 0
        agy.adds = 0

        repeat(5) {
            now += HookOffer.HEAL_INTERVAL_MS
            see(kimiHarness, agyHarness)
        }

        assertEquals(0, kimi.adds)
        assertEquals(0, agy.adds)
    }

    @Test
    fun outdatedFilesOfAHookThatTheUserRemovedOrWithoutTheAgreementAreLeftAlone() {
        see(kimiHarness)
        kimi.adds = 0
        kimi.outdated = true
        consent.setRemovedByUser("kimi-code", true)
        now += HookOffer.HEAL_INTERVAL_MS
        see(kimiHarness)
        consent.setRemovedByUser("kimi-code", false)
        consent.agreed = false
        now += HookOffer.HEAL_INTERVAL_MS
        see(kimiHarness)
        consent.agreed = true
        consent.declined = true
        now += HookOffer.HEAL_INTERVAL_MS
        see(kimiHarness)

        assertEquals(0, kimi.adds)
    }

    @Test
    fun outdatedFilesAreLookedAtOnlyForAnAgentThatRunsAndNotMoreOftenThanTheInterval() {
        see(kimiHarness)
        kimi.adds = 0
        agy.adds = 0
        kimi.outdated = true
        agy.outdated = true
        kimi.outcome = HookOutcome.Refused(HookRefusal.CHANGED_MEANWHILE)

        see(kimiHarness)
        now += HookOffer.HEAL_INTERVAL_MS - 1
        see(kimiHarness)
        assertEquals(0, kimi.adds)
        now += 1
        see(kimiHarness)
        see(kimiHarness)

        assertEquals(1, kimi.adds)
        assertEquals(0, agy.adds)
    }
}
