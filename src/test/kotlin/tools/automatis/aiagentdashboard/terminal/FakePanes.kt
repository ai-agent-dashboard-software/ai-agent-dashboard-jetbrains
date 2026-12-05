package tools.automatis.aiagentdashboard.terminal

/**
 * The panes of a Terminal tool window as a test drives them: a tree of panes that changes the way the platform changes it. A split-off makes
 * the pane of the tab two panes, the tab alone on the second side and the others on the first, with the share one half. A move takes a
 * tab from its pane to a place of another one and does not leave a pane empty. Nothing is ever closed. What the test needs to see is in
 * the counts and in [calls].
 */
class FakePanes(
    vararg tabs: FakeTerminal,
) : ToolWindowPanes {
    private sealed interface Node

    private class Leaf(
        val tabs: MutableList<TerminalHandle>,
        var selected: TerminalHandle?,
    ) : Node

    private class Branch(
        val vertical: Boolean,
        var proportion: Float,
        var first: Node,
        var second: Node,
    ) : Node

    private var root: Node = Leaf(tabs.toMutableList(), tabs.firstOrNull())
    private val listeners = mutableListOf<() -> Unit>()

    /** Every call that changed or asked something, in order, as text. */
    val calls = mutableListOf<String>()

    /** Set to make [splitOff] fail, so that a test sees what the layout does when the IDE refuses. */
    var refuseSplit = false

    /** Set to make [read] answer null. */
    var unreadable = false

    /** What happens when the IDE builds the terminal of a tab that was not started, because it selected the tab: the test starts the shell. */
    var onBuild: (FakeTerminal) -> Unit = {}

    /** What happens before each call that changes the panes: a test looks at the world at that moment. */
    var beforeCall: () -> Unit = {}

    private fun build(tab: TerminalHandle) {
        (tab as? FakeTerminal)?.let {
            if (it.view == null) {
                it.view = javax.swing.JPanel()
                onBuild(it)
            }
        }
    }

    /** How many registrations of [onChanged] are open. */
    val openListeners: Int get() = listeners.size

    /** How many times the panes were read. */
    var reads = 0
        private set

    override fun unreadableBecause(): String? = if (unreadable) "because the fake says so" else null

    override fun read(): PaneNode? {
        reads++
        return if (unreadable) null else convert(root)
    }

    private fun convert(node: Node): PaneNode =
        when (node) {
            is Leaf -> PaneTabs(node.tabs.toList(), node.selected)
            is Branch -> PaneSplit(node.vertical, node.proportion, convert(node.first), convert(node.second))
        }

    private fun leafOf(
        tab: TerminalHandle,
        from: Node = root,
    ): Leaf? =
        when (from) {
            is Leaf -> from.takeIf { tab in it.tabs }
            is Branch -> leafOf(tab, from.first) ?: leafOf(tab, from.second)
        }

    private fun replace(
        old: Node,
        with: Node,
    ) {
        fun inside(node: Node): Node =
            when {
                node === old -> {
                    with
                }

                node is Branch -> {
                    node.also {
                        it.first = inside(it.first)
                        it.second = inside(it.second)
                    }
                }

                else -> {
                    node
                }
            }
        root = inside(root)
    }

    override suspend fun splitOff(
        tab: TerminalHandle,
        vertical: Boolean,
    ): Boolean {
        beforeCall()
        calls += "split ${tab.title} ${if (vertical) "below" else "right"}"
        val leaf = leafOf(tab) ?: return false
        if (refuseSplit || leaf.tabs.size < 2) return false
        leaf.tabs -= tab
        // The tab that is split off is selected in its new pane, and the pane that it left selects its first tab, as the platform does.
        if (leaf.selected === tab || leaf.selected == null) leaf.selected = leaf.tabs.first()
        // The tab that is split off is selected, which starts the shell of a tab that is not started.
        build(tab)
        replace(leaf, Branch(vertical, 0.5f, leaf, Leaf(mutableListOf(tab), tab)))
        notifyChanged()
        return true
    }

    override suspend fun move(
        tab: TerminalHandle,
        into: TerminalHandle,
        index: Int,
    ): Boolean {
        beforeCall()
        calls += "move ${tab.title} next to ${into.title} at $index"
        val from = leafOf(tab) ?: return false
        val to = leafOf(into) ?: return false
        if (from === to) return false
        if (from.tabs.size < 2) return false
        from.tabs -= tab
        if (from.selected === tab) from.selected = from.tabs.first()
        to.tabs.add(index.coerceIn(0, to.tabs.size), tab)
        notifyChanged()
        return true
    }

    override fun setProportion(
        a: TerminalHandle,
        b: TerminalHandle,
        proportion: Float,
    ): Boolean {
        calls += "proportion ${a.title} ${b.title} $proportion"
        val split = splitOf(root, a, b) ?: return false
        split.proportion = proportion
        notifyChanged()
        return true
    }

    private fun splitOf(
        node: Node,
        a: TerminalHandle,
        b: TerminalHandle,
    ): Branch? {
        if (node !is Branch) return null
        val aFirst = leafOf(a, node.first) != null
        val bFirst = leafOf(b, node.first) != null
        val aSecond = leafOf(a, node.second) != null
        val bSecond = leafOf(b, node.second) != null
        return when {
            aFirst && bFirst -> splitOf(node.first, a, b)
            aSecond && bSecond -> splitOf(node.second, a, b)
            (aFirst && bSecond) || (aSecond && bFirst) -> node
            else -> null
        }
    }

    override suspend fun select(tab: TerminalHandle): Boolean {
        beforeCall()
        calls += "select ${tab.title}"
        val leaf = leafOf(tab) ?: return false
        leaf.selected = tab
        build(tab)
        notifyChanged()
        return true
    }

    override fun onChanged(listener: () -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    /** The user changes the panes: the listeners are told, as the IDE does after a drag or a click. */
    fun userMoves(
        tab: TerminalHandle,
        into: TerminalHandle,
        index: Int = 0,
    ) {
        val from = leafOf(tab)!!
        val to = leafOf(into)!!
        from.tabs -= tab
        to.tabs.add(index, tab)
        notifyChanged()
    }

    /** The user splits the pane of [tab] with it alone on the new side, as the action Split and Move does. */
    fun userSplits(
        tab: TerminalHandle,
        vertical: Boolean,
    ) {
        kotlinx.coroutines.runBlocking { splitOff(tab, vertical) }
        calls.removeAt(calls.size - 1)
    }

    /** The user drags a divider. */
    fun userDrags(
        a: TerminalHandle,
        b: TerminalHandle,
        proportion: Float,
    ) {
        splitOf(root, a, b)!!.proportion = proportion
        notifyChanged()
    }

    /** The user selects a tab. */
    fun userSelects(tab: TerminalHandle) {
        leafOf(tab)!!.selected = tab
        notifyChanged()
    }

    /** A tab is added to the first pane, as a new terminal that the user opens. */
    fun userOpens(tab: TerminalHandle) {
        var leaf = root
        while (leaf is Branch) leaf = leaf.first
        (leaf as Leaf).tabs += tab
        notifyChanged()
    }

    /** The tabs are all in one pane again. */
    fun flatten() {
        val all = TerminalLayouts.tabsOf(convert(root))
        root = Leaf(all.toMutableList(), all.firstOrNull())
        notifyChanged()
    }

    private fun notifyChanged() = listeners.toList().forEach { it() }
}
