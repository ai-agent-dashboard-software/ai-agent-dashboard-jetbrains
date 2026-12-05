package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.util.Disposer
import com.intellij.util.xmlb.annotations.Attribute
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.reflect.KMutableProperty0

/**
 * One on/off option of the settings page: the key of its text in the bundle, its value, and whether the quick menu of the panel lists it too.
 * The page and the menu are built from [AiAgentDashboardSettings.toggles], so an option that is added there shows on the page with its text, and
 * in the menu when it has a [quickMenuPlace]: the menu lists the marked options by their places, from the lowest, and then its "Play sound" item, which is
 * no option of the plugin. The place has no default (null: not in the menu): a new option needs a decision.
 */
class ToggleSetting internal constructor(
    val textKey: String,
    private val property: KMutableProperty0<Boolean>,
    val quickMenuPlace: Int?,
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
        var frameFocusedTerminal: Boolean = true,
        @get:Attribute
        var panelInAllWindows: Boolean = true,
        @get:Attribute
        var flashes: Boolean = true,
        @get:Attribute
        var restoreTerminalLayout: Boolean = true,
    )

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /**
     * The on/off options, in the order of the page; each says whether the quick menu lists it. Options that are not on/off (the programs of the agents) and the hooks, which need a consent,
     * are not in the list.
     */
    val toggles: List<ToggleSetting> =
        listOf(
            ToggleSetting("settings.frame", ::frameFocusedTerminal, quickMenuPlace = 1),
            ToggleSetting("settings.flash", ::flashes, quickMenuPlace = 2),
            ToggleSetting("settings.restoreLayout", ::restoreTerminalLayout, quickMenuPlace = 0),
            // A setting that is changed once, not in the middle of the work: only on the page.
            ToggleSetting("settings.panelInAllWindows", ::panelInAllWindows, quickMenuPlace = null),
        )

    /** Whether the terminals of the Terminal tool window get frames: the one with the keyboard focus while it is split, and those whose agent asks or failed. */
    var frameFocusedTerminal: Boolean
        get() = state.frameFocusedTerminal
        set(value) {
            if (state.frameFocusedTerminal == value) return
            updateState { it.copy(frameFocusedTerminal = value) }
            listeners.forEach { it() }
        }

    /**
     * Whether rows and frames flash when an agent calls the user, and when the user goes to its terminal from a notification. The frames and the marks
     * themselves stay when it is off. It acts at once, also for a flash that plays.
     */
    var flashes: Boolean
        get() = state.flashes
        set(value) {
            if (state.flashes == value) return
            updateState { it.copy(flashes = value) }
            listeners.forEach { it() }
        }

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

    /** Calls [listener] after a value changed, until [parent] is disposed. It runs on the thread that changed the value. */
    fun onChanged(
        parent: Disposable,
        listener: () -> Unit,
    ) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
    }
}
