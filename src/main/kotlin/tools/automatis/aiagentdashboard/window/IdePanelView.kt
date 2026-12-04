package tools.automatis.aiagentdashboard.window

import com.intellij.ide.ui.UISettings
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.openapi.wm.ex.ToolWindowManagerEx
import tools.automatis.aiagentdashboard.AI_AGENT_DASHBOARD_TOOL_WINDOW_ID

/**
 * The panel of a project as the platform has it. Only public API: the tool window comes from [ToolWindowManager], and the platform's
 * layout to restore after "Hide All Tool Windows" from [ToolWindowManagerEx.layoutToRestoreLater], which is not marked internal, unlike
 * the list of all tool windows of that class.
 */
internal class IdePanelView(
    private val project: Project,
) : PanelView {
    /** Set when the closing of the project starts, from any thread. */
    @Volatile
    var projectClosing = false

    // Null for a project that is disposed: its tool window manager is gone, and asking for it fails.
    private val window: ToolWindow?
        get() = if (project.isDisposed) null else ToolWindowManager.getInstance(project).getToolWindow(AI_AGENT_DASHBOARD_TOOL_WINDOW_ID)

    override val visible: Boolean? get() = window?.isVisible

    override val docked: Boolean get() = window?.let { it.type == ToolWindowType.DOCKED && !it.isAutoHide } ?: false

    override val hideAllActive: Boolean
        get() = !project.isDisposed && (ToolWindowManager.getInstance(project) as? ToolWindowManagerEx)?.layoutToRestoreLater != null

    // When the IDE exits, the platform closes the projects one after another, and each one is marked from its own closing; an application that
    // is disposed has no projects left to look after.
    override val closing: Boolean get() = projectClosing || project.isDisposed || ApplicationManager.getApplication().isDisposed

    // Distraction-free mode is a registry value of the platform; the key is read defensively, because a missing key throws.
    override val specialMode: Boolean
        get() = UISettings.getInstance().presentationMode || runCatching { Registry.`is`(DISTRACTION_FREE_KEY) }.getOrDefault(false)

    // show() does not activate the tool window, so the window does not take the keyboard focus or come to the front.
    override fun show() {
        window?.show()
    }

    override fun hide() {
        window?.hide()
    }

    private companion object {
        const val DISTRACTION_FREE_KEY = "editor.distraction.free.mode"
    }
}
