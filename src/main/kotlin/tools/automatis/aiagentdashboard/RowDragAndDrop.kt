package tools.automatis.aiagentdashboard

import com.intellij.ide.dnd.DnDDragStartBean
import com.intellij.ide.dnd.DnDEvent
import com.intellij.ide.dnd.DnDSupport
import com.intellij.openapi.Disposable
import com.intellij.ui.awt.RelativeRectangle
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.QueueSide
import java.awt.Point
import java.awt.Rectangle
import javax.swing.JComponent

// Unscaled pixels: the thickness of the line that shows where a dragged row goes.
internal const val DROP_LINE_THICKNESS = 2

/**
 * Where a row that is dropped goes.
 *
 * @property beforeId the id of the project, or of the terminal, that the dropped row goes before, or null when it goes after
 *   the last project that is not hidden, or after the last terminal of its project
 * @property side where the Queue block goes, for the place of the Queue block, which has no [beforeId]; null for every other place
 * @property line the thin rectangle that shows the place, between the neighbours, in the coordinates of the component, and
 *   always inside the visible part of the component, see [visibleMarker]
 */
internal class DropPosition(
    val beforeId: String?,
    val line: Rectangle,
    val side: QueueSide? = null,
)

/**
 * The marker of a place, shown on the [visible] rectangle of the view, so that a place can always be seen. The marker is
 * adjusted in place and returned, so the caller passes a rectangle that it does not use again.
 *
 * When the marker and [visible] overlap, the marker is cut to the overlap: a cut line is where the place really is. When the
 * marker is wholly outside [visible], the place is out of view, and the result is a cue that a line in the view never is: a line
 * along the edge of [visible] on the side where the marker lies, as thick as the thin side of the marker, but not thicker
 * than half of [visible] in that direction (and at least one pixel), so the cues of two opposite edges never share a pixel when
 * [visible] is at least two pixels across. For a marker above or below it is horizontal and spans the horizontal extent [spanX], [spanWidth] of the
 * place, which is the marker's own by default, cut to [visible], or the whole edge when nothing of it is in [visible]; for a
 * marker left or right it is vertical and spans the vertical extent of the marker that is in [visible].
 *
 * Returns null when [visible] is empty: there is nothing to show the marker on, and a place without a marker is not offered.
 * The result is never empty and lies inside [visible], for any input; the arithmetic is in long numbers, so no input
 * overflows. It does not depend on the place that the marker belongs to.
 */
internal fun visibleMarker(
    marker: Rectangle,
    visible: Rectangle,
    spanX: Int = marker.x,
    spanWidth: Int = marker.width,
): Rectangle? {
    if (visible.width <= 0 || visible.height <= 0) return null
    val x = marker.x.toLong()
    val y = marker.y.toLong()
    val width = marker.width.coerceAtLeast(1).toLong()
    val height = marker.height.coerceAtLeast(1).toLong()
    val visibleRight = visible.x.toLong() + visible.width
    val visibleBottom = visible.y.toLong() + visible.height
    val left = maxOf(x, visible.x.toLong())
    val right = minOf(x + width, visibleRight)
    val top = maxOf(y, visible.y.toLong())
    val bottom = minOf(y + height, visibleBottom)
    if (left < right && top < bottom) {
        marker.setBounds(left.toInt(), top.toInt(), (right - left).toInt(), (bottom - top).toInt())
        return marker
    }
    val thickness = minOf(width, height)
    if (top >= bottom) {
        // Above or below: along the top or the bottom edge.
        val cue = thickness.coerceAtMost(maxOf(1L, visible.height / 2L))
        var from = maxOf(spanX.toLong(), visible.x.toLong())
        var to = minOf(spanX.toLong() + spanWidth.coerceAtLeast(1), visibleRight)
        if (from >= to) {
            from = visible.x.toLong()
            to = visibleRight
        }
        val cueTop = if (y < visible.y) visible.y.toLong() else visibleBottom - cue
        marker.setBounds(from.toInt(), cueTop.toInt(), (to - from).toInt(), cue.toInt())
    } else {
        // Left or right, with a vertical extent that is in [visible]: along the left or the right edge.
        val cue = thickness.coerceAtMost(maxOf(1L, visible.width / 2L))
        val cueLeft = if (x < visible.x) visible.x.toLong() else visibleRight - cue
        marker.setBounds(cueLeft.toInt(), top.toInt(), cue.toInt(), (bottom - top).toInt())
    }
    return marker
}

// What a drag carries. Another drop target of the IDE, which does not know these classes, does not take it for its own.
internal class DraggedProject(
    val id: String,
)

/** The drag of the header of the Queue block, which moves the block to the first or the last column. */
internal object DraggedQueue

internal class DraggedTerminal(
    val projectId: String,
    val terminalId: String,
)

/**
 * Drag and drop of the rows of [component], the user drags a project that is not
 * hidden to another place among the projects, or a terminal to another place among the terminals of its project, and the row
 * is put there. A hidden project has no row. A project is never dropped as a terminal and a terminal
 * is never dropped as a project, and a terminal is never dropped in another project. The places where a project can go are
 * those that [projectDropPositionAt] gives, and the places where a terminal can go are those that [terminalDropPositionAt]
 * gives.
 *
 * While the pointer is over a place where the row can go, the platform shows the [DropPosition.line] of that place; it shows
 * no line and does not accept a drop elsewhere, and a drag that ends outside [component] or is cancelled changes nothing.
 * Dropping a row at its own place changes nothing, because the model does not change the order then.
 *
 * The registration is removed when [parentDisposable] is disposed.
 *
 * @param projectAt the project of the row at a point of [component], or null when the row is not a project row or the point
 *   is on the arrow of the row
 * @param terminalAt the terminal of the row at a point of [component], or null when the row is not a terminal row
 * @param projectDropPositionAt where a project that is dropped at a point of [component] goes, or null when it cannot go there
 * @param terminalDropPositionAt where a terminal that is dropped at a point of [component] goes, or null when it cannot go there
 * @param moveProject puts the project with the first id before the project with the second id, or last when that is null
 * @param moveTerminal puts the terminal with the second id of the project with the first id before the terminal with the third
 *   id, or last when that is null
 * @param queueHeaderAt whether the point of [component] is on the header row of the Queue block, which the user drags to move the block
 * @param queueDropPositionAt where the Queue block that is dropped at a point of [component] goes, the first or the last column, or null when
 *   it cannot go there; no project and no terminal is ever dropped there, because the places of the other drags do not include the Queue block
 * @param moveQueue moves the Queue block to the side that the drop chose
 * @param dragEnded called when a drag that started on [component] ends, wherever it ended
 */
internal class RowDragAndDrop(
    private val component: JComponent,
    parentDisposable: Disposable,
    private val projectAt: (x: Int, y: Int) -> ProjectEntry?,
    private val terminalAt: (x: Int, y: Int) -> TerminalTarget?,
    private val projectDropPositionAt: (point: Point) -> DropPosition?,
    private val terminalDropPositionAt: (point: Point, dragged: DraggedTerminal) -> DropPosition?,
    private val moveProject: (id: String, beforeId: String?) -> Unit,
    private val moveTerminal: (projectId: String, terminalId: String, beforeId: String?) -> Unit,
    private val queueHeaderAt: (x: Int, y: Int) -> Boolean = { _, _ -> false },
    private val queueDropPositionAt: (point: Point) -> DropPosition? = { null },
    private val moveQueue: (QueueSide) -> Unit = {},
    dragEnded: () -> Unit,
) {
    init {
        DnDSupport
            .createBuilder(component)
            .setBeanProvider { startOf(it.point) }
            .setTargetChecker(::update)
            .setDropHandler(::drop)
            .setDropEndedCallback(dragEnded)
            .setDisposableParent(parentDisposable)
            .install()
    }

    /**
     * What a drag that starts at [point] carries, or null when the point is not on a project row that is not hidden, on a
     * terminal row or on the header row of the Queue block.
     */
    internal fun startOf(point: Point): DnDDragStartBean? {
        val dragged =
            projectAt(point.x, point.y)?.takeUnless { it.hidden }?.let { DraggedProject(it.id) }
                ?: terminalAt(point.x, point.y)?.let { DraggedTerminal(it.projectId, it.terminalId) }
                ?: DraggedQueue.takeIf { queueHeaderAt(point.x, point.y) }
        return dragged?.let(::DnDDragStartBean)
    }

    /** Shows the place under the pointer, or says that the row cannot be dropped there. */
    internal fun update(event: DnDEvent): Boolean {
        val position = positionOf(event.attachedObject, event.getPointOn(component))
        event.setDropPossible(position != null)
        if (position == null) {
            event.hideHighlighter()
        } else {
            event.setHighlighting(RelativeRectangle(component, position.line), DnDEvent.DropTargetHighlightingType.FILLED_RECTANGLE)
        }
        return position != null
    }

    /** Puts the dragged row at the place under the pointer. */
    internal fun drop(event: DnDEvent) {
        val dragged = event.attachedObject
        val position = positionOf(dragged, event.getPointOn(component)) ?: return
        when (dragged) {
            is DraggedProject -> moveProject(dragged.id, position.beforeId)
            is DraggedTerminal -> moveTerminal(dragged.projectId, dragged.terminalId, position.beforeId)
            is DraggedQueue -> position.side?.let(moveQueue)
        }
    }

    private fun positionOf(
        dragged: Any?,
        point: Point,
    ): DropPosition? =
        when (dragged) {
            is DraggedProject -> projectDropPositionAt(point)
            is DraggedTerminal -> terminalDropPositionAt(point, dragged)
            is DraggedQueue -> queueDropPositionAt(point)
            else -> null
        }
}
