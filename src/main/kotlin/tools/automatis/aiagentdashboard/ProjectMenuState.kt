package tools.automatis.aiagentdashboard

import javax.swing.AbstractButton
import javax.swing.JPopupMenu
import javax.swing.MenuElement

/**
 * What one opening of the menu of a project tells the panel. The group of the sessions sets [loadingShown] when it puts the item that says
 * that the sessions are loading into the menu, which the panel reads when the platform has built the menu: such a menu is opened again when
 * the first look at the sessions ends, see [RowPointerBehaviour]. It is the data [AiAgentDashboardPanel.PROJECT_MENU_STATE] of that menu.
 */
internal class ProjectMenuState {
    /** Whether the menu has the item that says that the sessions are loading. */
    @Volatile
    var loadingShown: Boolean = false
}

/**
 * The popup menu that the panel opened last, as the panel needs it to decide about opening it again: whether it is open, whether the user
 * selected an item, and a way to close it.
 *
 * @property isOpen whether the menu is open now: shown, and not closed by the user
 * @property selectionMade whether the user selected an item of the menu other than the item that says that the sessions are loading
 * @property close closes the menu
 */
internal class OpenMenu(
    val isOpen: () -> Boolean,
    val selectionMade: () -> Boolean,
    val close: () -> Unit,
)

/** What the selection of the menus tells of the user's interest in the items of an open popup. */
internal object PopupSelection {
    /**
     * Whether [path], the selected path of the menus, selects an item of [popup] that is not the item that says that the sessions are loading,
     * which the pointer over it selects like any item. A path in another menu, or one that selects only the popup, selects no item of it.
     */
    fun madeBeyondLoading(
        popup: JPopupMenu,
        path: Array<MenuElement>,
    ): Boolean {
        if (path.size < 2 || path[0] !== popup) return false
        val selected = path.last() as? AbstractButton
        return selected == null || selected.text != AiAgentDashboardBundle.message("aiAgentDashboard.session.loading")
    }
}
