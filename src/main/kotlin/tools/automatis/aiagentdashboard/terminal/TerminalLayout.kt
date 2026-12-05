package tools.automatis.aiagentdashboard.terminal

import tools.automatis.aiagentdashboard.model.SavedNode
import tools.automatis.aiagentdashboard.model.SavedPane
import tools.automatis.aiagentdashboard.model.SavedSplit
import tools.automatis.aiagentdashboard.model.TabPlace
import tools.automatis.aiagentdashboard.model.cleaned
import tools.automatis.aiagentdashboard.model.cleanedProportion
import tools.automatis.aiagentdashboard.model.panes
import tools.automatis.aiagentdashboard.model.storedNameOf
import java.util.IdentityHashMap

/**
 * Where the tabs of a stored layout go: the same tree as [SavedNode], with the terminals of the tabs that exist now in place of their
 * places. Every pane of it has a tab.
 */
internal sealed interface LayoutTarget

internal class TargetPane(
    val tabs: List<TerminalHandle>,
    val selected: TerminalHandle?,
) : LayoutTarget

internal class TargetSplit(
    val vertical: Boolean,
    val proportion: Float,
    val first: LayoutTarget,
    val second: LayoutTarget,
) : LayoutTarget

/**
 * What a stored layout became for the tabs that exist now. [target] is null when fewer than two panes are left. [matched] counts the tabs that
 * had their place in the layout, [adopted] the tabs that had none and went to the pane of the tab before them, and [missing] the places of the
 * layout that no tab has now. [kept] is the tab that stays the selected one of its pane, instead of the stored selection of that pane, or null.
 */
internal class LayoutResolution(
    val target: LayoutTarget?,
    val matched: Int,
    val adopted: Int,
    val missing: Int,
    val kept: TerminalHandle? = null,
)

/** What [TerminalLayouts.apply] did, and why it stopped when it did: [failure] is null for a layout that was built to the end. */
internal class LayoutApplication(
    val splits: Int,
    val moves: Int,
    val proportions: Int,
    val selections: Int,
    val failure: String?,
)

/**
 * The layout of the Terminal tool window as a function of the tabs alone: reading a tree of panes into the stored form, finding the tabs of a
 * stored form, and building the tree of panes with the calls of [ToolWindowPanes]. It knows no IDE type.
 */
internal object TerminalLayouts {
    /** The tabs of the tree, pane after pane, in the order that the IDE stores and restores them. */
    fun tabsOf(node: PaneNode): List<TerminalHandle> =
        when (node) {
            is PaneTabs -> node.tabs
            is PaneSplit -> tabsOf(node.first) + tabsOf(node.second)
        }

    /**
     * The place of each tab, in the order of [tabs]: its stored name and its number among the tabs of that name, counted in the order of the
     * tool window (the place of the tab, [TerminalHandle.tabPosition]), which is the order that the records of the agents count in and that the
     * IDE stores, and not the order in which the panes are read.
     */
    fun placesOf(tabs: List<TerminalHandle>): List<TabPlace> {
        val counts = HashMap<String, Int>()
        val places = IdentityHashMap<TerminalHandle, TabPlace>()
        for (tab in tabs.sortedBy { it.tabPosition }) {
            val name = storedNameOf(tab.tabName)
            places[tab] = TabPlace(name, counts.merge(name, 1, Int::plus)!! - 1)
        }
        return tabs.map { places.getValue(it) }
    }

    /** The stored form of [root], or null when it is no layout worth storing: less than two panes, or too many tabs, see [cleaned]. */
    fun capture(root: PaneNode?): SavedNode? {
        if (root == null) return null
        val tabs = tabsOf(root)
        val places = IdentityHashMap<TerminalHandle, TabPlace>()
        tabs.zip(placesOf(tabs)).forEach { (tab, place) -> places[tab] = place }

        fun convert(node: PaneNode): SavedNode =
            when (node) {
                is PaneTabs -> SavedPane(node.tabs.map { places.getValue(it) }, node.selected?.let { places[it] })
                is PaneSplit -> SavedSplit(node.vertical, node.proportion, convert(node.first), convert(node.second))
            }
        return convert(root).cleaned()
    }

    /**
     * Finds the tabs of [saved] among [flat], the tabs of the one pane that the IDE restored, in its order. A tab goes to the pane that has its
     * place. A tab that has no place goes to the pane of the tab before it, right after it, or to the first pane when it is the first tab; so
     * a tab that the user opened or renamed since the layout was stored stays with its neighbour. A place that no tab has is left out, and so is
     * a pane that is left without a tab.
     *
     * The tab that the user is in is not hidden by the stored selection: [focused], the tab that holds the keyboard focus, and else [selected], the
     * tab that is selected now when it has no place in the layout (a tab that the user opened while the tool window was hidden), stays the
     * selected tab of its pane.
     */
    fun resolve(
        saved: SavedNode,
        flat: List<TerminalHandle>,
        focused: TerminalHandle? = null,
        selected: TerminalHandle? = null,
    ): LayoutResolution {
        val byPlace = LinkedHashMap<TabPlace, TerminalHandle>()
        placesOf(flat).zip(flat).forEach { (place, tab) -> byPlace.putIfAbsent(place, tab) }
        val panes = saved.panes()
        val owner = IdentityHashMap<TerminalHandle, Int>()
        val lists = panes.map { mutableListOf<TerminalHandle>() }
        var missing = 0
        panes.forEachIndexed { index, pane ->
            for (place in pane.tabs) {
                val tab = byPlace[place]
                if (tab == null) {
                    missing++
                } else if (owner.putIfAbsent(tab, index) == null) {
                    lists[index] += tab
                }
            }
        }
        val matched = owner.size
        val kept = focused ?: selected?.takeIf { it !in owner }
        var adopted = 0
        var before: TerminalHandle? = null
        for (tab in flat) {
            if (tab !in owner) {
                val index = before?.let { owner[it] } ?: 0
                val at = before?.let { lists[index].indexOf(it) + 1 } ?: 0
                lists[index].add(at, tab)
                owner[tab] = index
                adopted++
            }
            before = tab
        }
        var next = 0

        fun build(node: SavedNode): LayoutTarget? =
            when (node) {
                is SavedPane -> {
                    val tabs = lists[next++]
                    if (tabs.isEmpty()) {
                        null
                    } else {
                        TargetPane(tabs, kept?.takeIf { it in tabs } ?: node.selected?.let { byPlace[it] }?.takeIf { it in tabs })
                    }
                }

                is SavedSplit -> {
                    val first = build(node.first)
                    val second = build(node.second)
                    when {
                        first == null -> second
                        second == null -> first
                        else -> TargetSplit(node.vertical, node.proportion, first, second)
                    }
                }
            }
        val target = build(saved)
        val split = target.takeIf { it is TargetSplit }
        return LayoutResolution(split, matched, adopted, missing, kept?.takeIf { split != null && it in tabsOf(split) })
    }

    /** The tabs of the target, pane after pane. */
    fun tabsOf(target: LayoutTarget): List<TerminalHandle> =
        when (target) {
            is TargetPane -> target.tabs
            is TargetSplit -> tabsOf(target.first) + tabsOf(target.second)
        }

    /** The panes of the target, from the first side to the second. */
    fun panesOf(target: LayoutTarget): List<TargetPane> =
        when (target) {
            is TargetPane -> listOf(target)
            is TargetSplit -> panesOf(target.first) + panesOf(target.second)
        }

    /**
     * Builds [target] from the one pane that holds all its tabs. For each split it makes the pane of the second side by splitting off one tab,
     * the selected tab of the first pane of that side because the IDE selects the tab that it splits off, then it moves the other tabs of that
     * side to their places in the new pane, and goes on inside each side. Then it sets the shares of the splits and selects the tab of each
     * pane. Every step is one call of [panes] that returns when the call was made, and the next step waits for it. The first call that fails, or
     * the first step that [stillWanted] refuses, ends the building with the reason: what was done stays.
     */
    suspend fun apply(
        target: LayoutTarget,
        panes: ToolWindowPanes,
        debug: (String) -> Unit = {},
        stillWanted: () -> Boolean = { true },
    ): LayoutApplication {
        var splits = 0
        var moves = 0
        var proportions = 0
        var selections = 0

        suspend fun build(node: LayoutTarget): String? {
            if (node !is TargetSplit) return null
            if (!stillWanted()) return "cancelled"
            val second = tabsOf(node.second)
            val seed = panesOf(node.second).first().let { it.selected ?: it.tabs.first() }
            if (!panes.splitOff(seed, node.vertical)) return "split"
            splits++
            debug("split ${if (node.vertical) "below" else "right"}: ${second.size} tabs go to the new pane")
            for ((index, tab) in second.withIndex()) {
                if (tab === seed) continue
                if (!stillWanted()) return "cancelled"
                if (!panes.move(tab, seed, index)) return "move"
                moves++
            }
            return build(node.first) ?: build(node.second)
        }

        suspend fun finish(node: LayoutTarget): String? {
            if (!stillWanted()) return "cancelled"
            when (node) {
                is TargetPane -> {
                    node.selected?.let {
                        if (!panes.select(it)) return "select"
                        selections++
                    }
                }

                is TargetSplit -> {
                    val failure = finish(node.first) ?: finish(node.second)
                    if (failure != null) return failure
                    if (!panes.setProportion(tabsOf(node.first).first(), tabsOf(node.second).first(), cleanedProportion(node.proportion))) {
                        return "proportion"
                    }
                    proportions++
                }
            }
            return null
        }

        val failure = build(target) ?: finish(target)
        debug(
            "layout: $splits splits, $moves moves, $proportions shares set, $selections panes with a selected tab" +
                (failure?.let { ", stopped at $it" } ?: ""),
        )
        return LayoutApplication(splits, moves, proportions, selections, failure)
    }

    /** Whether the panes that are read have the structure of [target]: the same tabs in the same panes, in the same order, and the same directions. */
    fun matches(
        read: PaneNode?,
        target: LayoutTarget,
    ): Boolean =
        when {
            read is PaneTabs && target is TargetPane -> {
                read.tabs.size == target.tabs.size &&
                    read.tabs.indices.all { read.tabs[it] === target.tabs[it] }
            }

            read is PaneSplit && target is TargetSplit -> {
                read.vertical == target.vertical && matches(read.first, target.first) && matches(read.second, target.second)
            }

            else -> {
                false
            }
        }
}
