package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Splitter
import com.intellij.openapi.util.Disposer
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManager
import com.intellij.ui.content.ContentManagerListener
import com.intellij.ui.content.impl.ContentManagerImpl
import java.awt.BorderLayout
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * A Terminal tool window of real content managers and real splitters, in the shape that the platform gives it: a decorator for each pane
 * that holds the component of its content manager; a split makes two new content managers nested in the one that is split, moves the contents
 * into them (the content that is split off to the second), and puts a splitter with the two decorators in place of the component of the manager
 * that was split. What the platform draws is not here, only the structure that the plugin reads and changes.
 */
class SimulatedToolWindow(
    private val project: Project,
    private val parent: Disposable,
    // The real window holds the component of a pane in a holder with a header (the island holder of the new UI), in the decorator of the pane.
    private val wrapped: Boolean = false,
) {
    private val decorators = LinkedHashMap<ContentManager, JPanel>()
    private val watchers = mutableListOf<ContentManagerListener>()

    /** The content manager of the tool window, the one that its component belongs to. */
    val top: ContentManagerImpl = newManager()

    /** The component of the whole tool window as it is in the window: the decorator of the top content manager. */
    val root: JPanel get() = decorators.getValue(top)

    /** The splits that were made, in order, with the manager that was split. */
    val splits = mutableListOf<Pair<ContentManager, Boolean>>()

    private fun newManager(): ContentManagerImpl {
        val manager = ContentFactory.getInstance().createContentManager(false, project) as ContentManagerImpl
        Disposer.register(parent, manager)
        decorators[manager] =
            JPanel(BorderLayout()).also { decorator ->
                if (wrapped) {
                    val holder = JPanel(BorderLayout())
                    holder.add(JPanel(), BorderLayout.NORTH)
                    holder.add(manager.component, BorderLayout.CENTER)
                    decorator.add(JPanel().also { it.add(holder) }, BorderLayout.CENTER)
                } else {
                    decorator.add(manager.component, BorderLayout.CENTER)
                }
            }
        watchers.forEach { manager.addContentManagerListener(it) }
        return manager
    }

    /** Listens to the events of every content manager of the window, the ones that exist and the ones that a split makes. */
    fun watch(listener: ContentManagerListener) {
        watchers += listener
        decorators.keys.forEach { it.addContentManagerListener(listener) }
    }

    /** The content manager whose component is [component], or null. */
    fun managerOf(component: java.awt.Component?): ContentManager? = decorators.keys.firstOrNull { it.component === component }

    /** A content with a component of its own, added at the end of [manager]. */
    fun add(
        name: String,
        manager: ContentManager = top,
    ): Content {
        val content = ContentFactory.getInstance().createContent(JLabel(name), name, false)
        manager.addContent(content)
        return content
    }

    /** What the action Split and Move does: the pane of [content] is split, and [content] is alone in the new second pane. */
    fun splitOff(
        content: Content,
        vertical: Boolean,
    ) {
        val manager = content.manager as ContentManagerImpl
        splits += manager to vertical
        val first = newManager()
        val second = newManager()
        manager.addNestedManager(first)
        manager.addNestedManager(second)
        val selected = manager.selectedContent
        for (each in manager.contents.toList()) {
            move(each, manager, if (each === content) second else first)
        }
        first.setSelectedContent(selected?.takeIf { it !== content } ?: first.contents.first())
        second.setSelectedContent(content)
        val decorator = decorators.getValue(manager)
        decorator.removeAll()
        val splitter: Splitter = OnePixelSplitter(vertical)
        splitter.firstComponent = decorators.getValue(first)
        splitter.secondComponent = decorators.getValue(second)
        decorator.add(splitter, BorderLayout.CENTER)
    }

    /** The user drags the tab into another pane. */
    fun moveTo(
        content: Content,
        to: ContentManager,
    ) {
        if (content.manager !== to) move(content, content.manager!!, to)
    }

    private fun move(
        content: Content,
        from: ContentManager,
        to: ContentManager,
    ) {
        content.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        try {
            from.removeContent(content, false)
            to.addContent(content)
        } finally {
            content.putUserData(Content.TEMPORARY_REMOVED_KEY, null)
        }
    }

    /** The splitter that holds the decorators of the panes of [a] and of [b] on its two sides, the innermost one. */
    fun splitterOf(
        a: Content,
        b: Content,
    ): Splitter {
        var found: Splitter? = null
        var component: java.awt.Component? = a.manager!!.component.parent
        while (component != null && found == null) {
            if (component is Splitter && javax.swing.SwingUtilities.isDescendingFrom(b.manager!!.component, component)) found = component
            component = component.parent
        }
        return checkNotNull(found)
    }
}
