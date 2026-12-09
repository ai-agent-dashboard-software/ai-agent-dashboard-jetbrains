package tools.automatis.aiagentdashboard.settings

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.util.Disposer
import com.intellij.util.xmlb.annotations.Attribute
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.Icon
import kotlin.reflect.KMutableProperty0

/**
 * One on/off option of the settings page: the key of its text in the bundle, its value, and whether the quick menu of the panel lists it too.
 * The page and the menu are built from [AiAgentDashboardSettings.toggles], so an option that is added there shows on the page with its text, and
 * in the menu, with its [quickMenuIcon], when it has a [quickMenuPlace]: the menu lists the marked options by their places, from the lowest, and then its "Play sound" item, which is
 * no option of the plugin. The place has no default (null: not in the menu): a new option needs a decision.
 */
class ToggleSetting internal constructor(
    val textKey: String,
    private val property: KMutableProperty0<Boolean>,
    val quickMenuPlace: Int?,
    val quickMenuIcon: Icon? = null,
) {
    /** Whether the quick menu lists the option. */
    val inQuickMenu: Boolean get() = quickMenuPlace != null

    /** The value now. */
    fun get(): Boolean = property.get()

    /** Sets the value, as Apply on the page does. */
    fun set(value: Boolean) = property.set(value)
}

/**
 * What the user chose on the settings page of the plugin, kept for the IDE. A value that is on by default is written to the file only when
 * the user turned it off, so a file of a later version that lacks it still means on.
 */
@Service(Service.Level.APP)
@State(name = "AiAgentDashboardSettings", storages = [Storage("aiAgentDashboardSettings.xml")])
class AiAgentDashboardSettings : SerializablePersistentStateComponent<AiAgentDashboardSettings.State>(State()) {
    data class State(
        @get:Attribute
        var highlight: Boolean = true,
        @get:Attribute
        var panelInAllWindows: Boolean = true,
        @get:Attribute
        var restoreTerminalLayout: Boolean = true,
        @get:Attribute
        var showQueue: Boolean = true,
        // The two options that [highlight] replaced. They are only read, by [migrated], and never written: [loadState] puts them back to their default,
        // which is not written.
        @get:Attribute
        var frameFocusedTerminal: Boolean = true,
        @get:Attribute
        var flashes: Boolean = true,
    )

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /**
     * The on/off options, in the order of the page; each says whether the quick menu lists it. Options that are not on/off (the programs of the agents) and the hooks, which need a consent,
     * are not in the list.
     */
    val toggles: List<ToggleSetting> =
        listOf(
            ToggleSetting("settings.highlight", ::highlight, quickMenuPlace = 1, quickMenuIcon = AllIcons.General.FitContent),
            ToggleSetting(
                "settings.restoreLayout",
                ::restoreTerminalLayout,
                quickMenuPlace = 0,
                quickMenuIcon = AllIcons.Actions.SplitVertically,
            ),
            // A setting that is changed once, not in the middle of the work: only on the page.
            ToggleSetting("settings.panelInAllWindows", ::panelInAllWindows, quickMenuPlace = null),
        )

    /**
     * Whether the plugin highlights the terminals that need the user: the frames of the terminal that has the keyboard focus while the tool window is split and of
     * those whose agent asks or failed, and every flash (of the rows, of the frames, and of the row after a click on the Queue). It replaces the two options of
     * the frames and of the flashes: an earlier file that had them is read once, see [loadState]. It acts at once, also for a flash that plays; turned off, none of them
     * shows, and a flash that was dropped does not come back when it is turned on again.
     */
    var highlight: Boolean
        get() = state.highlight
        set(value) {
            if (state.highlight == value) return
            updateState { it.copy(highlight = value) }
            listeners.forEach { it() }
        }

    /**
     * Takes the state of the file. A file of an earlier version has the two options that [highlight] replaced: the highlight is on unless the user turned both off,
     * and the two old values are put back to their default, so that they are never written again. A file that has none of them (turned off) is taken as it is.
     */
    override fun loadState(state: State) = super.loadState(migrated(state))

    /**
     * Whether the split of the Terminal tool window is stored and is brought back after an IDE restart. When it is off, the plugin does not change
     * the layout of the tool window at the start of the IDE and does not store it; the layout that is stored stays as it is. Turned on again, the
     * next change of the panes is stored. The restore of the agents is another feature.
     */
    var restoreTerminalLayout: Boolean
        get() = state.restoreTerminalLayout
        set(value) {
            if (state.restoreTerminalLayout == value) return
            updateState { it.copy(restoreTerminalLayout = value) }
            listeners.forEach { it() }
        }

    /**
     * Whether opening or closing the panel in one project window does the same in the other project windows. Turning it on changes no
     * window at once: it applies from the next time the panel is opened or closed.
     */
    var panelInAllWindows: Boolean
        get() = state.panelInAllWindows
        set(value) {
            if (state.panelInAllWindows == value) return
            updateState { it.copy(panelInAllWindows = value) }
            listeners.forEach { it() }
        }

    /**
     * Whether the panel shows the Queue block, the list of the terminals whose agent waits for the user, and the IDE gives no balloon for a terminal
     * that starts to wait while the panel shows it. Off, the panel is as it was without the block. It is stored and changed only by the button "Show Queue" in the
     * title of the tool window, see [tools.automatis.aiagentdashboard.actions.ShowQueueAction]; it has no checkbox on the page and is no item of the quick menu. The side of
     * the block is not an option either: the user drags it, see [tools.automatis.aiagentdashboard.model.AiAgentDashboardModel.queueSide].
     */
    var showQueue: Boolean
        get() = state.showQueue
        set(value) {
            if (state.showQueue == value) return
            updateState { it.copy(showQueue = value) }
            listeners.forEach { it() }
        }

    private fun migrated(state: State): State {
        if (state.frameFocusedTerminal && state.flashes) return state
        val bothOff = !state.frameFocusedTerminal && !state.flashes
        return state.copy(highlight = !bothOff && state.highlight, frameFocusedTerminal = true, flashes = true)
    }

    /** Calls [listener] after a value changed, until [parent] is disposed. It runs on the thread that changed the value. */
    fun onChanged(
        parent: Disposable,
        listener: () -> Unit,
    ) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
    }
}
