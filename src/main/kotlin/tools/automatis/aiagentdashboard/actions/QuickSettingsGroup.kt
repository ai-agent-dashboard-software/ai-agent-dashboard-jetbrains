package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.KeepPopupOnPerform
import com.intellij.openapi.actionSystem.Presentation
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
 * options that are not on/off, the on/off options that are not marked for the menu, and the hooks, which need a consent, are only on the page. The queue
 * and the sound of the notifications have buttons of their own in the title, see [ShowQueueAction] and [PlaySoundAction].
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
        options.map<ToggleSetting, AnAction> { ToggleSettingAction(it) } + Separator.create() + AllSettingsAction()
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
) : ToggleAction(AiAgentDashboardBundle.message(toggle.quickMenuTextKey)),
    DumbAware {
    private val marked = toggle.quickMenuIcon?.let { CheckedIcon(it, checked = true) }
    private val unmarked = toggle.quickMenuIcon?.let { CheckedIcon(it, checked = false) }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.keepPopupOnPerform = KeepPopupOnPerform.Always
        showState(e.presentation, if (toggle.quickGet()) marked else unmarked)
    }

    override fun isSelected(e: AnActionEvent): Boolean = toggle.quickGet()

    override fun setSelected(
        e: AnActionEvent,
        state: Boolean,
    ) = toggle.quickSet(state)
}

// The last item: the settings dialog of the IDE, on the page of the plugin, for the project of the window of the menu.
internal class AllSettingsAction : DumbAwareAction(AiAgentDashboardBundle.message("quickSettings.all"), null, AllIcons.General.GearPlain) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun actionPerformed(e: AnActionEvent) = QuickSettingsGroup.openSettings(e.project)
}
