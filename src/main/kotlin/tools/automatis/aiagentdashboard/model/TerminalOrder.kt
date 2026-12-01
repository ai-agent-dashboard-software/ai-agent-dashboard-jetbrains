package tools.automatis.aiagentdashboard.model

/** The most terminal names that are stored for one project: the stored list cannot grow without limit, and a bad file cannot make the model slow. */
internal const val MAX_STORED_TERMINAL_NAMES = 100

/** The most UTF-16 units of a terminal name that are stored and compared: a title is text that a program sets, and has no limit of its own. */
internal const val MAX_STORED_TERMINAL_NAME_LENGTH = 256

/**
 * The order of the terminals of one project, and the hint list of names that a restart uses to put them in that order.
 *
 * **The order** is: first the placed terminals, in the order that the user gave them, then the unplaced terminals, in the order
 * of the present snapshot of the IDE. A terminal is placed when a drop put it somewhere, which places every terminal that is live
 * at that moment, or when it took an entry of the hint list when it first appeared, which puts it among the placed terminals at
 * the position of that entry. Being placed is a property of the terminal for the session: it does not depend on the limit of the
 * hint list, on names or on a later rename, and it ends when the terminal closes. A terminal that is not placed has no position
 * of its own, only the order of the latest snapshot counts for it. So a new terminal goes after the placed terminals, with no
 * hint list and no drop the order is exactly the order of the IDE, and a rename never moves a terminal.
 *
 * **The hint list** [hints] is owned here for the session: it is read once from the state when this class is made, a rename
 * edits it, a drop replaces it, and the state component is only a copy of it for the next start of the IDE that the model
 * makes after a change. Every placed terminal has an entry, a position
 * of [hints] that holds its name, or none when the limit of [MAX_STORED_TERMINAL_NAMES] names left no room, and the placed
 * terminals are in the order of their entries, those without an entry last. So the placed terminals that a drop put beyond the
 * limit are not restored by a restart, they follow in the order of the IDE.
 *
 * The names of the hint list are the names that the IDE stores for the tabs ([TerminalEntry.tabName]: the name that the user gave, or
 * else the default name), never the label of a tab, which shows the title that a program sets and which a restored tab does not have.
 * So the order is found again after a restart, also for a terminal with an agent. A list that an earlier version stored holds labels, and
 * its entries that equal no name of a tab match nothing: the order of the IDE decides for those terminals.
 *
 * The first name of the hint list that equals the name of a terminal that appears (see [storedNameOf]) and that no placed
 * terminal holds is the entry that it takes. The terminal then stands before the first placed terminal that has a later entry
 * or none, so before the placed terminals that the limit left without an entry. So the n-th live terminal with a name takes the
 * n-th stored entry of that name, when the terminals appear in the order of the IDE. A terminal that finds no entry is not
 * placed, and it is not looked at again for as long as it lives. The entry of a placed terminal is renamed with it. The entry of
 * a terminal that closes is free again, and stays in the list until the user changes the order.
 *
 * When the user changes the order, [place] makes the hint list the names of the live terminals in their new order, and after
 * them the entries that no terminal has taken since the model listed the project, in the order that they had: the terminal of
 * such an entry may be a tab that the IDE has not shown yet. The entries that a terminal took and that is closed now are
 * dropped. The list keeps at most [MAX_STORED_TERMINAL_NAMES] names, the live terminals first.
 *
 * Not thread safe: the model calls it under its lock.
 *
 * @param initial the names that are stored for the project, at the time that the model first needs its order; the state keeps
 *   them to at most [MAX_STORED_TERMINAL_NAMES]
 */
internal class TerminalOrder(
    initial: List<String>,
) {
    // A placed terminal: its id, and its entry, a position in [hints] or null. The name of a placed terminal with an entry is
    // the name at that position, so the name is not kept a second time.
    private class Slot(
        val id: String,
        var entry: Int?,
    )

    /**
     * The hint list of the session. It is replaced, never changed, so a caller that kept it can tell by identity that it changed.
     * Every entry of a placed terminal is a position in it, which holds the stored form of the name of the tab of that terminal.
     */
    var hints: List<String> = initial
        private set

    // The placed terminals in the order of the user, which is the order of their entries, those without an entry last.
    private val placed = ArrayList<Slot>()

    // The ids of the live terminals that were seen and are not placed.
    private val unplaced = HashSet<String>()

    // The positions of [hints] that a terminal has taken, also those whose terminal has closed since.
    private val taken = HashSet<Int>()

    /** The id and the entry of each placed terminal, in order. The tests read it. */
    internal fun placement(): List<Pair<String, Int?>> = placed.map { it.id to it.entry }

    /**
     * Gives the terminals that appear their places, renames the entries of the placed terminals that were renamed, and drops the
     * terminals that are gone. Returns the terminals in the order: the placed ones, then the others in the order of
     * [terminals]. A terminal that is named twice in [terminals] counts once, in the place of its first mention and with the name
     * of its tab from its last mention.
     *
     * A name of a tab is turned into its stored form only where it can matter: for a placed terminal that has an entry, to see whether it
     * was renamed, and for a terminal that appears, while an entry is free for it to take. A terminal that was seen without an
     * entry never takes one later, and a placed terminal that has no entry has no name that is kept.
     */
    fun update(terminals: List<TerminalEntry>): List<TerminalEntry> {
        val byId = LinkedHashMap<String, TerminalEntry>()
        terminals.associateByTo(byId) { it.id }
        placed.removeAll { it.id !in byId }
        unplaced.retainAll(byId.keys)
        val placedById = placed.associateByTo(HashMap()) { it.id }
        // The entries that placed terminals hold, built when the first new terminal needs them, and kept up to date.
        var held: MutableSet<Int>? = null
        val renames = HashMap<Int, String>()
        for (terminal in byId.values) {
            val slot = placedById[terminal.id]
            if (slot != null) {
                val entry = slot.entry ?: continue
                val name = storedNameOf(terminal.tabName)
                if (hints[entry] != name) renames[entry] = name
            } else if (terminal.id !in unplaced) {
                val holding = held ?: placed.mapNotNullTo(HashSet()) { it.entry }.also { held = it }
                val entry = if (holding.size >= hints.size) null else entryFor(storedNameOf(terminal.tabName), holding)
                if (entry == null) {
                    unplaced.add(terminal.id)
                } else {
                    taken.add(entry)
                    holding.add(entry)
                    val before = placed.indexOfFirst { (it.entry ?: Int.MAX_VALUE) > entry }
                    placed.add(if (before < 0) placed.size else before, Slot(terminal.id, entry))
                }
            }
        }
        if (renames.isNotEmpty()) hints = hints.mapIndexed { index, old -> renames[index] ?: old }
        return placed.mapNotNull { byId[it.id] } + byId.values.filter { it.id in unplaced }
    }

    // The first entry of the hint list that has the name and that no placed terminal holds, or null.
    private fun entryFor(
        name: String,
        holding: Set<Int>,
    ): Int? = hints.indices.firstOrNull { it !in holding && hints[it] == name }

    /**
     * Places every live terminal, in the order of [ordered]: the terminal number i has the entry i of the new hint list, as far
     * as the limit of the list goes. The list is the names of the terminals in the new order, then the entries of the old list
     * that no terminal has taken. Only the names of the terminals that get an entry are turned into their stored form. [ordered]
     * is all the live terminals, each once, which the model gives from the list that it published.
     */
    fun place(ordered: List<TerminalEntry>) {
        // The sequences are lazy: the limit is applied once, and only the names that it lets through are turned into stored forms.
        val names = ordered.asSequence().map { storedNameOf(it.tabName) } + hints.asSequence().filterIndexed { index, _ -> index !in taken }
        hints = names.take(MAX_STORED_TERMINAL_NAMES).toList()
        taken.clear()
        placed.clear()
        // The new list holds the first names of the live terminals before anything else, so the terminals that its size covers are
        // the first ones of the new order, and the others have no entry.
        ordered.forEachIndexed { index, terminal ->
            val entry = index.takeIf { it < hints.size }
            entry?.let(taken::add)
            placed.add(Slot(terminal.id, entry))
        }
        unplaced.clear()
    }
}
