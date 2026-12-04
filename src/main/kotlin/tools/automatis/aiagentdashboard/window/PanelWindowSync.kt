package tools.automatis.aiagentdashboard.window

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.util.messages.MessageBusConnection
import tools.automatis.aiagentdashboard.AI_AGENT_DASHBOARD_TOOL_WINDOW_ID
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.util.concurrent.ConcurrentHashMap

/**
 * Connects [PanelSync] to the IDE: follows the tool windows of every open project and passes a show or hide of the panel on to the other
 * projects, when the user wants that (the setting "Open and close the panel in all project windows").
 *
 * A project joins from its post-startup activity, after the IDE has restored its tool window layout from its own workspace, and the sync
 * listens to it only from then on, so the restored state is never passed on, and the project takes the state of the others instead, see
 * [PanelSync.attach]. When the tool window is not registered yet at that time, the project joins when the platform registers it.
 */
@Service(Service.Level.APP)
internal class PanelWindowSync : Disposable {
    private class Joined(
        val view: IdePanelView,
        val connection: MessageBusConnection,
    )

    private val sync =
        PanelSync(
            enabled = { service<AiAgentDashboardSettings>().panelInAllWindows },
            later = ::onEventThread,
        )
    private val joined = ConcurrentHashMap<Project, Joined>()

    /** Puts the project under the sync. Call it from any thread, once the project has opened. */
    fun projectOpened(project: Project) {
        onEventThread { join(project) }
    }

    /** Marks the project as closing, which takes it out of the sync as a source and as a target. Call it from any thread. */
    fun projectClosing(project: Project) {
        joined[project]?.view?.projectClosing = true
    }

    /** Takes the project out of the sync. Call it from any thread, after the project has closed. */
    fun projectClosed(project: Project) {
        val gone = joined.remove(project) ?: return
        gone.view.projectClosing = true
        onEventThread {
            sync.detach(gone.view)
            gone.connection.disconnect()
        }
    }

    override fun dispose() {
        joined.values.forEach { it.connection.disconnect() }
        joined.clear()
    }

    private fun join(project: Project) {
        if (project.isDisposed || joined.containsKey(project)) return
        val view = IdePanelView(project)
        val connection = project.messageBus.connect(this)
        joined[project] = Joined(view, connection)
        connection.subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                // Not the overload with the tool window: it is internal API, and JetBrains Marketplace rejects a plugin that uses it. The
                // event does not say which tool window changed, so the sync looks at the panel itself.
                override fun stateChanged(
                    toolWindowManager: ToolWindowManager,
                    changeType: ToolWindowManagerListener.ToolWindowManagerEventType,
                ) = sync.changed(view)

                // The registration of the panel comes with the restore of the layout, so the project joins after that event is over.
                override fun toolWindowsRegistered(
                    ids: List<String>,
                    toolWindowManager: ToolWindowManager,
                ) {
                    if (AI_AGENT_DASHBOARD_TOOL_WINDOW_ID in ids) onEventThread { sync.attach(view) }
                }
            },
        )
        sync.attach(view)
    }

    // Any modality: the sync only shows or hides a tool window, which is safe while a dialog is open.
    private fun onEventThread(task: Runnable) = ApplicationManager.getApplication().invokeLater(task, ModalityState.any())
}
