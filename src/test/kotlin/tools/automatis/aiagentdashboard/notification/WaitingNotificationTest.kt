package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.Notification
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.RowIcon
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.AiAgentDashboardIcons
import tools.automatis.aiagentdashboard.HarnessMarkIcon
import tools.automatis.aiagentdashboard.HarnessMarks
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState

/** The real notification group of `plugin.xml` and the real notification that is made from it. Nothing is shown. */
class WaitingNotificationTest : BasePlatformTestCase() {
    private val alerts = IdeWaitAlerts()
    private val claude = Harness("claude-code", "Claude Code")
    private val kimi = Harness("kimi-code", "Kimi Code")

    private fun alert(
        kind: AgentState = AgentState.YOUR_TURN,
        project: String = "alpha",
        terminal: String = "claude",
    ) = WaitingAlert(project, terminal, kind)

    fun testTheGroupIsDeclaredByThePluginAsALoggedStickyBalloonWithTheNameOfThePlugin() {
        val group = NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP_ID)

        assertNotNull(group)
        assertEquals("AiAgentDashboard.AgentWaits", group.displayId)
        assertEquals("STICKY_BALLOON", group.displayType.name)
        assertTrue(group.isLogByDefault)
        assertFalse(group.isHideFromSettings)
        assertEquals("AI Agent Dashboard: agents that ask, finish or fail", AiAgentDashboardBundle.message("notification.group.agentWaits"))
    }

    fun testTheNotificationHasTheGroupTheTitleTheContentAndOneActionThatSwitches() {
        var switched = 0

        val notification = alerts.createNotification(alert(project = "alpha", terminal = "claude")) { switched++ }

        assertEquals(NOTIFICATION_GROUP_ID, notification.groupId)
        assertEquals("alpha", notification.title)
        assertEquals("Agent asks: claude", notification.content)
        assertEquals(NotificationType.INFORMATION, notification.type)
        assertFalse(notification.isExpired)
        val action = notification.actions.single()
        assertEquals("Switch to terminal", action.templateText)

        action.actionPerformed(
            TestActionEvent.createTestEvent(action, SimpleDataContext.builder().add(Notification.KEY, notification).build()),
        )

        assertEquals(1, switched)
    }

    fun testTheBalloonOfATerminalWithAHarnessHasTheMarkOfTheHarnessAndOtherwiseTheIconOfThePlugin() {
        for ((harness, letters) in listOf(claude to "CC", kimi to "KM", Harness("antigravity-cli", "Antigravity") to "AG")) {
            // The icon is held by a platform icon that lets go of it when the notification expires, see [forPlugin].
            val icon = (alerts.createNotification(WaitingAlert("alpha", "t", AgentState.YOUR_TURN, harness)) {}.icon as RowIcon).getIcon(0)

            assertTrue("$harness", icon is HarnessMarkIcon)
            assertEquals(letters, (icon as HarnessMarkIcon).mark.letters)
            assertEquals(HarnessMarkIcon(HarnessMarks.icon(harness)), icon)
        }
        val withoutHarness = alerts.createNotification(alert(terminal = "t")) {}

        assertSame(AiAgentDashboardIcons.ToolWindow, (withoutHarness.icon as RowIcon).getIcon(0))
    }

    fun testTheContentOfAFinishedAgent() {
        val notification = alerts.createNotification(alert(kind = AgentState.FINISHED, terminal = "codex")) {}

        assertEquals("Agent finished: codex", notification.content)
    }

    fun testTheBalloonNamesTheAgentAndDoesNotRepeatItsNameFromTheTitle() {
        val named = alerts.createNotification(WaitingAlert("alpha", "Local", AgentState.FINISHED, kimi)) {}
        val repeated =
            alerts.createNotification(
                WaitingAlert("alpha", "Antigravity · asks", AgentState.YOUR_TURN, Harness("antigravity-cli", "Antigravity")),
            ) {
            }

        assertEquals("Kimi Code finished: Local", named.content)
        assertEquals("Antigravity asks", repeated.content)
    }

    fun testTheMarkupOfANameCannotReachTheBalloon() {
        val name = "<b>bold</b> & <a href=\"http://e.com\">link</a>\nsecond line"

        val notification = alerts.createNotification(alert(project = "<i>p</i> & q", terminal = name)) {}

        assertEquals("&lt;i&gt;p&lt;/i&gt; &amp; q", notification.title)
        assertTrue(notification.content, notification.content.startsWith("Agent asks: &lt;b&gt;bold&lt;/b&gt; &amp; &lt;a href=&quot;"))
        assertTrue(notification.content, notification.content.endsWith("link&lt;/a&gt; second line"))
        for (text in listOf(notification.title, notification.content)) {
            assertFalse(text, text.contains("<"))
            assertFalse(text, text.contains(">"))
            assertFalse(text, text.contains("\n"))
        }
    }

    fun testALongNameIsCut() {
        val notification = alerts.createNotification(alert(project = "p".repeat(500), terminal = "t".repeat(500))) {}

        assertEquals(MAX_NOTIFIED_NAME_LENGTH, notification.title.length)
        assertTrue(notification.title.endsWith("…"))
        assertEquals("Agent asks: ".length + MAX_NOTIFIED_NAME_LENGTH, notification.content.length)
    }
}
