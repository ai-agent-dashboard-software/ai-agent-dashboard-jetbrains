package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.annotations.Property
import com.intellij.util.xmlb.annotations.Tag
import com.intellij.util.xmlb.annotations.Transient
import com.intellij.util.xmlb.annotations.XCollection

/**
 * The projects that the user hid, kept across IDE restarts. A project is identified by its id
 * (see [AiAgentDashboardModel.idOf]), held as it is. A path with a character that XML cannot hold is written in an escaped
 * form that gives it back exactly, so that it does not make the file unreadable (see [ProjectIdElement]). The file is not roamed by
 * Settings Sync, because the ids are paths of this machine.
 *
 * The stored entries are open to growth: a later version can add attributes to an entry, and this version still
 * reads the entry. An entry without a path is dropped when the state loads.
 */
@Service(Service.Level.APP)
@State(
    name = "AiAgentDashboardHiddenProjects",
    storages = [Storage("aiAgentDashboard.xml", roamingType = RoamingType.DISABLED)],
)
class AiAgentDashboardHiddenProjects : SerializablePersistentStateComponent<AiAgentDashboardHiddenProjects.State>(State()) {
    data class State(
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var projects: List<HiddenProject> = emptyList(),
    )

    @Tag("project")
    data class HiddenProject(
        @get:Transient
        override var path: String = "",
    ) : ProjectIdElement()

    /** The ids of the hidden projects, in the order that they were hidden. */
    val hiddenIds: List<String> get() = state.projects.map { it.path }

    fun isHidden(id: String): Boolean = state.projects.any { it.path == id }

    fun setHidden(
        id: String,
        hidden: Boolean,
    ) {
        if (isHidden(id) == hidden) return
        updateState { current ->
            val others = current.projects.filterNot { it.path == id }
            current.copy(projects = if (hidden) others + HiddenProject(id) else others)
        }
    }

    /** Removes the projects with the given ids, which the limit of the stored projects forgot. */
    fun forget(ids: Set<String>) {
        if (state.projects.none { it.path in ids }) return
        updateState { current -> current.copy(projects = current.projects.filterNot { it.path in ids }) }
    }

    override fun loadState(state: State) {
        super.loadState(state.copy(projects = state.projects.filter { it.path.isNotEmpty() }))
    }
}
