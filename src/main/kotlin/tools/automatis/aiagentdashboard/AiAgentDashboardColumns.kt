package tools.automatis.aiagentdashboard

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.openapi.util.Disposer
import com.intellij.platform.util.coroutines.childScope
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBScrollBar
import com.intellij.ui.components.JBScrollPane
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
import tools.automatis.aiagentdashboard.model.QueueRow
import tools.automatis.aiagentdashboard.model.QueueSide
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.queueRowsOf
import tools.automatis.aiagentdashboard.notification.RowFlashStyle
import tools.automatis.aiagentdashboard.notification.RowFlashes
import java.awt.BasicStroke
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
import java.awt.RenderingHints
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyBoundsAdapter
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JScrollBar
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.JViewport
import javax.swing.Scrollable
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.event.ChangeListener
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The columns of the AI Agent Dashboard panel, its only layout: a [ProjectBlock] for each project that is not hidden, in the
 * order of [projects]; a hidden project has no block, the title of the tool window lists the hidden projects. The blocks stand in columns: a
 * narrow panel has one column, which is then a list of the projects, and a wide panel has several. The first row of a project block
 * is the project, and below it is one row for each terminal that is listed, in the order of [ProjectEntry.terminals]. The item of a
 * row is a [ProjectEntry], a [TerminalEntry] or [QueueGroup]. While there is no block, which is when no
 * project is open, the view shows the text `No open projects`.
 *
 * The state of the model decides what a block lists:
 * - a project that the user collapsed is one row with an arrow, and
 *   a project shows the grey number of its terminals;
 * - with [AiAgentDashboardModel.focusMode] on, only the terminals that [RowPresentation.isListed] lists, which are those that the
 *   usual rule lists, see [TerminalEntry.listedByAgentState], and the terminal that the focus keeps listed, see
 *   [AiAgentDashboardModel.listedForFocus], are
 *   listed: every project block is its header row, with the name of the project and the summary of the terminals that are not listed
 *   (the icon of work while an agent of the project works, see [ProjectEntry.focusSummary]), and the rows of the listed terminals
 *   below it. The collapsed state of the projects is not used, so no project has an arrow or a number, and the header row keeps no
 *   room for an arrow: its name may use that room, and its summary icon stands where the arrow would stand, in the line of the
 *   marks of the terminal rows below it.
 * The arrow of a header row, which is the platform's arrow of a tree at the right edge of the row, collapses and expands it in the model, so the columns
 * of every window show the same. Only a click on the arrow toggles; a click on the project row switches to its
 * first terminal, which [RowPointerBehaviour] does.
 *
 * The header row of a project that is collapsed and not hidden shows one icon between its text and its arrow: the most
 * important state among the terminals of the project, in the order Your Turn, Finished, Working, External Wait (the clock of
 * a background shell), see [summaryOf], and nothing when all of them are Idle or have no harness. An expanded project shows none. A gap of the icon-text gap of the row separates the text from the icon and the icon from the arrow. In Focus Mode the row has no arrow, and the icon stands in the place of the arrow. The row paints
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
 * header rows, see [ColumnRow.markLeft]. Thin lines separate the columns. The icon of a row below a project row stands under the first
 * letter of the name of that row.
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
 * **The Queue block.** While the option "Show Queue" is on and a project is not hidden, the first block is the [QueueGroup] block: a header row with
 * the bold name and the grey number of the waiting terminals (just the name while none waits), and below it one terminal row for each terminal
 * that waits for the user in a project that is not hidden, see [queueRowsOf], oldest wait first. The row is the terminal row of the project block
 * with the icon and the name of its project after the name of the terminal, in the plain text of a project row; the name is cut first when the row is narrow, then
 * dropped with the icon kept, then the icon goes too, see [fitQueueRow]; the
 * terminal stays in its own block too. A click and the menu act as on the terminal row, and a flash plays on the row of the block only, not on the row of
 * the project block; a click on a row also flashes the row of the terminal in its project block in the blue of the frame of the focus, see [RowFlashes.locate].
 * The header has no arrow and no collapse; the number of the waiting terminals is a badge after its name, see [ColumnRow.badgeBounds]. The block stands
 * on a card, see [queueCard]: a rounded rectangle with the background of the block, see [QueueLook], and a border of the colour of the lines between the
 * columns, which are not drawn next to it. The card is the column of the block, inset from its edges, when two or more columns fit (the first or the last
 * one by [queueSide], where the user moves it by dragging its header, see [queueDropPositionAt]), and the block and a space around it at the top of the list
 * with one column. No project and no terminal is dropped in the block, and no terminal is dragged out of it.
 * The user changes the width of the Queue column by dragging the edge of its card, see [QueueResizing]; the layout shares the rest of
 * the width among the project columns as without the Queue, see [planQueueColumns]. Nothing changes with one column.
 *
 * **Two scrolls.** While the Queue has a column of its own, the projects scroll in the scroll pane and the Queue does not move with them: its card is as high as the visible part of the
 * view, and its block stands at the top of that part, see [placeQueue]. The rows of a Queue that is taller than the card scroll in it, with a scroll bar of its own, see [queueScrollBar],
 * and the wheel over its column scrolls only it, see [scrollQueueByWheel]. Each area takes its scroll range from its own content: only the project columns decide the height of the view. With one column the Queue is a
 * block of the list and scrolls with it.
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
 * @param navigateFromQueue switches to the terminal of a row of the Queue, the model's switch that also asks the blue frame of the terminal to flash by default,
 *   as a click on a notification does, see [AiAgentDashboardModel.focusTerminal]
 * @param moveQueue moves the Queue block to the first or the last column, the model's by default, see [queueDropPositionAt]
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
    moveQueue: (QueueSide) -> Unit = dashboardModel::setQueueSide,
    navigateFromQueue: (projectId: String, terminalId: String) -> Unit = { projectId, terminalId ->
        dashboardModel.focusTerminal(projectId, terminalId, flashFrame = true)
    },
) : JBPanelWithEmptyText(ColumnsLayout()),
    Scrollable,
    RenameSite {
    // What the view shows now, so that a change of a flow that changes nothing for the view is ignored.
    private data class Inputs(
        val entries: List<ProjectEntry>,
        val collapsed: Set<String>,
        val focusMode: Boolean,
        // The terminal that the focus keeps listed while Focus Mode is on, and null otherwise, so that without the
        // mode a focus move does not change what the view shows.
        val focused: TerminalTarget?,
        // The terminal that is renamed while Focus Mode is on, which lists it, and null otherwise, for the same reason.
        val renaming: TerminalTarget?,
        // Whether the Queue block is listed, see [AiAgentDashboardModel.queueShown], and the side of its column.
        val queueOn: Boolean,
        val queueSide: QueueSide,
        // The width of the Queue column that the user chose, in unscaled pixels, or 0, see [AiAgentDashboardModel.queueWidth]; the layout reads it from [queueWidthUnscaled].
        val queueWidth: Int,
        // The hidden project that the user visits, which is listed as an ordinary project while the visit lasts, see [AiAgentDashboardModel.temporarilyShown].
        val shownHidden: String?,
    )

    // The scope of the view: it ends with the lifetime of the view and holds the collections of the flows, the job of the times of the waits and
    // the job of a flash.
    private val scope = service<AiAgentDashboardCoroutineScope>().scope.childScope("AiAgentDashboardColumns", Dispatchers.EDT)
    private var flashJob: Job? = null
    private var flashedRows: List<ColumnRow> = emptyList()

    private var shown: Inputs? = null
    private var visibleEntries: List<ProjectEntry> = emptyList()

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
            queueRowAt = ::queueRowAt,
            navigateFromQueue = { projectId, terminalId ->
                val target = TerminalTarget(projectId, terminalId)
                navigateFromQueue(projectId, terminalId)
                // The terminal is in its project block as well: its row flashes there, in every panel, so that the user sees whose it is.
                flashes.locate(target)
            },
            moreAnchorAt = ::moreAnchorAt,
            projectMenuOpened = { project -> dashboardModel.refreshSessionHistory(project.id) },
            terminalMenuOpened = { terminal -> dashboardModel.refreshSessionHistory(terminal.projectId) },
            onEyeClick = { projectId -> dashboardModel.setHidden(projectId, false) },
            firstQueueRow = { queueBlock?.rows?.getOrNull(1)?.key as? TerminalTarget },
        ).apply {
            afterSessionsLooked = { projectId, then -> dashboardModel.afterSessionsLooked(projectId, then) }
        }

    /** Drag and drop of the project rows and the terminal rows of the blocks. */
    internal val dragAndDrop =
        RowDragAndDrop(
            this,
            parentDisposable,
            ::projectAt,
            ::draggableTerminalAt,
            ::projectDropPositionAt,
            ::terminalDropPositionAt,
            moveProject,
            moveTerminal,
            queueHeaderAt = ::queueHeaderAt,
            queueDropPositionAt = ::queueDropPositionAt,
            moveQueue = moveQueue,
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

    // The viewport that the view is in, which tells that it scrolled or changed its size, so that the Queue column is put in the visible part again at once.
    private var pinnedTo: JViewport? = null
    private val viewportListener = ChangeListener { placeQueue() }

    /**
     * The scroll bar of the Queue column: the platform's, inside the column at the right edge of its card, visible only while the rows of the Queue are
     * taller than the card. It is the first child of the view, so that it is painted over the blocks, and it is laid out with the Queue block, see [placeQueue]. Its model is the
     * scroll position of the Queue, see [queueScrollOffset].
     */
    internal val queueScrollBar: JBScrollBar = QueueScrollBar()

    // How far the rows of the Queue block are scrolled up, in pixels: always between 0 and what the rows need beyond the card. Zero without a column of its own.
    private var queueScroll = 0

    // True while the layout writes the model of the bar, so that its own change is not taken for the user's.
    private var settingBar = false

    /** The blocks: the Queue block first when it is listed, then the projects in their order. */
    internal val blocks: List<ProjectBlock> get() = components.filterIsInstance<ProjectBlock>()

    // The first child of the view is the scroll bar of the Queue, see [queueScrollBar]: it is painted over the blocks, and the blocks are the children after it.
    private val firstBlock: Int get() = if (queueScrollBar.parent === this) 1 else 0

    /** The number of the blocks, which are the children of the view after the scroll bar of the Queue. */
    internal val blockCount: Int get() = componentCount - firstBlock

    /** The block with the number [index] in the order of the blocks. */
    internal fun blockAt(index: Int): ProjectBlock = getComponent(firstBlock + index) as ProjectBlock

    /** The Queue block, or null while it is not listed. It is always the first component, whatever its side, see [ColumnsLayout]. */
    internal val queueBlock: ProjectBlock? get() =
        if (blockCount > 0) {
            blockAt(0).takeIf { it.key === QueueGroup }
        } else {
            null
        }

    /**
     * The width of the Queue column that the user chose, in unscaled pixels, or 0 while none was chosen, which the layout reads; it clamps it to
     * what fits and keeps the value, see [planQueueColumns]. A change lays the view out again.
     */
    internal var queueWidthUnscaled: Int = 0
        set(value) {
            if (field == value) return
            field = value
            revalidate()
            repaint()
        }

    /**
     * The side of the column of the Queue block, which the layout reads. A change lays the view out again.
     */
    internal var queueSide: QueueSide = QueueSide.LEFT
        set(value) {
            if (field == value) return
            field = value
            revalidate()
            repaint()
        }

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
            for (block in blocks) for (row in block.components) (row as ColumnRow).markScale = value
        }

    override fun addNotify() {
        super.addNotify()
        screenScale = JBUIScale.sysScale(this)
    }

    // The view finds out which viewport it is in when it is added to one, which needs no window: the viewport tells the view that it scrolled or changed its size.
    private val parentListener =
        HierarchyListener { event ->
            if (event.changeFlags and HierarchyEvent.PARENT_CHANGED.toLong() != 0L && event.changed === this) pinTo(parent as? JViewport)
        }

    private fun pinTo(viewport: JViewport?) {
        if (viewport === pinnedTo) return
        pinnedTo?.removeChangeListener(viewportListener)
        pinnedTo = viewport
        viewport?.let {
            // The Queue column stands still while the projects scroll, which a viewport that copies the pixels it keeps (the blit mode) cannot show: it would
            // move the pixels of the Queue with the projects until the next paint. The view paints in full after every scroll.
            it.scrollMode = JViewport.SIMPLE_SCROLL_MODE
            it.addChangeListener(viewportListener)
        }
        placeQueue()
    }

    /**
     * The tint of the card of the block of the project of this window, or null for no card: the colour of the project on the background of the
     * theme, see [PanelTint]. A change gives it to the block and paints the view again.
     */
    internal var cardTint: Color? = null
        set(value) {
            if (field == value) return
            field = value
            for (block in blocks) block.card = cardOf(block.key)
            repaint()
        }

    private fun cardOf(key: Any): Color? = if (key == currentProjectId) cardTint else null

    // The card that the layout left as it was last, so that a block that moves or changes its size has the old card painted over.
    private var laidOutCard: Rectangle? = null

    /**
     * The card of the block of the project of this window in the coordinates of the view, or null while there is none: the project is not listed
     * (hidden, or left out by Focus Mode) or there is no tint. It is the block, one row of a collapsed project or the header with its rows,
     * inflated by [CURRENT_CARD_INSET_X] and [CURRENT_CARD_INSET_Y], which is less than the padding of the column and the gap between two blocks,
     * so it touches no line between the columns, no other block and no card of the Queue.
     */
    internal fun currentCard(): Rectangle? {
        if (cardTint == null) return null
        val block = blocks.firstOrNull { it.card != null } ?: return null
        val x = JBUI.scale(CURRENT_CARD_INSET_X)
        val y = JBUI.scale(CURRENT_CARD_INSET_Y)
        return Rectangle(block.x - x, block.y - y, block.width + 2 * x, block.height + 2 * y)
    }

    /** Paints the old place of the card and its new one again after a layout that moved or resized it, so that no part of the old card stays. */
    internal fun repaintCardAfterLayout() {
        val now = currentCard()
        val old = laidOutCard
        if (now == old) return
        laidOutCard = now
        old?.let { repaint(it) }
        now?.let { repaint(it) }
    }

    init {
        background = JBUI.CurrentTheme.Tree.BACKGROUND
        foreground = JBUI.CurrentTheme.Tree.FOREGROUND
        border = JBUI.Borders.empty(TOP_PADDING, 0, BOTTOM_PADDING, 0)
        // The tooltip of a row is found by the position of the pointer.
        val toolTips = ToolTipTracking(this)
        addHierarchyListener(parentListener)
        queueScrollBar.isVisible = false
        queueScrollBar.model.addChangeListener {
            if (!settingBar && queueScrollBar.model.value != queueScroll) {
                queueScroll = queueScrollBar.model.value.coerceIn(0, queueScrollLimit())
                placeQueue()
            }
        }
        // The first child: the bar is painted over the Queue block, which stands under it.
        add(queueScrollBar, 0)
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
            removeHierarchyListener(parentListener)
            pinTo(null)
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
                dashboardModel.focusMode,
                dashboardModel.listedForFocus,
                renaming,
                dashboardModel.queueShown,
                dashboardModel.queueSide,
                dashboardModel.queueWidth,
                dashboardModel.temporarilyShown,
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
            // The flash that shows where a terminal is, after a click on its row of the Queue, has the blue of the frame of the focus.
            val colour = (if (level.locating) JBUI.CurrentTheme.DefaultTabs.underlineColor() else StateColours.of(level.state)) ?: continue
            val alpha = RowFlashStyle.alpha(level.strength, bright)
            for (row in rowsToFlash(level.target, level.locating)) {
                if (alpha <= (now[row]?.alpha ?: 0)) continue
                now[row] = Color(colour.red, colour.green, colour.blue, alpha)
            }
        }
        for (row in flashedRows) if (row !in now) row.flash = null
        for ((row, colour) in now) row.flash = colour
        flashedRows = now.keys.toList()
        return levels.isNotEmpty()
    }

    // While the Queue block lists the terminal, only its row there flashes, which is where the eye looks, and its row in the project block does not.
    // Otherwise the row of the terminal in its project block flashes, or the row of the project when the terminal has none.
    // The flash that shows where a terminal is ([locating]) is for the row of its project block only: it is the row that the user looks for.
    private fun rowsToFlash(
        target: TerminalTarget,
        locating: Boolean = false,
    ): List<ColumnRow> {
        if (!locating) queueBlock?.rows?.firstOrNull { it.key == target }?.let { return listOf(it) }
        val block = components.firstOrNull { it is ProjectBlock && it.key == target.projectId } as ProjectBlock? ?: return emptyList()
        return listOf(block.rows.firstOrNull { it.key == target.terminalId } ?: block.header)
    }

    /** Looks at the time of the wait of every terminal row and repaints the rows whose text changed. The job of the view calls it. */
    internal fun refreshWaits() {
        for (block in blocks) for (row in block.components) (row as ColumnRow).refreshWait()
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
        // The row of the project block first: the field belongs where the terminal stands among its own. A terminal that has no row there, because its
        // project is collapsed, is renamed in the Queue block.
        val row =
            blocks
                .sortedBy { it.key === QueueGroup }
                .firstNotNullOfOrNull { block -> block.rows.firstOrNull { terminalOf(it) == target } } ?: return false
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
     * header of the Queue. It is the terminal that a click and the context menu act on.
     */
    fun terminalAt(
        x: Int,
        y: Int,
    ): TerminalTarget? = rowAt(x, y)?.let(::terminalOf)

    /** The terminal of the row, or null when the row is a project or the header of the Queue. */
    private fun terminalOf(row: ColumnRow): TerminalTarget? {
        val terminal = row.item as? TerminalEntry ?: return null
        // A row of the Queue block knows its project. In another block the first row of the block of a terminal is a project row.
        val projectId = row.project?.id ?: ((row.parent as ProjectBlock).header.item as ProjectEntry).id
        return TerminalTarget(projectId, terminal.id)
    }

    /** The terminal that a drag that starts at the point ([x], [y]) carries: the terminal of a project block. A row of the Queue block is not dragged. */
    private fun draggableTerminalAt(
        x: Int,
        y: Int,
    ): TerminalTarget? = rowAt(x, y)?.takeIf { it.project == null }?.let(::terminalOf)

    // Whether the point ([x], [y]) is on a terminal row of the Queue block, which the click switches from.
    private fun queueRowAt(
        x: Int,
        y: Int,
    ): Boolean = rowAt(x, y)?.let { it.project != null } == true

    /** Whether the point ([x], [y]) is on the header row of the Queue block, which the user drags to move the block. */
    internal fun queueHeaderAt(
        x: Int,
        y: Int,
    ): Boolean = rowAt(x, y)?.item === QueueGroup

    /**
     * What is at the point ([x], [y]), or null when no row is there: the row, identified by the id of a project, a
     * [TerminalTarget] for a terminal, or [QueueGroup] for the header of the Queue, and its part, the arrow of a header row, where it shows one, or the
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
                row.eyeContains(inRow) -> RowPart.EYE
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
                val projectId = row.project?.id ?: (block.header.item as? ProjectEntry)?.id
                row.marked = terminal != null && projectId != null && focused?.matches(projectId, terminal.id) == true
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
     * line. A view with no visible part offers no place. The column of the Queue block, when it has one of its own, offers none either.
     */
    internal fun projectDropPositionAt(point: Point): DropPosition? {
        if (inOneColumn()) return projectDropPositionInOneColumn(point)
        // A project is never dropped into the Queue column, whatever is under the pointer there.
        if (queueColumnContains(point.x)) return null
        // One pass over the children, which are read in place: this runs for every mouse move of a drag. The project blocks
        // come first and the Hidden block, when there is one, is the last. The blocks of a column are in the order of their
        // tops.
        var last: ProjectBlock? = null
        var target: ProjectBlock? = null
        var targetIndex = -1
        var nextTop = -1
        for (index in 0 until blockCount) {
            val block = blockAt(index)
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
        val next = if (targetIndex + 1 < blockCount) blockAt(targetIndex + 1) else null
        return positionAtEdge(target, right = true, beforeProjectId = next?.key as? String)
    }

    /**
     * Whether the Queue block has a column of its own, which is when it is listed and the layout stands the other blocks in other columns. With one
     * column the Queue block is the first block of the list, and has no column of its own.
     */
    internal fun queueHasOwnColumn(): Boolean {
        val queue = queueBlock ?: return false
        if (blockCount < 2) return false
        for (index in 1 until blockCount) if (blockAt(index).x == queue.x) return false
        return true
    }

    /**
     * The x of the separator line between the Queue column and its neighbour, in the coordinates of the view: the right edge of the column while
     * the Queue is on the left, its left edge while it is on the right. Null while the Queue block has no column of its own.
     */
    internal fun queueEdgeX(): Int? {
        val card = queueCard()?.takeIf { queueHasOwnColumn() } ?: return null
        return if (queueSide == QueueSide.RIGHT) card.x else card.x + card.width
    }

    /**
     * The card of the Queue block in the coordinates of the view, or null while the block is not listed. With a column of its own the card is the column
     * inset by [CARD_INSET] from its edges on all four sides; with one column it is the block and a space of [CARD_INSET] around it, as wide as the view
     * less the inset on both sides. The rows keep their places in the block, which is in the card with at least [CARD_INSET] of room on every side.
     */
    internal fun queueCard(): Rectangle? {
        val queue = queueBlock ?: return null
        val inset = JBUI.scale(CARD_INSET)
        if (queueHasOwnColumn()) {
            val padding = JBUI.scale(COLUMN_PADDING)
            val (top, visibleHeight) = visibleSpan()
            val columnWidth = queue.width + 2 * padding - 2 * inset
            return Rectangle(queue.x - padding + inset, top + inset, columnWidth, max(visibleHeight - 2 * inset, 1))
        }
        return Rectangle(inset, max(queue.y - inset, 0), max(width - 2 * inset, 1), queue.height + 2 * inset)
    }

    /**
     * Gives the wheel event [event], which is at [point] in the coordinates of the view, to the Queue when [point] is in the column of the Queue while the Queue has a column of its
     * own; returns whether it did. The event is consumed then, also when the Queue fits or is at its end, so that the wheel over the Queue never moves the projects. The scroll pane of the
     * projects asks first, see [ProjectsScrollPane]: the view takes no wheel events itself, because AWT passes a wheel event to the parents of a component only when the component takes none.
     * A horizontal movement, which comes as the wheel with Shift, scrolls nothing: the Queue scrolls only vertically.
     */
    internal fun scrollQueueByWheel(
        event: MouseWheelEvent,
        point: Point,
    ): Boolean {
        if (!queueHasOwnColumn() || !queueColumnContains(point.x)) return false
        if (queueScrolls() && !event.isShiftDown && !queueScrollBar.handleMouseWheelEvent(event)) {
            // The bar does not take the event, which it does not while the view is not showing or the smooth scrolling is off: scroll by the amount that the event asks.
            val step =
                if (event.scrollType == MouseWheelEvent.WHEEL_UNIT_SCROLL) {
                    event.unitsToScroll * JBUI.CurrentTheme.Tree.rowHeight()
                } else {
                    event.wheelRotation * queueArea()
                }
            if (step != 0) scrollQueueTo(queueScroll + step)
        }
        event.consume()
        return true
    }

    /** How far the rows of the Queue are scrolled up now, in pixels, which is at most [queueScrollRange]. */
    internal val queueScrollOffset: Int get() = queueScroll

    /** What the rows of the Queue need beyond the height of its card: how far they can be scrolled. Zero while the Queue fits or has no column of its own. */
    internal val queueScrollRange: Int get() = queueScrollLimit()

    /** Whether the Queue scrolls on its own, which is while its rows are taller than its card. */
    internal fun queueScrolls(): Boolean = queueHasOwnColumn() && queueScrollLimit() > 0

    /** Scrolls the rows of the Queue to [offset] pixels, cut to the range. Nothing else is scrolled. */
    internal fun scrollQueueTo(offset: Int) {
        val clamped = offset.coerceIn(0, queueScrollLimit())
        if (clamped == queueScroll) return
        queueScroll = clamped
        placeQueue()
    }

    /** Scrolls the Queue as little as it takes to show the part [rect] of its block, which is in the coordinates of the block. A request of a row that is cut. */
    internal fun revealInQueue(rect: Rectangle) {
        val queue = queueBlock ?: return
        when {
            rect.y < 0 -> scrollQueueTo(queueScroll + rect.y)
            rect.y + rect.height > queue.height -> scrollQueueTo(queueScroll + rect.y + rect.height - queue.height)
        }
    }

    // The top of the visible part of the view and its height: the part that the viewport shows, or the whole view without one.
    private fun visibleSpan(): Pair<Int, Int> {
        val viewport = parent as? JViewport ?: return 0 to height
        return viewport.viewPosition.y to viewport.extentSize.height
    }

    // The height of the room that the rows of the Queue have: the visible part of the view less the padding at its top and at its bottom.
    private fun queueArea(): Int = max(visibleSpan().second - insets.top - insets.bottom, 1)

    private fun queueScrollLimit(): Int {
        val queue = queueBlock?.takeIf { queueHasOwnColumn() } ?: return 0
        return max(queue.preferredSize.height - queueArea(), 0)
    }

    // The bar of the Queue lies over the Queue block, the card and the margin of the card, so while it is shown the view does not tile its children: a repaint of a row or of the block, which is
    // opaque, would otherwise start at the block and paint over the bar, and the bar would be gone until something paints it again.
    override fun isOptimizedDrawingEnabled(): Boolean = !queueScrollBar.isVisible

    // The room that the bar of the Queue takes from its rows, which is the width of the bar while the bar is opaque, as the bar of the projects is, and nothing while it floats.
    private fun queueBarRoom(): Int = if (barsTakeRoom()) queueScrollBar.preferredSize.width else 0

    // Whether the scroll bar of the projects is opaque, which the look of the system decides (the macOS that always shows the bars does) and the Queue follows.
    private fun barsLookOpaque(): Boolean =
        (SwingUtilities.getAncestorOfClass(JScrollPane::class.java, this) as? JScrollPane)?.let {
            it.verticalScrollBar?.isOpaque == true ||
                verticalBarTakesRoom(it)
        } ==
            true

    // Whether the scroll bar of the projects takes room, which the Queue follows, so that its bar looks as the one next to it.
    private fun barsTakeRoom(): Boolean =
        (SwingUtilities.getAncestorOfClass(JScrollPane::class.java, this) as? JScrollPane)?.let(::verticalBarTakesRoom) == true

    /**
     * Puts the Queue column in the visible part of the view, which is the part that the viewport shows: the card is as high as that part less its inset at the top
     * and at the bottom, the Queue block stands in it at the top of the visible part, as high as its rows or as the room it has, and the rows are shifted up by the scroll
     * position of the Queue, which is cut to what the rows need. The bar of the Queue is shown while they need something. The layout calls it, and so does every
     * change of the viewport, so the column does not move while the projects scroll, and the projects do not move while the Queue scrolls. Without a column of
     * its own for the Queue, the Queue block is a block of the list and nothing is done.
     */
    internal fun placeQueue() {
        val queue = queueBlock
        if (queue == null || !queueHasOwnColumn()) {
            queueScroll = 0
            queueScrollBar.isVisible = false
            queue?.let {
                it.scrollOffset = 0
                it.rightRoom = 0
            }
            return
        }
        val top = visibleSpan().first
        val area = queueArea()
        val content = queue.preferredSize.height
        val limit = max(content - area, 0)
        queueScroll = queueScroll.coerceIn(0, limit)
        val scrolls = limit > 0
        // The bar looks as the one of the projects, which the look of the system sets: a bar that is not opaque paints its thumb only while it is animated, as a floating bar does.
        queueScrollBar.isOpaque = barsLookOpaque()
        queue.scrollOffset = queueScroll
        queue.rightRoom = if (scrolls) queueBarRoom() else 0
        queue.setBounds(queue.x, top + insets.top, queue.width, min(content, area))
        queue.doLayout()
        val card = queueCard()
        if (!scrolls || card == null) {
            queueScrollBar.isVisible = false
        } else {
            val arc = JBUI.scale(CARD_ARC)
            val width = queueScrollBar.preferredSize.width
            queueScrollBar.unitIncrement = JBUI.CurrentTheme.Tree.rowHeight()
            queueScrollBar.blockIncrement = area
            settingBar = true
            try {
                queueScrollBar.model.setRangeProperties(queueScroll, min(area, content), 0, content, false)
            } finally {
                settingBar = false
            }
            queueScrollBar.setBounds(card.x + card.width - width - JBUI.scale(1), card.y + arc / 2, width, max(card.height - arc, 1))
            queueScrollBar.isVisible = true
        }
        // The card follows the visible part of the view, and so do the pixels around the rows that moved.
        repaintCardAfterLayout()
        followPointerAfterLayout()
    }

    /**
     * The x of the right edge of the area of the projects in the coordinates of the view, where their scroll bar stands: the right edge of the view, or the left edge of
     * the column of the Queue while the Queue has a column of its own on the right, so that the bar is next to the Queue and not behind it. It is the whole width of the view, not the
     * width less the right inset: on Windows and Linux the platform gives the view an inset of the width of a floating bar, so that the content does not lie under the bar, and the bar
     * stands in that inset, as it does in a plain scroll pane.
     */
    internal fun projectAreaRight(): Int {
        val queue = queueBlock?.takeIf { queueSide == QueueSide.RIGHT && queueHasOwnColumn() } ?: return width
        return queue.x - JBUI.scale(COLUMN_PADDING)
    }

    /** The resizing of the Queue column by its edge, see [QueueResizing]. */
    internal val queueResizing =
        QueueResizing(
            this,
            parentDisposable,
            ::queueEdgeX,
            { queueBlock?.let { it.width + 2 * JBUI.scale(COLUMN_PADDING) } ?: 0 },
            { queueSide == QueueSide.RIGHT },
            { JBUI.scale(MIN_COLUMN) },
            { width - insets.left - insets.right - JBUI.scale(MIN_COLUMN) },
            dashboardModel::setQueueWidth,
            {
                if (eyeCursorShown) {
                    java.awt.Cursor.getPredefinedCursor(
                        java.awt.Cursor.HAND_CURSOR,
                    )
                } else {
                    java.awt.Cursor.getDefaultCursor()
                }
            },
        )

    // Whether the x is in the column of the Queue block, with the padding on both of its sides, when the block has a column of its own.
    private fun queueColumnContains(x: Int): Boolean {
        val queue = queueBlock?.takeIf { queueHasOwnColumn() } ?: return false
        val padding = JBUI.scale(COLUMN_PADDING)
        return x >= queue.x - padding && x < queue.x + queue.width + padding
    }

    /**
     * Where the Queue block that is dropped at [point] goes, or null when it cannot go there: it has no column of its own (one column fits, or it
     * is not listed). There are two places, the first column and the last column, whichever the pointer is over: the first column when [point] is
     * in the left half of the columns, and the last column when it is in the right half, see [DropPosition.side]. The line is the vertical line at the left
     * edge of the first column or the right edge of the last one, over the height of the columns, cut to the visible rectangle.
     */
    internal fun queueDropPositionAt(point: Point): DropPosition? {
        if (!queueHasOwnColumn()) return null
        val padding = JBUI.scale(COLUMN_PADDING)
        val all = blocks
        val left = all.minOf { it.x } - padding
        val right = all.maxOf { it.x + it.width } + padding
        val side = if (point.x < (left + right) / 2) QueueSide.LEFT else QueueSide.RIGHT
        val thickness = JBUI.scale(DROP_LINE_THICKNESS)
        val x = if (side == QueueSide.LEFT) left else right
        // The columns reach from the top to the bottom of the visible part: the Queue stands in it, and the projects fill the view.
        val visible = visibleRect
        val line = visibleMarker(Rectangle(x - thickness / 2, visible.y, thickness, visible.height), visible)
        return line?.let { DropPosition(null, it, side) }
    }

    /** Whether the layout stands all the blocks in one column, which is true also while there is no block. */
    private fun inOneColumn(): Boolean {
        for (index in 1 until blockCount) if (blockAt(index).x != blockAt(0).x) return false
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
        for (index in 0 until blockCount) {
            val block = blockAt(index)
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
        // A terminal is dropped among the terminals of its own project block, never in the Queue block, whose order is the one of the waits.
        val block = row.parent as ProjectBlock
        if (row.project != null || (block.header.item as ProjectEntry).id != dragged.projectId) return null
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

    /** The tooltip of the row at the pointer; over the eye of a visited hidden project it is the one of the eye, "Unhide project". */
    override fun getToolTipText(event: MouseEvent): String? {
        val row = rowAt(event.x, event.y) ?: return null
        if (row.eyeContains(SwingUtilities.convertPoint(this, event.x, event.y, row).x)) {
            return AiAgentDashboardBundle.message("aiAgentDashboard.hiddenVisit.eye.tooltip")
        }
        return row.currentToolTip()
    }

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
        // The eye of a visited hidden project is a click area too: it has the hover of a button, and the pointer is the hand over it.
        val overEye = row?.let { it.eyeContains(SwingUtilities.convertPoint(this, visible, it).x) } == true
        row?.eyeHovered = overEye
        if (overEye != eyeCursorShown) {
            eyeCursorShown = overEye
            cursor = if (overEye) java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR) else java.awt.Cursor.getDefaultCursor()
        }
    }

    // Whether the pointer is over the eye of a visited hidden project, so the cursor of the view is the hand.
    private var eyeCursorShown = false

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
        }
    }

    private fun refresh() {
        val focusMode = dashboardModel.focusMode.value
        val inputs =
            Inputs(
                projects.value,
                dashboardModel.collapsedProjects.value,
                focusMode,
                if (focusMode) dashboardModel.listedForFocus.value else null,
                if (focusMode) renaming.value else null,
                dashboardModel.queueShown.value,
                dashboardModel.queueSide.value,
                dashboardModel.queueWidth.value,
                dashboardModel.temporarilyShown.value,
            )
        if (inputs == shown) return
        shown = inputs
        showEntries(inputs)
    }

    /**
     * Brings the blocks to [inputs] by id and keeps the component of every block and row that stays. Only the rows that
     * change are filled again. A project that is hidden loses its block, and one that is shown again gets a new one.
     * Precondition: the project ids are unique (the registry guarantees it), and so are the terminal ids.
     */
    private fun showEntries(inputs: Inputs) {
        val oldVisible = visibleEntries
        // A hidden project has a block only while the user visits it.
        val visible = inputs.entries.filter { !it.hidden || it.id == inputs.shownHidden }
        queueSide = inputs.queueSide
        // The setter lays the view out again when the width changes.
        queueWidthUnscaled = inputs.queueWidth
        visibleEntries = visible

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
                        RowPresentation.projectCount(looksVisible(entry), collapsed),
                        arrow,
                        RowPresentation.projectSummary(looksVisible(entry), collapsed, inputs.focusMode),
                    )
                BlockSpec(entry.id, listOf(header) + if (collapsed) emptyList() else listed.map { RowSpec(it.id, it, null, Arrow.NONE) })
            }
        // The Queue block lists the terminals that wait, in the projects that are not hidden. It has no use without a project that is not hidden.
        val queueBlock =
            if (inputs.queueOn && visible.isNotEmpty()) {
                val queued = queueRowsOf(visible)
                val count = queued.size.takeIf { it > 0 }?.toString()
                BlockSpec(
                    QueueGroup,
                    listOf(RowSpec(HEADER, QueueGroup, count, Arrow.NONE)) +
                        queued.map {
                            RowSpec(
                                TerminalTarget(it.project.id, it.terminal.id),
                                it.terminal,
                                null,
                                Arrow.NONE,
                                project = it.project,
                            )
                        },
                )
            } else {
                null
            }
        var structureChanged = false
        val blocksChanged =
            syncComponents(
                this,
                listOfNotNull(queueBlock) + projectBlocks,
                BlockSpec::key,
                ProjectBlock::key,
                { ProjectBlock(it.key).also { block -> block.card = cardOf(block.key) } },
                firstBlock,
                { it is ProjectBlock },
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
                                project = it.project,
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
                        val oldProject = row.project
                        row.item = rowSpec.item
                        row.project = rowSpec.project
                        val changed =
                            row.count != rowSpec.count || row.arrow != rowSpec.arrow || oldProject?.name != rowSpec.project?.name ||
                                contentChanged(old, rowSpec.item, oldVisible)
                        row.count = rowSpec.count
                        row.arrow = rowSpec.arrow
                        if (changed) {
                            fill(row)
                        } else {
                            // A change of the state alone is not a change of the content: it paints the icon, and it lays nothing out. The tooltip has the state.
                            (rowSpec.item as? TerminalEntry)?.let {
                                row.agentIcon.state = it.agentState
                                if (it != old) row.toolTip = RowPresentation.terminalToolTip(it)
                            }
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
    ): Boolean =
        when (new) {
            is ProjectEntry -> {
                RowPresentation.projectRowChanged(old as ProjectEntry, new, oldVisible, visibleEntries)
            }

            is TerminalEntry -> {
                RowPresentation.terminalRowChanged(old as TerminalEntry, new)
            }

            // The header of the Queue block shows the number of the rows, which is the count of its row.
            else -> {
                false
            }
        }

    // A hidden project that is visited looks as an ordinary project in its row; its item stays the entry of the model, so that the menu of the row knows it is hidden.
    private fun looksVisible(entry: ProjectEntry): ProjectEntry = if (entry.hidden) entry.copy(hidden = false) else entry

    /** Fills the row with what its item shows, in place of what it showed. */
    private fun fill(row: ColumnRow) {
        row.clear()
        row.toolTip = null
        when (val item = row.item) {
            is ProjectEntry -> {
                // A hidden project that is in the columns is visited: its row says it is hidden, in grey text, with the eye and the tooltip.
                row.hiddenVisit = item.hidden
                RowPresentation.customizeProject(
                    row,
                    looksVisible(item),
                    currentProjectId,
                    visibleEntries,
                    row.count,
                    hiddenVisit = item.hidden,
                )
                if (item.hidden) row.toolTip = AiAgentDashboardBundle.message("aiAgentDashboard.hiddenVisit.tooltip")
            }

            is TerminalEntry -> {
                row.agentIcon.state = item.agentState
                RowPresentation.customizeTerminal(row, item, row.agentIcon, row.project)
                row.toolTip = RowPresentation.terminalToolTip(item)
            }

            else -> {
                RowPresentation.customizeQueue(row)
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
        first: Int = 0,
        managed: (Component) -> Boolean = { true },
        update: (C, T) -> Unit,
    ): Boolean {
        var changed = false
        val newKeys = items.mapTo(HashSet(), keyOf)
        for (index in parent.componentCount - 1 downTo 0) {
            val child = parent.getComponent(index)
            if (managed(child) && componentKeyOf(child as C) !in newKeys) {
                parent.remove(index)
                changed = true
            }
        }
        val existing = parent.components.filter(managed).associateBy { componentKeyOf(it as C) }
        items.forEachIndexed { index, item ->
            val component = (existing[keyOf(item)] as C?) ?: create(item)
            // Adding a child that is in the container already moves it.
            val place = first + index
            if (place >= parent.componentCount || parent.getComponent(place) !== component) {
                parent.add(component, place)
                changed = true
            }
            update(component, item)
        }
        return changed
    }

    /**
     * The vertical lines between the columns that hold blocks, from the places of the laid-out blocks: one line at the left edge of every column but the first,
     * a padding before its blocks. There is none before the first column or after the last one. The lines run over the whole height of the view, the height
     * of the viewport while the content is shorter and the height of the content when it is taller and scrolls, with the inset of the card of the Queue at the top and at the
     * bottom, so that they line up with the card, with the Queue or without it.
     */
    internal fun separators(): List<Rectangle> {
        val blocks = blocks
        val padding = JBUI.scale(COLUMN_PADDING)
        val thickness = JBUI.scale(1)
        val inset = JBUI.scale(CARD_INSET)
        // The card of the Queue column has its own border, which stands where the line next to it would be. The Queue column does not scroll with the projects,
        // so the height of the lines is the one of the project blocks.
        val queue = queueBlock?.takeIf { queueHasOwnColumn() }
        val bottom = blocks.filter { it !== queue }.maxOfOrNull { it.y + it.height } ?: 0
        val lineHeight = max(height, bottom + inset) - 2 * inset
        val edges = queue?.let { setOf(it.x - padding, it.x + it.width + padding) } ?: emptySet()
        return blocks
            .map { it.x - padding }
            .distinct()
            .sorted()
            .drop(1)
            .filterNot { it in edges }
            .map { Rectangle(it, inset, thickness, lineHeight) }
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
        paintCurrentCard(g)
        paintQueueCard(g)
        g.color = JBUI.CurrentTheme.ToolWindow.headerBorderBackground()
        for (line in separators()) g.fillRect(line.x, line.y, line.width, line.height)
    }

    // The block of the project of this window stands on a card of the tint of its project, in the shape of the card of the Queue block: the rounded
    // rectangle of [currentCard], painted under the rows, with the edges smoothed.
    private fun paintCurrentCard(g: Graphics) {
        val card = currentCard() ?: return
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = JBUI.scale(CARD_ARC)
            g2.color = cardTint
            g2.fillRoundRect(card.x, card.y, card.width, card.height, arc, arc)
        } finally {
            g2.dispose()
        }
    }

    // The Queue block stands on a card: a rounded rectangle with the background of the block and a border of the colour of the lines between the columns,
    // see [queueCard]. It is painted under the rows, with the edges smoothed.
    private fun paintQueueCard(g: Graphics) {
        val card = queueCard() ?: return
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = JBUI.scale(CARD_ARC)
            g2.color = QueueLook.background(background ?: JBUI.CurrentTheme.Tree.BACKGROUND)
            g2.fillRoundRect(card.x, card.y, card.width, card.height, arc, arc)
            g2.color = JBUI.CurrentTheme.ToolWindow.headerBorderBackground()
            val line = JBUI.scale(1)
            g2.stroke = BasicStroke(line.toFloat())
            g2.drawRoundRect(card.x + line / 2, card.y + line / 2, card.width - line, card.height - line, arc, arc)
        } finally {
            g2.dispose()
        }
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
        // The project of a row of the Queue block.
        val project: ProjectEntry? = null,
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

/** The item of the header row of the Queue block, and the key of the block. */
internal object QueueGroup

/**
 * How the Queue block looks: its background is the background of the editor of the current theme when that differs clearly from the background of
 * the panel (white in the light theme and the darker shade in the dark themes of the new UI). A theme whose editor and tool windows share one
 * background (the Islands themes) would show no difference, so the block gets the background of the panel shifted by a small step, lighter in a
 * dark theme and darker in a light one. The colours are read each time that the block paints, so a change of the theme shows at once.
 */
internal object QueueLook {
    /** The smallest difference of luminance (0 to 255) between the editor and the panel that counts as visible. */
    const val VISIBLE_DIFFERENCE = 5.0

    /** The share of white, or of black, that is mixed into the background of the panel when the editor does not differ from it. */
    const val SHIFT = 0.05

    private const val RED = 0.299
    private const val GREEN = 0.587
    private const val BLUE = 0.114
    private const val DARK_BELOW = 128.0
    private const val CHANNEL_MAX = 255

    /** The background of the Queue block for the [panel] background of the view, with the background of the editor of the global colour scheme. */
    fun background(panel: Color): Color =
        of(
            panel,
            EditorColorsManager
                .getInstance()
                .globalScheme
                .defaultBackground,
        )

    /**
     * The colour of the block for a [panel] and an [editor] background: the [editor] one when its luminance differs from the panel's by at least
     * [VISIBLE_DIFFERENCE]; otherwise the panel mixed with white by [SHIFT] when the panel is dark, and with black by [SHIFT] when it is light.
     */
    fun of(
        panel: Color,
        editor: Color,
    ): Color {
        if (abs(luminance(editor) - luminance(panel)) >= VISIBLE_DIFFERENCE) return editor
        val target = if (luminance(panel) < DARK_BELOW) CHANNEL_MAX else 0
        return Color(mix(panel.red, target), mix(panel.green, target), mix(panel.blue, target))
    }

    private fun luminance(colour: Color): Double = RED * colour.red + GREEN * colour.green + BLUE * colour.blue

    private fun mix(
        channel: Int,
        target: Int,
    ): Int = Math.round(channel + (target - channel) * SHIFT).toInt()
}

/**
 * One project or the Queue in the columns: its first row is the [header], and the rows below it follow in order. The
 * icon of every row below the header stands under the first letter of the name of the header.
 *
 * @property key the id of the project of the block, or [QueueGroup] for the Queue block
 */
internal class ProjectBlock(
    val key: Any,
) : JPanel(BlockLayout()) {
    init {
        // The Queue block paints its own lighter background, which is also what the marks of its rows are read against.
        isOpaque = key === QueueGroup
        isFocusable = false
    }

    /**
     * The colour of the card of the block, which is the block of the project of the window while it is tinted, and null for every other block. The
     * view paints the card, which is the block and a little more, with rounded corners. The block is opaque in the same colour, so the rows
     * read their marks against it as against the Queue block; the block lies inside the rounded corners, so it covers none of the card's edge.
     */
    var card: Color? = null
        set(value) {
            if (field == value) return
            field = value
            isOpaque = key === QueueGroup || value != null
            repaint()
        }

    // The fills of the rows on the card, see [cardFill]: made again only when the card or the fill of the theme (opaque, red, green and blue in one number) is not
    // the one that they were made for.
    private var fillsOfCard = 0
    private var fillsOfPlatform = 0
    private var fillsOfForeground = 0
    private var selectionFill: Color? = null
    private var hoverFill: Color? = null

    /** The fill of the selected row, or of the row under the pointer, on the [card], for the [platform] fill of the theme that is on the view. */
    fun cardFill(
        card: Color,
        platform: Int,
        foreground: Int,
        selected: Boolean,
    ): Color {
        val selection = selectionFill
        if (selection == null || fillsOfCard != card.rgb || fillsOfPlatform != platform || fillsOfForeground != foreground) {
            val made = PanelTints.selection(card, Color(platform), Color(foreground))
            selectionFill = made
            hoverFill = PanelTints.hover(card, made)
            fillsOfCard = card.rgb
            fillsOfPlatform = platform
            fillsOfForeground = foreground
        }
        return checkNotNull(if (selected) selectionFill else hoverFill)
    }

    // The colour follows the theme at each paint.
    override fun getBackground(): Color? =
        when {
            key === QueueGroup -> QueueLook.background(panelBackground())
            card != null -> card
            else -> super.getBackground()
        }

    // The background that the view of the columns paints, which the Queue block is told apart from.
    private fun panelBackground(): Color = parent?.background ?: JBUI.CurrentTheme.Tree.BACKGROUND

    /**
     * How far the rows are shifted up, in pixels: the scroll position of the Queue block, which stands in a card that is not as high as its rows. Zero for every
     * other block. The view sets it and lays the block out again.
     */
    var scrollOffset = 0

    /** The room at the right edge of the block that the rows leave free, for the opaque scroll bar of the Queue. Zero for every other block. */
    var rightRoom = 0

    // A row of the Queue that asks to be shown, as a field that gets the focus does, is shown by scrolling the Queue and nothing else: it stands in a column that the
    // projects do not scroll.
    override fun scrollRectToVisible(rect: Rectangle) {
        val view = parent as? AiAgentDashboardColumns
        if (key === QueueGroup && view != null && view.queueHasOwnColumn()) {
            view.revealInQueue(rect)
        } else {
            super.scrollRectToVisible(rect)
        }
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
 * @property item what the row shows: a [ProjectEntry], a [TerminalEntry] or [QueueGroup]
 * @property indented whether the whole row, the icon and the text, is indented to the [indent] of the block; the first row is
 * the header
 * @property count the grey number after the name of a project, or null
 * @property arrow what the arrow of a header row shows
 * @property toolTip the tooltip of the row that does not change with the clock, or null; [currentToolTip] adds the wait
 * @param clock the wall time in milliseconds, which the time of a wait is counted against
 * @property project the project of a terminal row of the Queue block, whose name the row shows after the name of the terminal, or null for
 * every other row
 */
internal class ColumnRow(
    val key: Any,
    var item: Any,
    private val indented: Boolean,
    var count: String?,
    arrow: Arrow,
    private val clock: () -> Long = System::currentTimeMillis,
    var project: ProjectEntry? = null,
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
     * wait, as in `Claude Code · Asked 5s ago` or `Claude Code · Finished 12m ago`. It is computed from the clock when asked, so it is current also when the row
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
            if (!value) {
                moreHovered = false
                eyeHovered = false
            }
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

    /** Whether the pointer is over the eye of the row, see [eyeContains]. Set by the view with the position of the pointer. It paints the hover background of the eye. */
    var eyeHovered = false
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

    /**
     * Where the badge of the number of the waiting terminals stands, in the coordinates of the row, or null when the row shows none: only the header row of the
     * Queue block has one, and only while it has a [count]. The badge is the [CountPill] after the name of the block and a gap of [BADGE_GAP] unscaled pixels.
     */
    internal fun badgeBounds(): Rectangle? {
        val number = count?.takeIf { item === QueueGroup } ?: return null
        val name = parts().firstOrNull() ?: return null
        val left = textLeft() + getFontMetrics(fontOf(name.attributes)).stringWidth(name.text) + JBUI.scale(BADGE_GAP)
        val size = CountPill.size(this, number, getBaseFont())
        return Rectangle(left, (height - size.height) / 2, size.width, size.height)
    }

    // The badge is the pill of the plugin: a fully rounded one of the colour of links, with the number in white.
    private fun paintBadge(g: Graphics) {
        val bounds = badgeBounds() ?: return
        val number = count ?: return
        CountPill.paint(g, bounds.x, bounds.y, bounds.size, number, getBaseFont())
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
    ): Pair<List<String>, String?> = shownFit(parts, left, metricsOf, now).let { it.first.texts to it.second }

    /** What [shown] gives, with whether the icon of the project is painted between the two names of a row of the Queue, see [fitQueueRow]. */
    internal fun shownFit(
        parts: List<TextPart> = parts(),
        left: Int = textLeft(),
        metricsOf: (Font) -> FontMetrics = ::getFontMetrics,
        now: Long = clock(),
    ): Pair<QueueFit, String?> {
        val wait = if (editor == null) waitText(now) else null
        if (wait != null) {
            val room = textRight() - left - metricsOf(fontOf(WAIT_ATTRIBUTES)).stringWidth(wait) - iconTextGap
            val fit = fitWidth(parts, room, metricsOf)
            if (room >= 0 && nameStaysReadable(fit.texts.first(), parts.first().text)) return fit to wait
        }
        return fitWidth(parts, textRight() - left, metricsOf) to null
    }

    // A row of the Queue block cuts the name of its project first, then drops it and keeps the icon, then drops the icon too, see [fitQueueRow].
    private fun fitWidth(
        parts: List<TextPart>,
        room: Int,
        metricsOf: (Font) -> FontMetrics,
    ): QueueFit {
        val widthOf = { text: String, attributes: SimpleTextAttributes -> metricsOf(fontOf(attributes)).stringWidth(text) }
        val icon = placeIcon()
        return if (icon != null) {
            fitQueueRow(parts, room, JBUI.scale(PLACE_GAP) + icon.iconWidth, iconTextGap, widthOf)
        } else {
            QueueFit(fitText(parts, room, widthOf), false)
        }
    }

    // The icon of the project of a row of the Queue, the one that its project row shows; it is looked up once for a project.
    private var placeIconOf: Pair<ProjectEntry, Icon>? = null

    private fun placeIcon(): Icon? {
        val entry = project ?: return null
        placeIconOf?.takeIf { it.first == entry }?.let { return it.second }
        return RowPresentation.iconOf(entry).also { placeIconOf = entry to it }
    }

    internal fun parts(): List<TextPart> {
        val iterator = iterator()
        var index = 0
        return buildList {
            while (iterator.hasNext()) {
                val tag = getFragmentTag(index++) as? CompactText
                add(TextPart(iterator.next(), iterator.textAttributes, tag?.text, tag?.yieldsToName ?: false))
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
        val (fit, wait) = shownFit(parts, left, g::getFontMetrics, now)
        val texts = fit.texts
        val clip = g.clip
        g.clipRect(0, 0, width - ipad.right, height)
        try {
            var x = left
            texts.forEachIndexed { index, text ->
                g.font = fontOf(parts[index].attributes)
                g.color = getActiveTextColor(parts[index].attributes.fgColor)
                g.drawString(text, x, baseline)
                x += g.fontMetrics.stringWidth(text)
                // The icon of the project stands after the name of the terminal, after a small gap, and the name of the project after the icon.
                if (index == 0 && fit.iconShown) {
                    val icon = placeIcon()
                    if (icon != null) {
                        x += JBUI.scale(PLACE_GAP)
                        icon.paintIcon(this, g, x, (height - icon.iconHeight) / 2)
                        x += icon.iconWidth
                        if (texts.getOrNull(1)?.isNotEmpty() == true) x += iconTextGap
                    }
                }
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

    /**
     * Whether the row is the header of a hidden project that the user visits: it shows the eye of the Hidden button at its right end, in the place of the summary icon, and
     * the tooltip says that the project is hidden. The name is grey, see [RowPresentation.customizeProject]. A change fills the row again, so it lays nothing out here.
     */
    var hiddenVisit = false
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    // The icon at the right end of a header row: the eye of a visited hidden project, else the icon of the summary, or none.
    private fun summaryIcon(): Icon? =
        when {
            hiddenVisit -> AllIcons.General.InspectionsEye
            summary != AgentState.NONE -> AiAgentDashboardIcons.terminal(summary)
            else -> null
        }

    /**
     * The x range of the eye of the header row of a visited hidden project, in the coordinates of the row: the icon and the room of a button around it, as the "more" button
     * has, or an empty range while the row shows no eye. A click on it unhides the project, see [RowPart.EYE].
     */
    internal fun eyeArea(): IntRange {
        if (!hiddenVisit) return IntRange.EMPTY
        val room = JBUI.scale(MORE_PADDING)
        return (summaryLeft() - room) until (summaryLeft() + summaryWidth() + room)
    }

    /** Whether the x of a point of the row, in the coordinates of the row, is on the eye. */
    internal fun eyeContains(x: Int): Boolean = x in eyeArea()

    /** The width of the icon at the right end of a header row, the eye or the one of the [summary], or 0 when the row shows none. */
    internal fun summaryWidth(): Int = summaryIcon()?.iconWidth ?: 0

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
            summaryIcon() != null -> summaryLeft() - iconTextGap
            showsMore() -> moreArea().first - iconTextGap
            else -> width - ipad.right
        }

    /**
     * Whether the row shows the "more" button: the row of a project, while it is highlighted. The button opens the menu of
     * the project, as a click with the right button does, see [RowPointerBehaviour]. A terminal row shows none.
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
                    cardFill(selected = true)
                        ?: JBUI.CurrentTheme.Tree.Selection
                            .background(false)
                }

                hovered -> {
                    cardFill(selected = false)
                        ?: JBUI.CurrentTheme.Tree.Hover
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
        paintBadge(g)
        paintMark(g, highlight)
        summaryIcon()?.let {
            if (eyeHovered) {
                val area = eyeArea()
                val side = min(height, area.last - area.first + 1)
                g.color = JBUI.CurrentTheme.ActionButton.hoverBackground()
                RectanglePainter.FILL.paint(
                    g as Graphics2D,
                    area.first,
                    (height - side) / 2,
                    area.last - area.first + 1,
                    side,
                    JBUI.scale(MORE_ARC),
                )
            }
            it.paintIcon(this, g, summaryLeft(), (height - it.iconHeight) / 2)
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

    // The fill of a row on the card of its block, made from the card and from the fill that the theme gives a selected row, see [PanelTints.selection];
    // null for a row that is not on a card, which has the fill of the theme. The fill of the theme can be translucent (a white of 8%): it is the fill as
    // it is on the background of the view, so it is composed over it first, and then only its colour is read. The block keeps the fills while neither the
    // card nor that colour changes, so a paint computes nothing.
    internal fun cardFill(selected: Boolean): Color? {
        val block = parent as? ProjectBlock ?: return null
        val card = block.card ?: return null
        val behind = parent?.parent?.let { HarnessMarks.paintedBackground(it) } ?: JBUI.CurrentTheme.Tree.BACKGROUND.rgb
        val platform =
            HarnessMarks.composite(
                JBUI.CurrentTheme.Tree.Selection
                    .background(false)
                    .rgb,
                behind,
            )
        return block.cardFill(card, platform, foreground?.rgb ?: JBUI.CurrentTheme.Tree.FOREGROUND.rgb, selected)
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

        // Unscaled pixels: the gap between the name of a terminal and the icon of its project in a row of the Queue.
        const val PLACE_GAP = 12

        // Unscaled pixels: the room before the badge of the number of the Queue, see [CountPill].
        const val BADGE_GAP = 6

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

// Unscaled pixels: the room between the card of the Queue block and the edges of its column, and its rounding.
private const val CARD_INSET = 6
private const val CARD_ARC = 10

// Unscaled pixels: how far the card of the block of the project of this window reaches beyond its block. The column has a padding of
// COLUMN_PADDING on each side and two blocks of a column have BLOCK_GAP between them, so the card stays clear of both.
private const val CURRENT_CARD_INSET_X = 6
private const val CURRENT_CARD_INSET_Y = 4

// Unscaled pixels: the narrowest column.
private const val MIN_COLUMN = 220

// Unscaled pixels: the gap between two blocks of a column.
private const val BLOCK_GAP = 10

/**
 * Whether the vertical scroll bar of [pane] takes room from its view, as a bar that does not float over the view does. The platform's pane knows it itself, for it
 * decides it by the look and by the view; for any other pane it is a bar that is opaque.
 */
internal fun verticalBarTakesRoom(pane: JScrollPane): Boolean =
    if (pane is JBScrollPane) pane.verticalScrollBarNeedsSpace() else pane.verticalScrollBar?.isOpaque == true

/** The width that the arrow of a tree takes, at the right edge of a header row. */
internal fun arrowPlaceWidth(): Int = max(UIUtil.getTreeCollapsedIcon().iconWidth, UIUtil.getTreeExpandedIcon().iconWidth)

/**
 * The scroll bar of the Queue column. It is the platform's bar, which a scroll pane gives to its view; here it stands in the view itself, over the card of the Queue, and
 * the view sets its range and its place.
 */
private class QueueScrollBar : JBScrollBar(JScrollBar.VERTICAL)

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
        val block = parent as? ProjectBlock
        var y = -(block?.scrollOffset ?: 0)
        val width = max(parent.width - (block?.rightRoom ?: 0), 0)
        parent.components.forEachIndexed { index, row ->
            val height = row.preferredSize.height
            row.setBounds(0, y, width, height)
            y += height + if (index == 0) JBUI.scale(ROOM_UNDER_HEADER) else 0
        }
    }

    private companion object {
        // Unscaled pixels.
        const val ROOM_UNDER_HEADER = 3
    }
}

/**
 * The widths of the columns of a view with the Queue column: the [queueWidth] of the Queue column, the number of the columns of the project
 * blocks and their width [blockColumnWidth]; the first [remainder] of the project columns are one pixel wider, so that the columns fill the whole area
 * of the project blocks and nothing is left between them and the Queue column.
 */
internal class QueueColumnPlan(
    val queueWidth: Int,
    val blockColumns: Int,
    val blockColumnWidth: Int,
    val remainder: Int = 0,
)

/**
 * Shares [available] pixels between the Queue column and the columns of the [others] project blocks when two or more columns of [minColumn] fit.
 * The Queue column has the width that the user [chosen], at least [minColumn] and at most [available] less [minColumn], so that one project column of the minimum width
 * still fits; the stored width is clamped here and never changed, and nothing else changes it. Without a chosen width the Queue column is as wide as a project column
 * would be with the columns of equal width, at most [maxColumn]. The project columns share the whole rest of the width, the project area: as many as fit in it in the
 * minimum width (at least one, at most one for each block), and they share it equally, with no maximum, so that they always touch the Queue column and no empty strip
 * is left between them and the edge; the pixels that the division leaves make the first columns one pixel wider. Precondition: [available] is at least two
 * minimum columns and [others] is at least one.
 */
internal fun planQueueColumns(
    available: Int,
    minColumn: Int,
    maxColumn: Int,
    others: Int,
    chosen: Int?,
): QueueColumnPlan {
    val queueWidth =
        if (chosen == null) {
            min(maxColumn, available / (min(max(available / minColumn, 1) - 1, others) + 1))
        } else {
            chosen.coerceIn(minColumn, available - minColumn)
        }
    val area = available - queueWidth
    val columns = min(max(area / minColumn, 1), others)
    return QueueColumnPlan(queueWidth, columns, area / columns, area % columns)
}

/**
 * Puts the blocks in columns. The number of columns is the largest number of columns of the minimum width, [MIN_COLUMN]
 * scaled with the IDE, that fit in the width, and at least one. The blocks are placed in their order, and each one stands in
 * the column that is the shortest at that moment, the leftmost of equally short ones, a little below the block that was the
 * last one there before; so the first blocks fill the columns from the left. The columns share the width equally, with a
 * maximum of [MAX_COLUMN] scaled, and a view that has fewer blocks than columns shares the width among the columns that
 * hold a block. A view narrower than two columns of the minimum width has one column as wide as the view, with no maximum. A block
 * is narrower than its column by a padding on each side.
 *
 * The Queue block, which is always the first component, takes a column of its own when two or more columns fit and another block exists: the first
 * column, or, when [AiAgentDashboardColumns.queueSide] is right, the last one: it is at the outer edge of its side, and the project columns share all the rest
 * of the width equally, with no maximum, so that there is no empty strip anywhere, see [planQueueColumns]. The other blocks fill the other columns as
 * above, in their order. In one column the Queue block is the first block of the list.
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
        val view = parent as? AiAgentDashboardColumns
        // The Queue column is put in the visible part, which does not move with the projects; the bar of the projects goes to the edge of the project area.
        view?.placeQueue()
        (SwingUtilities.getAncestorOfClass(ProjectsScrollPane::class.java, parent) as? ProjectsScrollPane)?.placeScrollBar()
        view?.repaintCardAfterLayout()
        view?.followPointerAfterLayout()
    }

    /**
     * Arranges the blocks of [parent] in the width that [availableWidth] gives, and returns the size that the view needs.
     * The blocks get their bounds only if [place] is true. The preferred heights of the blocks are asked for once.
     */
    private fun arrange(
        parent: Container,
        place: Boolean,
    ): Dimension {
        val heights = IntArray(blockCount(parent)) { blockAt(parent, it).preferredSize.height }
        val (width, strip) = availableWidth(parent, heights)
        return arrangeIn(parent, heights, width, strip, place)
    }

    /**
     * The width that decides the number of the columns, and the strip of it that the scroll bar of the projects takes. In a scroll pane the width is the one of the pane
     * when the columns, which have the block [heights], fit in that width in the height of the pane, and otherwise the width without the room of the
     * vertical scrollbar, if the scrollbar takes room. So it depends on the size of the pane and not on whether the
     * scrollbar is shown: a scrollbar that takes room makes the view narrower, which could change the number of the columns
     * and so the height, and with the height the need for the scrollbar. A scrollbar that floats over the view leaves out
     * nothing. In a [ProjectsScrollPane] the viewport is as wide as the pane, because its bar stands at the edge of the project area, which is not always the
     * edge of the pane, and the view leaves the strip free itself: the strip is the second number, and it is zero in every other case. Without a scroll pane the
     * width is the one of the view, or the one of its viewport.
     */
    private fun availableWidth(
        parent: Container,
        heights: IntArray,
    ): Pair<Int, Int> {
        val pane = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, parent) as? JScrollPane
        if (pane != null) {
            val full = pane.width - pane.insets.left - pane.insets.right
            val bar = pane.verticalScrollBar
            val room = if (bar != null && verticalBarTakesRoom(pane)) bar.preferredSize.width else 0
            val paneHeight = pane.height - pane.insets.top - pane.insets.bottom
            val needsScrolling = room > 0 && arrangeIn(parent, heights, full, 0, place = false).height > paneHeight
            if (pane is ProjectsScrollPane) return full to (if (needsScrolling) room else 0)
            return (if (needsScrolling) full - room else full) to 0
        }
        return ((parent.parent as? JViewport)?.width ?: parent.width) to 0
    }

    /**
     * Arranges the blocks of [parent], which have the preferred [heights], in [width] pixels, of which [strip] pixels at the edge of the project area are left free for the
     * scroll bar of the projects. A [width] of zero is a view
     * that has no width yet: every block has a column of its own. The blocks get their bounds only if [place] is true.
     */
    private fun arrangeIn(
        parent: Container,
        heights: IntArray,
        width: Int,
        strip: Int,
        place: Boolean,
    ): Dimension {
        val insets = parent.insets
        if (heights.isEmpty()) return Dimension(insets.left + insets.right, insets.top + insets.bottom)
        val minColumn = JBUI.scale(MIN_COLUMN)
        // The width of the area of the blocks, which the strip is not in.
        val available = width - insets.left - insets.right - strip
        // The Queue block is the first component, whatever its side.
        val hasQueue = (blockAt(parent, 0) as ProjectBlock).key === QueueGroup
        val fitting = if (width > 0) max(available / minColumn, 1) else heights.size
        // The Queue block takes a column of its own when two or more columns fit and there is another block; else it is the first block of the list.
        val queueColumn = hasQueue && fitting >= 2 && heights.size >= 2
        val first = if (queueColumn) 1 else 0
        val view = parent as? AiAgentDashboardColumns
        val chosen = view?.queueWidthUnscaled?.takeIf { it > 0 }?.let { JBUI.scale(it) }
        val plan =
            if (queueColumn && width > 0) planQueueColumns(available, minColumn, JBUI.scale(MAX_COLUMN), heights.size - 1, chosen) else null
        // A column without a block takes no width and no room.
        val blockColumns = plan?.blockColumns ?: min(if (queueColumn) fitting - 1 else fitting, heights.size - first)
        val columnWidth =
            plan?.blockColumnWidth ?: when {
                width <= 0 -> minColumn

                // A view that is narrower than two columns has one column, which is a list: it takes all the width.
                available < 2 * minColumn -> max(available, 1)

                else -> min(JBUI.scale(MAX_COLUMN), available / (blockColumns + if (queueColumn) 1 else 0))
            }
        val queueWidth = if (queueColumn) plan?.queueWidth ?: columnWidth else 0
        // The project columns of a view with the Queue column fill the whole project area: the first [extra] of them are one pixel wider.
        val extra = plan?.remainder ?: 0
        val padding = JBUI.scale(COLUMN_PADDING)
        val gap = JBUI.scale(BLOCK_GAP)
        val queueOnRight = view?.queueSide == QueueSide.RIGHT
        // The columns of the other blocks start after the Queue column when it is the first one.
        val blocksLeft = insets.left + if (queueColumn && !queueOnRight) queueWidth else 0
        // The bottom of the last block of each column, without the padding of the view, or -gap before its first block.
        val bottoms = IntArray(blockColumns) { -gap }
        heights.forEachIndexed { index, height ->
            if (queueColumn && index == 0) {
                if (place) {
                    // On the right the Queue column stands at the right edge of the view, and the project columns fill the rest: nothing is between them.
                    val queueLeft =
                        when {
                            !queueOnRight -> insets.left
                            plan != null -> insets.left + available + strip - queueWidth
                            else -> insets.left + blockColumns * columnWidth
                        }
                    blockAt(parent, index).setBounds(
                        queueLeft + padding,
                        insets.top,
                        max(queueWidth - 2 * padding, 1),
                        height,
                    )
                }
                return@forEachIndexed
            }
            // The shortest column; minBy returns the first, so the leftmost one when columns are equally high.
            val column = bottoms.indices.minBy { bottoms[it] }
            val y = bottoms[column] + gap
            if (place) {
                blockAt(parent, index).setBounds(
                    blocksLeft + column * columnWidth + min(column, extra) + padding,
                    insets.top + y,
                    max(columnWidth + (if (column < extra) 1 else 0) - 2 * padding, 1),
                    height,
                )
            }
            bottoms[column] = y + height
        }
        // The Queue column does not scroll with the projects: its rows scroll in it, see [AiAgentDashboardColumns.placeQueue], so only the projects decide the height.
        val bottom = bottoms.maxOrNull() ?: 0
        val widest = insets.left + queueWidth + blockColumns * columnWidth + extra + strip + insets.right
        return Dimension(widest, insets.top + bottom + insets.bottom)
    }

    // The blocks are the children of the view after its scroll bar of the Queue, and all the children of any other container.
    private fun blockCount(parent: Container): Int = (parent as? AiAgentDashboardColumns)?.blockCount ?: parent.componentCount

    private fun blockAt(
        parent: Container,
        index: Int,
    ): Component = (parent as? AiAgentDashboardColumns)?.blockAt(index) ?: parent.getComponent(index)

    private companion object {
        // Unscaled pixels.
        const val MAX_COLUMN = 320
    }
}
