package tools.automatis.aiagentdashboard.terminal

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.ui.Splitter
import com.intellij.openapi.wm.ToolWindow
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentManager
import java.awt.Component
import java.beans.PropertyChangeListener
import java.util.IdentityHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities

/**
 * Splits the pane of a content, with the content alone in the new pane. The platform does it with the action Split and Move Right or Down of the
 * tool window tabs, which is what [ActionSplit] calls. Suspends until the split was made.
 */
internal fun interface PaneSplitter {
    suspend fun splitOff(
        content: Content,
        vertical: Boolean,
    )
}

/**
 * The action of the platform for a tab of a tool window: Split and Move Right or Down, called by its id, as a user's click on it is. The tab is
 * selected first and the action is made in the same turn of the event queue, as [PlatformCall]s that the door runs: the selection can build the
 * terminal of the tab, and the action selects it again.
 */
internal class ActionSplit(
    private val building: BuildingCalls,
    private val rightId: String = RIGHT,
    private val downId: String = DOWN,
) : PaneSplitter {
    override suspend fun splitOff(
        content: Content,
        vertical: Boolean,
    ) {
        val manager = content.manager ?: return
        val id = if (vertical) downId else rightId
        val action = ActionManager.getInstance().getAction(id)
        if (action == null) {
            LOG.debug("layout: the IDE has no action $id")
            return
        }
        // The action splits the tab that is selected in the pane of the component that it is given. Both calls ask again when they run.
        val select = PlatformCall.of(ContentManager::class.java, manager, "setSelectedContent", content, false)
        val split =
            PlatformCall.ofStatic(ActionUtil::class.java, "invokeAction", action, manager.component, ActionPlaces.UNKNOWN, null, null)
        building.call("select the tab to split off and run the action $id", select.then(split).onlyIf { content.manager === manager })
    }

    companion object {
        const val RIGHT = "TW.SplitAndMoveRight"
        const val DOWN = "TW.SplitAndMoveDown"
        private val LOG = logger<ActionSplit>()
    }
}

/**
 * The panes of the Terminal tool window on the platform of the IDE, read and changed with the public API of the content managers: each pane is the
 * content manager that holds its tabs, and the split of two panes is the [Splitter] that has their components on its sides. A pane is made by the
 * action Split and Move of the platform, and a tab goes to another pane by the way that the platform's own drag does it, with its terminal and
 * its shell alive.
 *
 * No class of the platform's implementation is used. Every call that can make the platform build a terminal goes through [building].
 *
 * @param topManager the content manager of the Terminal tool window, or null while it has none
 * @param handleOf the terminal of a content, or null for a content that is no terminal of the source
 * @param contentOf the content of the tab of a terminal in the tool window, or null
 * @param dataNote what the data of a splitter say of its tool window, for the description of a window that cannot be read: it decides nothing
 */
internal class IdePanes(
    private val topManager: () -> ContentManager?,
    private val canSplit: () -> Boolean,
    private val handleOf: (Content) -> TerminalHandle?,
    private val contentOf: (TerminalHandle) -> Content?,
    private val dataNote: (Splitter) -> String = { "" },
    private val split: PaneSplitter,
    private val building: BuildingCalls,
) : ToolWindowPanes,
    AutoCloseable {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val watched = IdentityHashMap<Splitter, PropertyChangeListener>()

    @Volatile
    private var giveUp: String? = null

    private var giveUpStep = ""

    override fun unreadableBecause(): String? = giveUp

    override fun read(): PaneNode? {
        giveUp = null
        val top = topManager() ?: return null
        val panes = LinkedHashMap<ContentManager, List<Content>>()
        for (content in top.contentsRecursively) {
            val manager = content.manager ?: continue
            if (manager !in panes) panes[manager] = manager.contents.toList()
        }
        if (panes.isEmpty()) return null
        val seen = IdentityHashMap<Splitter, Boolean>()
        val node = build(panes.keys.toList(), seen)
        if (node == null) giveUp = describe(panes.keys.toList(), panes.values.sumOf { it.size }, giveUpStep)
        // A splitter that is not in the tool window any more is not listened to any more.
        watched.keys.filter { it !in seen }.forEach { unwatch(it) }
        return node
    }

    private fun build(
        managers: List<ContentManager>,
        seen: IdentityHashMap<Splitter, Boolean>,
    ): PaneNode? {
        if (managers.size == 1) {
            val manager = managers.single()
            return PaneTabs(manager.contents.mapNotNull(handleOf), manager.selectedContent?.let(handleOf))
        }
        val splitter = innermostSplitter(managers)
        if (splitter == null) {
            giveUpStep = "no splitter holds ${managers.size} panes together"
            return null
        }
        val first = splitter.firstComponent
        val second = splitter.secondComponent
        val firstSide = managers.filter { sideOf(it, splitter, first, second) == FIRST }
        val secondSide = managers.filter { sideOf(it, splitter, first, second) == SECOND }
        if (firstSide.isEmpty() || secondSide.isEmpty() || firstSide.size + secondSide.size != managers.size) {
            giveUpStep =
                "${managers.size} panes do not stand on the two sides of their splitter (${firstSide.size} and ${secondSide.size} do)"
            return null
        }
        seen[splitter] = true
        watch(splitter)
        return PaneSplit(
            splitter.isVertical,
            splitter.proportion,
            build(firstSide, seen) ?: return null,
            build(secondSide, seen) ?: return null,
        )
    }

    // The side of the splitter that the component of the manager is on: the child of the splitter that holds it is the first or the second component.
    private fun sideOf(
        manager: ContentManager,
        splitter: Splitter,
        first: Component?,
        second: Component?,
    ): Int {
        var child: Component = manager.component
        while (child.parent != null && child.parent !== splitter) child = child.parent
        return when {
            child.parent !== splitter -> NEITHER
            child === first -> FIRST
            child === second -> SECOND
            else -> NEITHER
        }
    }

    // The innermost splitter that has the components of all the managers.
    private fun innermostSplitter(managers: List<ContentManager>): Splitter? {
        var component: Component? = managers.first().component.parent
        while (component != null) {
            val candidate = component
            if (candidate is Splitter && managers.all { SwingUtilities.isDescendingFrom(it.component, candidate) }) return candidate
            component = component.parent
        }
        return null
    }

    // What the log says when the window cannot be read: the step, the numbers, and for each pane the classes of its component and of everything above it,
    // with the direction of a splitter. Class names, directions and counts only.
    private fun describe(
        managers: List<ContentManager>,
        tabs: Int,
        step: String,
    ): String {
        fun nameOf(component: Component): String {
            val name = component.javaClass.simpleName.ifEmpty { component.javaClass.name.substringAfterLast('.') }
            if (component !is Splitter) return name
            val note = dataNote(component).let { if (it.isEmpty()) "" else ", $it" }
            return "$name(${if (component.isVertical) "V" else "H"}$note)"
        }
        val chains =
            managers.mapIndexed { index, manager ->
                val chain = generateSequence<Component>(manager.component) { it.parent }.take(MAX_LEVELS).toList()
                "pane ${index + 1}: " + chain.joinToString(" < ") { nameOf(it) } + if (chain.size == MAX_LEVELS) " < …" else ""
            }
        return "$step; ${managers.size} content managers, $tabs tabs; ${chains.joinToString("; ")}"
    }

    override suspend fun splitOff(
        tab: TerminalHandle,
        vertical: Boolean,
    ): Boolean {
        val content = contentOf(tab) ?: return false
        val manager = content.manager ?: return false
        if (manager.contentCount < 2 || !canSplit()) return false
        split.splitOff(content, vertical)
        return content.manager !== manager
    }

    override suspend fun move(
        tab: TerminalHandle,
        into: TerminalHandle,
        index: Int,
    ): Boolean {
        val content = contentOf(tab) ?: return false
        val source = content.manager ?: return false
        val target = contentOf(into)?.manager ?: return false
        if (source === target || source.contentCount < 2) return false
        // As the platform moves a tab between panes: the removal is temporary, so that the tab is not asked whether it may close and its terminal
        // is not disposed, and the tab is added to the other pane. The removal can select another tab, which builds its terminal, and so can the
        // addition, so the two are one call of the event queue, and the add is made only when the removal was.
        val before = content.getUserData(Content.TEMPORARY_REMOVED_KEY)
        val remove = PlatformCall.of(ContentManager::class.java, source, "removeContent", content, false)
        val add =
            PlatformCall
                .of(ContentManager::class.java, target, "addContent", content, index.coerceIn(0, target.contentCount))
                .onlyIf { content.manager == null }
        content.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        try {
            building.call("move a tab to another pane", remove.then(add).onlyIf { content.manager === source })
        } finally {
            content.putUserData(Content.TEMPORARY_REMOVED_KEY, before)
        }
        return content.manager === target
    }

    override fun setProportion(
        a: TerminalHandle,
        b: TerminalHandle,
        proportion: Float,
    ): Boolean {
        val first = contentOf(a)?.manager?.component ?: return false
        val second = contentOf(b)?.manager?.component ?: return false
        var component: Component? = first.parent
        while (component != null) {
            val candidate = component
            if (candidate is Splitter && SwingUtilities.isDescendingFrom(second, candidate)) {
                candidate.proportion = proportion
                return true
            }
            component = component.parent
        }
        return false
    }

    override suspend fun select(tab: TerminalHandle): Boolean {
        val content = contentOf(tab) ?: return false
        val manager = content.manager ?: return false
        val select = PlatformCall.of(ContentManager::class.java, manager, "setSelectedContent", content, false)
        building.call("select the tab of a pane", select.onlyIf { content.manager === manager })
        return content.manager === manager
    }

    override fun onChanged(listener: () -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    /** The content of the tool window changed: the listeners of the panes are told. */
    fun changed() = listeners.forEach { it() }

    private fun watch(splitter: Splitter) {
        if (splitter in watched) return
        val listener = PropertyChangeListener { if (it.propertyName == Splitter.PROP_PROPORTION) changed() }
        splitter.addPropertyChangeListener(listener)
        watched[splitter] = listener
    }

    private fun unwatch(splitter: Splitter) {
        watched.remove(splitter)?.let { splitter.removePropertyChangeListener(it) }
    }

    /** Ends the listening to the splitters. */
    override fun close() {
        watched.keys.toList().forEach { unwatch(it) }
        listeners.clear()
    }

    internal companion object {
        private const val FIRST = 1
        private const val SECOND = 2
        private const val NEITHER = 0
        private const val MAX_LEVELS = 24

        /** What the data of a splitter say of its tool window, as a few words: none, the same, another one, or unreadable. It is only told, never used. */
        fun toolWindowNote(
            toolWindow: ToolWindow?,
            splitter: Splitter,
        ): String =
            try {
                val assigned = DataManager.getInstance().getDataContext(splitter).getData(PlatformDataKeys.TOOL_WINDOW)
                when {
                    assigned == null -> "no tool window in the data"
                    assigned === toolWindow -> "the tool window"
                    else -> "another tool window"
                }
            } catch (e: RuntimeException) {
                "data failed: ${e.javaClass.simpleName}"
            }
    }
}
