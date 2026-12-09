package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.util.xmlb.annotations.Property
import com.intellij.util.xmlb.annotations.Tag
import com.intellij.util.xmlb.annotations.Transient
import com.intellij.util.xmlb.annotations.XCollection
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import tools.automatis.aiagentdashboard.history.SessionIds
import kotlin.math.roundToInt

/** The widest Queue column that is stored, in unscaled pixels: a wider width is cut to it when it is stored. */
internal const val MAX_QUEUE_WIDTH = 4000

/** The most projects whose choices are stored: when more have choices, the ones that were used least recently are forgotten. */
internal const val MAX_STORED_PROJECTS = 200

/**
 * What the user chose in the panel, kept across IDE restarts: the ids of the projects that the user collapsed
 * (see [AiAgentDashboardModel.idOf]), whether Focus Mode is on, and the order of the projects, as a list of ids that holds also the projects that are not open, and the order of the
 * terminals of each project, as a list of at most [MAX_STORED_TERMINAL_NAMES] terminal names of at most
 * [MAX_STORED_TERMINAL_NAME_LENGTH] units, because a terminal has no identity that survives an IDE restart. It sits in
 * the file of the hidden projects as a second component, so that the stored shape of the first one does not change. The
 * file is not roamed by Settings Sync, because the ids are paths of this machine.
 *
 * The state and the methods hold the ids as they are. A path can hold a character that XML cannot hold, which the platform
 * writes without complaint and then cannot load the file, so an id like that is written in a second attribute, in an escaped form
 * that gives the id back exactly (see [ProjectIdElement]). The id of an ordinary project is written as it always was.
 *
 * **The limit.** The choices of at most [MAX_STORED_PROJECTS] projects are stored, in all the lists of this component and in the
 * list of the hidden projects together (see [limitProjects]). A project that is not open is forgotten as a whole, with every
 * choice that is stored for it, when more projects have choices; the projects that were used least recently go first. The
 * recency is the list [State.recent], oldest first, which the model fills when a project opens and when the user makes a
 * choice for it. It is separate from the order that the panel shows, and an earlier version ignores it. A project that has a
 * choice and has no place in that list, as every project of a file of an earlier version, counts as older than the listed ones.
 *
 * The agents that run in the terminals of a project are stored too, for the restore after an IDE restart: for each project a list of
 * at most [MAX_STORED_AGENTS] records, each with the stored name of the tab, its place among the tabs of that name, the id of the
 * harness and, when the plugin knows it, the session id (see [AgentRecord]). It is one more choice of a project for the limit above, so a
 * project that is forgotten loses its records too. A record that names a harness that the plugin does not know is dropped on load, and a
 * session id that is not of the shape that the resume command of its harness takes (see [SessionIds.forCommand]) is cleaned on load. A
 * file of an earlier version loads as before: its records of Claude Code have the id, which has the same shape, and the records of the other
 * harnesses have none, which is a restore that continues the latest session. The attribute is the same for every harness, so the file
 * that this version writes loads in an earlier version, which cleans the id of a harness other than Claude Code. An earlier version, which does not know the element, ignores it.
 *
 * Attributes and elements that this version does not know are ignored on load: those of a later version, the attribute of the
 * Agents Only filter, which was removed, and the attribute `columnView` of the switch between the tree and the columns, which was
 * removed when the columns became the only layout (a file of an earlier version has it with either value, and it has no effect).
 * An entry without a path is dropped. A file without the focus mode attribute has the mode on, and only a stored `false` turns it off
 * (the default value is not written, so `focusMode="true"` is never written and a file of an earlier version that has it still means on);
 * a file without the attribute of the one-time message has not seen it, a file without an order has no
 * stored order, and a project without a stored list of names keeps its terminals in the order of the IDE.
 */
@Service(Service.Level.APP)
@State(
    name = "AiAgentDashboardExpansion",
    storages = [Storage("aiAgentDashboard.xml", roamingType = RoamingType.DISABLED)],
)
class AiAgentDashboardExpansionState : SerializablePersistentStateComponent<AiAgentDashboardExpansionState.State>(State()) {
    data class State(
        @get:Attribute
        var focusMode: Boolean = true,
        @get:Attribute
        var queueOnRight: Boolean = false,
        @get:Attribute
        var queueWidth: Int = 0,
        @get:Attribute
        var onboardingDismissed: Boolean = false,
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var collapsed: List<CollapsedProject> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var order: List<OrderedProject> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var terminalOrders: List<OrderedTerminals> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var agents: List<RememberedAgents> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var layouts: List<RememberedLayout> = emptyList(),
        /** The projects that were opened or used, least recent first. Only the limit of the projects reads it, the panel never does. */
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var recent: List<RecentProject> = emptyList(),
    )

    @Tag("recent")
    data class RecentProject(
        @get:Transient
        override var path: String = "",
    ) : ProjectIdElement()

    @Tag("collapsed")
    data class CollapsedProject(
        @get:Transient
        override var path: String = "",
    ) : ProjectIdElement()

    @Tag("ordered")
    data class OrderedProject(
        @get:Transient
        override var path: String = "",
    ) : ProjectIdElement()

    @Tag("terminals")
    data class OrderedTerminals(
        @get:Transient
        override var path: String = "",
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var names: List<TerminalName> = emptyList(),
    ) : ProjectIdElement()

    @Tag("agents")
    data class RememberedAgents(
        @get:Transient
        override var path: String = "",
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var records: List<RememberedAgent> = emptyList(),
    ) : ProjectIdElement()

    @Tag("agent")
    data class RememberedAgent(
        @get:Attribute
        var name: String = "",
        @get:Attribute
        var ordinal: Int = 0,
        @get:Attribute
        var harness: String = "",
        @get:Attribute
        var sessionId: String? = null,
        @get:Attribute
        var fresh: Boolean = false,
    )

    /**
     * How the Terminal tool window of a project was divided into panes: the nodes of the tree, depth first, each split before its two sides
     * ([LayoutSplit]) and each pane as it comes ([LayoutPane]).
     */
    @Tag("layout")
    data class RememberedLayout(
        @get:Transient
        override var path: String = "",
        @get:Property(surroundWithTag = false)
        @get:XCollection(elementTypes = [LayoutSplit::class, LayoutPane::class])
        var nodes: List<Any> = emptyList(),
    ) : ProjectIdElement()

    /** A split: whether the first side is above the second one, and the share of the first side in thousandths. */
    @Tag("split")
    data class LayoutSplit(
        @get:Attribute
        var vertical: Boolean = false,
        @get:Attribute
        var share: Int = 500,
    )

    /** A pane: its tabs in order, and the number of the selected one among them, or -1. */
    @Tag("pane")
    data class LayoutPane(
        @get:Attribute
        var selected: Int = -1,
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var tabs: List<LayoutTab> = emptyList(),
    )

    @Tag("tab")
    data class LayoutTab(
        @get:Attribute
        var name: String = "",
        @get:Attribute
        var ordinal: Int = 0,
    )

    @Tag("terminal")
    data class TerminalName(
        @get:Attribute
        var name: String = "",
    )

    val collapsedProjects: Set<String> get() = state.collapsed.mapTo(LinkedHashSet()) { it.path }

    val focusMode: Boolean get() = state.focusMode

    /** Whether the user moved the Queue block to the last column. It is in the first column until then, and only a stored `true` moves it. */
    val queueOnRight: Boolean get() = state.queueOnRight

    /** Whether the user closed the one-time message of the panel. Once it is true it is never false again. */
    val onboardingDismissed: Boolean get() = state.onboardingDismissed

    /** The width of the Queue column that the user chose, in unscaled pixels, or 0 while the user chose none. Only a positive width is written. */
    val queueWidth: Int get() = state.queueWidth

    /** The ids of the projects in the order that the user chose, first to last. Empty until the user changes the order. */
    val projectOrder: List<String> get() = state.order.map { it.path }

    /** The names of the terminals of the project in the order that the user chose, first to last. Empty until the user changes it. */
    fun terminalOrder(projectId: String): List<String> =
        state.terminalOrders
            .firstOrNull { it.path == projectId }
            ?.names
            ?.map { it.name }
            .orEmpty()

    /** The records of the agents of the project, in the order in which they were stored. Empty when none is stored. */
    internal fun agentRecords(projectId: String): List<AgentRecord> =
        state.agents
            .firstOrNull { it.path == projectId }
            ?.records
            ?.mapNotNull(::recordOf)
            .orEmpty()

    /**
     * Stores the records of the agents of the project, at most [MAX_STORED_AGENTS] of them, for the next start of the IDE. An empty list
     * stores nothing for the project. Does nothing when the stored records are these already.
     */
    internal fun setAgentRecords(
        projectId: String,
        records: List<AgentRecord>,
    ) {
        val kept = records.take(MAX_STORED_AGENTS)
        if (agentRecords(projectId) == kept) return
        updateState { current ->
            val others = current.agents.filterNot { it.path == projectId }
            current.copy(agents = if (kept.isEmpty()) others else others + RememberedAgents(projectId, kept.map(::elementOf)))
        }
    }

    /** How the Terminal tool window of the project was divided into panes, or null when nothing is stored for it. */
    internal fun terminalLayout(projectId: String): SavedNode? =
        state.layouts.firstOrNull { it.path == projectId }?.let { layoutOf(it.nodes) }

    /**
     * Stores how the Terminal tool window of the project is divided, for the next start of the IDE, or removes what is stored when [layout] is
     * null or is no layout that can be stored (see [cleaned]). Does nothing when the stored layout is this one already.
     */
    internal fun setTerminalLayout(
        projectId: String,
        layout: SavedNode?,
    ) {
        val kept = layout?.cleaned()
        if (terminalLayout(projectId) == kept) return
        updateState { current ->
            val others = current.layouts.filterNot { it.path == projectId }
            current.copy(layouts = if (kept == null) others else others + RememberedLayout(projectId, elementsOf(kept)))
        }
    }

    fun setProjectCollapsed(
        id: String,
        collapsed: Boolean,
    ) {
        if (state.collapsed.any { it.path == id } == collapsed) return
        updateState { current ->
            val others = current.collapsed.filterNot { it.path == id }
            current.copy(collapsed = if (collapsed) others + CollapsedProject(id) else others)
        }
    }

    fun setFocusMode(focusMode: Boolean) {
        if (state.focusMode == focusMode) return
        updateState { it.copy(focusMode = focusMode) }
    }

    fun setQueueOnRight(onRight: Boolean) {
        if (state.queueOnRight == onRight) return
        updateState { it.copy(queueOnRight = onRight) }
    }

    /** Stores the width of the Queue column in unscaled pixels; a value that is not positive stores none. Does nothing when it is the stored one. */
    fun setQueueWidth(width: Int) {
        val kept = width.coerceIn(0, MAX_QUEUE_WIDTH)
        if (state.queueWidth == kept) return
        updateState { it.copy(queueWidth = kept) }
    }

    fun dismissOnboarding() {
        if (state.onboardingDismissed) return
        updateState { it.copy(onboardingDismissed = true) }
    }

    fun setProjectOrder(ids: List<String>) {
        if (projectOrder == ids) return
        updateState { it.copy(order = ids.map(::OrderedProject)) }
    }

    /**
     * Stores a copy of the hint list of the terminals of the project, in order, for the next start of the IDE, which is read once
     * when the order of the project is first needed and is not read again during the session: at most
     * [MAX_STORED_TERMINAL_NAMES] names, each in the form of [storedNameOf].
     */
    fun setTerminalOrder(
        projectId: String,
        names: List<String>,
    ) {
        val kept = names.take(MAX_STORED_TERMINAL_NAMES).map(::storedNameOf)
        if (terminalOrder(projectId) == kept) return
        updateState { current ->
            val others = current.terminalOrders.filterNot { it.path == projectId }
            current.copy(terminalOrders = others + OrderedTerminals(projectId, kept.map(::TerminalName)))
        }
    }

    /** Makes the project the most recently used one. Does nothing when it is that already. */
    fun noteProject(id: String) {
        if (state.recent.lastOrNull()?.path == id) return
        updateState { current -> current.copy(recent = current.recent.filterNot { it.path == id } + RecentProject(id)) }
    }

    /**
     * Keeps the choices of at most [MAX_STORED_PROJECTS] projects, counting the projects of the lists of this component and the
     * ids of [hidden], the list of the hidden projects, which another component keeps. When more projects have choices, the
     * projects that are not in [open] and were used least recently are forgotten: every choice of such a project is removed from
     * the lists of this component, and the ids are returned so that the caller removes them from the list of the hidden projects.
     * A project of [open] is never forgotten, so the count can stay above the limit. A project that has a choice and no place
     * in [State.recent] is older than every project that has one, and those among themselves are older the earlier they stand in
     * the order of the projects, the hidden projects, the collapsed projects, the order of the terminals and the agents, so a file of an
     * earlier version, which has no recency, keeps the last [MAX_STORED_PROJECTS] of them. The entries of [State.recent] of
     * projects that have no choice and are not open are dropped, so that the list holds no more than the projects that matter.
     * The order of the projects that remain, in every list, is not changed.
     */
    fun limitProjects(
        open: Set<String>,
        hidden: List<String>,
    ): Set<String> {
        val current = state
        val withChoices = LinkedHashSet<String>()
        current.order.mapTo(withChoices) { it.path }
        withChoices.addAll(hidden)
        current.collapsed.mapTo(withChoices) { it.path }
        current.terminalOrders.mapTo(withChoices) { it.path }
        current.agents.mapTo(withChoices) { it.path }
        current.layouts.mapTo(withChoices) { it.path }
        val surplus = withChoices.size - MAX_STORED_PROJECTS
        val forgotten =
            if (surplus > 0) {
                // The projects that have no place in the recency are the oldest, then the others in the order of the recency.
                val recent = current.recent.mapNotNullTo(LinkedHashSet()) { it.path.takeIf(withChoices::contains) }
                val oldestFirst = withChoices.asSequence().filterNot(recent::contains) + recent
                oldestFirst
                    .filterNot(open::contains)
                    .take(surplus)
                    .toSet()
            } else {
                emptySet()
            }
        val keptRecent =
            current.recent
                .asSequence()
                .distinctBy { it.path }
                .filter { it.path !in forgotten && (it.path in withChoices || it.path in open) }
                .toList()
        if (forgotten.isEmpty() && keptRecent == current.recent) return emptySet()
        updateState { latest ->
            latest.copy(
                collapsed = latest.collapsed.filterNot { it.path in forgotten },
                order = latest.order.filterNot { it.path in forgotten },
                terminalOrders = latest.terminalOrders.filterNot { it.path in forgotten },
                agents = latest.agents.filterNot { it.path in forgotten },
                layouts = latest.layouts.filterNot { it.path in forgotten },
                recent = keptRecent,
            )
        }
        return forgotten
    }

    // The record of an element, or null when the element is no record that the plugin could use: a harness that is not in the catalogue.
    // The name is in its stored form and the place is not negative, and a session id is kept only when it has the shape that the resume
    // command of its harness takes, so a file that was edited by hand cannot put any other text into a command.
    private fun recordOf(element: RememberedAgent): AgentRecord? {
        val harness = harnessCatalogue.firstOrNull { it.harness.id == element.harness }?.harness ?: return null
        val sessionId = SessionIds.forCommand(harness.id, element.sessionId)
        return AgentRecord(storedNameOf(element.name), maxOf(element.ordinal, 0), harness.id, sessionId, element.fresh && sessionId == null)
    }

    private fun elementOf(record: AgentRecord) =
        RememberedAgent(record.name, record.ordinal, record.harnessId, record.sessionId, record.fresh)

    // The valid records of a stored list, at most [MAX_STORED_AGENTS], each place once.
    private fun cleanedRecords(elements: List<RememberedAgent>): List<AgentRecord> =
        elements
            .asSequence()
            .mapNotNull(::recordOf)
            .distinctBy { it.name to it.ordinal }
            .take(MAX_STORED_AGENTS)
            .toList()

    private fun elementsOf(node: SavedNode): List<Any> =
        when (node) {
            is SavedPane -> {
                listOf(LayoutPane(node.selected?.let(node.tabs::indexOf) ?: -1, node.tabs.map { LayoutTab(it.name, it.ordinal) }))
            }

            is SavedSplit -> {
                listOf(LayoutSplit(node.vertical, (node.proportion * 1000).roundToInt())) + elementsOf(node.first) +
                    elementsOf(node.second)
            }
        }

    // The layout of a stored list of nodes, or null when the list is not exactly one tree, or the tree is no layout that can be stored.
    private fun layoutOf(nodes: List<Any>): SavedNode? {
        val iterator = nodes.iterator()

        fun read(depth: Int): SavedNode? {
            if (!iterator.hasNext() || depth > MAX_LAYOUT_DEPTH) return null
            return when (val element = iterator.next()) {
                is LayoutPane -> {
                    val tabs = element.tabs.map { TabPlace(storedNameOf(it.name), maxOf(it.ordinal, 0)) }
                    SavedPane(tabs, tabs.getOrNull(element.selected))
                }

                is LayoutSplit -> {
                    val first = read(depth + 1) ?: return null
                    val second = read(depth + 1) ?: return null
                    SavedSplit(element.vertical, element.share / 1000f, first, second)
                }

                else -> {
                    null
                }
            }
        }
        val tree = read(0)
        return tree?.takeIf { !iterator.hasNext() }?.cleaned()
    }

    override fun loadState(state: State) {
        super.loadState(
            state.copy(
                recent = state.recent.filter { it.path.isNotEmpty() },
                collapsed = state.collapsed.filter { it.path.isNotEmpty() },
                order = state.order.filter { it.path.isNotEmpty() },
                terminalOrders =
                    state.terminalOrders
                        .filter { it.path.isNotEmpty() }
                        .map { entry ->
                            entry.copy(names = entry.names.take(MAX_STORED_TERMINAL_NAMES).map { it.copy(name = storedNameOf(it.name)) })
                        },
                agents =
                    state.agents
                        .filter { it.path.isNotEmpty() }
                        .map { entry -> entry.copy(records = cleanedRecords(entry.records).map(::elementOf)) }
                        .filter { it.records.isNotEmpty() },
                layouts =
                    state.layouts
                        .filter { it.path.isNotEmpty() }
                        .distinctBy { it.path }
                        .mapNotNull { entry -> layoutOf(entry.nodes)?.let { entry.copy(nodes = elementsOf(it)) } },
            ),
        )
    }
}
