package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import com.intellij.ui.scale.JBUIScale
import tools.automatis.aiagentdashboard.StateColours
import tools.automatis.aiagentdashboard.TabMarkIcon
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.notification.RowFlashStyle
import tools.automatis.aiagentdashboard.notification.RowFlashes
import java.awt.Color
import java.awt.Component
import java.beans.PropertyChangeListener
import javax.swing.SwingUtilities

/** The agent of a terminal, as the model publishes it: what the icon of its tab shows. */
internal data class TabAgent(
    val harness: Harness,
    val state: AgentState,
)

/**
 * Marks the tabs of the Terminal tool window, so that a terminal in a tab that is not selected, which has no frame, tells what its agent does:
 * - the tab of a terminal in which an agent runs has an icon before its name, see [TabMarkIcon], the selected tab too;
 * - the tab of a terminal whose agent calls the user flashes once in the colour of the state, with the flash of its row ([RowFlashes]), unless
 *   it is the selected tab of its pane, whose frame flashes.
 * The terminals of a project that the user hid have neither. The setting of the highlights turns the flash off and not the icons, as in the panel.
 *
 * What a tab had before (its icon, whether the tab shows and fades it, and its colour) is remembered and put back when the agent ends, when the terminal
 * leaves the tool window, when the project is hidden, and at the disposal: a tab that outlives the plugin keeps no object of it. When something
 * else sets an icon or a colour while the mark is there, that is what is put back.
 *
 * The marks are looked at again when the agents that the model publishes change (the service calls [refreshLater]), when a terminal appears, closes or changes
 * its place, when something else sets the icon of a marked tab, when a flash starts or ends, and when the tab row moves to a screen with another
 * scale. A tab that leaves the tool window gets its look back at once and not a turn later: the IDE makes the editor tab from it, with the icon that it has then. A look that did not change sets nothing,
 * because every change of a tab lays its whole row out again. For the same reason the flash has fewer pictures than the one of a row, see [FLASH_FRAME_MILLIS].
 *
 * @param agentOf the agent of a terminal as the model publishes it, or null for a terminal without one, for one that the model does not list and
 * for a terminal of a project that the user hid
 * @param flashes the flashes of the rows, which decide when a tab flashes and how strongly
 * @param projectId the id of the project of the terminals, which the flashes are looked up by
 * @param targetOf the target that the terminal has in the model, or null when it has none yet
 * @param tabRow a component on the screen of the tab rows, or null while the tool window has no content
 * @param later runs a task on the event dispatch thread, after the current event; the tests replace it
 * @param repeatWhile runs the task on the event dispatch thread every [FLASH_FRAME_MILLIS] until it returns false or the result is closed, and never
 * before it returned the result; the tests drive it by hand. It runs only while a flash of the project plays
 */
internal class TabMarks(
    private val source: TerminalSource,
    parent: Disposable,
    private val agentOf: (TerminalHandle) -> TabAgent?,
    private val flashes: RowFlashes,
    private val projectId: String,
    private val targetOf: (TerminalHandle) -> TerminalTarget?,
    private val tabRow: () -> Component?,
    private val repeatWhile: (task: () -> Boolean) -> AutoCloseable,
    private val later: (Runnable) -> Unit = { ApplicationManager.getApplication().invokeLater(it, ModalityState.any()) },
) : Disposable {
    private val lock = Any()
    private val watched = mutableMapOf<TerminalHandle, AutoCloseable>()
    private var appearance: AutoCloseable? = null
    private var disposed = false
    private var updatePending = false

    // The rest is used on the event dispatch thread only.
    private val marked = LinkedHashMap<TerminalHandle, MarkedTab>()

    // The job of the flash, or null while none runs.
    private var flashing: AutoCloseable? = null
    private var followedRow: Component? = null
    private val screenListener = PropertyChangeListener { refreshLater() }

    init {
        Disposer.register(parent, this)
    }

    /** Starts following the terminals and the flashes. Call it on the event dispatch thread. A second call does nothing. */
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
        flashes.onChanged(this) { refreshLater() }
        refresh()
    }

    /** Looks at the terminals, their agents and the flashes again and marks the tabs. Call it on the event dispatch thread. */
    fun refresh() {
        if (isDisposed()) return
        followScreen()
        val terminals = source.terminals()
        (marked.keys - terminals.toSet()).forEach { marked.remove(it)?.restore() }
        terminals.forEach(::mark)
        if (flash() && flashing == null) {
            flashing =
                repeatWhile {
                    val goesOn = !isDisposed() && flash()
                    if (!goesOn) flashing = null
                    goesOn
                }
        }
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

    private fun isDisposed() = synchronized(lock) { disposed }

    private fun mark(terminal: TerminalHandle) {
        val agent = agentOf(terminal)
        val tab = if (agent == null) null else terminal.tab?.takeUnless { it.isGone }
        val before = marked[terminal]
        if (before != null && before.tab != tab) {
            marked.remove(terminal)
            before.restore()
        }
        if (agent == null || tab == null) return
        val icon = TabMarkIcon(agent.harness, agent.state, JBUIScale.sysScale(followedRow))
        marked.getOrPut(terminal) { MarkedTab(tab, ::refreshLater) }.show(icon)
    }

    // Gives the tabs the colours of the flashes that play now, and takes the others away. Returns whether some flash of the project plays, which is
    // when it has to be called again. A selected tab is asked again each time: the user can select a tab, or leave it, while its flash plays.
    private fun flash(): Boolean {
        // The flash that shows where a terminal is, after a click on its row of the Queue, is for the panel: the click opens the tab itself.
        val levels = flashes.levels().filter { !it.locating && it.target.projectId == projectId }
        for ((terminal, tab) in marked) {
            val level = if (levels.isEmpty()) null else targetOf(terminal)?.let { target -> levels.firstOrNull { it.target == target } }
            tab.paint(level?.takeUnless { tab.tab.isSelected }?.let(::colourOf))
        }
        return levels.isNotEmpty()
    }

    // The colour of the flash over the tab at this moment, as over the row, or null when nothing of it can be seen.
    private fun colourOf(level: RowFlashes.Level): Color? {
        val colour = StateColours.of(level.state) ?: return null
        val alpha = RowFlashStyle.alpha(level.strength, JBColor.isBright())
        return if (alpha == 0) null else Color(colour.red, colour.green, colour.blue, alpha)
    }

    // The width of the icons depends on the scale of the screen. A component reports a move to another screen as a change of this property.
    private fun followScreen() {
        val row = tabRow()
        if (row === followedRow) return
        followedRow?.removePropertyChangeListener(SCREEN, screenListener)
        followedRow = row
        row?.addPropertyChangeListener(SCREEN, screenListener)
    }

    private fun watch(terminal: TerminalHandle) {
        val registrations = mutableListOf<AutoCloseable>()
        synchronized(lock) {
            if (disposed || terminal in watched) return
            watched[terminal] = AutoCloseable { registrations.forEach(AutoCloseable::close) }
        }
        var wasInToolWindow = terminal.inToolWindow
        registrations +=
            terminal.onChanged {
                // The place of a tab changes on the event dispatch thread, in the event of the tool window. The other changes come from any thread.
                if (SwingUtilities.isEventDispatchThread() && terminal.inToolWindow != wasInToolWindow) {
                    wasInToolWindow = !wasInToolWindow
                    if (!isDisposed()) mark(terminal)
                }
            }
        registrations +=
            terminal.onClosed {
                synchronized(lock) { watched.remove(terminal) }?.close()
                refreshLater()
            }
        // The service can be disposed while the registrations were made.
        if (isDisposed()) registrations.forEach(AutoCloseable::close)
    }

    override fun dispose() {
        val registrations =
            synchronized(lock) {
                disposed = true
                appearance.also { appearance = null }.let { listOfNotNull(it) + watched.values }.also { watched.clear() }
            }
        registrations.forEach(AutoCloseable::close)
        flashing?.close()
        flashing = null
        followedRow?.removePropertyChangeListener(SCREEN, screenListener)
        followedRow = null
        marked.values.forEach(MarkedTab::restore)
        marked.clear()
    }

    /**
     * A [tab] with the mark: what the plugin set in it, and what it had before. It listens to the icon of the tab until [restore], and calls
     * [onOtherIcon] when something else set it.
     */
    private class MarkedTab(
        val tab: TerminalTab,
        onOtherIcon: () -> Unit,
    ) {
        private var before = tab.look
        private var own = before
        private var colourBefore = tab.colour
        private var ownColour = colourBefore

        // Whether the plugin sets the look now: the tab reports that change too, and it is not one of something else.
        private var isSetting = false
        private val iconListening = tab.onIconChanged { if (!isSetting) onOtherIcon() }

        fun show(icon: TabMarkIcon) {
            noticeOthers()
            set(TabLook(icon, shown = true, faded = false))
        }

        /** Gives the tab the [colour] of its flash, or what it had before for null. */
        fun paint(colour: Color?) {
            val current = tab.colour
            if (current != ownColour) colourBefore = current
            val wanted = colour ?: colourBefore
            ownColour = wanted
            if (current != wanted && !tab.isGone) tab.colour = wanted
        }

        /** Gives the tab back what it had before and leaves no listener in it, also in one that is gone. */
        fun restore() {
            iconListening.close()
            if (tab.isGone) return
            paint(null)
            noticeOthers()
            set(before)
        }

        private fun set(look: TabLook) {
            own = look
            if (tab.look == look) return
            isSetting = true
            try {
                tab.look = look
            } finally {
                isSetting = false
            }
        }

        // Whatever is not as the plugin left it was set by something else, and it is what the tab gets back. Something that sets an icon wants it to be
        // seen, and it cannot be told whether it asked for that too, because the tab showed its icon already.
        private fun noticeOthers() {
            val now = tab.look
            val otherIcon = now.icon != own.icon
            before =
                TabLook(
                    icon = if (otherIcon) now.icon else before.icon,
                    shown =
                        when {
                            now.shown != own.shown -> now.shown
                            otherIcon && now.icon != null -> true
                            else -> before.shown
                        },
                    faded = if (now.faded != own.faded) now.faded else before.faded,
                )
        }
    }

    companion object {
        /** The time between two pictures of the flash of a tab, in milliseconds: each one lays the tab row out, so there are 20 in a second. */
        const val FLASH_FRAME_MILLIS = 50L

        private const val SCREEN = "graphicsConfiguration"

        /**
         * What decides the marks of the tabs of [project]: the terminals in which an agent runs, as their ids, their agents and their places, so
         * that a change of anything else that the model publishes looks at nothing. Empty for a hidden project, which is silent.
         */
        fun marksOf(project: ProjectEntry): List<Triple<String, TabAgent, Int>> =
            if (project.hidden) {
                emptyList()
            } else {
                project.terminals.mapNotNull { terminal ->
                    terminal.harness?.let { Triple(terminal.id, TabAgent(it, terminal.agentState), terminal.tabPosition) }
                }
            }
    }
}
