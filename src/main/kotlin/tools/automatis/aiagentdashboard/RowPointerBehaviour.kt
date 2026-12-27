package tools.automatis.aiagentdashboard

import com.intellij.ide.DataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.CustomizedDataContext
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DataSnapshotProvider
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.Disposer
import com.intellij.ui.ClickListener
import com.intellij.ui.PopupHandler
import tools.automatis.aiagentdashboard.actions.ProjectMenuTiming
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import java.awt.Component
import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JPopupMenu
import javax.swing.MenuSelectionManager
import javax.swing.SwingUtilities
import kotlin.math.abs

/** The part of a row that a click can be on. */
internal enum class RowPart {
    /** The row itself: its icon, its text, and what is left of it. */
    BODY,

    /** The arrow or the handle at which a row of a project is collapsed and expanded. */
    ARROW,

    /** The "more" button of the row of a project, which opens its menu. */
    MORE,

    /** The eye at the right end of the header row of a hidden project that the user visits: a click on it unhides the project for good. */
    EYE,
}

/**
 * What a press or a release is on: a part of a row, and the row, which is identified by the id of a project, by a
 * [TerminalTarget] for a terminal, or is [QueueGroup] for the header of the Queue. It is the same for the same row and part wherever the row stands and
 * whatever it shows, in particular whether its arrow is open or closed. The terminal row has only a body.
 */
internal data class PressedRow(
    val part: RowPart,
    val row: Any,
)

/**
 * What the pointer does on the rows of [component], a click on a terminal row
 * switches to the terminal, a click on a project row switches to the first terminal of the project, a click on the header of the Queue switches to the top row of the Queue, and the context menu
 * of a row acts on the row under the pointer.
 *
 * Every click with the left button and no modifier key on a terminal row calls [navigateToTerminal], also each click of
 * a double click, because the press of the second click gives the focus back to the component. A click on the row of a
 * project that is not hidden does the same for the terminal that [RowPresentation.clickTarget] gives (the one that asks, else that failed, else that finished, the longest wait first, else the first terminal
 * that the project lists, or the first terminal it has when the mode lists none), and calls [navigateToProject] for a project without a terminal. A click on the arrow of a
 * project row, on another row, a click with a modifier key, with another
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
 * @param queueRowAt whether the point of [component] is on a terminal row of the Queue block
 * @param navigateFromQueue what a click on such a row does in place of [navigateToTerminal]: it switches to the terminal too
 * @param onArrowClick called for every click that counts as above and is on the arrow of a row, with the row, which is the id of a
 * project or [QueueGroup]
 * @param moreAnchorAt where the menu of a project opens when the "more" button at a point of [component] is clicked, which is under the
 * button, or null when no button is there
 * @param firstQueueRow the terminal of the top row of the Queue, or null while the Queue lists none: a click on the header of the Queue switches to it as a click on that row
 *   does, see [navigateFromQueue], and does nothing when it is null
 * @param onEyeClick called for a click on the eye of the header row of a visited hidden project, with the id of the project
 * @param projectMenuOpened called before the menu of a project opens, by the button and by the right button, so that the project can get
 * ready for it
 * @param terminalMenuOpened called before the menu of a terminal opens, for the same purpose: the menu of a terminal that waits at its prompt
 * lists the sessions of its project as the menu of the project does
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
    private val queueRowAt: (x: Int, y: Int) -> Boolean = { _, _ -> false },
    private val navigateFromQueue: (projectId: String, terminalId: String) -> Unit = navigateToTerminal,
    private val moreAnchorAt: (x: Int, y: Int) -> Point? = { _, _ -> null },
    private val projectMenuOpened: (ProjectEntry) -> Unit = {},
    private val terminalMenuOpened: (TerminalTarget) -> Unit = {},
    private val onEyeClick: (projectId: String) -> Unit = {},
    private val firstQueueRow: () -> TerminalTarget? = { null },
) {
    /**
     * Opens the popup menu whose data is [dataContext], made when the menu needs it, at ([x], [y]) of [component]. The menu is the one of the context menu of the rows,
     * [AiAgentDashboard.TreePopup]; the tests replace this to see what is opened and where.
     */
    internal var popupOpener: (dataContext: () -> DataContext, x: Int, y: Int) -> Unit = { dataContext, x, y ->
        val manager = ActionManager.getInstance()
        val menu =
            manager.createActionPopupMenu(
                ActionPlaces.POPUP,
                manager.getAction("AiAgentDashboard.TreePopup") as ActionGroup,
            )
        menu.setDataContext(dataContext)
        shownPopup = menu.component
        menu.component.show(component, x, y)
    }

    // The popup that the default opener made last.
    private var shownPopup: JPopupMenu? = null

    /**
     * The menu that [popupOpener] opened last, or null when it opened none; the tests replace this together with the opener. It is open while
     * it shows, and the user selected an item of it when the selected path of the menus names one, see [PopupSelection].
     */
    internal var openMenu: () -> OpenMenu? = {
        shownPopup?.let { popup ->
            OpenMenu(
                isOpen = { popup.isShowing },
                selectionMade = { PopupSelection.madeBeyondLoading(popup, MenuSelectionManager.defaultManager().selectedPath) },
                close = {
                    MenuSelectionManager.defaultManager().clearSelectedPath()
                    popup.isVisible = false
                },
            )
        }
    }

    /**
     * Calls its second argument, on any thread and once, when the first look at the sessions of the project ends, at once when it has ended.
     * The model's by default; the tests replace it to end the look themselves.
     */
    internal var afterSessionsLooked: (projectId: String, then: () -> Unit) -> Unit = { _, _ -> }

    /** Whether the panel shows, which it does not in a window that is closed or a tool window that is hidden. */
    internal var isPanelShowing: () -> Boolean = { component.isShowing }

    // The number of the menu of a project that was opened last by a click: an end of a look reopens the menu of its own click only.
    private var menuGeneration = 0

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
                        // A click on a row of the Queue also tells where the terminal stands among its project, see [navigateFromQueue].
                        if (queueRowAt(event.x, event.y)) {
                            navigateFromQueue(row.projectId, row.terminalId)
                        } else {
                            navigateToTerminal(row.projectId, row.terminalId)
                        }
                    } else if (released.part == RowPart.MORE) {
                        // The button opens the menu that the right button opens, under the button.
                        val project = projectAt(event.x, event.y)
                        val anchor = moreAnchorAt(event.x, event.y)
                        if (project != null && anchor != null) showProjectMenu(project, anchor.x, anchor.y)
                    } else if (released.part == RowPart.EYE) {
                        // The eye of a visited hidden project: the project is shown for good, which ends the visit.
                        (row as? String)?.let(onEyeClick)
                    } else if (row === QueueGroup) {
                        // The header of the Queue switches to the terminal of its top row, as a click on the row does; an empty Queue does nothing. A drag of the header is no click.
                        firstQueueRow()?.let { navigateFromQueue(it.projectId, it.terminalId) }
                    } else if (released.part == RowPart.BODY) {
                        projectAt(event.x, event.y)?.let { project ->
                            val first = RowPresentation.clickTarget(project, focusMode(), focused())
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
                    val project = projectAt(x, y)
                    if (project != null) return showProjectMenu(project, x, y)
                    val terminal = terminalAt(x, y) ?: return
                    showTerminalMenu(terminal, x, y)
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

    private fun showProjectMenu(
        project: ProjectEntry,
        x: Int,
        y: Int,
    ) {
        val clicked = System.nanoTime()
        ProjectMenuTiming.clicked()
        projectMenuOpened(project)
        val prepared = System.nanoTime() - clicked
        val generation = ++menuGeneration
        val state = ProjectMenuState()
        popupOpener({ popupDataContextOf(project, state) }, x, y)
        ProjectMenuTiming.shown(prepared, System.nanoTime() - clicked)
        // The menu says that the sessions are loading: it is opened again when they are there, because the items of an open menu cannot change.
        if (state.loadingShown) {
            afterSessionsLooked(project.id) { reopenWhenLooked(x, y, generation) { popupDataContextOf(project, ProjectMenuState()) } }
        }
    }

    // The menu of a terminal lists the sessions of its project when the terminal waits at its prompt, so it is prepared and opened again like the
    // menu of a project.
    private fun showTerminalMenu(
        terminal: TerminalTarget,
        x: Int,
        y: Int,
    ) {
        terminalMenuOpened(terminal)
        val generation = ++menuGeneration
        val state = ProjectMenuState()
        popupOpener({ popupDataContextOf(terminal, state) }, x, y)
        if (state.loadingShown) {
            afterSessionsLooked(
                terminal.projectId,
            ) { reopenWhenLooked(x, y, generation) { popupDataContextOf(terminal, ProjectMenuState()) } }
        }
    }

    // The first look ended, on any thread. The menu is closed and opened again at its point when nothing has happened to it: it is still
    // the menu of the last click, it is open, the panel shows, and the user selected no item of it (an item that moves under a pointer that
    // aims at it is clicked by mistake). It is not a click: no timing of a click, and it is not reopened once more.
    private fun reopenWhenLooked(
        x: Int,
        y: Int,
        generation: Int,
        dataContext: () -> DataContext,
    ) {
        ApplicationManager.getApplication().invokeLater({
            if (generation != menuGeneration || !isPanelShowing()) return@invokeLater
            val menu = openMenu() ?: return@invokeLater
            if (!menu.isOpen() || menu.selectionMade()) return@invokeLater
            menu.close()
            popupOpener(dataContext, x, y)
        }, ModalityState.any())
    }

    /**
     * The data context of the popup of a project row: the data of the component, [AiAgentDashboardPanel.TARGET_PROJECT], and the [state] of
     * the opening when there is one. The project of the row, when it is open in some window, is also the project of the context
     * ([CommonDataKeys.PROJECT]), where the menu "Change Project Color" of the IDE reads the project that it changes: the project of the row, which is not
     * the project of the window for a row of another project. None of the other actions of the menu reads the project of the context.
     */
    fun popupDataContextOf(
        target: ProjectEntry,
        state: ProjectMenuState? = null,
    ): DataContext =
        CustomizedDataContext.withSnapshot(
            DataManager.getInstance().getDataContext(component),
            DataSnapshotProvider { sink ->
                sink[AiAgentDashboardPanel.TARGET_PROJECT] = target
                openProjectOf(target)?.let { sink[CommonDataKeys.PROJECT] = it }
                state?.let { sink[AiAgentDashboardPanel.PROJECT_MENU_STATE] = it }
            },
        )

    // The open project of the row, or null when no window has it open.
    private fun openProjectOf(target: ProjectEntry) =
        ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed && AiAgentDashboardModel.idOf(it) == target.id }

    /**
     * The data context of the popup of a terminal row: the data of the component, [AiAgentDashboardPanel.TARGET_TERMINAL], and the [state] of
     * the opening when there is one.
     */
    fun popupDataContextOf(
        target: TerminalTarget,
        state: ProjectMenuState? = null,
    ): DataContext =
        CustomizedDataContext.withSnapshot(
            DataManager.getInstance().getDataContext(component),
            DataSnapshotProvider { sink ->
                sink[AiAgentDashboardPanel.TARGET_TERMINAL] = target
                state?.let { sink[AiAgentDashboardPanel.PROJECT_MENU_STATE] = it }
            },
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
