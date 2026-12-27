package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.notification.GroupSound
import tools.automatis.aiagentdashboard.notification.NOTIFICATION_GROUP_ID
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings

/**
 * The button "Hide Queue" in the title of the tool window, next to Focus Mode: the list icon of the platform, crossed out as the bell of the mute button is. It is the inverse of the
 * stored option [AiAgentDashboardSettings.showQueue], which is on at the start, so that no button of the title looks pressed in the default state: the button is selected, pressed,
 * while the Queue block is hidden, and a click changes the option at once. The tooltip says what the button does in the state that it has: "Hide the queue" and "Show the queue". The
 * id of the action is still `AiAgentDashboard.ShowQueue`.
 */
class ShowQueueAction :
    ToggleAction(),
    DumbAware {
    init {
        templatePresentation.icon = SlashedIcon(AllIcons.Actions.ListFiles)
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        e.presentation.description = tooltip(hidden = isSelected(e))
    }

    // Selected means hidden: the option "Show Queue" is off.
    override fun isSelected(e: AnActionEvent): Boolean = !service<AiAgentDashboardSettings>().showQueue

    override fun setSelected(
        e: AnActionEvent,
        state: Boolean,
    ) {
        service<AiAgentDashboardSettings>().showQueue = !state
    }

    companion object {
        /** The tooltip of the button for the state of the queue: it hides the queue while it is shown, and shows it while it is hidden. */
        internal fun tooltip(hidden: Boolean): String =
            AiAgentDashboardBundle.message(if (hidden) "aiAgentDashboard.queue.tooltip.hidden" else "aiAgentDashboard.queue.tooltip.shown")
    }
}

/**
 * The mute button for the notifications of the agents in the title of the tool window, next to Focus Mode: the bell of the platform, crossed out as the eye of the hidden
 * projects is. It is no option of the plugin: it is the "Play sound" choice of the IDE for the notification group of the agents that ask, finish or fail (see [GroupSound]), which the
 * page of the notifications of the IDE shows too, so the plugin keeps no copy of it. The button is selected, pressed, while the sound is muted, which is while the choice is off;
 * not selected is the sound on, as it is at the start. It is hidden when this IDE has no such choice that the plugin can read. The tooltip says what the button does in the
 * state that it has: "Mute agent notifications" and "Unmute agent notifications".
 */
class PlaySoundAction :
    ToggleAction(),
    DumbAware {
    init {
        templatePresentation.icon = SlashedIcon(AllIcons.Toolwindows.Notifications)
    }

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        super.update(e)
        val on = GroupSound.isOn(NOTIFICATION_GROUP_ID)
        e.presentation.isEnabledAndVisible = on != null
        e.presentation.description = tooltip(muted = on == false)
    }

    // Selected means muted: the choice "Play sound" of the group is off.
    override fun isSelected(e: AnActionEvent): Boolean = GroupSound.isOn(NOTIFICATION_GROUP_ID) == false

    override fun setSelected(
        e: AnActionEvent,
        state: Boolean,
    ) {
        GroupSound.set(NOTIFICATION_GROUP_ID, !state)
    }

    companion object {
        /** The tooltip of the button for the state of the sound: it mutes while the sound is on, and unmutes while it is muted. */
        internal fun tooltip(muted: Boolean): String =
            AiAgentDashboardBundle.message(if (muted) "aiAgentDashboard.sound.tooltip.muted" else "aiAgentDashboard.sound.tooltip.on")
    }
}
