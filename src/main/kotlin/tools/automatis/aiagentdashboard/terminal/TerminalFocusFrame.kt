package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import tools.automatis.aiagentdashboard.StateColours
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.notification.FrameFlashStyle
import tools.automatis.aiagentdashboard.notification.FrameFlashes
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.awt.Color
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeListener
import javax.swing.SwingUtilities

/**
 * What a frame says: the pane holds the keyboard focus of the focused window (blue), or its agent waits for the user in [state], the state that
 * the frame has the colour of: it asks (yellow), stopped with an error (red) or finished (grey).
 */
internal enum class FrameKind(
    val state: AgentState?,
) {
    FOCUS(null),
    YOUR_TURN(AgentState.YOUR_TURN),
    FAILED(AgentState.FAILED),
    FINISHED(AgentState.FINISHED),
    ;

    /** The colour of the frame, which follows the theme at the moment of the paint: the underline of the focused tab, or the colour of the mark of the state. */
    fun colour(): Color = if (state == null) JBUI.CurrentTheme.DefaultTabs.underlineColor() else checkNotNull(StateColours.of(state))
}

/**
 * A pane that gets a frame, and which one. [glow] is the strength of its flash from 0 to 1, see [tools.automatis.aiagentdashboard.notification.FrameFlashes]:
 * 0 is the plain frame.
 */
internal data class PaneFrame(
    val pane: Component,
    val kind: FrameKind,
    val glow: Float = 0f,
)

/** A terminal that is shown: its [view] and what its agent does, as the plugin publishes it. */
internal class ShownTerminal(
    val view: Component,
    val agentState: AgentState,
)

/**
 * Which part of the Terminal tool window holds the keyboard focus when the tool window is split, and which shown terminals wait for the user,
 * as a function of the components alone.
 *
 * A split pane is a content manager of its own, with its own tab row, and only the selected tab of a pane has its view in the window. So the
 * views that are shown are the split panes that have a terminal, one view for each. The pane of a view is the largest container that
 * has this view and no other shown view: it is the pane with its tab row when the tab row is in it, and the view alone when the platform
 * lays the tab row out elsewhere. The panes of the views are separate parts of the window, whatever the nesting of the splitters.
 */
internal object TerminalPanes {
    /**
     * The pane of [view] among the shown [views]: the highest ancestor of [view] that holds no other view of [views]. When [view] is the
     * only one, that would be the whole window, so the pane is [limit], the content of the tool window, when the view is in it, and the
     * view alone otherwise.
     */
    fun paneOf(
        view: Component,
        views: Collection<Component>,
        limit: Component? = null,
    ): Component {
        val others = views.filter { it !== view }
        if (others.isEmpty()) return limit?.takeIf { SwingUtilities.isDescendingFrom(view, it) } ?: view
        var pane = view
        while (true) {
            val parent = pane.parent ?: return pane
            if (others.any { SwingUtilities.isDescendingFrom(it, parent) }) return pane
            pane = parent
        }
    }

    /** The panes of the shown [views], one for each distinct view. */
    fun panes(
        views: List<Component>,
        limit: Component? = null,
    ): List<Component> {
        val shown = views.distinct()
        return shown.map { paneOf(it, shown, limit) }
    }

    /**
     * The pane that [frames] frames in blue while a window of the IDE has the system focus: the pane of one of the shown [views] that has
     * [focusOwner] or contains it, and null when there is less than two such panes, when nothing has the focus and when the focus is in none
     * of the panes.
     */
    fun framed(
        views: List<Component>,
        focusOwner: Component?,
    ): Component? {
        val panes = panes(views)
        if (panes.size < 2 || focusOwner == null) return null
        return panes.firstOrNull { SwingUtilities.isDescendingFrom(focusOwner, it) }
    }

    /**
     * The frames of the panes of the [shown] terminals, with the keyboard focus in [focusOwner], [toolWindow] the content of the
     * Terminal tool window, or null when it is not known, and [windowFocused] whether a window of the IDE has the system focus:
     * - the pane that has the focus is blue while two or more panes are shown, see [framed], and has no frame when it is the only one:
     *   the user is in it, and it needs no other frame, so it does not have the frame of its state;
     * - while no window of the IDE has the system focus, what the user types goes to another application, so there is no blue frame, and the
     *   pane that keeps the focus of its window for the return of the user is like any other pane, also when it is the only one;
     * - another pane is yellow when its agent asks, red when its agent stopped with an error, grey when its agent finished, and has no frame
     *   in any other state, also when it is the only pane shown and the focus is in the editor or nowhere.
     */
    fun frames(
        shown: List<ShownTerminal>,
        focusOwner: Component?,
        toolWindow: Component?,
        windowFocused: Boolean,
    ): List<PaneFrame> {
        val terminals = shown.distinctBy { it.view }
        val views = terminals.map { it.view }
        val panes = panes(views, toolWindow)
        // The pane that the user is in: none while the user is in another application.
        val inUse = focusOwner?.takeIf { windowFocused }
        val focused = if (inUse == null) -1 else panes.indexOfFirst { SwingUtilities.isDescendingFrom(inUse, it) }
        return terminals.mapIndexedNotNull { index, terminal ->
            val kind =
                when {
                    index == focused -> if (panes.size >= 2) FrameKind.FOCUS else null
                    else -> kindOf(terminal.agentState)
                }
            kind?.let { PaneFrame(panes[index], it) }
        }
    }

    // The frame of a state that waits for the user, or null for any other state: a test compares the kinds with waitsForUser.
    private fun kindOf(state: AgentState): FrameKind? = FrameKind.entries.firstOrNull { it.state == state }

    /**
     * The terminals of [project] that have a frame of their state, as their ids and the kinds: what decides the frames of the state, so
     * that a change of anything else that the model publishes looks at nothing. Empty for a hidden project, which is silent.
     */
    fun stateFramesOf(project: ProjectEntry): List<Pair<String, FrameKind>> =
        if (project.hidden) {
            emptyList()
        } else {
            project.terminals.mapNotNull { terminal ->
                kindOf(terminal.agentState)?.let { terminal.id to it }
            }
        }
}

/** The place where the frames are drawn. The seam of [TerminalFocusFrame]. */
internal interface FrameSurface {
    /**
     * Draws [frames], each around its pane and nowhere else, and removes every other frame. Call it on the event dispatch thread; a repeated
     * call with the same frames does nothing.
     */
    fun show(frames: List<PaneFrame>)
}

/**
 * Frames the terminals of the Terminal tool window that are shown:
 * - the one that has the keyboard focus, in blue, while the tool window shows two or more terminals side by side (the splits of IDE 2026.1
 *   and later): with one terminal the frame says nothing, and with the focus in the editor or in another tool window no terminal has it.
 *   While no window of the IDE has the system focus (the user is in another application) the frame is away, and it returns with the focus.
 *   A switch between two windows of the IDE keeps it, see [WINDOW_SWITCH_MILLIS];
 * - a terminal whose agent asks the user, in yellow, one whose agent stopped with an error, in red, and one whose agent finished, in grey, the
 *   colours of their marks in the panel. This one shows also with one terminal, while the user works in the editor, and while the IDE is not
 *   the active application. It does not show around the terminal that has the focus, because the user is in it; while no window of the IDE has
 *   the system focus the user is not, and that terminal has the frame of its state too.
 * The panes to frame are [TerminalPanes.frames] of the terminals of the tool window that are shown.
 *
 * The frames are drawn by the [surface], over the window, so the layout of the terminals never changes. They are updated when the focus owner
 * changes, which includes a switch to a tab of another split and a click into another split, when the focused window changes (the permanent focus
 * owner stays when the user goes to another application), when a terminal appears, changes (a tab
 * moves in the tool window) or closes, when the agent of a terminal changes its state (the service calls [refreshLater]), and at [refresh]
 * and [refreshLater], which the service calls when the tool window is shown or hidden. The disposal removes every registration and the frames.
 *
 * @param focusOwner the component that has the keyboard focus, which is not the temporary owner that a menu or a popup takes: the frame
 * stays while a menu is open above the terminal
 * @param isShown whether a view is in a showing window; the tests replace it, because their components have no window
 * @param later runs a task on the event dispatch thread, after the current event; the tests replace it
 * @param enabled whether the user wants the frames (the setting of the plugin); while it is off nothing is framed
 * @param stateOf what the agent of a terminal does, as the model publishes it; [AgentState.NONE] for a terminal that the model does not
 * list, and for a terminal of a project that the user hid
 * @param toolWindow the content of the Terminal tool window, or null: the frame of a terminal that is alone is drawn around it, see
 * [TerminalPanes.paneOf]
 * @param flashes the requests to flash the frame of a terminal, see [FrameFlashes], or null for a frame that never flashes. A flash plays
 * only on a frame that shows ([isDrawn]): the blue frame after a click on a notification, and the frame of the state of an agent that called
 * the user. A terminal without that frame (it is alone, or the frames are off) does not flash
 * @param projectId the id of the project of the terminals, which the flashes of the other projects are not touched by
 * @param targetOf the target that the terminal has in the model, or null when it has none yet
 * @param isDrawn whether the pane of a view is laid out and showing, so that its frame can be seen
 * @param repeatWhile runs the task on the event dispatch thread every [FrameFlashStyle.FRAME_MILLIS] until it returns false or the result is
 * closed; the tests drive it by hand. It runs only while a request waits or a flash plays
 * @param windowFocused whether a window of the IDE has the system focus, which it also has while a menu or a popup with a window of its own is
 * open; the tests replace it, because they have no window
 * @param afterWindowLoss runs the task once on the event dispatch thread, [WINDOW_SWITCH_MILLIS] after the focused window went, unless the
 * result is closed before; the tests drive it by hand
 */
internal class TerminalFocusFrame(
    private val source: TerminalSource,
    private val surface: FrameSurface,
    parent: Disposable,
    private val afterWindowLoss: (task: () -> Unit) -> AutoCloseable,
    private val focusOwner: () -> Component? = { KeyboardFocusManager.getCurrentKeyboardFocusManager().permanentFocusOwner },
    private val isShown: (Component) -> Boolean = { it.isShowing },
    private val later: (Runnable) -> Unit = { ApplicationManager.getApplication().invokeLater(it, ModalityState.any()) },
    private val enabled: () -> Boolean = { service<AiAgentDashboardSettings>().highlight },
    private val stateOf: (TerminalHandle) -> AgentState = { AgentState.NONE },
    private val toolWindow: () -> Component? = { null },
    private val flashes: FrameFlashes? = null,
    private val projectId: String = "",
    private val targetOf: (TerminalHandle) -> TerminalTarget? = { null },
    private val isDrawn: (Component) -> Boolean = { it.isShowing && it.width > 0 && it.height > 0 },
    private val repeatWhile: (task: () -> Boolean) -> AutoCloseable = { AutoCloseable {} },
    private val windowFocused: () -> Boolean = { KeyboardFocusManager.getCurrentKeyboardFocusManager().focusedWindow != null },
) : Disposable {
    private val lock = Any()
    private val watched = mutableMapOf<TerminalHandle, AutoCloseable>()
    private var appearance: AutoCloseable? = null
    private var disposed = false
    private var updatePending = false
    private var lastReport = ""
    private var looking: AutoCloseable? = null
    private var isLooking = false
    private val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    private val focusListener = PropertyChangeListener { refresh() }

    private val windowListener = PropertyChangeListener { followWindow() }

    // Whether the user is in a window of the IDE. It stays true for a short time after the focused window went, see [followWindow]. Both are
    // used on the event dispatch thread only.
    private var inIde = false
    private var leaving: AutoCloseable? = null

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
        focusManager.addPropertyChangeListener(FOCUSED_WINDOW, windowListener)
        inIde = windowFocused()
        flashes?.onChanged(this) { refreshLater() }
        LOG.info("Started, terminals=${source.terminals().size}")
        refresh()
    }

    // A switch between two windows of the IDE passes through no focused window, and AWT can tell the loss and the gain in separate events with
    // other work between them. So the loss counts only when no window of the IDE has the focus after a short time; the blue frame would blink otherwise.
    private fun followWindow() {
        if (synchronized(lock) { disposed }) return
        if (windowFocused()) {
            leaving?.close()
            leaving = null
            inIde = true
            refreshLater()
        } else if (inIde && leaving == null) {
            leaving =
                afterWindowLoss {
                    leaving = null
                    inIde = windowFocused()
                    refresh()
                }
        }
    }

    /** Looks at the terminals and at the focus again and moves the frames. Call it on the event dispatch thread. */
    fun refresh() {
        if (synchronized(lock) { disposed }) return
        val terminals = source.terminals()
        val inToolWindow = terminals.filter { it.inToolWindow }
        val withView = inToolWindow.mapNotNull { terminal -> terminal.viewComponent?.let { terminal to it } }
        val shown = withView.filter { isShown(it.second) }
        val focus = focusOwner()
        val inFocusedWindow = inIde || windowFocused()
        val frames =
            if (enabled()) {
                val shownTerminals = shown.map { (terminal, view) -> ShownTerminal(view, stateOf(terminal)) }
                withFlash(TerminalPanes.frames(shownTerminals, focus, toolWindow(), inFocusedWindow), shown, inFocusedWindow)
            } else {
                flashes?.clear(projectId)
                emptyList()
            }
        surface.show(frames)
        keepLooking()
        report(terminals.size, inToolWindow.size, withView.size, shown.map { it.second }, focus, inFocusedWindow, frames)
    }

    // Gives the frames that flash their strength, see [FrameFlashes]: the blue frame of a terminal that a click on a notification opens, and the
    // frame of the state of a terminal whose agent called the user, in the colour of its state. A flash starts only on a frame that shows, so
    // the frames of the terminals that have no request and no call are returned as they are. When the user returns to the IDE, the application is active
    // a moment before a window of it has the focus, and the pane that is about to be blue still has the frame of its state. So a call finds the frames of
    // the states only while the user is in a window ([inFocusedWindow]); the arrival of the focused window looks again, see [followWindow].
    private fun withFlash(
        frames: List<PaneFrame>,
        shown: List<Pair<TerminalHandle, Component>>,
        inFocusedWindow: Boolean,
    ): List<PaneFrame> {
        val flashes = flashes ?: return frames
        val ofFrames =
            frames
                .filter { isDrawn(it.pane) }
                .mapNotNull { frame ->
                    val terminal = shown.firstOrNull { (_, view) -> SwingUtilities.isDescendingFrom(view, frame.pane) }?.first
                    terminal?.let(targetOf)?.let { target -> frame to target }
                }
        val blue = ofFrames.filter { it.first.kind == FrameKind.FOCUS }.map { it.second }
        val states =
            if (inFocusedWindow) {
                ofFrames.mapNotNull { (frame, target) -> frame.kind.state?.let { target to it } }.toMap()
            } else {
                emptyMap()
            }
        flashes.update(projectId, blue, states)
        val levels = flashes.levels()
        val calls = flashes.callLevels()
        return frames.map { frame ->
            val target = ofFrames.firstOrNull { it.first === frame }?.second
            val strength =
                when {
                    target == null -> null
                    frame.kind == FrameKind.FOCUS -> levels[target]
                    else -> calls[target]?.takeIf { it.state == frame.kind.state }?.strength
                }
            if (strength != null) frame.copy(glow = strength) else frame
        }
    }

    // The job that looks again every picture of the flash, while a request waits or a flash plays: it ends itself, so nothing runs otherwise.
    private fun keepLooking() {
        val flashes = flashes ?: return
        if (isLooking || !flashes.isActive(projectId) || synchronized(lock) { disposed }) return
        isLooking = true
        looking =
            repeatWhile {
                refresh()
                isLooking = flashes.isActive(projectId) && !synchronized(lock) { disposed }
                isLooking
            }
    }

    // The debug log of what the frames decided, for a look at a frame that does not show: one line for each change of the inputs, with counts
    // and class names only; it is written when the debug log of the plugin is on, and the inputs are not collected otherwise. A title that changes or a repaint repeats the same line, which is not written again.
    private fun report(
        terminals: Int,
        inToolWindow: Int,
        withView: Int,
        shown: List<Component>,
        focus: Component?,
        inFocusedWindow: Boolean,
        frames: List<PaneFrame>,
    ) {
        if (!LOG.isDebugEnabled) return
        val panes = TerminalPanes.panes(shown)
        val focusPane = panes.indexOfFirst { pane -> focus != null && SwingUtilities.isDescendingFrom(focus, pane) }
        val line =
            "terminals=$terminals inToolWindow=$inToolWindow withView=$withView shown=${shown.size} panes=${panes.size} " +
                "focus=${focus?.javaClass?.name} focusInPane=$focusPane windowFocused=$inFocusedWindow frames=${frames.joinToString {
                    "${it.kind}:${it.pane.javaClass.name}"
                }}"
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
        leaving?.close()
        leaving = null
        looking?.close()
        looking = null
        isLooking = false
        flashes?.clear(projectId)
        focusManager.removePropertyChangeListener(PERMANENT_FOCUS_OWNER, focusListener)
        focusManager.removePropertyChangeListener(FOCUSED_WINDOW, windowListener)
        registrations.forEach(AutoCloseable::close)
        surface.show(emptyList())
    }

    companion object {
        /** How long no window of the IDE has the system focus before the blue frame goes: longer than a switch between two windows takes. */
        const val WINDOW_SWITCH_MILLIS = 100L

        private val LOG = logger<TerminalFocusFrame>()
        private const val PERMANENT_FOCUS_OWNER = "permanentFocusOwner"
        private const val FOCUSED_WINDOW = "focusedWindow"
    }
}
