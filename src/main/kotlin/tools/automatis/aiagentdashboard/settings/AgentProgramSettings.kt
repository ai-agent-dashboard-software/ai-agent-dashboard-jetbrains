package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.util.Disposer
import com.intellij.util.xmlb.annotations.XMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The programs that the user chose for the agents, by the id of the harness: the path of a file on this computer. A path is of no use on another
 * computer, so the file is not shared by the sync of the settings of the IDE ([RoamingType.DISABLED]), and it is a file of its own, apart from the
 * file of [AiAgentDashboardSettings], whose values may be shared. A harness without a path runs the program that the search finds, see
 * [tools.automatis.aiagentdashboard.model.AgentPrograms].
 *
 * The text is what the user wrote, without the spaces around it. It is not checked here: whoever uses it checks it when it is used, see
 * [tools.automatis.aiagentdashboard.harness.ProgramPath], because the file can be gone by then.
 */
@Service(Service.Level.APP)
@State(
    name = "AiAgentDashboardPrograms",
    storages = [Storage(value = "aiAgentDashboardPrograms.xml", roamingType = RoamingType.DISABLED)],
)
class AgentProgramSettings : SerializablePersistentStateComponent<AgentProgramSettings.State>(State()) {
    data class State(
        @get:XMap(entryTagName = "program", keyAttributeName = "agent", valueAttributeName = "path")
        var paths: Map<String, String> = emptyMap(),
    )

    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** The path that the user chose for the harness with that id, or null when none. */
    fun path(harnessId: String): String? = state.paths[harnessId]

    /** Keeps [text], without the spaces around it, as the program of the harness; a null or blank text removes the choice. A change is told. */
    fun setPath(
        harnessId: String,
        text: String?,
    ) {
        val clean = text?.trim()?.takeIf { it.isNotEmpty() }
        if (state.paths[harnessId] == clean) return
        updateState { current ->
            current.copy(paths = if (clean == null) current.paths - harnessId else current.paths + (harnessId to clean))
        }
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
