package tools.automatis.aiagentdashboard

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.platform.util.coroutines.childScope
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.paint.RectanglePainter
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.notification.RowFlashStyle
import tools.automatis.aiagentdashboard.notification.RowFlashes
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.Font
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Insets
import java.awt.LayoutManager
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyBoundsAdapter
import java.awt.event.HierarchyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.JViewport
import javax.swing.Scrollable
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The columns of the AI Agent Dashboard panel, its only layout: a [ProjectBlock] for each project that is not hidden, in the
 * order of [projects], and then, only when a project is hidden, the block of the Hidden group. The blocks stand in columns: a
 * narrow panel has one column, which is then a list of the projects, and a wide panel has several. The first row of a project block
 * is the project, and below it is one row for each terminal that is listed, in the order of [ProjectEntry.terminals]. The first
 * row of the Hidden block is the Hidden group, and below it is one row for each hidden project, in the order of [projects], without
 * terminals. The item of a row is a [ProjectEntry], a [TerminalEntry] or [HiddenGroup]. While there is no block, which is when no
 * project is open, the view shows the text `No open projects`.
 *
 * The state of the model decides what a block lists:
 * - a project that the user collapsed, and the Hidden group when the user did not expand it, is one row with an arrow, and
 *   a project shows the grey number of its terminals;
 * - with [AiAgentDashboardModel.focusMode] on, only the terminals that [RowPresentation.isListed] lists, which are those that the
 *   usual rule lists, see [TerminalEntry.listedByAgentState], and the terminal that the focus keeps listed, see
 *   [AiAgentDashboardModel.listedForFocus], are
 *   listed: every project block is its header row, with the name of the project and the summary of the terminals that are not listed
 *   (the icon of work while an agent of the project works, see [ProjectEntry.focusSummary]), and the rows of the listed terminals
 *   below it. The collapsed state of the projects is not used, so no project has an arrow or a number, and the header row keeps no
 *   room for an arrow: its name may use that room, and its summary icon stands where the arrow would stand, in the line of the
 *   marks of the terminal rows below it. The Hidden group is as without the mode.
 * The arrow of a header row, which is the platform's arrow of a tree at the right edge of the row, collapses and expands it in the model, so the columns
 * of every window show the same. Only a click on the arrow toggles; a click on the project row switches to its
 * first terminal, which [RowPointerBehaviour] does.
 *
 * The header row of a project that is collapsed and not hidden shows one icon between its text and its arrow: the most
 * important state among the terminals of the project, in the order Your Turn, Finished, Working, External Wait (the clock of
 * a background shell), see [summaryOf], and nothing when all of them are Idle or have no harness. An expanded project shows none, and a hidden project and the Hidden group
 * are silent. A gap of the icon-text gap of the row separates the text from the icon and the icon from the arrow. In Focus Mode the row has no arrow, and the icon stands in the place of the arrow. The row paints
 * the icon itself and takes its room out of the room of its text when it paints, so the name is cut with an ellipsis and the grey
 * number stays, and an icon that appears, changes or goes lays nothing out and changes no preferred size: the row is repainted.
 * The arrow, the click areas and the hover are unchanged, and a click on the icon is a click on the project row.
 *
 * The icon of work is animated by the platform, which asks the component that paints it, here the row, to paint it again after each
 * picture, and only while the row is shown. The rows are ordinary components, so nothing has to allow the animation, and only the
 * row that shows the icon is painted again.
 *
 * The number of the columns is the number of columns of the minimum width that fit in the width of the view; each block, in the
 * order of the projects, stands in the shortest column at that moment, below the block that stood there before, so the order of the
 * projects is never changed. The columns share the width of the view up to a maximum width, and the rest stays empty on the right.
 * A view narrower than two columns of the minimum width has one column, and the column takes all the width of the view. The view is
 * [Scrollable] and scrolls only vertically; a row whose text does not fit cuts the name with an ellipsis and keeps the grey text
 * after it, see [ColumnRow]. A terminal row that runs a harness shows its mark at its right edge, in the line of the arrows of the
 * header rows, see [ColumnRow.markLeft]. Thin lines separate the columns. The icon of a row below a project row, or below the
 * Hidden group row, stands under the first letter of the name of that row.
 *
 * No row is selected. The row under the pointer is highlighted, a click acts on the row, and the context menu is the one of the
 * rows, both through [RowPointerBehaviour]. The user drags the project row of a block to another place through
 * [RowDragAndDrop]. With several columns, while the pointer is inside a block, the place is before or after that block, and a line
 * at the left or the right edge of the block shows it; anywhere else in the view the place is after the last project. With one
 * column, the place is the nearest of the boundaries between the blocks by the vertical position of the pointer, and a horizontal
 * line between the blocks shows it, see [projectDropPositionAt]. A line is cut to
 * the visible rectangle of the view, and the line of a block that is out of it is a horizontal line along the edge of the
 * visible rectangle, at most half as high as it, see [visibleMarker]. The user drags a terminal row to
 * another place among the rows of the terminals of the same block, and a line across the block between two rows shows it. The
 * row of the terminal that [AiAgentDashboardModel.focusedTerminal]
 * names has the grey background of a selected row of a tree that has no focus, also under the pointer; a terminal that is not listed
 * marks no row. A change of the focused terminal repaints only the row that loses the mark and the row that gets it. The
 * view keeps the component of every block and row that stays, so an update that changes nothing repaints nothing, a block
 * that moves to another column keeps its rows, and the highlight of the pointer stays.
 *
 * A terminal row whose agent waits for the user shows the grey time of the wait at its right, before the mark, once the wait is a second
 * old, see [ColumnRow.waitText]. The text comes from [clock] when the row is painted, and one job of the view looks at the rows every
 * [WAIT_LOOK_MILLIS] milliseconds while the view is shown and repaints only a row whose text changed, see [refreshWaits]. The period is
 * shorter than a second, so no second of the first minute is skipped on the screen, whatever the phase of the job and the start of the
 * wait; a wait that begins while the job sleeps counts from its own start, which the text takes from the entry and not from the job.
 *
 * The view collects the flows on the EDT in coroutines that are cancelled when [parentDisposable] is disposed; the job of the times is one
 * of them.
 *
 * @param currentProjectId the id of the project of the window that shows the view; its name is bold
 * @param dashboardModel the model that keeps what is collapsed and whether Focus Mode is on
 * @param projects the projects to show
 * @param navigateToTerminal switches to the terminal with the given project id and terminal id
 * @param navigateToProject brings the window of the project with the given id to the front
 * @param moveProject puts the project with the first id before the project with the second id, or last when that is null
 * @param moveTerminal puts the terminal with the second id of the project with the first id before the terminal with the third
 *   id, or last when that is null
 * @param renaming the terminal that the user renames in this window, which Focus Mode lists too, see [RowPresentation.isListed]; the
 *   view is the [RenameSite] of that rename and holds its field in the row, see [ColumnRow.attachEditor]
 * @param clock the wall time in milliseconds, which the times of the waits are counted against
 * @param flashes the flashes of the rows, which the notifier starts, see [showFlashes]
 */
internal class AiAgentDashboardColumns(
    private val currentProjectId: String,
    private val dashboardModel: AiAgentDashboardModel,
    private val projects: StateFlow<List<ProjectEntry>>,
    navigateToTerminal: (projectId: String, terminalId: String) -> Unit,
    navigateToProject: (projectId: String) -> Unit,
    moveProject: (id: String, beforeId: String?) -> Unit,
    moveTerminal: (projectId: String, terminalId: String, beforeId: String?) -> Unit,
    parentDisposable: Disposable,
    private val renaming: StateFlow<TerminalTarget?> = MutableStateFlow(null),
    private val clock: () -> Long = System::currentTimeMillis,
    private val flashes: RowFlashes = dashboardModel.flashes,
) : JBPanelWithEmptyText(ColumnsLayout()),
    Scrollable,
    RenameSite {
    // What the view shows now, so that a change of a flow that changes nothing for the view is ignored.
    private data class Inputs(
        val entries: List<ProjectEntry>,
        val collapsed: Set<String>,
        val hiddenGroupExpanded: Boolean,
        val focusMode: Boolean,
        // The terminal that the focus keeps listed while Focus Mode is on, and null otherwise, so that without the
        // mode a focus move does not change what the view shows.
        val focused: TerminalTarget?,
        // The terminal that is renamed while Focus Mode is on, which lists it, and null otherwise, for the same reason.
        val renaming: TerminalTarget?,
    )

    // The scope of the view: it ends with the lifetime of the view and holds the collections of the flows, the job of the times of the waits and
    // the job of a flash.
    private val scope = service<AiAgentDashboardCoroutineScope>().scope.childScope("AiAgentDashboardColumns", Dispatchers.EDT)
    private var flashJob: Job? = null
    private var flashedRows: List<ColumnRow> = emptyList()

    private var shown: Inputs? = null
    private var visibleEntries: List<ProjectEntry> = emptyList()
    private var hiddenEntries: List<ProjectEntry> = emptyList()

    // Whether the pointer was over the visible part of the view, not over a row, the last time that it was looked for. No
    // position is kept: it only tells the layout, which runs often, whether it is worth asking the screen where the pointer
    // is now. A stale true costs one query, whose answer clears the highlight. The events that come from outside the view,
    // which can bring the pointer back over it, do not look at it.
    private var pointerInside = false
    private var hoveredRow: ColumnRow? = null

    /**
     * Where the pointer is now, in the coordinates of the view, or null when it is not over the view or one of its rows: the
     * view is not shown, or another window covers the place. The tests replace it, because `getMousePosition` throws in a
     * headless test, where there is no pointer.
     */
    internal var pointerLocation: () -> Point? = { getMousePosition(true) }

    // projectAt is null over the arrow of a row, so a click on the arrow finds no project to switch to, and only toggles.
    internal val pointer =
        RowPointerBehaviour(
            this,
            parentDisposable,
            ::pressedRowAt,
            ::projectAt,
            ::terminalAt,
            dashboardModel.focusMode::value,
            dashboardModel.listedForFocus::value,
            navigateToTerminal,
            navigateToProject,
            onArrowClick = ::toggleArrow,
            moreAnchorAt = ::moreAnchorAt,
            projectMenuOpened = { project -> dashboardModel.refreshSessionHistory(project.id) },
            terminalMenuOpened = { terminal -> dashboardModel.refreshSessionHistory(terminal.projectId) },
        ).apply {
            afterSessionsLooked = { projectId, then -> dashboardModel.afterSessionsLooked(projectId, then) }
        }

    /** Drag and drop of the project rows and the terminal rows of the blocks. */
    internal val dragAndDrop =
        RowDragAndDrop(
            this,
            parentDisposable,
            ::projectAt,
            ::terminalAt,
            ::projectDropPositionAt,
            ::terminalDropPositionAt,
            moveProject,
            moveTerminal,
        ) { hover(null) }

    // The highlight follows the pointer over the rows and leaves with it.
    internal val hoverListener =
        object : MouseAdapter() {
            override fun mouseMoved(event: MouseEvent) = hoverAt(event.point)

            override fun mouseEntered(event: MouseEvent) = hoverAt(event.point)

            // A drag goes on being reported to the view after the pointer left it.
            override fun mouseDragged(event: MouseEvent) = hoverAt(event.point)

            override fun mouseExited(event: MouseEvent) = hoverAt(null)
        }

    // Scrolling moves the view under a pointer that does not move, and moving or resizing the viewport or its window moves
    // or cuts the view under it, and no mouse event tells it.
    private val viewMovedListener =
        object : ComponentAdapter() {
            override fun componentMoved(event: ComponentEvent) = followPointer()
        }
    private val ancestorBoundsListener =
        object : HierarchyBoundsAdapter() {
            override fun ancestorMoved(event: HierarchyEvent) = followPointer()

            override fun ancestorResized(event: HierarchyEvent) = followPointer()
        }

    /** The blocks, in the order of the projects. */
    internal val blocks: List<ProjectBlock> get() = components.map { it as ProjectBlock }

    /**
     * The scale of the screen that the view is on, which sizes the marks of all its rows: one value for the view, taken from the platform
     * for this component when the view is shown and when the window that holds it moves to a screen with another scale (the component
     * reports that as a change of its `graphicsConfiguration`), and given to every row, which measures itself again. A row that is made
     * gets the value of the view. Until the view is shown it is the scale of the default screen.
     */
    internal var screenScale: Float = JBUIScale.sysScale()
        set(value) {
            if (field == value) return
            field = value
            for (block in components) for (row in (block as ProjectBlock).components) (row as ColumnRow).markScale = value
        }

    override fun addNotify() {
        super.addNotify()
        screenScale = JBUIScale.sysScale(this)
    }

    init {
        background = JBUI.CurrentTheme.Tree.BACKGROUND
        foreground = JBUI.CurrentTheme.Tree.FOREGROUND
        border = JBUI.Borders.empty(TOP_PADDING, 0, BOTTOM_PADDING, 0)
        // The tooltip of a row is found by the position of the pointer.
        val toolTips = ToolTipTracking(this)
        addMouseListener(hoverListener)
        addMouseMotionListener(hoverListener)
        addComponentListener(viewMovedListener)
        addHierarchyBoundsListener(ancestorBoundsListener)
        // The view is the source of the change, so the listener needs no removal.
        addPropertyChangeListener("graphicsConfiguration") { screenScale = JBUIScale.sysScale(this) }
        Disposer.register(parentDisposable) {
            toolTips.release()
            removeMouseListener(hoverListener)
            removeMouseMotionListener(hoverListener)
            removeComponentListener(viewMovedListener)
            removeHierarchyBoundsListener(ancestorBoundsListener)
        }
        // The tool window gives the focus to the view when it is activated. The view has no keyboard navigation.
        isFocusable = true
        // The view takes no text input. With input methods on, the platform of macOS can keep a focused view as its client of
        // input after a temporary loss of the focus, which would keep the view, and the plugin with it, in memory after an unload.
        enableInputMethods(false)
        emptyText.text = AiAgentDashboardBundle.message("aiAgentDashboard.empty")
        Disposer.register(parentDisposable) { scope.cancel() }
        // The notifier ends its flashes when it is disposed, which can be on another thread at the end of the IDE: the view is touched on the EDT only.
        flashes.onChanged(parentDisposable) {
            if (SwingUtilities.isEventDispatchThread()) syncFlashes() else SwingUtilities.invokeLater(::syncFlashes)
        }
        // Started undispatched, so a view created on the EDT shows the current list at once.
        val flows: List<StateFlow<Any?>> =
            listOf(
                projects,
                dashboardModel.collapsedProjects,
                dashboardModel.hiddenGroupExpanded,
                dashboardModel.focusMode,
                dashboardModel.listedForFocus,
                renaming,
            )
        for (flow in flows) scope.launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { refresh() } }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { dashboardModel.focusedTerminal.collect { markFocusedRow() } }
        // The times of the waits grow with the clock, and nothing else tells the rows. The job ends with the view.
        scope.launch {
            while (isActive) {
                delay(WAIT_LOOK_MILLIS)
                if (isShowing) refreshWaits()
            }
        }
    }

    /** Whether the job of the flashes runs: it exists only while some flash plays. */
    internal val flashTicking: Boolean get() = flashJob?.isActive == true

    // Shows the flashes now, and starts the job that shows them until none plays. Nothing runs while no flash plays.
    private fun syncFlashes() {
        val playing = showFlashes()
        if (!playing || flashTicking) return
        flashJob =
            scope.launch {
                while (isActive) {
                    delay(RowFlashStyle.FRAME_MILLIS)
                    if (!showFlashes()) break
                }
            }
    }

    /**
     * Gives every row the flash that it has now and repaints the rows whose flash changed, and only those: a flash paints and lays
     * nothing out. The row of a terminal that is listed flashes; the row of a terminal that is not listed (a collapsed project, or Focus
     * Mode that does not list it) is not there, and the row of its project flashes in its place. Two flashes of one row show the stronger one.
     * Returns whether some flash plays, which is when it has to be called again.
     */
    internal fun showFlashes(): Boolean {
        val levels = flashes.levels()
        val bright = JBColor.isBright()
        val now = HashMap<ColumnRow, Color>(levels.size * 2)
        for (level in levels) {
            val row = rowToFlash(level.target) ?: continue
            val colour = StateColours.of(level.state) ?: continue
            val alpha = RowFlashStyle.alpha(level.strength, bright)
            if (alpha <= (now[row]?.alpha ?: 0)) continue
            now[row] = Color(colour.red, colour.green, colour.blue, alpha)
        }
        for (row in flashedRows) if (row !in now) row.flash = null
        for ((row, colour) in now) row.flash = colour
        flashedRows = now.keys.toList()
        return levels.isNotEmpty()
    }

    private fun rowToFlash(target: TerminalTarget): ColumnRow? {
        val block = components.firstOrNull { it is ProjectBlock && it.key == target.projectId } as ProjectBlock? ?: return null
        return block.rows.firstOrNull { it.key == target.terminalId } ?: block.header
    }

    /** Looks at the time of the wait of every terminal row and repaints the rows whose text changed. The job of the view calls it. */
    internal fun refreshWaits() {
        for (block in components) for (row in (block as ProjectBlock).components) (row as ColumnRow).refreshWait()
    }

    /** The row at the point ([x], [y]) of the view, or null when no row is there. */
    internal fun rowAt(
        x: Int,
        y: Int,
    ): ColumnRow? = SwingUtilities.getDeepestComponentAt(this, x, y) as? ColumnRow

    override fun attach(
        target: TerminalTarget,
        field: JTextField,
    ): Boolean {
        val row = blocks.firstNotNullOfOrNull { block -> block.rows.firstOrNull { terminalOf(it) == target } } ?: return false
        row.attachEditor(field)
        return true
    }

    override fun detach(field: JTextField) {
        (field.parent as? ColumnRow)?.detachEditor(field)
    }

    /**
     * The project of the row at the point ([x], [y]), or null when no row is there, when the row is a terminal or the Hidden
     * group, or when the point is on the arrow of the row, which has no menu. It is the project that the context menu acts
     * on.
     */
    fun projectAt(
        x: Int,
        y: Int,
    ): ProjectEntry? {
        val row = rowAt(x, y) ?: return null
        return (row.item as? ProjectEntry)?.takeUnless { row.arrowContains(SwingUtilities.convertPoint(this, x, y, row).x) }
    }

    /**
     * The terminal of the row at the point ([x], [y]), or null when no row is there or when the row is a project or the
     * Hidden group. It is the terminal that a click and the context menu act on.
     */
    fun terminalAt(
        x: Int,
        y: Int,
    ): TerminalTarget? = rowAt(x, y)?.let(::terminalOf)

    /** The terminal of the row, or null when the row is a project or the Hidden group. */
    private fun terminalOf(row: ColumnRow): TerminalTarget? {
        val terminal = row.item as? TerminalEntry ?: return null
        // Only a project block has terminal rows, so the first row of the block of a terminal is a project row.
        return TerminalTarget(((row.parent as ProjectBlock).header.item as ProjectEntry).id, terminal.id)
    }

    /**
     * What is at the point ([x], [y]), or null when no row is there: the row, identified by the id of a project, a
     * [TerminalTarget] for a terminal or [HiddenGroup], and its part, the arrow of a header row, where it shows one, or the
     * body. The arrow is the same thing whether it is open or closed. A press and a release are the same thing when the row and
     * the part are the same, wherever the row has moved to in between, so a row that loses its arrow between them is not the row
     * that was pressed. A project row has no arrow in Focus Mode, and all of it is the body.
     */
    private fun pressedRowAt(
        x: Int,
        y: Int,
    ): PressedRow? {
        val row = rowAt(x, y) ?: return null
        terminalOf(row)?.let { return PressedRow(RowPart.BODY, it) }
        val inRow = SwingUtilities.convertPoint(this, x, y, row).x
        val part =
            when {
                row.arrowContains(inRow) -> RowPart.ARROW
                row.moreContains(inRow) -> RowPart.MORE
                else -> RowPart.BODY
            }
        val item = row.item
        return PressedRow(part, if (item is ProjectEntry) item.id else item)
    }

    /**
     * Where the menu of the project opens when its "more" button is clicked at the point ([x], [y]): under the button, at its left edge,
     * in the coordinates of the view. Null when the point is not on a button.
     */
    internal fun moreAnchorAt(
        x: Int,
        y: Int,
    ): Point? {
        val row = rowAt(x, y)?.takeIf { it.moreContains(SwingUtilities.convertPoint(this, x, y, it).x) } ?: return null
        return SwingUtilities.convertPoint(row, row.moreArea().first, row.height, this)
    }

    /** Marks the row of the focused terminal and no other row. A row repaints only when its mark changes. */
    private fun markFocusedRow() {
        val focused = dashboardModel.focusedTerminal.value
        for (block in blocks) {
            for (row in block.rows) {
                val terminal = row.item as? TerminalEntry
                row.marked = terminal != null && focused?.matches((block.header.item as ProjectEntry).id, terminal.id) == true
            }
        }
    }

    /**
     * Where a project that is dropped at [point] goes, or null when no project is shown. The rule depends on the number of the
     * columns that the layout made. With one column, which is a list of the blocks, see [projectDropPositionInOneColumn]. With
     * several columns, as follows. While [point] is inside the bounds of
     * a project block the place is before that block in its left half and after it, which is before the next project in the
     * order, or last, in its right half, and the line is at the left or at the right edge of the block. The gap between two
     * blocks of a column belongs to the block above it, so the place does not change while the pointer crosses the gap.
     * Everywhere else in the view, which is the blank area below a column, the area right of the last column, the space
     * between the columns, and the Hidden block, the place is after the last project, and the line is at the right edge of the
     * last project block.
     *
     * The line is a vertical line at an edge of a block. [visibleMarker] cuts it to the visible rectangle of the view while the
     * block is in view, and, when the block is wholly above or below the visible rectangle, shows a horizontal line along the top
     * or the bottom edge of the visible rectangle across the half of the block on the side of the place, so that the places
     * before and after a block differ, and a vertical line in view never looks like it. A cue is at most half as high as the
     * visible rectangle, so the cues of the top and the bottom edge do not meet. The destination does not depend on the
     * line. A view with no visible part offers no place.
     */
    internal fun projectDropPositionAt(point: Point): DropPosition? {
        if (inOneColumn()) return projectDropPositionInOneColumn(point)
        // One pass over the children, which are read in place: this runs for every mouse move of a drag. The project blocks
        // come first and the Hidden block, when there is one, is the last. The blocks of a column are in the order of their
        // tops.
        var last: ProjectBlock? = null
        var target: ProjectBlock? = null
        var targetIndex = -1
        var nextTop = -1
        for (index in 0 until componentCount) {
            val block = getComponent(index) as ProjectBlock
            if (block.key is String) last = block
            if (point.x < block.x || point.x >= block.x + block.width) continue
            if (block.y <= point.y) {
                target = block
                targetIndex = index
            } else if (nextTop < 0) {
                nextTop = block.y
            }
        }
        if (last == null) return null
        val visible = visibleRect
        val thickness = JBUI.scale(DROP_LINE_THICKNESS)

        // The line at the left or the right edge of the block. The cue of a block out of view spans the half of the block on the
        // same side, so the places before and after the block do not look alike.
        fun positionAtEdge(
            block: ProjectBlock,
            right: Boolean,
            beforeProjectId: String?,
        ): DropPosition? {
            val half = block.width / 2
            val x = if (right) block.x + block.width else block.x
            val marker = Rectangle(x - thickness / 2, block.y, thickness, block.height)
            val line = visibleMarker(marker, visible, if (right) block.x + half else block.x, if (right) block.width - half else half)
            return line?.let { DropPosition(beforeProjectId, it) }
        }
        val key = target?.key as? String
        // The block ends where the next block of its column begins, so that the gap between them belongs to it.
        if (target == null || key == null || point.y >= (if (nextTop >= 0) nextTop else target.y + target.height)) {
            return positionAtEdge(last, right = true, beforeProjectId = null)
        }
        if (point.x < target.x + target.width / 2) return positionAtEdge(target, right = false, beforeProjectId = key)
        val next = if (targetIndex + 1 < componentCount) getComponent(targetIndex + 1) as ProjectBlock else null
        return positionAtEdge(target, right = true, beforeProjectId = next?.key as? String)
    }

    /** Whether the layout stands all the blocks in one column, which is true also while there is no block. */
    private fun inOneColumn(): Boolean {
        for (index in 1 until componentCount) if (getComponent(index).x != getComponent(0).x) return false
        return true
    }

    /**
     * Where a project that is dropped at [point] goes while the blocks stand in one column, or null when no project is shown. The
     * places are the boundaries between the project blocks: before each project block, and after the last one. The boundary is in the
     * middle of the gap between the two blocks that it separates, and the place is the boundary that is the nearest to the vertical
     * position of [point], whatever the horizontal position is; a boundary that is as near as another one and is higher wins. A point
     * below the last project block, which is also a point on the Hidden block and on the blank area below it, is nearest to the
     * boundary after the last project, so the place is after the last project and the Hidden block is never a target, as with several
     * columns. The comparison is exact also for a gap of an odd number of pixels, whose middle is half a pixel. The line is
     * a horizontal line along the boundary, across the width of the blocks, and [visibleMarker] cuts it to the visible rectangle, and
     * shows a boundary that is out of it as a line along the top or the bottom edge of it, as it shows every place out of view.
     */
    private fun projectDropPositionInOneColumn(point: Point): DropPosition? {
        val gap = JBUI.scale(BLOCK_GAP)
        // The middle of a gap of an odd number of pixels is half a pixel, so the places are compared in doubled coordinates, where it is
        // exact, and only the line that is drawn is rounded, to the pixel below the middle.
        val pointer = 2 * point.y
        var distance = Int.MAX_VALUE
        var centre = 0
        var beforeProjectId: String? = null
        var edge: ProjectBlock? = null
        var last: ProjectBlock? = null
        for (index in 0 until componentCount) {
            val block = getComponent(index) as ProjectBlock
            val key = block.key as? String ?: continue
            last = block
            val boundary = 2 * block.y - gap
            val away = abs(boundary - pointer)
            if (away < distance) {
                distance = away
                centre = boundary
                beforeProjectId = key
                edge = block
            }
        }
        if (last == null) return null
        // The boundary after the last project is a place too; a boundary above it that is as near wins a tie.
        val end = 2 * (last.y + last.height) + gap
        if (abs(end - pointer) < distance) {
            centre = end
            beforeProjectId = null
            edge = last
        }
        val thickness = JBUI.scale(DROP_LINE_THICKNESS)
        val line = visibleMarker(Rectangle(edge!!.x, Math.ceilDiv(centre, 2) - thickness / 2, edge.width, thickness), visibleRect)
        return line?.let { DropPosition(beforeProjectId, it) }
    }

    /**
     * Where the terminal [dragged] that is dropped at [point] goes, or null when it cannot go there: anywhere but on a terminal
     * row of its own block. The place is before the terminal of the row when the point is in the upper half of the row, and
     * before the terminal of the next row, or last, when it is in the lower half; the line is across the block, at the edge of
     * the row between them.
     */
    internal fun terminalDropPositionAt(
        point: Point,
        dragged: DraggedTerminal,
    ): DropPosition? {
        val row = rowAt(point.x, point.y) ?: return null
        val terminal = row.item as? TerminalEntry ?: return null
        // Only a project block has terminal rows, so the first row of the block of a terminal is a project row.
        val block = row.parent as ProjectBlock
        if ((block.header.item as ProjectEntry).id != dragged.projectId) return null
        val bounds = SwingUtilities.convertRectangle(block, row.bounds, this)
        val beforeId: String?
        val edge: Int
        if (point.y < bounds.y + bounds.height / 2) {
            beforeId = terminal.id
            edge = bounds.y
        } else {
            // The rows are the children of the block, and this runs for every mouse move of a drag: no list is built.
            val nextIndex = block.getComponentZOrder(row) + 1
            val next = if (nextIndex < block.componentCount) block.getComponent(nextIndex) as ColumnRow else null
            beforeId = (next?.item as TerminalEntry?)?.id
            edge = bounds.y + bounds.height
        }
        val thickness = JBUI.scale(DROP_LINE_THICKNESS)
        // The edge of the row can be scrolled out while the pointer is on the visible part of the row.
        val line = visibleMarker(Rectangle(bounds.x, edge - thickness / 2, bounds.width, thickness), visibleRect)
        return line?.let { DropPosition(beforeId, it) }
    }

    override fun getToolTipText(event: MouseEvent): String? = rowAt(event.x, event.y)?.currentToolTip()

    /**
     * Moves the highlight to the row under the pointer, or removes it when the pointer is not over the visible part of the
     * view, in the same place for every cause. The mouse events give the point of the pointer; the other causes ask where the
     * pointer is now: the view is scrolled or moved, or the viewport or its window is moved or resized.
     */
    private fun followPointer() {
        hoverAt(pointerLocation())
    }

    /**
     * The blocks and the view call it after they are laid out: the rows move under a pointer that does not move when the
     * structure changes or the panel is resized. The screen is asked only when the pointer was over the view.
     */
    internal fun followPointerAfterLayout() {
        if (pointerInside) followPointer()
    }

    /** Highlights the row at [inView], a point in the coordinates of the view, or none when it is null or not visible. */
    private fun hoverAt(inView: Point?) {
        val visible = inView?.takeIf { visibleRect.contains(it) }
        pointerInside = visible != null
        val row = visible?.let { rowAt(it.x, it.y) }
        hover(row)
        // The button of a row has its own highlight, which follows the pointer inside the row.
        row?.let { it.moreHovered = it.moreContains(SwingUtilities.convertPoint(this, visible, it).x) }
    }

    // A view that leaves its window, as a tool window that is docked again does, gets no event that the pointer left it.
    override fun removeNotify() {
        hoverAt(null)
        super.removeNotify()
    }

    private fun hover(row: ColumnRow?) {
        if (row === hoveredRow) return
        hoveredRow?.hovered = false
        row?.hovered = true
        hoveredRow = row
        // The menu of a project lists its sessions: they are read in the background while the pointer comes to the row. So does the menu of a
        // terminal that runs no agent, which can wait at its prompt.
        (row?.item as? ProjectEntry)?.let { dashboardModel.refreshSessionHistory(it.id) }
        row
            ?.takeIf { (it.item as? TerminalEntry)?.harness == null }
            ?.let(
                ::terminalOf,
            )?.let { dashboardModel.refreshSessionHistory(it.projectId) }
    }

    // A click on the arrow of a header row toggles it, and so does every click of a quick
    // series, whatever its count. The state to toggle is the one of the model, which a click changes at once, while the
    // arrow of the row follows it a moment later.
    private fun toggleArrow(row: Any) {
        when (row) {
            is String -> dashboardModel.setProjectCollapsed(row, collapsed = row !in dashboardModel.collapsedProjects.value)
            else -> dashboardModel.setHiddenGroupExpanded(!dashboardModel.hiddenGroupExpanded.value)
        }
    }

    private fun refresh() {
        val focusMode = dashboardModel.focusMode.value
        val inputs =
            Inputs(
                projects.value,
                dashboardModel.collapsedProjects.value,
                dashboardModel.hiddenGroupExpanded.value,
                focusMode,
                if (focusMode) dashboardModel.listedForFocus.value else null,
                if (focusMode) renaming.value else null,
            )
        if (inputs == shown) return
        shown = inputs
        showEntries(inputs)
    }

    /**
     * Brings the blocks to [inputs] by id and keeps the component of every block and row that stays. Only the rows that
     * change are filled again. A project that is hidden or shown again moves to the other part as a new block or row.
     * Precondition: the project ids are unique (the registry guarantees it), and so are the terminal ids.
     */
    private fun showEntries(inputs: Inputs) {
        val oldVisible = visibleEntries
        val oldHidden = hiddenEntries
        val (hidden, visible) = inputs.entries.partition { it.hidden }
        visibleEntries = visible
        hiddenEntries = hidden

        val projectBlocks =
            visible.map { entry ->
                // The mode lists the terminals that wait, and the collapsed state of the project is not used.
                val collapsed = !inputs.focusMode && entry.id in inputs.collapsed
                val listed = RowPresentation.shownTerminals(entry, inputs.focusMode, inputs.focused, inputs.renaming)
                // The one place that decides whether the row shows an arrow. Focus Mode never does, and then the row keeps no room for it.
                val arrow =
                    when {
                        inputs.focusMode || listed.isEmpty() -> Arrow.NONE
                        collapsed -> Arrow.COLLAPSED
                        else -> Arrow.EXPANDED
                    }
                val header =
                    RowSpec(
                        HEADER,
                        entry,
                        RowPresentation.projectCount(entry, collapsed),
                        arrow,
                        RowPresentation.projectSummary(entry, collapsed, inputs.focusMode),
                    )
                BlockSpec(entry.id, listOf(header) + if (collapsed) emptyList() else listed.map { RowSpec(it.id, it, null, Arrow.NONE) })
            }
        val hiddenBlock =
            BlockSpec(
                HiddenGroup,
                listOf(RowSpec(HEADER, HiddenGroup, null, if (inputs.hiddenGroupExpanded) Arrow.EXPANDED else Arrow.COLLAPSED)) +
                    if (inputs.hiddenGroupExpanded) hidden.map { RowSpec(it.id, it, null, Arrow.NONE) } else emptyList(),
            )
        var structureChanged = false
        val blocksChanged =
            syncComponents(
                this,
                if (hidden.isEmpty()) projectBlocks else projectBlocks + hiddenBlock,
                BlockSpec::key,
                ProjectBlock::key,
                { ProjectBlock(it.key) },
            ) { block, blockSpec ->
                val rowsChanged =
                    syncComponents(
                        block,
                        blockSpec.rows,
                        RowSpec::key,
                        ColumnRow::key,
                        {
                            ColumnRow(
                                it.key,
                                it.item,
                                indented = it.key !== HEADER,
                                count = it.count,
                                arrow = it.arrow,
                                clock = clock,
                            ).also {
                                it.markScale = screenScale
                                fill(it)
                            }
                        },
                    ) { row, rowSpec ->
                        val old = row.item
                        row.item = rowSpec.item
                        val changed =
                            row.count != rowSpec.count || row.arrow != rowSpec.arrow ||
                                contentChanged(old, rowSpec.item, oldVisible, oldHidden)
                        row.count = rowSpec.count
                        row.arrow = rowSpec.arrow
                        if (changed) {
                            fill(row)
                        } else {
                            // A change of the state alone is not a change of the content: it paints the icon, and it lays nothing out.
                            (rowSpec.item as? TerminalEntry)?.let { row.agentIcon.state = it.agentState }
                            // The start of a wait is no content either: the row is painted with it and not laid out.
                            row.refreshWait()
                        }
                        row.summary = rowSpec.summary
                    }
                if (rowsChanged) structureChanged = true
                block.alignRows()
            }
        if (blocksChanged) structureChanged = true
        // A removed row, or a row of a removed block, does not keep the highlight.
        if (hoveredRow?.parent?.parent !== this) hoveredRow = null
        markFocusedRow()
        // The row of a flash can be another one now: the terminal was hidden by a collapsed project, or came back.
        if (flashedRows.isNotEmpty() || flashes.isPlaying()) syncFlashes()
        // Adding, removing and moving components only invalidates the view: it is laid out and painted again only when it
        // is asked to. An update that changes no structure leaves the view as it is.
        if (structureChanged) {
            revalidate()
            repaint()
        }
    }

    private fun contentChanged(
        old: Any,
        new: Any,
        oldVisible: List<ProjectEntry>,
        oldHidden: List<ProjectEntry>,
    ): Boolean =
        when (new) {
            is ProjectEntry -> {
                val (oldPart, newPart) = if (new.hidden) oldHidden to hiddenEntries else oldVisible to visibleEntries
                RowPresentation.projectRowChanged(old as ProjectEntry, new, oldPart, newPart)
            }

            is TerminalEntry -> {
                RowPresentation.terminalRowChanged(old as TerminalEntry, new)
            }

            // The Hidden group shows the number of the hidden projects.
            else -> {
                hiddenEntries.size != oldHidden.size
            }
        }

    /** Fills the row with what its item shows, in place of what it showed. */
    private fun fill(row: ColumnRow) {
        row.clear()
        row.toolTip = null
        when (val item = row.item) {
            is ProjectEntry -> {
                RowPresentation.customizeProject(row, item, currentProjectId, if (item.hidden) hiddenEntries else visibleEntries, row.count)
            }

            is TerminalEntry -> {
                row.agentIcon.state = item.agentState
                RowPresentation.customizeTerminal(row, item, row.agentIcon)
                row.toolTip = RowPresentation.terminalToolTip(item)
            }

            else -> {
                RowPresentation.customizeHiddenGroup(row, hiddenEntries.size)
            }
        }
    }

    /**
     * Brings the children of [parent] to [items] by key, in order. Two items are the same when [keyOf] gives equal keys. A
     * child whose item stays keeps its component and is given to [update] with the item; a new item gets the component
     * that [create] makes. Returns whether a child was added, removed or moved.
     */
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any, C : Component> syncComponents(
        parent: Container,
        items: List<T>,
        keyOf: (T) -> Any,
        componentKeyOf: (C) -> Any,
        create: (T) -> C,
        update: (C, T) -> Unit,
    ): Boolean {
        var changed = false
        val newKeys = items.mapTo(HashSet(), keyOf)
        for (index in parent.componentCount - 1 downTo 0) {
            if (componentKeyOf(parent.getComponent(index) as C) !in newKeys) {
                parent.remove(index)
                changed = true
            }
        }
        val existing = parent.components.associateBy { componentKeyOf(it as C) }
        items.forEachIndexed { index, item ->
            val component = (existing[keyOf(item)] as C?) ?: create(item)
            // Adding a child that is in the container already moves it.
            if (index >= parent.componentCount || parent.getComponent(index) !== component) {
                parent.add(component, index)
                changed = true
            }
            update(component, item)
        }
        return changed
    }

    /**
     * The vertical lines between the columns that hold blocks, over the whole height of the columns, from the places of the
     * laid-out blocks: one line at the left edge of every column but the first, a padding before its blocks. There is none
     * before the first column or after the last one.
     */
    internal fun separators(): List<Rectangle> {
        val blocks = components
        val padding = JBUI.scale(COLUMN_PADDING)
        val thickness = JBUI.scale(1)
        val bottom = blocks.maxOfOrNull { it.y + it.height } ?: 0
        return blocks
            .map { it.x - padding }
            .distinct()
            .drop(1)
            .map { Rectangle(it, insets.top, thickness, bottom - insets.top) }
    }

    // The view is opaque, so Swing repaints a part of it without its parent below. A background that is translucent would be painted
    // over the pixels of the last paint again, and would darken on every repaint of a row; the fill is the opaque colour that the
    // letters of the rows are read against, [HarnessMarks.paintedBackground], so each paint gives the same pixels. An opaque background
    // is painted as it is, and nothing is made for it; so is a background that is null, which the platform paints with the colour that the
    // graphics has.
    override fun paintComponent(g: Graphics) {
        val fill = background
        if (isOpaque && fill != null && fill.alpha != OPAQUE_ALPHA) {
            g.color = Color(HarnessMarks.paintedBackground(this))
            g.fillRect(0, 0, width, height)
            ui?.paint(g, this)
            emptyText.paint(this, g)
        } else {
            super.paintComponent(g)
        }
        g.color = JBUI.CurrentTheme.ToolWindow.headerBorderBackground()
        for (line in separators()) g.fillRect(line.x, line.y, line.width, line.height)
    }

    // The preferred height depends on the width, which the viewport gives to the view: the layout asks the viewport, and
    // Swing does not keep the answer, because the view is not invalidated when the viewport changes its width.
    override fun getPreferredSize(): Dimension = layout.preferredLayoutSize(this)

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    override fun getScrollableUnitIncrement(
        visibleRect: Rectangle,
        orientation: Int,
        direction: Int,
    ): Int = JBUI.CurrentTheme.Tree.rowHeight()

    override fun getScrollableBlockIncrement(
        visibleRect: Rectangle,
        orientation: Int,
        direction: Int,
    ): Int = if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width

    override fun getScrollableTracksViewportWidth(): Boolean = true

    // The view fills a viewport that is taller than the columns, so that its background fills the viewport.
    override fun getScrollableTracksViewportHeight(): Boolean = (parent as? JViewport)?.let { it.height > preferredSize.height } ?: false

    private class BlockSpec(
        val key: Any,
        val rows: List<RowSpec>,
    )

    private class RowSpec(
        val key: Any,
        val item: Any,
        val count: String?,
        val arrow: Arrow,
        val summary: AgentState = AgentState.NONE,
    )

    private companion object {
        /** The key of the first row of a block. */
        val HEADER = Any()

        /** The alpha of a colour that paints no part of what is behind it. */
        const val OPAQUE_ALPHA = 0xFF

        const val TOP_PADDING = 10
        const val BOTTOM_PADDING = 12
    }
}

/** What the arrow at the right edge of a header row shows. */
internal enum class Arrow {
    /**
     * The row has no arrow, because it has nothing to expand or because Focus Mode is on, and it keeps no room for one: the name
     * may use all the room up to the right padding. The summary icon of such a row stands in the place that an arrow would take, in
     * the line of the marks of the terminal rows below it, see [ColumnRow.summaryLeft].
     */
    NONE,
    COLLAPSED,
    EXPANDED,
    ;

    /** Whether the row paints this arrow, keeps the room for it and toggles when it is clicked. The only rule that says so. */
    val shown: Boolean get() = this != NONE
}

/**
 * One project or the Hidden group in the columns: its first row is the [header], and the rows below it follow in order. The
 * icon of every row below the header stands under the first letter of the name of the header.
 *
 * @property key the id of the project of the block, or [HiddenGroup] for the Hidden block
 */
internal class ProjectBlock(
    val key: Any,
) : JPanel(BlockLayout()) {
    init {
        isOpaque = false
        isFocusable = false
    }

    /** The rows of the block, from the top. */
    val rows: List<ColumnRow> get() = components.map { it as ColumnRow }

    val header: ColumnRow get() = getComponent(0) as ColumnRow

    override fun doLayout() {
        super.doLayout()
        (parent as? AiAgentDashboardColumns)?.followPointerAfterLayout()
    }

    /** Puts the icon of every row below the header where the text of the header starts. */
    fun alignRows() {
        val start = header.textStart()
        for (row in rows.drop(1)) row.indent = start
    }
}

/**
 * One row of a block. It does not listen to the mouse and has no tooltip of the platform, so that the view that holds it
 * receives the mouse events and gives the tooltip.
 *
 * The terminal row keeps the room of the mark at its right edge, the same whether it has a mark or not: the right padding holds
 * the mark and a gap, and [shownText] and the clip of the text end where the padding starts, so the name never runs under the mark.
 * The mark is painted only where it stands wholly to the right of the icon at the left and the gap after it.
 *
 * @property key identifies the row in its block
 * @property item what the row shows: a [ProjectEntry], a [TerminalEntry] or [HiddenGroup]
 * @property indented whether the whole row, the icon and the text, is indented to the [indent] of the block; the first row is
 * the header
 * @property count the grey number after the name of a project, or null
 * @property arrow what the arrow of a header row shows
 * @property toolTip the tooltip of the row that does not change with the clock, or null; [currentToolTip] adds the wait
 * @param clock the wall time in milliseconds, which the time of a wait is counted against
 */
internal class ColumnRow(
    val key: Any,
    var item: Any,
    private val indented: Boolean,
    var count: String?,
    arrow: Arrow,
    private val clock: () -> Long = System::currentTimeMillis,
) : SimpleColoredComponent() {
    var arrow: Arrow = arrow
        set(value) {
            if (field == value) return
            field = value
            applyIndent()
            repaint()
        }

    var toolTip: String? = null

    /**
     * The tooltip as the pointer asks for it now: [toolTip], and for a terminal whose agent has waited for a second or more also the
     * wait, as in `Claude Code · Waiting 5s` or `Claude Code · Waiting 12m`. It is computed from the clock when asked, so it is current also when the row
     * is not filled again, and it is the same when the row has no room for the time.
     */
    internal fun currentToolTip(now: Long = clock()): String? =
        (item as? TerminalEntry)?.let { RowPresentation.terminalToolTip(it, now) } ?: toolTip

    // The text of the time of the wait that the row painted or looked at last, so that [refreshWait] repaints a row only when it changed.
    private var waitShown: String? = null

    /**
     * The time that the agent of the row has waited for the user at [now], as `12m` (see [RowPresentation.waitingTime]), or null for a row
     * that has none to show: a header row, an agent that does not wait, an unknown start and a wait of less than a second.
     */
    internal fun waitText(now: Long = clock()): String? = (item as? TerminalEntry)?.let { RowPresentation.waitingTime(it, now) }

    /**
     * Repaints the row when its [waitText] is not the one that was painted or looked at last, and returns whether it did. It lays nothing
     * out: the time is painted in the room that the text of the row gives up, see [shown].
     */
    internal fun refreshWait(now: Long = clock()): Boolean {
        val text = waitText(now)
        if (text == waitShown) return false
        waitShown = text
        repaint()
        return true
    }

    /** Where the icon of an indented row starts: the place of the text of the header row, see [textStart]. */
    var indent = 0
        set(value) {
            if (field == value) return
            field = value
            applyIndent()
        }

    /**
     * The colour that the flash of the row paints over its background, with its opacity, or null while the row does not flash. The view
     * sets it for every picture of the flash. A change repaints this row only and lays nothing out: the colour is painted under the text,
     * in the area of the highlight of the row.
     */
    var flash: Color? = null
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    var hovered = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) moreHovered = false
            repaint()
        }

    /**
     * Whether the pointer is over the "more" button of the row, see [showsMore]. Set by the view with the position of the pointer, and
     * cleared when the row loses the highlight. It paints the hover background of the button.
     */
    var moreHovered = false
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    /**
     * The icon of the row of a terminal. It shows the icon of the state of the agent, and a change of the state paints the icon
     * again and does not lay the row out: the platform's component lays out when it gets another icon, and this icon stays the
     * same object.
     */
    val agentIcon = AgentIcon()

    /**
     * The state that a header row of a collapsed project shows between its text and its arrow, or [AgentState.NONE], which shows
     * nothing. The row paints it itself and takes its room out of the room of its text when it paints, see [shownText], so a
     * change of it repaints the row and lays nothing out, and the preferred width of the row does not change.
     */
    var summary = AgentState.NONE
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    // The field of the rename of this row: a child of the row, so that the layout of the view moves it with the row.
    private var editor: JComponent? = null

    /**
     * Puts [field] in the row over its name, between the icon and the room that the row keeps for the mark: the field is a child of
     * the row and has the font of the row. The row does not change its size, and the views find no row under the field.
     */
    fun attachEditor(field: JComponent) {
        editor = field
        field.font = getBaseFont()
        add(field)
        placeEditor()
    }

    /** Takes the field of the rename away from the row. */
    fun detachEditor(field: JComponent) {
        editor = null
        remove(field)
        repaint()
    }

    override fun doLayout() {
        super.doLayout()
        placeEditor()
    }

    // Called from applyIndent, which the platform's constructor reaches when the fields here are not set yet, so it looks at nothing
    // before it knows that there is a field.
    private fun placeEditor() {
        val field = editor ?: return
        val left = textLeft()
        field.setBounds(left, 0, max(width - ipad.right - left, 1), height)
    }

    /** Whether the row is the one of the terminal that has the keyboard focus. */
    var marked = false
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    init {
        isOpaque = false
        isFocusable = false
        applyIndent()
    }

    // The platform component paints the icon and the text inside its internal padding, but it does not cut a text that does
    // not fit: it paints the text up to the right edge of the row, and the padding only adds to the preferred width. The
    // padding keeps the place of the arrow of a header row free at the right, so [shownText] cuts the text before it, and puts
    // the icon of a row below the header where the text of the header starts. The padding is scaled when it is set, so it is
    // set again when the IDE updates the look, which includes a change of the scale; then the icon of the header may have
    // another width, so the rows below it are aligned again. The platform calls this from its own constructor, when the
    // fields here are not set yet.
    override fun updateUI() {
        super.updateUI()
        applyIndent()
        if (!indented) (parent as? ProjectBlock)?.alignRows()
    }

    // Whether the row shows an arrow, which is what its [arrow] says. The platform's constructor reaches this through [updateUI] before
    // the field is set, and a row that has no arrow yet has none.
    @Suppress("SENSELESS_COMPARISON")
    private fun showsArrow(): Boolean = arrow != null && arrow.shown

    // The right padding is the room that the row keeps free at its right edge, and the text is cut and clipped before it. A header
    // row keeps the place of its arrow. A terminal row keeps the place of its harness mark, the same for every terminal, so that
    // the names of the rows of a column end at the same place whether a row has a mark or not.
    private fun applyIndent() {
        val arrowPlace = if (showsArrow()) arrowPlaceWidth() else 0
        val right = if (indented) markLeftFromRight() + JBUI.scale(MARK_GAP) else JBUI.scale(ROW_PADDING) + arrowPlace
        ipad = Insets(0, if (indented) indent else JBUI.scale(ROW_PADDING), 0, right)
        placeEditor()
    }

    // The place of the arrow of a header row starts ROW_PADDING and the width of the place before the right edge, and its centre is half
    // of its width after that. The mark of a terminal row and the summary icon of a header row without an arrow are centred on it. This is
    // the distance of that centre from the right edge, whether the row has an arrow or keeps room for one or not.
    private fun arrowCentreFromRight(): Int = JBUI.scale(ROW_PADDING) + arrowPlaceWidth() - arrowPlaceWidth() / 2

    private fun markLeftFromRight(): Int = arrowCentreFromRight() + HarnessMarks.width(markScale) / 2

    /**
     * The x, in the coordinates of the row, where the mark of a terminal row starts. The mark is [HarnessMarks.width] wide at the
     * [markScale] of the row, and its centre is the centre of the arrow of the header row of the block, so the marks of a column stand
     * in one line.
     */
    internal fun markLeft(): Int = width - markLeftFromRight()

    /**
     * The scale of the screen that the row is on, which sizes its mark: the room that the right padding keeps free for it, [markLeft]
     * and the paint all use this one value, so the mark is painted in the box that was measured. The view that holds the row sets it, see
     * [AiAgentDashboardColumns.screenScale], and a change measures the row again.
     */
    internal var markScale: Float = JBUIScale.sysScale()
        set(value) {
            if (field == value) return
            field = value
            applyIndent()
            revalidate()
            repaint()
        }

    /** The mark of the harness that the row shows, or null for a header row and for a terminal without a harness. */
    internal fun markIcon(): HarnessMark? = (item as? TerminalEntry)?.harness?.let { HarnessMarks.icon(it) }

    /**
     * The texts of the fragments that the row paints at its width, see [fitText]: the fragments hold the full text, so the
     * preferred width is the width of the full text, and the text that does not fit is cut when the row is painted. The room
     * ends where the right padding starts, which is where the arrow of a header row is, or before the icon of the [summary] and
     * its gaps, when the row shows one. The text starts at [left] and is measured with the metrics from [metricsOf], which the
     * paint takes from its own graphics.
     */
    internal fun shownText(
        parts: List<TextPart> = parts(),
        left: Int = textLeft(),
        metricsOf: (Font) -> FontMetrics = ::getFontMetrics,
        now: Long = clock(),
    ): List<String> = shown(parts, left, metricsOf, now).first

    /**
     * The texts that [shownText] gives and the time of the wait that the row paints at its right, or null when it paints none. The time
     * ends where the right padding starts, which is before the mark, so the times of a column stand in one line, and the text ends a gap
     * before it. The time is painted only when the name stays readable in the room that it leaves, see [nameStaysReadable], and not while
     * the name is renamed in a field.
     */
    internal fun shown(
        parts: List<TextPart> = parts(),
        left: Int = textLeft(),
        metricsOf: (Font) -> FontMetrics = ::getFontMetrics,
        now: Long = clock(),
    ): Pair<List<String>, String?> {
        val wait = if (editor == null) waitText(now) else null
        if (wait != null) {
            val room = textRight() - left - metricsOf(fontOf(WAIT_ATTRIBUTES)).stringWidth(wait) - iconTextGap
            val texts = fitWidth(parts, room, metricsOf)
            if (room >= 0 && nameStaysReadable(texts.first(), parts.first().text)) return texts to wait
        }
        return fitWidth(parts, textRight() - left, metricsOf) to null
    }

    private fun fitWidth(
        parts: List<TextPart>,
        room: Int,
        metricsOf: (Font) -> FontMetrics,
    ): List<String> =
        fitText(parts, room) { text, attributes ->
            metricsOf(fontOf(attributes)).stringWidth(text)
        }

    private fun parts(): List<TextPart> {
        val iterator = iterator()
        var index = 0
        return buildList {
            while (iterator.hasNext()) {
                add(TextPart(iterator.next(), iterator.textAttributes, (getFragmentTag(index++) as? CompactText)?.text))
            }
        }
    }

    private fun fontOf(attributes: SimpleTextAttributes): Font = getBaseFont().deriveFont(attributes.fontStyle)

    // The platform paints the text at the textStart that it passes to doPaintText, plus the border and the insets. It passes 0
    // for a row without an icon and takes the left padding then, which is what textStart() gives.
    private fun textLeftFor(textStart: Int): Int =
        (if (textStart == 0) ipad.left else textStart) + insets.left + (myBorder?.getBorderInsets(this)?.left ?: 0)

    /** The x, in the coordinates of the row, where the platform paints the text, for the callers outside of the paint. */
    internal fun textLeft(): Int = textLeftFor(textStart())

    // The platform paints the fragments one after the other, each after the full width of the one before it, up to the right
    // edge of the row. The row paints the texts of [shownText] instead, with the hints, the fonts and the colours that the
    // platform uses for them, measured with the metrics of this graphics once the hints are set. The rows use only the style
    // and the colour of the attributes, so the underline, the wave, the background and the search match of the platform are
    // not repeated here. The platform paints the icon, and [paintComponent] paints the mark before the text and the arrow
    // after it. The text is clipped at the right padding, because a glyph can reach beyond its advance, and the clip is
    // restored for what is painted after it.
    override fun doPaintText(
        g: Graphics2D,
        textStart: Int,
        focusAroundIcon: Boolean,
    ): Int {
        applyAdditionalHints(g)
        val baseline = getTextBaseLine(g.getFontMetrics(getBaseFont()), height)
        val parts = parts()
        val left = textLeftFor(textStart)
        val now = clock()
        waitShown = waitText(now)
        val (texts, wait) = shown(parts, left, g::getFontMetrics, now)
        val clip = g.clip
        g.clipRect(0, 0, width - ipad.right, height)
        try {
            var x = left
            texts.forEachIndexed { index, text ->
                g.font = fontOf(parts[index].attributes)
                g.color = getActiveTextColor(parts[index].attributes.fgColor)
                g.drawString(text, x, baseline)
                x += g.fontMetrics.stringWidth(text)
            }
            if (wait != null) {
                g.font = fontOf(WAIT_ATTRIBUTES)
                g.color = getActiveTextColor(WAIT_ATTRIBUTES.fgColor)
                g.drawString(wait, width - ipad.right - g.fontMetrics.stringWidth(wait), baseline)
            }
            return x
        } finally {
            g.clip = clip
        }
    }

    /** The width of the icon of the [summary], or 0 when the row shows none. */
    internal fun summaryWidth(): Int = if (summary == AgentState.NONE) 0 else AiAgentDashboardIcons.terminal(summary).iconWidth

    /**
     * The x, in the coordinates of the row, where the icon of the [summary] starts. Next to an arrow it ends a gap before the arrow
     * place, which is where the right padding starts. A row without an arrow keeps no place for it, and the icon stands where the arrow
     * would stand, centred on the same x as the marks of the terminal rows below, see [markLeft]. Meaningful only while the row shows a
     * summary, see [summaryWidth].
     */
    internal fun summaryLeft(): Int =
        when {
            showsMore() -> moreArea().first - iconTextGap - summaryWidth()
            showsArrow() -> width - ipad.right - iconTextGap - summaryWidth()
            else -> width - arrowCentreFromRight() - summaryWidth() / 2
        }

    // Where the room of the text ends: at the right padding, or a gap before the icon of the [summary], when the row shows one, or before
    // the "more" button, which the row shows while it is highlighted.
    private fun textRight(): Int =
        when {
            summary != AgentState.NONE -> summaryLeft() - iconTextGap
            showsMore() -> moreArea().first - iconTextGap
            else -> width - ipad.right
        }

    /**
     * Whether the row shows the "more" button: the row of a project that is not hidden, while it is highlighted. The button opens the menu of
     * the project, as a click with the right button does, see [RowPointerBehaviour]. The row of a hidden project, which has its text indented
     * under the Hidden group, shows none, and neither does a terminal row.
     */
    internal fun showsMore(): Boolean = hovered && !indented && item is ProjectEntry

    /**
     * The x range of the "more" button in the coordinates of the row, or an empty range while the row shows none, see [showsMore]. It stands
     * at the right of the row, before the arrow, or where the arrow would stand in Focus Mode. The row keeps its room free for it when it
     * paints, so a text that would reach it is cut.
     */
    internal fun moreArea(): IntRange {
        if (!showsMore()) return IntRange.EMPTY
        val right = if (showsArrow()) width - ipad.right else width - JBUI.scale(ROW_PADDING)
        return (right - moreWidth()) until right
    }

    /** Whether the x of a point of the row, in the coordinates of the row, is on the "more" button. */
    internal fun moreContains(x: Int): Boolean = x in moreArea()

    // The button is the icon in a square box, the size of the box of a toolbar button around an icon of the same size.
    private fun moreWidth(): Int = AllIcons.Actions.More.iconWidth + 2 * JBUI.scale(MORE_PADDING)

    /** The x, in the coordinates of the row, where the text of the row starts: after the padding, the icon and the gap. */
    fun textStart(): Int = ipad.left + (icon?.let { it.iconWidth + iconTextGap } ?: 0)

    /**
     * The x range of the arrow of a header row, in the coordinates of the row, or an empty range when the row shows no arrow, see
     * [showsArrow]. It is the place that the right padding keeps free, so the text is cut where it starts, and the arrow is painted in
     * it and clicked in it. The icon width is the one that the platform gives, scaled already, so only the gap at the right edge is
     * scaled here.
     */
    internal fun arrowArea(): IntRange =
        if (showsArrow()) (width - ipad.right) until (width - ipad.right + arrowPlaceWidth()) else IntRange.EMPTY

    /** Whether the x of a point of the row, in the coordinates of the row, is on the arrow of the row. */
    fun arrowContains(x: Int): Boolean = showsArrow() && x in arrowArea()

    override fun getMinHeight(): Int = JBUI.CurrentTheme.Tree.rowHeight()

    override fun paintComponent(g: Graphics) {
        // The mark wins over the hover. The columns are never focused, so the hover colour is the one of a tree that has no focus.
        val highlight =
            when {
                marked -> {
                    JBUI.CurrentTheme.Tree.Selection
                        .background(false)
                }

                hovered -> {
                    JBUI.CurrentTheme.Tree.Hover
                        .background(false)
                }

                else -> {
                    null
                }
            }
        paintBackground(g as Graphics2D, highlight)
        // The flash is painted over the highlight and under the text, so the highlight shows through and the letters stay as they are.
        flash?.let { paintBackground(g, it) }
        super.paintComponent(g)
        paintMark(g, highlight)
        if (summary != AgentState.NONE) {
            val icon = AiAgentDashboardIcons.terminal(summary)
            icon.paintIcon(this, g, summaryLeft(), (height - icon.iconHeight) / 2)
        }
        // The arrow icons are the ones of the current look, taken when the row is painted, so that a change of the theme
        // shows at once.
        paintMore(g)
        val arrowIcon =
            when (arrow) {
                Arrow.NONE -> return
                Arrow.COLLAPSED -> UIUtil.getTreeCollapsedIcon()
                Arrow.EXPANDED -> UIUtil.getTreeExpandedIcon()
            }
        val area = arrowArea()
        val x = area.first + (arrowPlaceWidth() - arrowIcon.iconWidth) / 2
        arrowIcon.paintIcon(this, g, x, (height - arrowIcon.iconHeight) / 2)
    }

    // The rounded area of the row in [colour], the shape of the highlight of a tree row. Nothing is painted for a row that has no colour.
    private fun paintBackground(
        g: Graphics2D,
        colour: Color?,
    ) {
        if (colour == null) return
        g.color = colour
        RectanglePainter.FILL.paint(
            g,
            0,
            0,
            width,
            height,
            JBUI.CurrentTheme.Tree.ARC
                .get(),
        )
    }

    // The button has the background that a toolbar button has under the pointer, and the icon of the platform for "more".
    private fun paintMore(g: Graphics) {
        if (!showsMore()) return
        val area = moreArea()
        val icon = AllIcons.Actions.More
        val side = min(height, moreWidth())
        val top = (height - side) / 2
        if (moreHovered) {
            g.color = JBUI.CurrentTheme.ActionButton.hoverBackground()
            RectanglePainter.FILL.paint(
                g as Graphics2D,
                area.first,
                top,
                moreWidth(),
                side,
                JBUI.scale(MORE_ARC),
            )
        }
        icon.paintIcon(this, g, area.first + (moreWidth() - icon.iconWidth) / 2, (height - icon.iconHeight) / 2)
    }

    // The highlight of the row as it is on the screen with the flash over it, in one opaque colour, which the choice of the ink reads; the
    // highlight itself when the row does not flash.
    private fun highlightWithFlash(
        highlight: Color?,
        base: Int,
    ): Color? {
        val flash = flash ?: return highlight
        val under = if (highlight == null) base else HarnessMarks.composite(highlight.rgb, base)
        return Color(HarnessMarks.composite(flash.rgb, under))
    }

    // The mark is painted only where it stands wholly to the right of the icon at the left and the gap after it, which a row that is
    // narrower than the minimum column does not leave it: it is not painted over the icon, and the tooltip and the accessible
    // description still give the name of the harness. Its colour is read on the background that the row is painted on.
    private fun paintMark(
        g: Graphics2D,
        highlight: Color?,
    ) {
        val mark = markIcon() ?: return
        val left = markLeft()
        if (left < textStart()) return
        val base = HarnessMarks.paintedBackground(this)
        val ink =
            HarnessMarks.inkOn(
                { getActiveTextColor(RowPresentation.nameAttributes(this)?.fgColor) },
                highlightWithFlash(highlight, base),
                base,
            )
        mark.paintWith(g, left, (height - HarnessMarks.height(markScale)) / 2, markScale, ink)
    }

    inner class AgentIcon : Icon {
        var state = AgentState.NONE
            set(value) {
                if (field == value) return
                field = value
                // The place of the icon: the row from its left edge to the start of its text.
                repaint(0, 0, textStart(), height)
            }

        override fun paintIcon(
            c: Component?,
            g: Graphics,
            x: Int,
            y: Int,
        ) = AiAgentDashboardIcons.terminal(state).paintIcon(c, g, x, y)

        override fun getIconWidth(): Int = AiAgentDashboardIcons.terminal(state).iconWidth

        override fun getIconHeight(): Int = AiAgentDashboardIcons.terminal(state).iconHeight
    }

    private companion object {
        const val ROW_PADDING = 6

        // Unscaled pixels: the gap between the end of the text of a terminal row and its mark.
        const val MARK_GAP = 5

        // Unscaled pixels: the room between the icon of the "more" button and the edge of its box.
        const val MORE_PADDING = 3

        // The time of a wait is grey, as the other secondary texts of a row.
        val WAIT_ATTRIBUTES: SimpleTextAttributes = SimpleTextAttributes.GRAYED_ATTRIBUTES

        // Unscaled pixels: the rounding of the hover background of the "more" button.
        const val MORE_ARC = 6
    }
}

/**
 * How often the job of the view looks at the times of the waits while the view is shown. It is shorter than the second that the time of a
 * young wait counts in. A look only compares texts and repaints the rows whose text changed.
 */
internal const val WAIT_LOOK_MILLIS = 500L

// Unscaled pixels.
private const val COLUMN_PADDING = 12

// Unscaled pixels: the gap between two blocks of a column.
private const val BLOCK_GAP = 10

/** The width that the arrow of a tree takes, at the right edge of a header row. */
internal fun arrowPlaceWidth(): Int = max(UIUtil.getTreeCollapsedIcon().iconWidth, UIUtil.getTreeExpandedIcon().iconWidth)

/** Puts the rows of a block one under the other, with a little room after the header when rows follow. */
private class BlockLayout : LayoutManager {
    override fun addLayoutComponent(
        name: String?,
        comp: Component?,
    ) = Unit

    override fun removeLayoutComponent(comp: Component?) = Unit

    override fun preferredLayoutSize(parent: Container): Dimension {
        var width = 0
        var height = if (parent.componentCount > 1) JBUI.scale(ROOM_UNDER_HEADER) else 0
        for (row in parent.components) {
            val size = row.preferredSize
            width = max(width, size.width)
            height += size.height
        }
        return Dimension(width, height)
    }

    override fun minimumLayoutSize(parent: Container): Dimension = preferredLayoutSize(parent)

    override fun layoutContainer(parent: Container) {
        var y = 0
        parent.components.forEachIndexed { index, row ->
            val height = row.preferredSize.height
            row.setBounds(0, y, parent.width, height)
            y += height + if (index == 0) JBUI.scale(ROOM_UNDER_HEADER) else 0
        }
    }

    private companion object {
        // Unscaled pixels.
        const val ROOM_UNDER_HEADER = 3
    }
}

/**
 * Puts the blocks in columns. The number of columns is the largest number of columns of the minimum width, [MIN_COLUMN]
 * scaled with the IDE, that fit in the width, and at least one. The blocks are placed in their order, and each one stands in
 * the column that is the shortest at that moment, the leftmost of equally short ones, a little below the block that was the
 * last one there before; so the first blocks fill the columns from the left. The columns share the width equally, with a
 * maximum of [MAX_COLUMN] scaled, and a view that has fewer blocks than columns shares the width among the columns that
 * hold a block. A view narrower than two columns of the minimum width has one column as wide as the view, with no maximum. A block
 * is narrower than its column by a padding on each side.
 */
private class ColumnsLayout : LayoutManager {
    override fun addLayoutComponent(
        name: String?,
        comp: Component?,
    ) = Unit

    override fun removeLayoutComponent(comp: Component?) = Unit

    override fun preferredLayoutSize(parent: Container): Dimension = arrange(parent, place = false)

    override fun minimumLayoutSize(parent: Container): Dimension = preferredLayoutSize(parent)

    override fun layoutContainer(parent: Container) {
        arrange(parent, place = true)
        (parent as? AiAgentDashboardColumns)?.followPointerAfterLayout()
    }

    /**
     * Arranges the blocks of [parent] in the width that [availableWidth] gives, and returns the size that the view needs.
     * The blocks get their bounds only if [place] is true. The preferred heights of the blocks are asked for once.
     */
    private fun arrange(
        parent: Container,
        place: Boolean,
    ): Dimension {
        val heights = IntArray(parent.componentCount) { parent.getComponent(it).preferredSize.height }
        return arrangeIn(parent, heights, availableWidth(parent, heights), place)
    }

    /**
     * The width that decides the number of the columns. In a scroll pane it is the width of the pane when the columns, which
     * have the block [heights], fit in that width in the height of the pane, and otherwise the width without the room of the
     * vertical scrollbar, if the scrollbar takes room. So it depends on the size of the pane and not on whether the
     * scrollbar is shown: a scrollbar that takes room makes the view narrower, which could change the number of the columns
     * and so the height, and with the height the need for the scrollbar. A scrollbar that floats over the view leaves out
     * nothing. Without a scroll pane it is the width of the view, or the one of its viewport.
     */
    private fun availableWidth(
        parent: Container,
        heights: IntArray,
    ): Int {
        val pane = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, parent) as? JScrollPane
        if (pane != null) {
            val full = pane.width - pane.insets.left - pane.insets.right
            val bar = pane.verticalScrollBar
            val room = if (bar != null && bar.isOpaque) bar.preferredSize.width else 0
            val paneHeight = pane.height - pane.insets.top - pane.insets.bottom
            val needsScrolling = room > 0 && arrangeIn(parent, heights, full, place = false).height > paneHeight
            return if (needsScrolling) full - room else full
        }
        return (parent.parent as? JViewport)?.width ?: parent.width
    }

    /**
     * Arranges the blocks of [parent], which have the preferred [heights], in [width] pixels. A [width] of zero is a view
     * that has no width yet: every block has a column of its own. The blocks get their bounds only if [place] is true.
     */
    private fun arrangeIn(
        parent: Container,
        heights: IntArray,
        width: Int,
        place: Boolean,
    ): Dimension {
        val insets = parent.insets
        if (heights.isEmpty()) return Dimension(insets.left + insets.right, insets.top + insets.bottom)
        val minColumn = JBUI.scale(MIN_COLUMN)
        val available = width - insets.left - insets.right
        // A column without a block takes no width and no room.
        val columns = min(if (width > 0) max(available / minColumn, 1) else heights.size, heights.size)
        val columnWidth =
            when {
                width <= 0 -> minColumn

                // A view that is narrower than two columns has one column, which is a list: it takes all the width.
                available < 2 * minColumn -> max(available, 1)

                else -> min(JBUI.scale(MAX_COLUMN), available / columns)
            }
        val padding = JBUI.scale(COLUMN_PADDING)
        val gap = JBUI.scale(BLOCK_GAP)
        // The bottom of the last block of each column, without the padding of the view, or -gap before its first block.
        val bottoms = IntArray(columns) { -gap }
        heights.forEachIndexed { index, height ->
            // The shortest column; minBy returns the first, so the leftmost one when columns are equally high.
            val column = bottoms.indices.minBy { bottoms[it] }
            val y = bottoms[column] + gap
            if (place) {
                parent.getComponent(index).setBounds(
                    insets.left + column * columnWidth + padding,
                    insets.top + y,
                    max(columnWidth - 2 * padding, 1),
                    height,
                )
            }
            bottoms[column] = y + height
        }
        return Dimension(insets.left + columns * columnWidth + insets.right, insets.top + bottoms.max() + insets.bottom)
    }

    private companion object {
        // Unscaled pixels.
        const val MIN_COLUMN = 220
        const val MAX_COLUMN = 320
    }
}
