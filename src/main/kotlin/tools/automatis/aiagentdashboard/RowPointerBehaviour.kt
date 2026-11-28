package tools.automatis.aiagentdashboard

import com.intellij.ide.DataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.CustomizedDataContext
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.actionSystem.DataSnapshotProvider
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ClickListener
import com.intellij.ui.PopupHandler
import tools.automatis.aiagentdashboard.model.ProjectEntry
import java.awt.Component
import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.SwingUtilities
import kotlin.math.abs

/** The part of a row that a click can be on. */
internal enum class RowPart {
    /** The row itself: its icon, its text, and what is left of it. */
    BODY,

    /** The arrow or the handle at which a row of a project or the Hidden group is collapsed and expanded. */
    ARROW,
}

/**
 * What a press or a release is on: a part of a row, and the row, which is identified by the id of a project, by a
 * [TerminalTarget] for a terminal, or is [HiddenGroup]. It is the same for the same row and part wherever the row stands and
 * whatever it shows, in particular whether its arrow is open or closed. The terminal row has only a body.
 */
internal data class PressedRow(
    val part: RowPart,
    val row: Any,
)

/**
 * What the pointer does on the rows of [component], a click on a terminal row
 * switches to the terminal, a click on a project row switches to the first terminal of the project, and the context menu
 * of a row acts on the row under the pointer.
 *
 * Every click with the left button and no modifier key on a terminal row calls [navigateToTerminal], also each click of
 * a double click, because the press of the second click gives the focus back to the component. A click on the row of a
 * project that is not hidden does the same for the first terminal that the project lists, or for the first terminal it has
 * when the mode lists none, and calls [navigateToProject] for a project without a terminal. A click on the arrow of a
 * project row, on a hidden project, on the Hidden group or on another row, a click with a modifier key, with another
 * button or after a drag does not switch. The context menu of a project row has the data
 * [AiAgentDashboardPanel.TARGET_PROJECT], the one of a terminal row [AiAgentDashboardPanel.TARGET_TERMINAL]; where
 * no row has an action there is no menu.
 *
 * A click acts on what the press was on: the behaviour remembers the identity of what is under the press, see [PressedRow], and a
 * release that finds something else under the pointer, or nothing, does nothing, and so does
 * a release without a press. The rows change between press and release when a terminal closes or stops being listed, or when an
 * arrow goes or comes, and what comes to the place of the pressed thing is not what the user clicked on. The identity is the one
 * of the row and of its part, not its place, so a row that moves between press and release is still the same row, and the arrow
 * of a row is another thing than its body, whether the row is expanded or collapsed, so fast clicks on an arrow all act.
 *
 * The listeners are removed when [parentDisposable] is disposed.
 *
 * @param rowAt what is at a point of [component], or null when no row is there
 * @param projectAt the project of the row at a point of [component], or null when the row is not a project row
 * @param terminalAt the terminal of the row at a point of [component], or null when the row is not a terminal row
 * @param focusMode whether the panel is in Focus Mode, which lists only some of the terminals
 * @param focused the terminal that Focus Mode lists for the keyboard focus, or null, see [AiAgentDashboardModel.listedForFocus]
 * @param onArrowClick called for every click that counts as above and is on the arrow of a row, with the row, which is the id of a
 * project or [HiddenGroup]
 */
internal class RowPointerBehaviour(
    private val component: JComponent,
    parentDisposable: Disposable,
    private val rowAt: (x: Int, y: Int) -> PressedRow?,
    private val projectAt: (x: Int, y: Int) -> ProjectEntry?,
    private val terminalAt: (x: Int, y: Int) -> TerminalTarget?,
    private val focusMode: () -> Boolean,
    private val focused: () -> TerminalTarget?,
    private val navigateToTerminal: (projectId: String, terminalId: String) -> Unit,
    private val navigateToProject: (projectId: String) -> Unit,
    private val onArrowClick: ((row: Any) -> Unit)? = null,
) {
    // The platform's click listener reports a click when the release is close to the press, whatever the pointer did in
    // between, so the gesture listener remembers whether the pointer went farther than the click tolerance since the
    // press, and a drag that returns to its start is not a click.
    private var pressPoint = Point()
    private var pointerMovedAway = false

    // What is under the press, null for nothing or for no press.
    private var pressedRow: PressedRow? = null

    val gestureListener =
        object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) {
                pressPoint = event.point
                pointerMovedAway = false
                // A press that cannot start a click is not looked up, as the release is not.
                pressedRow = if (isPlain(event)) rowAt(event.x, event.y) else null
            }

            override fun mouseDragged(event: MouseEvent) {
                if (abs(event.x - pressPoint.x) >= CLICK_TOLERANCE || abs(event.y - pressPoint.y) >= CLICK_TOLERANCE) {
                    pointerMovedAway = true
                }
            }
        }

    // The platform's click listener reports a click only when the press and the release are close together, so a drag
    // does not switch. It does not look at the button or the modifier keys. It does not consume the event.
    // Every click navigates, whatever its count: the press of the second click of a double click gives the focus back to
    // the component, and navigating is repeatable.
    val clickListener =
        object : ClickListener() {
            override fun onClick(
                event: MouseEvent,
                clickCount: Int,
            ): Boolean {
                val pressed = pressedRow
                pressedRow = null
                if (pressed != null && !pointerMovedAway && isPlain(event)) {
                    // What is under the release is looked up once: it must be what was pressed, and it is what the click acts on.
                    val released = rowAt(event.x, event.y)
                    if (released == null || released != pressed) return false
                    val row = released.row
                    if (row is TerminalTarget) {
                        navigateToTerminal(row.projectId, row.terminalId)
                    } else if (released.part == RowPart.BODY) {
                        projectAt(event.x, event.y)?.takeUnless { it.hidden }?.let { project ->
                            // Without Focus Mode every terminal is listed, and the first one is the target: no scan for the listed one.
                            val first =
                                if (focusMode()) {
                                    val focus = focused()
                                    project.terminals.firstOrNull { RowPresentation.isListed(project.id, it, focus) }
                                } else {
                                    null
                                } ?: project.terminals.firstOrNull()
                            if (first != null) navigateToTerminal(project.id, first.id) else navigateToProject(project.id)
                        }
                    } else {
                        onArrowClick?.invoke(row)
                    }
                }
                return false
            }
        }

    init {
        component.addMouseListener(
            object : PopupHandler() {
                override fun invokePopup(
                    comp: Component,
                    x: Int,
                    y: Int,
                ) {
                    val dataContext: () -> DataContext =
                        projectAt(x, y)?.let { target -> { popupDataContextOf(target) } }
                            ?: terminalAt(x, y)?.let { target -> { popupDataContextOf(target) } }
                            ?: return
                    val manager = ActionManager.getInstance()
                    val menu =
                        manager.createActionPopupMenu(
                            ActionPlaces.POPUP,
                            manager.getAction("AiAgentDashboard.TreePopup") as ActionGroup,
                        )
                    menu.setDataContext(dataContext)
                    menu.component.show(comp, x, y)
                }
            },
        )
        clickListener.installOn(component)
        component.addMouseListener(gestureListener)
        component.addMouseMotionListener(gestureListener)
        Disposer.register(parentDisposable) {
            clickListener.uninstall(component)
            component.removeMouseListener(gestureListener)
            component.removeMouseMotionListener(gestureListener)
        }
    }

    /** The data context of the popup of a project row: the data of the component and [AiAgentDashboardPanel.TARGET_PROJECT]. */
    fun popupDataContextOf(target: ProjectEntry): DataContext = dataContextWith(AiAgentDashboardPanel.TARGET_PROJECT, target)

    /** The data context of the popup of a terminal row: the data of the component and [AiAgentDashboardPanel.TARGET_TERMINAL]. */
    fun popupDataContextOf(target: TerminalTarget): DataContext = dataContextWith(AiAgentDashboardPanel.TARGET_TERMINAL, target)

    private fun <T : Any> dataContextWith(
        key: DataKey<T>,
        target: T,
    ): DataContext =
        CustomizedDataContext.withSnapshot(
            DataManager.getInstance().getDataContext(component),
            DataSnapshotProvider { sink -> sink[key] = target },
        )

    // A click is a press or a release with the left button and no modifier key.
    private fun isPlain(event: MouseEvent): Boolean = event.modifiersEx and MODIFIER_KEYS == 0 && SwingUtilities.isLeftMouseButton(event)

    private companion object {
        // The click tolerance in pixels of com.intellij.ui.ClickListener, where it is the private constant EPS: a pointer
        // that moves this far or farther from the press point is not clicking.
        const val CLICK_TOLERANCE = 4

        const val MODIFIER_KEYS =
            InputEvent.SHIFT_DOWN_MASK or InputEvent.CTRL_DOWN_MASK or InputEvent.META_DOWN_MASK or InputEvent.ALT_DOWN_MASK
    }
}
