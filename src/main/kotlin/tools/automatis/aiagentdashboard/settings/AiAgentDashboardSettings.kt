package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.util.Disposer
import com.intellij.util.xmlb.annotations.Attribute
import java.util.concurrent.CopyOnWriteArrayList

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
    )

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Whether the terminal that has the keyboard focus gets a frame while the Terminal tool window is split. */
    var frameFocusedTerminal: Boolean
        get() = state.frameFocusedTerminal
        set(value) {
            if (state.frameFocusedTerminal == value) return
            updateState { it.copy(frameFocusedTerminal = value) }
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
