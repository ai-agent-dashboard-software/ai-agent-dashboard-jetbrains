package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import tools.automatis.aiagentdashboard.model.RestoreReport
import tools.automatis.aiagentdashboard.model.RestoreResult
import tools.automatis.aiagentdashboard.model.RestoreStep

/** The offer to restore the agents of a project and the notice of the result: the logic of the notifier, with no real output. */
class RestoreOfferNotifierTest {
    private class FakeRestoreAlerts : RestoreAlerts {
        class Offer(
            val projectId: String,
            val projectName: String,
            val count: Int,
            val onRestore: () -> Unit,
        ) : ShownNotification {
            var expired = 0
                private set

            override fun expire() {
                expired++
            }
        }

        class Result(
            val report: RestoreReport,
        ) : ShownNotification {
            var expired = 0
                private set

            override fun expire() {
                expired++
            }
        }

        val offers = mutableListOf<Offer>()
        val results = mutableListOf<Result>()
        var failOnOffer = false

        override fun showOffer(
            projectId: String,
            projectName: String,
            count: Int,
            onRestore: () -> Unit,
        ): ShownNotification {
            if (failOnOffer) throw IllegalStateException("the balloon failed")
            return Offer(projectId, projectName, count, onRestore).also { offers += it }
        }

        override fun showResult(report: RestoreReport): ShownNotification = Result(report).also { results += it }
    }

    private val codex = Harness("codex", "Codex")
    private val root = Disposer.newDisposable()
    private val alerts = FakeRestoreAlerts()
    private val projects =
        MutableStateFlow(listOf(ProjectEntry("/work/alpha", "alpha", "/work/alpha"), ProjectEntry("/work/beta", "beta", "/work/beta")))
    private val restorable = MutableStateFlow<Map<String, List<RestoreStep>>>(emptyMap())
    private val reports = MutableSharedFlow<RestoreReport>(extraBufferCapacity = 4)
    private val restored = mutableListOf<String>()
    private val notifier =
        RestoreOfferNotifier(
            restorable,
            reports,
            projects,
            alerts,
        ) { restored += it }.also { Disposer.register(root, it) }

    @After
    fun disposeTheNotifier() {
        Disposer.dispose(root)
    }

    private fun step(
        id: String,
        commandLine: String? = "codex resume --last",
        skip: RestoreOutcome? = null,
    ) = RestoreStep(id, "tab $id", codex, commandLine, skip, ideStarted = false)

    private fun offer(vararg offered: Pair<String, List<RestoreStep>>) {
        restorable.value = offered.toMap()
        notifier.evaluate(restorable.value)
    }

    private val two = listOf(step("t1"), step("t2"))

    @Test
    fun nothingIsOfferedWhenNothingMatches() {
        offer()

        assertEquals(emptyList<Any>(), alerts.offers)
    }

    @Test
    fun oneNotificationForAProjectWithTheNumberOfTheAgentsThatCanBeRestored() {
        offer("/work/alpha" to listOf(step("t1"), step("t2"), step("t3", null, RestoreOutcome.SEVERAL_TERMINALS)))

        assertEquals(1, alerts.offers.size)
        assertEquals("alpha", alerts.offers.single().projectName)
        assertEquals("/work/alpha", alerts.offers.single().projectId)
        assertEquals("the terminals that are not restored are not counted", 2, alerts.offers.single().count)
    }

    @Test
    fun aProjectWhoseTerminalsAreAllSkippedIsNotOffered() {
        offer("/work/alpha" to listOf(step("t1", null, RestoreOutcome.NOT_SUPPORTED)))

        assertEquals(emptyList<Any>(), alerts.offers)
    }

    @Test
    fun theOfferIsNotShownAgainOnTheNextSnapshots() {
        offer("/work/alpha" to two)
        offer("/work/alpha" to two)
        offer("/work/alpha" to listOf(step("t1"), step("t3")))

        assertEquals(1, alerts.offers.size)
        assertEquals(0, alerts.offers.single().expired)
    }

    @Test
    fun eachProjectHasItsOwnOffer() {
        offer("/work/alpha" to two, "/work/beta" to listOf(step("b1")))

        assertEquals(listOf("alpha" to 2, "beta" to 1), alerts.offers.map { it.projectName to it.count })
    }

    @Test
    fun theOfferGoesWhenNothingIsLeftToRestore() {
        offer("/work/alpha" to two)

        offer()

        assertEquals(1, alerts.offers.single().expired)
    }

    @Test
    fun theOfferGoesWhenFewerAgentsCanBeRestoredThanItSaysAndIsNotMadeAgain() {
        offer("/work/alpha" to listOf(step("t1"), step("t2"), step("t3")))

        offer("/work/alpha" to listOf(step("t1"), step("t2")))
        offer("/work/alpha" to listOf(step("t1"), step("t2")))

        assertEquals("it said 3", 1, alerts.offers.size)
        assertEquals(1, alerts.offers.single().expired)
        assertEquals(3, alerts.offers.single().count)
    }

    @Test
    fun theOfferGoesWhenOnlySkippedTerminalsAreLeft() {
        offer("/work/alpha" to two)

        offer("/work/alpha" to listOf(step("t3", null, RestoreOutcome.NOT_SUPPORTED)))

        assertEquals(1, alerts.offers.single().expired)
    }

    @Test
    fun aProjectThatClosesAndOpensAgainIsOfferedAgain() {
        offer("/work/alpha" to two)
        offer()

        offer("/work/alpha" to two)

        assertEquals(2, alerts.offers.size)
    }

    @Test
    fun theActionAsksTheModelToRestoreAndTheOfferGoesAndDoesNotComeBack() {
        offer("/work/alpha" to two)

        alerts.offers.single().onRestore()

        assertEquals(listOf("/work/alpha"), restored)
        assertEquals(1, alerts.offers.single().expired)
        offer("/work/alpha" to listOf(step("t2")))
        assertEquals("the run of the project was offered", 1, alerts.offers.size)
    }

    @Test
    fun aRestoreThatEndedShowsItsResultAndTakesTheOfferAway() {
        offer("/work/alpha" to two)
        val report =
            RestoreReport(
                "/work/alpha",
                "alpha",
                listOf(RestoreResult(two[0], RestoreOutcome.RESTORED), RestoreResult(two[1], RestoreOutcome.BUSY)),
            )

        notifier.reported(report)

        assertEquals(listOf(report), alerts.results.map { it.report })
        assertEquals(1, alerts.offers.single().expired)
    }

    @Test
    fun aNewerResultOfAProjectTakesThePlaceOfTheOneBeforeSoTheyDoNotPileUp() {
        val report = RestoreReport("/work/alpha", "alpha", listOf(RestoreResult(step("t1"), RestoreOutcome.RESTORED)))

        repeat(3) { notifier.reported(report) }

        assertEquals(3, alerts.results.size)
        assertEquals(listOf(1, 1, 0), alerts.results.map { it.expired })
    }

    @Test
    fun aResultIsShownAlsoForAProjectThatWasNeverOffered() {
        val report = RestoreReport("/work/alpha", "alpha", listOf(RestoreResult(step("t1"), RestoreOutcome.RESTORED)))

        notifier.reported(report)

        assertEquals(1, alerts.results.size)
    }

    @Test
    fun everyNotificationIsExpiredWhenTheNotifierEnds() {
        offer("/work/alpha" to two)
        notifier.reported(RestoreReport("/work/beta", "beta", listOf(RestoreResult(step("b1"), RestoreOutcome.RESTORED))))

        Disposer.dispose(notifier)

        assertEquals(1, alerts.offers.single().expired)
        assertEquals(1, alerts.results.single().expired)
    }

    @Test
    fun aNotifierThatEndedShowsNothingAndIgnoresTheAction() {
        offer("/work/alpha" to two)
        val shown = alerts.offers.single()
        Disposer.dispose(notifier)

        offer("/work/beta" to two)
        notifier.reported(RestoreReport("/work/alpha", "alpha", emptyList()))
        shown.onRestore()

        assertEquals(1, alerts.offers.size)
        assertEquals(emptyList<Any>(), alerts.results)
        assertEquals(emptyList<String>(), restored)
    }

    @Test
    fun aNotificationThatFailsDoesNotStopTheNotifier() {
        alerts.failOnOffer = true
        offer("/work/alpha" to two)
        alerts.failOnOffer = false

        offer("/work/beta" to two)

        assertEquals(listOf("beta"), alerts.offers.map { it.projectName })
        assertFalse(alerts.offers.isEmpty())
        assertTrue(restored.isEmpty())
    }
}
