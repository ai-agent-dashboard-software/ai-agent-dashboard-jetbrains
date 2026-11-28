package tools.automatis.aiagentdashboard.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.Collections

/**
 * The set of open projects, free of platform types. All methods can be called from any thread.
 * Readers receive immutable snapshots, so a snapshot never changes after the reader got it.
 */
class ProjectRegistry {
    private val state = MutableStateFlow<List<ProjectEntry>>(emptyList())

    // The order of the entries: the positions that the user chose, and the order by name for an id without a position, which is
    // after all that have one. It is replaced as a whole, so a reader gets the positions and the comparator that belong together.
    @Volatile
    private var order: Comparator<ProjectEntry> = BY_NAME

    /**
     * The entries in the order that [setOrder] gave, and after them those that it did not name, sorted by name ignoring
     * case, then by id.
     */
    val entries: StateFlow<List<ProjectEntry>> get() = state

    /**
     * Adds the entry, or replaces the entry with the same id. A replaced entry keeps the terminals and the minimized flag
     * that it had.
     */
    fun put(entry: ProjectEntry) {
        state.update { current ->
            val replaced = current.firstOrNull { it.id == entry.id }
            val terminals = replaced?.terminals ?: immutable(entry.terminals)
            val minimized = replaced?.minimized ?: entry.minimized
            snapshotOf(current.filterNot { it.id == entry.id } + entry.copy(terminals = terminals, minimized = minimized))
        }
    }

    /**
     * Sets the order of the entries to [ids], first to last. Ids of projects that are not in the registry keep their place
     * for the day that the project is put in again. The next call replaces the order.
     */
    fun setOrder(ids: List<String>) {
        val positions = ids.withIndex().associate { it.value to it.index }
        order = compareBy<ProjectEntry> { positions[it.id] ?: Int.MAX_VALUE }.then(BY_NAME)
        state.update { snapshotOf(it) }
    }

    /** Sets the terminals of the project. Does nothing for an unknown id, and when the list is the one already stored. */
    fun setTerminals(
        projectId: String,
        terminals: List<TerminalEntry>,
    ) {
        change(projectId) { if (it.terminals == terminals) it else it.copy(terminals = immutable(terminals)) }
    }

    /** Marks the project as hidden or visible. Does nothing for an unknown id, and when the value is the one already stored. */
    fun setHidden(
        projectId: String,
        hidden: Boolean,
    ) {
        change(projectId) { it.copy(hidden = hidden) }
    }

    /** Marks the project as minimized or not. Does nothing for an unknown id, and when the value is the one already stored. */
    fun setMinimized(
        projectId: String,
        minimized: Boolean,
    ) {
        change(projectId) { it.copy(minimized = minimized) }
    }

    /** Removes the entry with the given id. Does nothing for an unknown id. */
    fun remove(id: String) {
        state.update { current ->
            if (current.any { it.id == id }) snapshotOf(current.filterNot { it.id == id }) else current
        }
    }

    private fun change(
        projectId: String,
        transform: (ProjectEntry) -> ProjectEntry,
    ) {
        state.update { current ->
            val entry = current.firstOrNull { it.id == projectId }
            val changed = entry?.let(transform)
            if (changed == null || changed == entry) current else snapshotOf(current.filterNot { it.id == projectId } + changed)
        }
    }

    private fun snapshotOf(entries: List<ProjectEntry>): List<ProjectEntry> = Collections.unmodifiableList(entries.sortedWith(order))

    private fun immutable(terminals: List<TerminalEntry>): List<TerminalEntry> = Collections.unmodifiableList(terminals.toList())

    private companion object {
        val BY_NAME: Comparator<ProjectEntry> =
            compareBy<ProjectEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id }
    }
}
