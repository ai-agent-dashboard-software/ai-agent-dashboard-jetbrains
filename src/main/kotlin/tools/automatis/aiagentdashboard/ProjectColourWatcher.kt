package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.Service
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.AppExecutorUtil
import java.awt.AWTEvent
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tells the panels that the colour of a project may have changed because the user chose it in the menu "Change Project Color" of the IDE, which has no notice of
 * its own that is public API.
 *
 * - A colour of the palette is set at once by an action of the IDE, so the watcher listens to the actions that are performed ([AnActionListener]) and tells the
 *   panels once after it, and watches nothing; a watch that still runs for a picker ends.
 * - "Custom Color…" opens a picker, which sets the colour at each choice while it is open, and no action is performed then. After the action that opens it, and
 *   after any action of the package of the actions of the project icon that is not known to finish at once, the watcher tells the panels when the mouse is released or
 *   dragged and when a key is released, which is how the picker is operated, for [WATCH_SECONDS] seconds, once. There is no public sign that the picker closed,
 *   so the time limit ends the watch. The events are coalesced: any number of them within [LOOK_MILLIS] ms give one notice, so a drag in the picker costs one look
 *   and one repaint of the panels in that time. No timer runs otherwise, and nothing is listened to between the choices of a colour.
 *
 * The panels look at their own colour after the notice, see [PanelTint], and repaint their rows, whose icons paint the colour that the project has at the paint.
 */
@Service(Service.Level.APP)
class ProjectColourWatcher : Disposable {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var watching = false
    private var stopWatching: ScheduledFuture<*>? = null

    private val awtListener = AWTEventListener { event -> onAwtEvent(event.id) }
    private val lookPending = AtomicBoolean(false)

    init {
        ApplicationManager
            .getApplication()
            .messageBus
            .connect(this)
            .subscribe(
                AnActionListener.TOPIC,
                object : AnActionListener {
                    override fun afterActionPerformed(
                        action: AnAction,
                        event: AnActionEvent,
                        result: com.intellij.openapi.actionSystem.AnActionResult,
                    ) {
                        if (!action.javaClass.name.startsWith(PROJECT_ACTIONS)) return
                        tell()
                        // The choice of a colour of the palette is done by now; any other action of the package may open a picker.
                        if (action.javaClass.name == PALETTE_ACTION) stop() else watchForAWhile()
                    }
                },
            )
    }

    /** Calls [listener] after a colour of a project may have changed, until [parent] is disposed. It runs on the event dispatch thread. */
    fun onChanged(
        parent: Disposable,
        listener: () -> Unit,
    ) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
    }

    private fun tell() = listeners.forEach { it() }

    /** An event of the mouse or the keys while the watch runs: one notice for any number of them in [LOOK_MILLIS] ms, on the event dispatch thread. */
    internal fun onAwtEvent(id: Int) {
        if (id != MouseEvent.MOUSE_RELEASED && id != MouseEvent.MOUSE_DRAGGED && id != KeyEvent.KEY_RELEASED) return
        if (!lookPending.compareAndSet(false, true)) return
        AppExecutorUtil.getAppScheduledExecutorService().schedule(
            {
                ApplicationManager.getApplication().invokeLater({
                    lookPending.set(false)
                    tell()
                }, ModalityState.any())
            },
            LOOK_MILLIS,
            TimeUnit.MILLISECONDS,
        )
    }

    /** Whether the mouse and the keys are watched now. */
    internal val isWatching: Boolean get() = synchronized(this) { watching }

    // Listens to the mouse and the keys for WATCH_SECONDS seconds from now; a second action in that time makes the time run from then.
    private fun watchForAWhile() {
        synchronized(this) {
            if (!watching) {
                watching = true
                Toolkit.getDefaultToolkit().addAWTEventListener(awtListener, AWT_MASK)
            }
            stopWatching?.cancel(false)
            stopWatching = AppExecutorUtil.getAppScheduledExecutorService().schedule(::stop, WATCH_SECONDS, TimeUnit.SECONDS)
        }
    }

    private fun stop() {
        synchronized(this) {
            if (!watching) return
            watching = false
            Toolkit.getDefaultToolkit().removeAWTEventListener(awtListener)
            stopWatching?.cancel(false)
            stopWatching = null
        }
    }

    override fun dispose() {
        stop()
    }

    companion object {
        /** The package of the actions of the IDE that change the icon and the colour of a project. */
        internal const val PROJECT_ACTIONS = "com.intellij.openapi.wm.impl.welcomeScreen.projectActions."

        /** The action of the IDE that sets a colour of the palette, which is done when the action is performed. */
        internal const val PALETTE_ACTION = PROJECT_ACTIONS + "ChangeProjectColorAction"

        /** The time in which the events of the mouse and the keys give one notice. */
        internal const val LOOK_MILLIS = 100L

        /** How long the mouse and the keys are watched after the action that opens a picker. */
        internal const val WATCH_SECONDS = 120L

        private const val AWT_MASK = AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK or AWTEvent.KEY_EVENT_MASK
    }
}
