package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.RowIcon
import tools.automatis.aiagentdashboard.AiAgentDashboardIcons
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.hooks.HookAgent
import tools.automatis.aiagentdashboard.hooks.HookRefusal
import tools.automatis.aiagentdashboard.hooks.IdeHookAlerts
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import tools.automatis.aiagentdashboard.model.RestoreReport
import tools.automatis.aiagentdashboard.model.RestoreResult
import tools.automatis.aiagentdashboard.model.RestoreStep

/** Every balloon of the plugin that is not a wait has the icon of the plugin, and not the default one of its type. */
class PluginNotificationIconsTest : BasePlatformTestCase() {
    private val posted = mutableListOf<Notification>()

    override fun setUp() {
        super.setUp()
        project.messageBus.connect(testRootDisposable).subscribe(
            Notifications.TOPIC,
            object : Notifications {
                override fun notify(notification: Notification) {
                    posted += notification
                }
            },
        )
        ApplicationManager
            .getApplication()
            .messageBus
            .connect(testRootDisposable)
            .subscribe(
                Notifications.TOPIC,
                object : Notifications {
                    override fun notify(notification: Notification) {
                        if (posted.none { it === notification }) posted += notification
                    }
                },
            )
    }

    private fun assertAllHaveThePluginIcon(expected: Int) {
        assertEquals(expected, posted.size)
        // The icon is held by a platform icon that lets go of it when the notification expires, see [forPlugin].
        for (notification in posted) {
            assertSame(
                notification.content,
                AiAgentDashboardIcons.ToolWindow,
                (notification.icon as RowIcon).getIcon(0),
            )
        }
    }

    fun testTheOfferAndTheResultOfTheRestoreHaveThePluginIcon() {
        val alerts = IdeRestoreAlerts()
        val step = RestoreStep("id", "t", Harness("codex", "Codex"), null, null, ideStarted = false)

        alerts.showOffer("none", "alpha", 2) {}
        alerts.showResult(RestoreReport("none", "alpha", listOf(RestoreResult(step, RestoreOutcome.RESTORED))))

        assertAllHaveThePluginIcon(2)
    }

    fun testTheBalloonsOfTheHooksHaveThePluginIcon() {
        val alerts = IdeHookAlerts()
        val agents = listOf(HookAgent.KIMI_CODE, HookAgent.ANTIGRAVITY)

        alerts.showOffer(agents, {}, {})
        alerts.showAdded(agents)
        alerts.showRemoved(HookAgent.ANTIGRAVITY)
        alerts.showRefused(HookAgent.KIMI_CODE, HookRefusal.NOT_INSTALLED)

        assertAllHaveThePluginIcon(4)
    }
}
