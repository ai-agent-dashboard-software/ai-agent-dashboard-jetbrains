package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.util.registry.RegistryValue
import com.intellij.openapi.util.registry.RegistryValueListener
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.impl.content.ToolWindowContentUi
import com.intellij.ui.content.Content
import java.awt.Color
import java.beans.PropertyChangeListener

/**
 * The tab of a [Content] of the Terminal tool window. Two of them for the same content are equal, so a tab that moves to another pane, which
 * keeps its content, stays the same tab.
 *
 * The label of the tab shows the icon of its content only when the user data [ToolWindow.SHOW_CONTENT_ICON] says so, and fades it to half on a
 * tab that is not selected unless [ToolWindowContentUi.NOT_SELECTED_TAB_ICON_TRANSPARENT] says no. The label reads them again when a property of the content
 * changes, and a change of the user data is no such change, so they are set before the icon. When they change and the icon stays, the icon is taken
 * away and set again, which is the change that the label needs.
 */
internal class ContentTab(
    private val project: Project,
    private val content: Content,
) : TerminalTab {
    override val isSelected: Boolean get() = content.isSelected

    // A disposed parent takes no child, and that is the question here: the child is a plain one of the platform, and it is gone again at once.
    override val isGone: Boolean
        get() {
            if (project.isDisposed) return true
            val probe = Disposer.newDisposable("ContentTab")
            val alive = Disposer.tryRegister(content, probe)
            Disposer.dispose(probe)
            return !alive
        }

    override var look: TabLook
        get() =
            TabLook(
                content.icon,
                content.getUserData(ToolWindow.SHOW_CONTENT_ICON),
                content.getUserData(ToolWindowContentUi.NOT_SELECTED_TAB_ICON_TRANSPARENT),
            )
        set(value) {
            val before = look
            if (value == before) return
            content.putUserData(ToolWindow.SHOW_CONTENT_ICON, value.shown)
            content.putUserData(ToolWindowContentUi.NOT_SELECTED_TAB_ICON_TRANSPARENT, value.faded)
            // An icon that is equal to the one that is there is no change of the property, so no label would read the user data again. No icon after
            // no icon is reported as a change.
            if (value.icon != null && value.icon == before.icon) content.icon = null
            content.icon = value.icon
        }

    override var colour: Color?
        get() = content.tabColor
        set(value) {
            content.tabColor = value
        }

    override fun onIconChanged(listener: () -> Unit): AutoCloseable {
        val onProperty = PropertyChangeListener { if (it.propertyName == Content.PROP_ICON) listener() }
        content.addPropertyChangeListener(onProperty)
        return AutoCloseable { content.removePropertyChangeListener(onProperty) }
    }

    override fun equals(other: Any?): Boolean = other is ContentTab && other.content === content

    override fun hashCode(): Int = System.identityHashCode(content)

    companion object {
        // Enables the action "Open in Editor Tab" of the platform. It is off by default.
        private const val OPEN_IN_EDITOR_KEY = "toolwindow.open.tab.in.editor"
        private const val EDITOR_TAB_FOLLOWS_CONTENT = 263

        /**
         * Whether the IDE can copy the icon of a tab into an editor tab before anything tells the plugin, so that an icon of the plugin would
         * stay there after the plugin is unloaded: with the action "Open in Editor Tab" of 2026.1 and 2026.2. The editor tab of a later
         * IDE follows the content.
         *
         * @param baseline the release of the platform, 261 for 2026.1
         * @param opensInEditor whether the action is on; a key that is missing is off
         */
        fun iconCanBeCopied(
            baseline: Int = currentBaseline(),
            opensInEditor: () -> Boolean = { Registry.`is`(OPEN_IN_EDITOR_KEY, false) },
        ): Boolean = baseline < EDITOR_TAB_FOLLOWS_CONTENT && opensInEditor()

        /**
         * Calls [listener] when [iconCanBeCopied] changed, in the event in which the action "Open in Editor Tab" is turned on or off, until the end
         * of [parent]. It never changes in an IDE whose editor tab follows the content.
         */
        fun onIconCanBeCopiedChanged(
            parent: Disposable,
            baseline: Int = currentBaseline(),
            listener: () -> Unit,
        ) {
            if (baseline >= EDITOR_TAB_FOLLOWS_CONTENT) return
            val onKey =
                object : RegistryValueListener {
                    override fun afterValueChanged(value: RegistryValue) = listener()
                }
            Registry.get(OPEN_IN_EDITOR_KEY).addListener(onKey, parent)
        }

        private fun currentBaseline() = ApplicationInfo.getInstance().build.baselineVersion
    }
}
