package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationDisplayType
import com.intellij.notification.impl.NotificationSettings
import com.intellij.notification.impl.NotificationsConfigurationImpl
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.components.service
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.notification.GroupSound
import tools.automatis.aiagentdashboard.notification.NOTIFICATION_GROUP_ID
import tools.automatis.aiagentdashboard.notification.RESTORE_NOTIFICATION_GROUP_ID
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings

/**
 * The buttons "Hide Queue" and "Mute Agent Notifications" in the title of the tool window: what they are, their icons and tooltips, and their effects
 * through the settings of the plugin and the "Play sound" choice of the IDE. Both are the inverse of what is on at the start, so neither looks pressed by default. The sound is
 * no option of the plugin.
 */
class TitleToggleActionsTest : BasePlatformTestCase() {
    private val settings get() = service<AiAgentDashboardSettings>()
    private val queueButton get() = ActionManager.getInstance().getAction("AiAgentDashboard.ShowQueue") as ToggleAction
    private val soundButton get() = ActionManager.getInstance().getAction("AiAgentDashboard.PlaySound") as ToggleAction
    private val savedAccess = GroupSound.access

    override fun tearDown() {
        try {
            GroupSound.access = savedAccess
            saveSound(NOTIFICATION_GROUP_ID, false)
            saveSound(RESTORE_NOTIFICATION_GROUP_ID, false)
            settings.showQueue = true
            settings.highlight = true
            settings.panelInAllWindows = true
            settings.restoreTerminalLayout = true
        } finally {
            super.tearDown()
        }
    }

    // What the user chose in the settings of the IDE for a group: "Play sound", with the type of the balloon and the log as they were.
    private fun saveSound(
        id: String,
        playSound: Boolean,
    ) {
        val configuration = NotificationsConfigurationImpl.getInstanceImpl()
        configuration.changeSettings(NotificationsConfigurationImpl.getSettings(id).withPlaySound(playSound))
    }

    private fun soundOf(id: String) = NotificationsConfigurationImpl.getSettings(id).isPlaySound

    private fun presentationOf(action: ToggleAction) = TestActionEvent.createTestEvent(action).also { action.update(it) }.presentation

    fun testTheButtonsAreRegisteredWithTheirIconsAndTheirTexts() {
        assertInstanceOf(queueButton, ShowQueueAction::class.java)
        assertInstanceOf(soundButton, PlaySoundAction::class.java)
        assertSame(
            "the list of the platform, crossed out",
            AllIcons.Actions.ListFiles,
            (queueButton.templatePresentation.icon as SlashedIcon).base,
        )
        assertSame(
            "the bell of the platform, crossed out",
            AllIcons.Toolwindows.Notifications,
            (soundButton.templatePresentation.icon as SlashedIcon).base,
        )
        assertEquals("Hide Queue", queueButton.templatePresentation.text)
        assertEquals("Mute Agent Notifications", soundButton.templatePresentation.text)
        assertEquals(ActionUpdateThread.BGT, queueButton.actionUpdateThread)
        assertEquals(ActionUpdateThread.BGT, soundButton.actionUpdateThread)
    }

    // The default configuration: the queue on, Focus Mode on, the sound on. No button of the title looks pressed.
    fun testNoButtonLooksPressedInTheDefaultConfiguration() {
        saveSound(NOTIFICATION_GROUP_ID, true)
        service<AiAgentDashboardModel>().setFocusMode(true)
        settings.showQueue = true

        for (id in listOf("AiAgentDashboard.ShowQueue", "AiAgentDashboard.FocusMode", "AiAgentDashboard.PlaySound")) {
            val action = ActionManager.getInstance().getAction(id) as ToggleAction
            assertFalse(id, action.isSelected(TestActionEvent.createTestEvent(action)))
        }
    }

    fun testTheQueueButtonIsSelectedWhileTheQueueIsHiddenAndChangesTheOptionAtOnceInBothDirections() {
        val event = TestActionEvent.createTestEvent(queueButton)

        assertTrue("the queue is on at the start", settings.showQueue)
        assertFalse("so the button is not pressed", queueButton.isSelected(event))
        queueButton.setSelected(event, true)
        assertFalse("pressed: the queue is hidden", settings.showQueue)
        assertTrue(queueButton.isSelected(event))
        queueButton.setSelected(event, false)
        assertTrue(settings.showQueue)
        assertTrue("the other options are untouched", settings.highlight && settings.restoreTerminalLayout && settings.panelInAllWindows)
    }

    fun testTheTooltipOfTheQueueButtonSaysWhatItDoesInEachState() {
        settings.showQueue = true
        val on = presentationOf(queueButton).description
        settings.showQueue = false
        val off = presentationOf(queueButton).description

        assertEquals("Hide the queue", on)
        assertEquals("Show the queue", off)
    }

    fun testTheTooltipOfTheSoundButtonSaysWhatItDoesInEachState() {
        saveSound(NOTIFICATION_GROUP_ID, true)
        val on = presentationOf(soundButton).description
        saveSound(NOTIFICATION_GROUP_ID, false)
        val muted = presentationOf(soundButton).description

        assertEquals("Mute agent notifications", on)
        assertEquals("Unmute agent notifications", muted)
    }

    fun testTheSoundButtonIsPressedWhileTheSoundIsMutedAndNotPressedWhileItIsOn() {
        val event = TestActionEvent.createTestEvent(soundButton)

        saveSound(NOTIFICATION_GROUP_ID, true)
        assertFalse("the sound is on: not selected, as at the start", soundButton.isSelected(event))
        saveSound(NOTIFICATION_GROUP_ID, false)
        assertTrue("muted: selected", soundButton.isSelected(event))
    }

    fun testTheSoundButtonReadsTheSoundOfTheGroupOfTheAgentsEachTimeAndNotACopy() {
        val item = soundButton
        val event = TestActionEvent.createTestEvent(item)

        saveSound(NOTIFICATION_GROUP_ID, false)
        assertTrue("the sound is off: muted", item.isSelected(event))
        saveSound(NOTIFICATION_GROUP_ID, true)
        assertFalse("the user turned it on in the settings of the IDE", item.isSelected(event))
        saveSound(NOTIFICATION_GROUP_ID, false)
        assertTrue("and off again", item.isSelected(event))
    }

    fun testTheSoundButtonChangesTheSoundSettingOfTheIdeInBothDirectionsAndKeepsTheOtherChoicesOfTheGroup() {
        val configuration = NotificationsConfigurationImpl.getInstanceImpl()
        configuration.changeSettings(NotificationSettings(NOTIFICATION_GROUP_ID, NotificationDisplayType.TOOL_WINDOW, false, false, false))
        val item = soundButton
        val event = TestActionEvent.createTestEvent(item)

        item.setSelected(event, false)
        assertTrue("unmuted: the sound is on", soundOf(NOTIFICATION_GROUP_ID))
        assertFalse(item.isSelected(event))
        val saved = NotificationsConfigurationImpl.getSettings(NOTIFICATION_GROUP_ID)
        assertEquals("the type of the balloon is kept", NotificationDisplayType.TOOL_WINDOW, saved.displayType)
        assertFalse("the log choice is kept", saved.isShouldLog)

        item.setSelected(event, true)
        assertFalse("muted: the sound is off", soundOf(NOTIFICATION_GROUP_ID))
        assertTrue(item.isSelected(event))
        assertEquals(NotificationDisplayType.TOOL_WINDOW, NotificationsConfigurationImpl.getSettings(NOTIFICATION_GROUP_ID).displayType)
    }

    // An IDE whose notification settings lack a class or a method that the plugin calls: the button is hidden and nothing fails.
    private fun ideWithout(error: LinkageError) {
        GroupSound.access =
            object : GroupSound.Access {
                override fun isPlaySound(groupId: String): Boolean = throw error

                override fun setPlaySound(
                    groupId: String,
                    on: Boolean,
                ) = throw error
            }
    }

    fun testAnIdeWithoutTheSoundSettingHidesTheButtonForEveryKindOfMissingClassOrMethod() {
        val item = soundButton
        for (error in listOf(NoSuchMethodError("withPlaySound"), NoClassDefFoundError("NotificationSettings"), LinkageError("other"))) {
            ideWithout(error)
            val event = TestActionEvent.createTestEvent(item)

            item.update(event)

            assertFalse(error.toString(), event.presentation.isVisible)
            assertFalse(error.toString(), event.presentation.isEnabled)
            assertFalse(item.isSelected(event))
            item.setSelected(event, true)
        }
        GroupSound.access = savedAccess
        val event = TestActionEvent.createTestEvent(item)
        item.update(event)
        assertTrue("the button is back in an IDE that has the setting", event.presentation.isVisible)
    }

    fun testTheSoundButtonTouchesNeitherTheOtherGroupsNorTheOptionsOfThePlugin() {
        val item = soundButton

        item.setSelected(TestActionEvent.createTestEvent(item), false)

        assertFalse("the group of the restore offer", soundOf(RESTORE_NOTIFICATION_GROUP_ID))
        assertTrue(settings.highlight && settings.showQueue && settings.panelInAllWindows && settings.restoreTerminalLayout)
    }
}
