package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.KeepPopupOnPerform
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.notification.GroupSound
import tools.automatis.aiagentdashboard.notification.NOTIFICATION_GROUP_ID
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardConfigurable
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import tools.automatis.aiagentdashboard.settings.ToggleSetting

/**
 * The quick menu of the title of the panel, behind the gear: the on/off options of the settings page that are marked for it
 * ([ToggleSetting.inQuickMenu]) as check items, in the order of their places ([ToggleSetting.quickMenuPlace]) and with the texts of the page ([AiAgentDashboardSettings.toggles] is the one list
 * of both), a separator, and "All Settings…", which opens the settings of
 * the IDE on the page of the plugin. A click on a check item changes the option at once, as Apply on the page does, and the menu stays open. The
 * options that are not on/off, the on/off options that are not marked for the menu, and the hooks, which need a consent, are only on the page.
 * After them stands one more check item, which is no option of the plugin: the "Play sound" choice of the IDE for the notification group of the
 * agents that ask or finish ([NotificationSoundAction]).
 *
 * The group is registered in `plugin.xml`, so it goes with the plugin; its items belong to it.
 */
class QuickSettingsGroup :
    ActionGroup(),
    DumbAware {
    private val items: List<AnAction> by lazy {
        val options =
            service<AiAgentDashboardSettings>()
                .toggles
                .filter { it.inQuickMenu }
                .sortedBy { it.quickMenuPlace }
        options.map<ToggleSetting, AnAction> { ToggleSettingAction(it) } +
            NotificationSoundAction() + Separator.create() + AllSettingsAction()
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun getChildren(e: AnActionEvent?): Array<AnAction> = items.toTypedArray()

    companion object {
        /** Opens the settings of the IDE on the page of the plugin, for [project]. The tests replace it, because no dialog can open there. */
        internal var openSettings: (Project?) -> Unit = { project ->
            ShowSettingsUtil.getInstance().showSettingsDialog(project, SETTINGS_PAGE)
        }

        /** The page of the plugin among the settings of the IDE, registered in `plugin.xml` as `AiAgentDashboard.Settings`. */
        internal val SETTINGS_PAGE = AiAgentDashboardConfigurable::class.java
    }
}

// A check item of one on/off option: it shows the value and changes it, and keeps the menu open.
internal class ToggleSettingAction(
    private val toggle: ToggleSetting,
) : ToggleAction(AiAgentDashboardBundle.message(toggle.textKey)),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.keepPopupOnPerform = KeepPopupOnPerform.Always
    }

    override fun isSelected(e: AnActionEvent): Boolean = toggle.get()

    override fun setSelected(
        e: AnActionEvent,
        state: Boolean,
    ) = toggle.set(state)
}

// A check item of the IDE setting "Play sound" of the group of the agents that ask or finish: it reads the setting of the IDE each time the menu
// asks, and a click writes it, so that Settings | Appearance & Behavior | Notifications shows the same. The plugin stores nothing of its own for it.
// An IDE that has no such setting that the plugin can read (see [GroupSound]) hides the item.
internal class NotificationSoundAction :
    ToggleAction(AiAgentDashboardBundle.message("quickSettings.sound")),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.keepPopupOnPerform = KeepPopupOnPerform.Always
        e.presentation.isEnabledAndVisible = GroupSound.isOn(NOTIFICATION_GROUP_ID) != null
    }

    override fun isSelected(e: AnActionEvent): Boolean = GroupSound.isOn(NOTIFICATION_GROUP_ID) ?: false

    override fun setSelected(
        e: AnActionEvent,
        state: Boolean,
    ) {
        GroupSound.set(NOTIFICATION_GROUP_ID, state)
    }
}

// The last item: the settings dialog of the IDE, on the page of the plugin, for the project of the window of the menu.
internal class AllSettingsAction : DumbAwareAction(AiAgentDashboardBundle.message("quickSettings.all")) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) = QuickSettingsGroup.openSettings(e.project)
}
