package tools.automatis.aiagentdashboard.window

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.WindowManager
import java.awt.AWTEvent
import java.awt.Frame
import java.awt.Toolkit
import java.awt.event.AWTEventListener

/**
 * The windows of the IDE as the platform has them. The service removes the listeners that it registered with the toolkit when
 * the platform disposes it, also when the plugin is unloaded. Installing a listener and removing all of them exclude each other,
 * so a listener is never added after the removal.
 */
class IdeProjectWindows :
    ProjectWindows,
    Disposable {
    private val lock = Any()
    private var disposed = false
    private val installed = mutableListOf<AWTEventListener>()

    /** Adds a listener to the toolkit. The tests replace it. */
    internal var addToolkitListener: (AWTEventListener) -> Unit = {
        Toolkit.getDefaultToolkit().addAWTEventListener(it, AWTEvent.WINDOW_STATE_EVENT_MASK)
    }

    override fun isMinimized(project: Project): Boolean {
        val frame = WindowManager.getInstance().getFrame(project) ?: return false
        return frame.extendedState and Frame.ICONIFIED != 0
    }

    // The toolkit reports a change of the state of a frame after the frame has the new state: the peer sets it first. A
    // window event of another kind (activated, opened) says nothing about the state, so the listener asks for state events only.
    override fun onChanged(listener: () -> Unit) {
        val awtListener = AWTEventListener { listener() }
        synchronized(lock) {
            check(!disposed) { "The windows service is disposed" }
            addToolkitListener(awtListener)
            installed += awtListener
        }
    }

    override fun dispose() {
        synchronized(lock) {
            disposed = true
            val toolkit = Toolkit.getDefaultToolkit()
            installed.forEach(toolkit::removeAWTEventListener)
            installed.clear()
        }
    }
}
