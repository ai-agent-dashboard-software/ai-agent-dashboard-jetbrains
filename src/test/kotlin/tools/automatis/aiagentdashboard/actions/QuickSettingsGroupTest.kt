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
import javax.swing.Icon

/**
 * The quick menu behind the gear of the title: its place, its content, a toggle in both directions, and the last item. The queue and the sound of the
 * notifications are buttons of the title, see [TitleToggleActionsTest].
 */
class QuickSettingsGroupTest : BasePlatformTestCase() {
    private val settings get() = service<AiAgentDashboardSettings>()
    private val group get() = ActionManager.getInstance().getAction("AiAgentDashboard.QuickSettings") as ActionGroup
    private val opened = mutableListOf<Project?>()
    private val savedOpen = QuickSettingsGroup.openSettings

    override fun setUp() {
        super.setUp()
        QuickSettingsGroup.openSettings = { opened += it }
    }

    override fun tearDown() {
        try {
            QuickSettingsGroup.openSettings = savedOpen
            settings.highlight = true
            settings.currentProjectColour = true
            settings.showQueue = true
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

    fun testTheMenuHasTheMarkedCheckItemsInTheirPlacesAndTheTextsOfThePageThenASeparatorAndAllSettings() {
        val items = group.getChildren(null).toList()

        assertEquals(
            listOf(
                RESTORE_TEXT,
                QUICK_HIGHLIGHT_TEXT,
            ),
            items.filterIsInstance<ToggleAction>().map(::textOf),
        )
        assertEquals(2 + 2, items.size)
        assertTrue("the separator stands before the last item", items[items.size - 2] is Separator)
        assertEquals("All Settings…", textOf(items.last()))
        assertFalse("the last item is no check item", items.last() is ToggleAction)
    }

    fun testTheMenuListsExactlyTheTogglesThatAreMarkedForItSoANewOptionNeedsADecision() {
        val checkItems = group.getChildren(null).filterIsInstance<ToggleAction>()
        val marked = settings.toggles.filter { it.inQuickMenu }

        assertEquals(
            "the marked items by their places",
            marked.sortedBy { it.quickMenuPlace }.map { AiAgentDashboardBundle.message(it.quickMenuTextKey) },
            checkItems.map(::textOf),
        )
        assertEquals(
            listOf("settings.restoreLayout", "settings.highlight"),
            marked.sortedBy { it.quickMenuPlace }.map { it.textKey },
        )
        assertEquals("each place is used once", marked.size, marked.map { it.quickMenuPlace }.toSet().size)
    }

    fun testTheOptionForThePanelInAllWindowsIsOnThePageAndNotInTheMenu() {
        val option = settings.toggles.single { it.textKey == "settings.panelInAllWindows" }

        assertFalse(option.inQuickMenu)
        assertTrue(group.getChildren(null).filterIsInstance<ToggleAction>().none { textOf(it).startsWith("Open and close") })
    }

    // The queue has its button in the title: it is neither in the menu nor on the page.
    fun testTheQueueOptionIsNeitherInTheMenuNorOnThePage() {
        assertTrue(settings.toggles.none { it.textKey == "settings.showQueue" })
        assertTrue(group.getChildren(null).filterIsInstance<ToggleAction>().none { textOf(it) == "Show Queue" })
    }

    private fun quickItem() = group.getChildren(null).filterIsInstance<ToggleSettingAction>().last()

    private fun click(item: ToggleSettingAction) {
        val event = TestActionEvent.createTestEvent(item)
        item.setSelected(event, !item.isSelected(event))
    }

    fun testTheQuickItemSwitchesBothHighlightsAndIsCheckedWhileOneOfThemIsOn() {
        val item = quickItem()
        val event = TestActionEvent.createTestEvent(item)
        assertEquals(QUICK_HIGHLIGHT_TEXT, textOf(item))

        assertTrue("both on", item.isSelected(event))
        click(item)
        assertFalse(settings.highlight)
        assertFalse(settings.currentProjectColour)
        assertFalse("both off", item.isSelected(event))
        click(item)
        assertTrue(settings.highlight && settings.currentProjectColour)

        settings.currentProjectColour = false
        assertTrue("one on", item.isSelected(event))
        settings.highlight = false
        settings.currentProjectColour = true
        assertTrue("the other one on", item.isSelected(event))
    }

    fun testTheQuickItemBringsBackTheSingleChoiceThatWasOnAndBothWhenNothingIsRemembered() {
        val item = quickItem()
        settings.currentProjectColour = false

        click(item)
        assertFalse(settings.highlight || settings.currentProjectColour)
        click(item)
        assertTrue(settings.highlight)
        assertFalse("the option that was off stays off", settings.currentProjectColour)

        settings.highlight = false
        settings.currentProjectColour = true
        click(item)
        click(item)
        assertFalse(settings.highlight)
        assertTrue(settings.currentProjectColour)

        settings.highlight = false
        settings.currentProjectColour = false
        click(item)
        assertTrue("both were off on the page: both come on", settings.highlight && settings.currentProjectColour)
    }

    fun testAChangeOnThePageForgetsTheRememberedChoiceAndOneClickNotifiesOnce() {
        val item = quickItem()
        settings.currentProjectColour = false
        click(item)
        settings.highlight = true
        settings.highlight = false
        click(item)
        assertTrue("forgotten: both on", settings.highlight && settings.currentProjectColour)

        var told = 0
        val parent =
            com.intellij.openapi.util.Disposer
                .newDisposable(testRootDisposable, "told")
        settings.onChanged(parent) { told++ }
        click(item)
        assertEquals("one change for both options", 1, told)
        click(item)
        assertEquals(2, told)
    }

    fun testTheRememberedChoiceSurvivesAReloadOfTheState() {
        settings.currentProjectColour = false
        click(quickItem())
        val saved =
            com.intellij.util.xmlb.XmlSerializer.serialize(
                settings.state,
                com.intellij.util.xmlb
                    .SkipDefaultsSerializationFilter(),
            )!!

        settings.loadState(
            com.intellij.util.xmlb.XmlSerializer
                .deserialize(saved, AiAgentDashboardSettings.State::class.java),
        )
        click(quickItem())

        assertTrue(settings.highlight)
        assertFalse(settings.currentProjectColour)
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
        assertTrue("the other options are untouched", settings.highlight && settings.showQueue && settings.panelInAllWindows)
    }

    fun testACheckItemShowsTheValueAndChangesItAtOnceInBothDirections() {
        val highlight = group.getChildren(null).filterIsInstance<ToggleAction>()[1]
        val event = TestActionEvent.createTestEvent(highlight)

        assertEquals(QUICK_HIGHLIGHT_TEXT, textOf(highlight))
        assertTrue(highlight.isSelected(event))
        highlight.setSelected(event, false)
        assertFalse(settings.highlight || settings.currentProjectColour)
        assertFalse(highlight.isSelected(event))
        highlight.setSelected(event, true)
        assertTrue(settings.highlight && settings.currentProjectColour)
        assertTrue(highlight.isSelected(event))
        assertTrue("the other options are untouched", settings.showQueue && settings.panelInAllWindows)
    }

    fun testEveryCheckItemFollowsItsOwnSettingAndTheSettingsListenersAreTold() {
        var told = 0
        settings.onChanged(testRootDisposable) { told++ }
        val items = group.getChildren(null).filterIsInstance<ToggleAction>()
        val event = TestActionEvent.createTestEvent(items[0])

        items[0].setSelected(event, false)
        items[1].setSelected(event, false)

        assertFalse(settings.restoreTerminalLayout)
        assertFalse(settings.highlight)
        assertTrue("an option that is not in the menu is not touched", settings.panelInAllWindows && settings.showQueue)
        assertEquals(2, told)
    }

    fun testACheckItemKeepsTheMenuOpen() {
        for (item in group.getChildren(null).filterIsInstance<ToggleAction>()) {
            val event = TestActionEvent.createTestEvent(item)
            item.update(event)
            assertEquals(KeepPopupOnPerform.Always, event.presentation.keepPopupOnPerform)
        }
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

    // The popup of the IDE draws the check mark of a check item only when the item has no icon, so the icon of each item carries the mark.
    private fun iconOf(action: AnAction): Icon? {
        val event = TestActionEvent.createTestEvent(action)
        action.update(event)
        return event.presentation.icon
    }

    fun testEveryItemOfTheMenuHasAnIconAndTheCheckItemsShowTheirStateInIt() {
        val items = group.getChildren(null).filter { it !is Separator }

        assertEquals(3, items.size)
        for (item in items) assertNotNull("${textOf(item)} has an icon", iconOf(item))
        val icons = items.filterIsInstance<ToggleAction>().map { iconOf(it) }
        assertTrue("the check items have the icon with the mark", icons.all { it is CheckedIcon })
        assertEquals("one width, so the icons stand in one column", 1, icons.map { it!!.iconWidth }.toSet().size)
    }

    fun testTheIconOfACheckItemHasTheMarkOnlyWhileTheOptionIsOn() {
        val highlight = group.getChildren(null).filterIsInstance<ToggleSettingAction>().first { textOf(it).startsWith("Highlight") }
        val event = TestActionEvent.createTestEvent(highlight)

        settings.highlight = true
        highlight.update(event)
        val on = event.presentation.icon as CheckedIcon
        settings.highlight = false
        settings.currentProjectColour = false
        highlight.update(event)
        val off = event.presentation.icon as CheckedIcon

        assertNotSame(on, off)
        assertEquals(on.iconWidth, off.iconWidth)
        assertEquals(on.iconHeight, off.iconHeight)
        assertTrue(
            "the icon of the row under the pointer has the mark of a selected row too",
            event.presentation.selectedIcon is CheckedIcon,
        )
    }

    fun testTheIconsOfTheItemsFitTheirMeaning() {
        val expected =
            mapOf(
                "settings.restoreLayout" to AllIcons.Actions.SplitVertically,
                "settings.highlight" to AllIcons.General.FitContent,
            )

        for ((key, icon) in expected) assertSame(key, icon, settings.toggles.single { it.textKey == key }.quickMenuIcon)
        val all = group.getChildren(null).filterIsInstance<AllSettingsAction>().single()
        assertSame(AllIcons.General.GearPlain, iconOf(all))
        assertSame(
            "the page-only option has no icon",
            null,
            settings.toggles.single { it.textKey == "settings.panelInAllWindows" }.quickMenuIcon,
        )
    }

    private companion object {
        const val RESTORE_TEXT = "Restore the terminal layout after a restart"
        const val QUICK_HIGHLIGHT_TEXT = "Highlight the current project and waiting terminals"
    }
}
