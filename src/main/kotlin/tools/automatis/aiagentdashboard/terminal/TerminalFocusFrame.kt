package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeListener
import javax.swing.SwingUtilities

/**
 * Which part of the Terminal tool window holds the keyboard focus when the tool window is split, as a function of the components alone.
 *
 * A split pane is a content manager of its own, with its own tab row, and only the selected tab of a pane has its view in the window. So the
 * views that are shown are the split panes that have a terminal, one view for each. The pane of a view is the largest container that
 * has this view and no other shown view: it is the pane with its tab row when the tab row is in it, and the view alone when the platform
 * lays the tab row out elsewhere. The panes of the views are separate parts of the window, whatever the nesting of the splitters.
 */
internal object TerminalPanes {
    /** The pane of [view] among the shown [views]: the highest ancestor of [view] that holds no other view of [views]. */
    fun paneOf(
        view: Component,
        views: Collection<Component>,
    ): Component {
        val others = views.filter { it !== view }
        var pane = view
        while (true) {
            val parent = pane.parent ?: return pane
            if (others.any { SwingUtilities.isDescendingFrom(it, parent) }) return pane
            pane = parent
        }
    }

    /** The panes of the shown [views], one for each distinct view. */
    fun panes(views: List<Component>): List<Component> {
        val shown = views.distinct()
        return shown.map { paneOf(it, shown) }
    }

    /**
     * The pane to frame: the pane of one of the shown [views] that has [focusOwner] or contains it, and null when there is less than two
     * such panes, when nothing has the focus and when the focus is in none of the panes.
     */
    fun framed(
        views: List<Component>,
        focusOwner: Component?,
    ): Component? {
        val panes = panes(views)
        if (panes.size < 2 || focusOwner == null) return null
        return panes.firstOrNull { SwingUtilities.isDescendingFrom(focusOwner, it) }
    }
}

/** The place where the frame is drawn. The seam of [TerminalFocusFrame]. */
internal interface FrameSurface {
    /** Draws the frame around [pane] and nowhere else, or no frame for null. Call it on the event dispatch thread; a repeated call with the same pane does nothing. */
    fun show(pane: Component?)
}

/**
 * Frames the terminal of the Terminal tool window that has the keyboard focus, but only while the tool window shows two or more terminals
 * side by side (the splits of IDE 2026.1 and later): with one terminal the frame says nothing, and with the focus in the editor or in another
 * tool window no terminal has it. The pane to frame is [TerminalPanes.framed] of the terminals of the tool window that are shown.
 *
 * The frame is drawn by the [surface], over the window, so the layout of the terminals never changes. It is updated when the focus owner
 * changes, which includes a switch to a tab of another split and a click into another split, and when a terminal appears, changes (a tab
 * moves in the tool window) or closes, and at [refresh] and [refreshLater], which the service calls when the tool window is shown or hidden. The
 * disposal removes every registration and the frame.
 *
 * @param focusOwner the component that has the keyboard focus, which is not the temporary owner that a menu or a popup takes: the frame
 * stays while a menu is open above the terminal
 * @param isShown whether a view is in a showing window; the tests replace it, because their components have no window
 * @param later runs a task on the event dispatch thread, after the current event; the tests replace it
 * @param enabled whether the user wants the frame (the setting of the plugin); while it is off no pane is framed
 */
internal class TerminalFocusFrame(
    private val source: TerminalSource,
    private val surface: FrameSurface,
    parent: Disposable,
    private val focusOwner: () -> Component? = { KeyboardFocusManager.getCurrentKeyboardFocusManager().permanentFocusOwner },
    private val isShown: (Component) -> Boolean = { it.isShowing },
    private val later: (Runnable) -> Unit = { ApplicationManager.getApplication().invokeLater(it, ModalityState.any()) },
    private val enabled: () -> Boolean = { service<AiAgentDashboardSettings>().frameFocusedTerminal },
) : Disposable {
    private val lock = Any()
    private val watched = mutableMapOf<TerminalHandle, AutoCloseable>()
    private var appearance: AutoCloseable? = null
    private var disposed = false
    private var updatePending = false
    private var lastReport = ""
    private val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    private val focusListener = PropertyChangeListener { refresh() }

    init {
        Disposer.register(parent, this)
    }

    /** Starts following the terminals and the focus. Call it on the event dispatch thread. A second call does nothing. */
    fun start() {
        synchronized(lock) {
            if (disposed || appearance != null) return
            appearance =
                source.onTerminalAppeared {
                    watch(it)
                    refreshLater()
                }
        }
        source.terminals().forEach(::watch)
        focusManager.addPropertyChangeListener(PERMANENT_FOCUS_OWNER, focusListener)
        LOG.info("Started, terminals=${source.terminals().size}")
        refresh()
    }

    /** Looks at the terminals and at the focus again and moves the frame. Call it on the event dispatch thread. */
    fun refresh() {
        if (synchronized(lock) { disposed }) return
        val terminals = source.terminals()
        val inToolWindow = terminals.filter { it.inToolWindow }
        val withView = inToolWindow.mapNotNull { it.viewComponent }
        val shown = withView.filter(isShown)
        val focus = focusOwner()
        val framed = if (enabled()) TerminalPanes.framed(shown, focus) else null
        surface.show(framed)
        report(terminals.size, inToolWindow.size, withView.size, shown, focus, framed)
    }

    // The debug log of what the frame decided, for a look at a frame that does not show: one line for each change of the inputs, with counts
    // and class names only; it is written when the debug log of the plugin is on, and the inputs are not collected otherwise. A title that changes or a repaint repeats the same line, which is not written again.
    private fun report(
        terminals: Int,
        inToolWindow: Int,
        withView: Int,
        shown: List<Component>,
        focus: Component?,
        framed: Component?,
    ) {
        if (!LOG.isDebugEnabled) return
        val panes = TerminalPanes.panes(shown)
        val focusPane = panes.indexOfFirst { pane -> focus != null && SwingUtilities.isDescendingFrom(focus, pane) }
        val line =
            "terminals=$terminals inToolWindow=$inToolWindow withView=$withView shown=${shown.size} panes=${panes.size} " +
                "focus=${focus?.javaClass?.name} focusInPane=$focusPane frame=${framed?.javaClass?.name}"
        if (line != lastReport) LOG.debug(line)
        lastReport = line
    }

    /** Does [refresh] on the event dispatch thread after the current event, once for any number of calls. Call it on any thread. */
    fun refreshLater() {
        synchronized(lock) {
            if (disposed || updatePending) return
            updatePending = true
        }
        later {
            synchronized(lock) { updatePending = false }
            refresh()
        }
    }

    private fun watch(terminal: TerminalHandle) {
        val registrations = mutableListOf<AutoCloseable>()
        synchronized(lock) {
            if (disposed || terminal in watched) return
            watched[terminal] = AutoCloseable { registrations.forEach(AutoCloseable::close) }
        }
        registrations += terminal.onChanged(::refreshLater)
        registrations +=
            terminal.onClosed {
                synchronized(lock) { watched.remove(terminal) }?.close()
                refreshLater()
            }
        // The service can be disposed while the registrations were made.
        if (synchronized(lock) { disposed }) registrations.forEach(AutoCloseable::close)
    }

    override fun dispose() {
        val registrations =
            synchronized(lock) {
                disposed = true
                appearance.also { appearance = null }.let { listOfNotNull(it) + watched.values }.also { watched.clear() }
            }
        LOG.info("Disposed")
        focusManager.removePropertyChangeListener(PERMANENT_FOCUS_OWNER, focusListener)
        registrations.forEach(AutoCloseable::close)
        surface.show(null)
    }

    private companion object {
        val LOG = logger<TerminalFocusFrame>()
        const val PERMANENT_FOCUS_OWNER = "permanentFocusOwner"
    }
}
