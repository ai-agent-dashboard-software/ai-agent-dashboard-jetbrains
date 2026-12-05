package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationDisplayType
import com.intellij.notification.impl.NotificationSettings
import com.intellij.notification.impl.NotificationsConfigurationImpl
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.KeepPopupOnPerform
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.components.service
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.project.Project
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.notification.GroupSound
import tools.automatis.aiagentdashboard.notification.NOTIFICATION_GROUP_ID
import tools.automatis.aiagentdashboard.notification.RESTORE_NOTIFICATION_GROUP_ID
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardConfigurable
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings

/**
 * The quick menu behind the gear of the title: its place, its content, a toggle in both directions, the item for the sound of the notifications
 * (it is the "Play sound" choice of the IDE for the group of the plugin, not a setting of the plugin), and the last item.
 */
class QuickSettingsGroupTest : BasePlatformTestCase() {
    private val settings get() = service<AiAgentDashboardSettings>()
    private val group get() = ActionManager.getInstance().getAction("AiAgentDashboard.QuickSettings") as ActionGroup
    private val opened = mutableListOf<Project?>()
    private val savedOpen = QuickSettingsGroup.openSettings
    private val savedAccess = GroupSound.access

    override fun setUp() {
        super.setUp()
        QuickSettingsGroup.openSettings = { opened += it }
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

    private val soundItem get() = group.getChildren(null).filterIsInstance<ToggleAction>().single { textOf(it) == SOUND_TEXT }

    override fun tearDown() {
        try {
            GroupSound.access = savedAccess
            saveSound(NOTIFICATION_GROUP_ID, false)
            saveSound(RESTORE_NOTIFICATION_GROUP_ID, false)
            QuickSettingsGroup.openSettings = savedOpen
            settings.frameFocusedTerminal = true
            settings.flashes = true
            settings.panelInAllWindows = true
            settings.restoreTerminalLayout = true
        } finally {
            super.tearDown()
        }
    }

    private fun textOf(action: AnAction): String {
        val event = TestActionEvent.createTestEvent(action)
        action.update(event)
        return event.presentation.text
    }

    fun testTheGroupIsRegisteredAsAPopupWithTheGearAndTheTooltipSettings() {
        assertTrue(group is QuickSettingsGroup)
        assertTrue(group.isPopup)
        assertSame(AllIcons.General.Settings, group.templatePresentation.icon)
        assertEquals("Settings", group.templatePresentation.text)
    }

    fun testTheMenuHasTheMarkedCheckItemsInTheirPlacesAndTheTextsOfThePageThenTheSoundItemASeparatorAndAllSettings() {
        val items = group.getChildren(null).toList()

        assertEquals(
            listOf(
                RESTORE_TEXT,
                "Frame the active terminal and terminals that need you",
                "Flash rows and frames to draw attention",
                SOUND_TEXT,
            ),
            items.filterIsInstance<ToggleAction>().map(::textOf),
        )
        assertEquals(4 + 2, items.size)
        assertTrue("the separator stands before the last item", items[items.size - 2] is Separator)
        assertEquals("All Settings…", textOf(items.last()))
        assertFalse("the last item is no check item", items.last() is ToggleAction)
    }

    fun testTheMenuListsExactlyTheTogglesThatAreMarkedForItSoANewOptionNeedsADecision() {
        val checkItems = group.getChildren(null).filterIsInstance<ToggleAction>()
        val marked = settings.toggles.filter { it.inQuickMenu }

        assertEquals(
            "the marked items by their places, then the sound item of the IDE, which is last",
            marked.sortedBy { it.quickMenuPlace }.map { AiAgentDashboardBundle.message(it.textKey) } + SOUND_TEXT,
            checkItems.map(::textOf),
        )
        assertEquals(
            listOf("settings.restoreLayout", "settings.frame", "settings.flash"),
            marked.sortedBy { it.quickMenuPlace }.map { it.textKey },
        )
        assertEquals("each place is used once", marked.size, marked.map { it.quickMenuPlace }.toSet().size)
    }

    fun testTheOptionForThePanelInAllWindowsIsOnThePageAndNotInTheMenu() {
        val option = settings.toggles.single { it.textKey == "settings.panelInAllWindows" }

        assertFalse(option.inQuickMenu)
        assertTrue(group.getChildren(null).filterIsInstance<ToggleAction>().none { textOf(it).startsWith("Open and close") })
    }

    fun testTheRestoreItemStandsFirstAndChangesItsSettingInBothDirections() {
        val items = group.getChildren(null).toList()
        val restore = items[0] as ToggleAction
        val event = TestActionEvent.createTestEvent(restore)

        assertEquals(RESTORE_TEXT, textOf(restore))
        assertTrue(restore.isSelected(event))
        restore.setSelected(event, false)
        assertFalse(settings.restoreTerminalLayout)
        assertFalse(restore.isSelected(event))
        restore.setSelected(event, true)
        assertTrue(settings.restoreTerminalLayout)
        assertTrue("the other options are untouched", settings.frameFocusedTerminal && settings.flashes && settings.panelInAllWindows)
    }

    fun testACheckItemShowsTheValueAndChangesItAtOnceInBothDirections() {
        val flash = group.getChildren(null).filterIsInstance<ToggleAction>()[2]
        val event = TestActionEvent.createTestEvent(flash)

        assertTrue(flash.isSelected(event))
        flash.setSelected(event, false)
        assertFalse(settings.flashes)
        assertFalse(flash.isSelected(event))
        flash.setSelected(event, true)
        assertTrue(settings.flashes)
        assertTrue(flash.isSelected(event))
        assertTrue("the other options are untouched", settings.frameFocusedTerminal && settings.panelInAllWindows)
    }

    fun testEveryCheckItemFollowsItsOwnSettingAndTheSettingsListenersAreTold() {
        var told = 0
        settings.onChanged(testRootDisposable) { told++ }
        val items =
            group
                .getChildren(null)
                .filterIsInstance<ToggleAction>()
                .drop(1)
                .take(2)
        val event = TestActionEvent.createTestEvent(items[0])

        items[0].setSelected(event, false)
        items[1].setSelected(event, false)

        assertFalse(settings.frameFocusedTerminal)
        assertFalse(settings.flashes)
        assertTrue("an option that is not in the menu is not touched", settings.panelInAllWindows)
        assertEquals(2, told)
    }

    fun testACheckItemKeepsTheMenuOpen() {
        for (item in group.getChildren(null).filterIsInstance<ToggleAction>()) {
            val event = TestActionEvent.createTestEvent(item)
            item.update(event)
            assertEquals(KeepPopupOnPerform.Always, event.presentation.keepPopupOnPerform)
        }
    }

    fun testTheSoundItemStandsLastBeforeTheSeparator() {
        val items = group.getChildren(null).toList()

        assertSame(soundItem, items[3])
        assertTrue(items[4] is Separator)
    }

    fun testTheSoundItemReadsTheSoundOfTheGroupOfTheAgentsEachTimeAndNotACopy() {
        val item = soundItem
        val event = TestActionEvent.createTestEvent(item)

        saveSound(NOTIFICATION_GROUP_ID, false)
        assertFalse(item.isSelected(event))
        saveSound(NOTIFICATION_GROUP_ID, true)
        assertTrue("the user turned it on in the settings of the IDE", item.isSelected(event))
        saveSound(NOTIFICATION_GROUP_ID, false)
        assertFalse("and off again", item.isSelected(event))
    }

    fun testTheSoundItemChangesTheSoundSettingOfTheIdeInBothDirectionsAndKeepsTheOtherChoicesOfTheGroup() {
        val configuration = NotificationsConfigurationImpl.getInstanceImpl()
        configuration.changeSettings(NotificationSettings(NOTIFICATION_GROUP_ID, NotificationDisplayType.TOOL_WINDOW, false, false, false))
        val item = soundItem
        val event = TestActionEvent.createTestEvent(item)

        item.setSelected(event, true)
        assertTrue(soundOf(NOTIFICATION_GROUP_ID))
        assertTrue(item.isSelected(event))
        val saved = NotificationsConfigurationImpl.getSettings(NOTIFICATION_GROUP_ID)
        assertEquals("the type of the balloon is kept", NotificationDisplayType.TOOL_WINDOW, saved.displayType)
        assertFalse("the log choice is kept", saved.isShouldLog)

        item.setSelected(event, false)
        assertFalse(soundOf(NOTIFICATION_GROUP_ID))
        assertFalse(item.isSelected(event))
        assertEquals(NotificationDisplayType.TOOL_WINDOW, NotificationsConfigurationImpl.getSettings(NOTIFICATION_GROUP_ID).displayType)
    }

    // An IDE whose notification settings lack a class or a method that the plugin calls: the item is hidden and nothing fails.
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

    fun testAnIdeWithoutTheSoundSettingHidesTheItemForEveryKindOfMissingClassOrMethod() {
        val item = soundItem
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
        assertTrue("the item is back in an IDE that has the setting", event.presentation.isVisible)
    }

    fun testTheSoundItemTouchesNeitherTheOtherGroupsNorTheOptionsOfThePlugin() {
        val item = soundItem

        item.setSelected(TestActionEvent.createTestEvent(item), true)

        assertFalse("the group of the restore offer", soundOf(RESTORE_NOTIFICATION_GROUP_ID))
        assertTrue(settings.frameFocusedTerminal && settings.flashes && settings.panelInAllWindows && settings.restoreTerminalLayout)
    }

    fun testTheSoundItemIsTheAgentsGroupOfTheNotificationSettingsAndKeepsTheMenuOpen() {
        assertEquals("AiAgentDashboard.AgentWaits", NOTIFICATION_GROUP_ID)
        val event = TestActionEvent.createTestEvent(soundItem)
        soundItem.update(event)
        assertEquals(KeepPopupOnPerform.Always, event.presentation.keepPopupOnPerform)
    }

    fun testTheLastItemOpensTheSettingsForTheProjectOfTheWindow() {
        val last = group.getChildren(null).last()

        last.actionPerformed(TestActionEvent.createTestEvent(last))

        assertEquals(listOf<Project?>(project), opened)
    }

    fun testTheLastItemNamesTheRegisteredPageOfThePlugin() {
        assertEquals(AiAgentDashboardConfigurable::class.java, QuickSettingsGroup.SETTINGS_PAGE)
        val bean = Configurable.APPLICATION_CONFIGURABLE.extensionList.single { it.id == AiAgentDashboardConfigurable.ID }
        assertEquals(QuickSettingsGroup.SETTINGS_PAGE.name, bean.instanceClass)
    }

    fun testTheItemsAreTheSameObjectsOnEveryAskSoTheMenuIsStable() {
        assertEquals(group.getChildren(null).toList(), group.getChildren(null).toList())
    }

    private companion object {
        const val SOUND_TEXT = "Play a sound for agent notifications"
        const val RESTORE_TEXT = "Restore the terminal layout after a restart"
    }
}
