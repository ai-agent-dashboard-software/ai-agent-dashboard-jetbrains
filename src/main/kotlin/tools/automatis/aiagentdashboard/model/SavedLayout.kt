package tools.automatis.aiagentdashboard.model

import kotlin.math.roundToInt

/** The most tabs that a stored layout of the Terminal tool window holds; a layout of more tabs is not stored. */
internal const val MAX_LAYOUT_TABS = 64

/** The deepest nesting of splits that a stored layout has; a deeper one is not stored. */
internal const val MAX_LAYOUT_DEPTH = 16

/** The least and the most that one side of a split takes, as a share of the split. */
internal const val MIN_LAYOUT_PROPORTION = 0.05f
internal const val MAX_LAYOUT_PROPORTION = 0.95f

/**
 * The place of a tab of the Terminal tool window: the stored form of its name ([storedNameOf]) and the number of the tab among the tabs
 * of that name, counted from 0 in the order of the tool window, the same place that an [AgentRecord] has, because a tab has no identity
 * that survives a restart of the IDE.
 */
internal data class TabPlace(
    val name: String,
    val ordinal: Int,
)

/**
 * How the Terminal tool window was divided into panes, as the plugin stores it for the next start of the IDE: a tree in which a split has
 * two sides and a pane has tabs. It holds no terminal, no directory and no command, only the places of the tabs.
 */
internal sealed interface SavedNode

/**
 * A pane: its tabs in the order of its tab row, and the tab that was selected there ([selected] is one of [tabs], or null).
 */
internal data class SavedPane(
    val tabs: List<TabPlace>,
    val selected: TabPlace? = null,
) : SavedNode

/**
 * A split into two sides. [vertical] says that the first side is above the second one, as the platform calls it; otherwise the first side is on the
 * left. [proportion] is the share of the first side.
 */
internal data class SavedSplit(
    val vertical: Boolean,
    val proportion: Float,
    val first: SavedNode,
    val second: SavedNode,
) : SavedNode

/** The panes of the tree, from the first side to the second, depth first. */
internal fun SavedNode.panes(): List<SavedPane> =
    when (this) {
        is SavedPane -> listOf(this)
        is SavedSplit -> first.panes() + second.panes()
    }

/** How deep the splits of the tree are nested: 0 for a pane. */
internal fun SavedNode.depth(): Int =
    when (this) {
        is SavedPane -> 0
        is SavedSplit -> 1 + maxOf(first.depth(), second.depth())
    }

/** The share of a split in the form that is stored: between the least and the most, with three decimals. */
internal fun cleanedProportion(proportion: Float): Float =
    if (proportion.isNaN()) 0.5f else (proportion.coerceIn(MIN_LAYOUT_PROPORTION, MAX_LAYOUT_PROPORTION) * 1000).roundToInt() / 1000f

/**
 * The layout that can be stored, or null when it is none: a pane without a tab is left out and its split is replaced by the other side, a place that is
 * in two panes stays in the first one, the names are in their stored form, a selected tab that is not a tab of its pane is dropped, and a layout
 * of fewer than two panes (which is what the IDE restores without help), of more than [MAX_LAYOUT_TABS] tabs, or nested deeper than
 * [MAX_LAYOUT_DEPTH] is none.
 */
internal fun SavedNode.cleaned(): SavedNode? {
    val seen = HashSet<TabPlace>()

    fun clean(node: SavedNode): SavedNode? =
        when (node) {
            is SavedPane -> {
                val tabs =
                    node.tabs
                        .map { TabPlace(storedNameOf(it.name), maxOf(it.ordinal, 0)) }
                        .filter { seen.add(it) }
                if (tabs.isEmpty()) {
                    null
                } else {
                    SavedPane(tabs, node.selected?.let { TabPlace(storedNameOf(it.name), maxOf(it.ordinal, 0)) }?.takeIf { it in tabs })
                }
            }

            is SavedSplit -> {
                val first = clean(node.first)
                val second = clean(node.second)
                when {
                    first == null -> second
                    second == null -> first
                    else -> SavedSplit(node.vertical, cleanedProportion(node.proportion), first, second)
                }
            }
        }
    if (depth() > MAX_LAYOUT_DEPTH) return null
    val cleaned = clean(this)
    return cleaned?.takeIf { it.panes().size >= 2 && it.panes().sumOf { pane -> pane.tabs.size } <= MAX_LAYOUT_TABS }
}
