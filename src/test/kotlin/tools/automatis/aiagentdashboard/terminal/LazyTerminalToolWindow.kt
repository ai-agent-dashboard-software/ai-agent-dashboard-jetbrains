package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.serviceContainer.ComponentManagerImpl
import com.intellij.toolWindow.ToolWindowHeadlessManagerImpl
import com.intellij.ui.content.ContentManager
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * The Terminal tool window as the IDE has it before anybody uses it: its content manager does not exist until
 * something asks for it, and `contentManagerIfCreated` tells so.
 *
 * The headless tool window manager cannot model that. Its tool window creates the content manager when it is
 * constructed and returns it from `contentManagerIfCreated` (`ToolWindowHeadlessManagerImpl.MockToolWindow` in
 * the platform sources of 2026.2 and 2026.3), so a test that used it could not tell whether the code under test
 * forced the content manager. This class installs a tool window manager that hands out a tool window with the
 * lazy behaviour and keeps the headless one for every other tool window.
 */
class LazyTerminalToolWindow private constructor(
    private val project: Project,
    private val mock: ToolWindowHeadlessManagerImpl.MockToolWindow,
    private val custom: ContentManager?,
) {
    /** Whether the content manager was asked for with `getContentManager`, which creates it in the IDE. */
    var contentManagerCreated = false
        private set

    /** What `isActive` of the tool window answers. */
    var active = false

    /** What `isVisible` of the tool window answers: a tool window that is shown already when the source starts. */
    var visible = false

    /** Called when the tool window is shown by `show()`, as the platform does when it shows and builds the tabs. */
    var onShow: () -> Unit = {}

    /** How many times the tool window was activated. */
    var activations = 0
        private set

    // The platform runs the runnable of an activation later, when the tool window is shown: the double keeps it.
    private val activationRunnables = mutableListOf<Runnable>()

    /** Runs the runnables of the activations so far, as the platform does when the tool window is shown. */
    fun runActivations() {
        activationRunnables.toList().also { activationRunnables.clear() }.forEach(Runnable::run)
    }

    /** Creates the content manager. */
    val contentManager: ContentManager
        get() {
            contentManagerCreated = true
            return custom ?: mock.contentManager
        }

    val toolWindow: ToolWindow =
        Proxy.newProxyInstance(ToolWindow::class.java.classLoader, arrayOf(ToolWindow::class.java)) { _, method, args ->
            when (method.name) {
                "activate" -> {
                    activations++
                    (args[0] as Runnable?)?.let(activationRunnables::add)
                }

                "getId" -> {
                    "Terminal"
                }

                "show" -> {
                    if (args.isNullOrEmpty()) onShow()
                    try {
                        method.invoke(mock, *(args ?: emptyArray()))
                    } catch (e: InvocationTargetException) {
                        throw e.targetException
                    }
                }

                "isActive" -> {
                    active
                }

                "isVisible" -> {
                    visible
                }

                "getContentManager" -> {
                    contentManager
                }

                // The platform: `getComponent` is `contentManager.value.component`, which creates the content manager, its decorator and the header with its toolbar.
                "getComponent" -> {
                    contentManager.component
                }

                "getContentManagerIfCreated" -> {
                    if (contentManagerCreated) custom ?: mock.contentManager else null
                }

                else -> {
                    try {
                        method.invoke(mock, *(args ?: emptyArray()))
                    } catch (e: InvocationTargetException) {
                        throw e.targetException
                    }
                }
            }
        } as ToolWindow

    /** The IDE creates the content manager and announces the tool window. */
    fun show() {
        contentManager
        project.messageBus.syncPublisher(ToolWindowManagerListener.TOPIC).toolWindowShown(toolWindow)
    }

    companion object {
        fun install(
            project: Project,
            disposable: Disposable,
            contentManager: ContentManager? = null,
        ): LazyTerminalToolWindow {
            // MockToolWindow and ToolWindowHeadlessManagerImpl are platform test classes (they can change): none is public.
            val terminal = LazyTerminalToolWindow(project, ToolWindowHeadlessManagerImpl.MockToolWindow(project), contentManager)
            Disposer.register(disposable) { Disposer.dispose(terminal.mock.disposable) }
            val manager =
                object : ToolWindowHeadlessManagerImpl(project) {
                    override fun getToolWindow(id: String?): ToolWindow? =
                        if (id ==
                            "Terminal"
                        ) {
                            terminal.toolWindow
                        } else {
                            super.getToolWindow(id)
                        }
                }
            // ComponentManagerImpl is a platform impl class (it can change): no public API replaces a project service in a test.
            (project as ComponentManagerImpl).replaceServiceInstance(ToolWindowManager::class.java, manager, disposable)
            return terminal
        }
    }
}
