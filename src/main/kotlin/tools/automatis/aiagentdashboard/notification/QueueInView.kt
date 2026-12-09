package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.ToolWindowManager
import tools.automatis.aiagentdashboard.AI_AGENT_DASHBOARD_TOOL_WINDOW_ID
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings

/** Whether and how the Queue block stands in for the notification of the IDE now. */
internal enum class QueueSight {
    /** The Queue is off, or the panel of the IDE window that was in front last is closed: the notifications are as without the Queue. */
    OUT_OF_SIGHT,

    /** The Queue is on and the panel is open, and the IDE is the active application: the user looks at the block. No balloon and no system notification; the sound of the Queue. */
    IDE_ACTIVE,

    /** The Queue is on and the panel is open, and the IDE is not the active application: no balloon, which would cover the panel when the user comes back, but the system notification and the sound of the Queue. */
    IDE_IN_BACKGROUND,
}

/** What the Queue block does to the notifications now. The seam of the notifier, so that a test decides the answer and no window is asked. */
internal fun interface QueueInView {
    /** The [QueueSight] now. Called on the event dispatch thread. */
    fun sight(): QueueSight

    companion object {
        /** The block is never in sight: every terminal that starts to wait gets its balloon. */
        val Never = QueueInView { QueueSight.OUT_OF_SIGHT }
    }
}

/**
 * The answer of [QueueInView] from three facts, each read when asked: the option "Show Queue", whether the panel of the active IDE window is open,
 * and whether the IDE is the active application of the system. The option and the panel decide whether the Queue is in sight; the IDE says how.
 *
 * @param queueOn whether the option "Show Queue" is on
 * @param ideActive whether the IDE is the active application
 * @param panelOpen whether the tool window of the panel is visible in the IDE window that was active last
 */
internal class QueueSeen(
    private val queueOn: () -> Boolean,
    private val ideActive: () -> Boolean,
    private val panelOpen: () -> Boolean,
) : QueueInView {
    override fun sight(): QueueSight =
        when {
            !queueOn() || !panelOpen() -> QueueSight.OUT_OF_SIGHT
            ideActive() -> QueueSight.IDE_ACTIVE
            else -> QueueSight.IDE_IN_BACKGROUND
        }

    companion object {
        /** The platform's answers: the settings of the plugin, the state of the application and the tool window of the window that has the focus. */
        fun ofIde(): QueueSeen =
            QueueSeen(
                queueOn = { service<AiAgentDashboardSettings>().showQueue },
                ideActive = { ApplicationManager.getApplication().isActive },
                panelOpen = { panelOpenIn(IdeFocusManager.getGlobalInstance().lastFocusedFrame?.project) },
            )

        // A project that is disposed has no tool window manager; a window without a project (the welcome screen) has no panel.
        private fun panelOpenIn(project: Project?): Boolean =
            project != null && !project.isDisposed &&
                ToolWindowManager.getInstance(project).getToolWindow(AI_AGENT_DASHBOARD_TOOL_WINDOW_ID)?.isVisible == true
    }
}
