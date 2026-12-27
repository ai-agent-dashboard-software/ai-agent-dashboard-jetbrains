package tools.automatis.aiagentdashboard.hooks

import com.intellij.notification.NotificationGroupManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle

/** The texts of the question, the results and the settings page about the hooks, as the user reads them. */
class HookTextsTest : BasePlatformTestCase() {
    private val kimi = HookAgent.KIMI_CODE.name
    private val agy = HookAgent.ANTIGRAVITY.name

    fun testTheQuestionForOneAgentNamesIt() {
        assertEquals(
            "AI Agent Dashboard can show when Kimi Code works, asks, finishes or fails. For this, it adds a hook to it.",
            AiAgentDashboardBundle.message("notification.hooks.offer.one", joinNames(listOf(kimi))),
        )
    }

    fun testTheQuestionForTwoAgentsNamesBothAndIsOne() {
        assertEquals(
            "AI Agent Dashboard can show when Kimi Code and Antigravity work, ask, finish or fail. For this, it adds a hook to each of them.",
            AiAgentDashboardBundle.message("notification.hooks.offer.many", joinNames(listOf(kimi, agy))),
        )
        assertEquals("Add hook", AiAgentDashboardBundle.message("notification.hooks.offer.add"))
        assertEquals("Add hooks", AiAgentDashboardBundle.message("notification.hooks.offer.addMany"))
        assertEquals("Don't ask again", AiAgentDashboardBundle.message("notification.hooks.offer.never"))
    }

    fun testTheResultsNameTheAgentsAndHowToUndo() {
        assertEquals(
            "AI Agent Dashboard added its hook to Antigravity. It applies to new sessions. " +
                "To undo it, open Settings | Tools | AI Agent Dashboard.",
            AiAgentDashboardBundle.message("notification.hooks.added", agy, ""),
        )
        assertEquals(
            "AI Agent Dashboard added its hook to Kimi Code and Antigravity. It applies to new sessions. " +
                "A running Kimi Code takes it after /reload. " +
                "To undo it, open Settings | Tools | AI Agent Dashboard.",
            AiAgentDashboardBundle.message(
                "notification.hooks.added",
                joinNames(listOf(kimi, agy)),
                AiAgentDashboardBundle.message("notification.hooks.added.note.kimi-code"),
            ),
        )
        assertEquals(
            "AI Agent Dashboard removed its hook from Kimi Code.",
            AiAgentDashboardBundle.message("notification.hooks.removed", kimi),
        )
    }

    fun testEveryReasonOfARefusalHasAText() {
        for (reason in HookRefusal.entries) {
            val text = AiAgentDashboardBundle.message("notification.hooks.refused.${reason.name}")
            assertFalse(reason.name, text.startsWith("!"))
        }
        assertEquals(
            "Antigravity was not changed: the command of the agent that installs or removes the plugin failed.",
            AiAgentDashboardBundle.message(
                "notification.hooks.refused",
                agy,
                AiAgentDashboardBundle.message("notification.hooks.refused.COMMAND_FAILED"),
            ),
        )
    }

    fun testTheSettingsPageUsesShortStatusWords() {
        assertEquals("Agents", AiAgentDashboardBundle.message("settings.agents.title"))
        assertEquals("Added", AiAgentDashboardBundle.message("settings.hooks.status.ADDED"))
        assertEquals("Not added", AiAgentDashboardBundle.message("settings.hooks.status.NOT_ADDED"))
        assertEquals("Not installed", AiAgentDashboardBundle.message("settings.hooks.status.NOT_INSTALLED"))
        assertEquals("Add", AiAgentDashboardBundle.message("settings.hooks.add"))
        assertEquals("Remove", AiAgentDashboardBundle.message("settings.hooks.remove"))
    }

    fun testTheNotificationGroupIsRegisteredAndTheNamesMatchTheCatalogueOfHarnesses() {
        assertNotNull(NotificationGroupManager.getInstance().getNotificationGroup(HOOK_NOTIFICATION_GROUP_ID))
        val catalogue =
            tools.automatis.aiagentdashboard.harness.harnessCatalogue
                .associate { it.harness.id to it.harness.productName }
        assertEquals(kimi, catalogue[HookAgent.KIMI_CODE.id])
        assertEquals(agy, catalogue[HookAgent.ANTIGRAVITY.id])
    }
}
