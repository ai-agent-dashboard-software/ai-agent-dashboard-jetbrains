package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.NotificationGroupManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import tools.automatis.aiagentdashboard.model.RestoreResult
import tools.automatis.aiagentdashboard.model.RestoreStep

/** The texts of the offer and of the result of the restore of agents, as the user reads them. */
class RestoreTextsTest : BasePlatformTestCase() {
    private val codex = Harness("codex", "Codex")
    private val kimi = Harness("kimi-code", "Kimi Code")

    private fun result(
        title: String,
        outcome: RestoreOutcome,
        harness: Harness = codex,
    ) = RestoreResult(RestoreStep("id", title, harness, null, null, ideStarted = false), outcome)

    fun testTheOfferSaysHowManyAgentsCanBeRestored() {
        assertEquals("1 agent can be restored", RestoreTexts.offerContent(1))
        assertEquals("3 agents can be restored", RestoreTexts.offerContent(3))
    }

    fun testWhenEveryAgentIsRestoredTheResultSaysSo() {
        assertEquals("Restored 1 agent", RestoreTexts.resultSummary(listOf(result("a", RestoreOutcome.RESTORED))))
        assertEquals(
            "Restored 3 agents",
            RestoreTexts.resultSummary(List(3) { result("t$it", RestoreOutcome.RESTORED) }),
        )
    }

    fun testWhenSomeAreNotRestoredTheResultCountsThemAndNamesThemWithAReason() {
        val results =
            listOf(
                result("one", RestoreOutcome.RESTORED),
                result("two", RestoreOutcome.RESTORED),
                result("three", RestoreOutcome.SEVERAL_TERMINALS),
            )

        assertEquals("Restored 2 of 3 agents", RestoreTexts.resultSummary(results))
        assertEquals(listOf("three: several terminals run Codex"), RestoreTexts.skippedLines(results))
    }

    fun testAWholeFailureIsSaidInTheSingular() {
        assertEquals(
            "Restored 0 of 1 agent",
            RestoreTexts.resultSummary(listOf(result("a", RestoreOutcome.BUSY))),
        )
    }

    fun testEveryReasonHasAShortTextAndWhereNothingWasTypedTheLineIsThereForTheUserToRun() {
        fun withLine(
            title: String,
            outcome: RestoreOutcome,
            commandLine: String?,
        ) = RestoreResult(RestoreStep("id", title, codex, commandLine, null, ideStarted = false), outcome)

        val lines =
            RestoreTexts.skippedLines(
                listOf(
                    result("a", RestoreOutcome.SEVERAL_TERMINALS),
                    result("b", RestoreOutcome.NOT_SUPPORTED, kimi),
                    withLine("c", RestoreOutcome.DID_NOT_START, "grok -c"),
                    withLine("d", RestoreOutcome.BUSY, "codex resume --last"),
                    withLine("e", RestoreOutcome.FAILED, "grok -c"),
                    withLine("f", RestoreOutcome.PROMPT_NOT_VERIFIED, "claude --resume 5a5a5a5a-1234-4abc-8def-0123456789ab"),
                    withLine("g", RestoreOutcome.USED_MEANWHILE, "gemini --resume"),
                    withLine("h", RestoreOutcome.SENT_NOT_FOUND, "kimi --continue"),
                ),
            )

        assertEquals(
            listOf(
                "a: several terminals run Codex",
                "b: Kimi Code cannot be restored",
                "c: tab did not start. Run by hand: grok -c",
                "d: terminal was busy. Run by hand: codex resume --last",
                "e: IDE error",
            ),
            lines.take(5),
        )
        assertEquals(
            "f: prompt not verified, nothing typed. Run by hand: claude --resume 5a5a5a5a-1234-4abc-8def-0123456789ab",
            RestoreTexts
                .skippedLines(
                    listOf(withLine("f", RestoreOutcome.PROMPT_NOT_VERIFIED, "claude --resume 5a5a5a5a-1234-4abc-8def-0123456789ab")),
                ).single(),
        )
        assertEquals(
            "g: tab was used meanwhile. Run by hand: gemini --resume",
            RestoreTexts.skippedLines(listOf(withLine("g", RestoreOutcome.USED_MEANWHILE, "gemini --resume"))).single(),
        )
        assertEquals(
            "the line was typed, so there is nothing to run by hand",
            "h: command sent, no agent found",
            RestoreTexts.skippedLines(listOf(withLine("h", RestoreOutcome.SENT_NOT_FOUND, "kimi --continue"))).single(),
        )
    }

    fun testRunByHandShowsTheLineOfTheResultWhichHasTheProgramThatTheUserChose() {
        val step = RestoreStep("id", "x", codex, "codex resume --last", null, ideStarted = false)

        val line =
            RestoreTexts
                .skippedLines(listOf(RestoreResult(step, RestoreOutcome.PROMPT_NOT_VERIFIED, byHand = "'/Users/a b/codex' resume --last")))
                .single()
        val none = RestoreTexts.skippedLines(listOf(RestoreResult(step, RestoreOutcome.PROMPT_NOT_VERIFIED, byHand = null))).single()

        assertEquals("x: prompt not verified, nothing typed. Run by hand: '/Users/a b/codex' resume --last", line)
        assertEquals(
            "a chosen program that cannot be written for an unknown shell gives no line",
            "x: prompt not verified, nothing typed",
            none,
        )
    }

    fun testAnAgentThatRunsHasItsOwnReasonAndNoLineToRunByHand() {
        val step = RestoreStep("id", "x", codex, "codex resume --last", null, ideStarted = false)

        val line = RestoreTexts.skippedLines(listOf(RestoreResult(step, RestoreOutcome.AGENT_RUNNING))).single()

        assertEquals("x: Codex runs in this project, its latest session is not resumed twice", line)
    }

    fun testOnlyTheFirstTerminalsAreNamedAndTheOthersAreCounted() {
        val results = List(MAX_NAMED_SKIPPED + 3) { result("t$it", RestoreOutcome.BUSY) }

        val lines = RestoreTexts.skippedLines(results)

        assertEquals(MAX_NAMED_SKIPPED + 1, lines.size)
        assertEquals("and 3 more", lines.last())
    }

    fun testANameThatAProgramSetsIsMadeSafe() {
        val lines = RestoreTexts.skippedLines(listOf(result("x\ny\u0007" + "z".repeat(200), RestoreOutcome.BUSY)))

        assertEquals(1, lines.size)
        assertFalse(lines.single().contains('\n'))
        assertTrue(lines.single().length < MAX_NOTIFIED_NAME_LENGTH + 40)
    }

    fun testTheNotificationGroupIsRegisteredBesideTheOneOfTheWaitsAndHasItsOwnName() {
        val groups = NotificationGroupManager.getInstance()

        assertNotNull(groups.getNotificationGroup(RESTORE_NOTIFICATION_GROUP_ID))
        assertNotNull(groups.getNotificationGroup(NOTIFICATION_GROUP_ID))
        assertEquals("AiAgentDashboard.RestoreAgents", RESTORE_NOTIFICATION_GROUP_ID)
        assertEquals("AI Agent Dashboard: session restore", AiAgentDashboardBundle.message("notification.group.restoreAgents"))
    }
}
