package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.ui.scale.JBUIScale
import java.awt.Cursor
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import kotlin.math.roundToInt

/**
 * The user changes the width of the Queue column with the mouse: the handle is the separator line between the Queue column and its neighbour
 * (the right edge of the column while it is on the left, the left edge while it is on the right), and a zone of [ZONE] unscaled pixels on each
 * side of the line, which lies in the padding between two blocks, so no row is in it and neither a click nor a drag of a row can start there.
 * Over the zone the cursor is the horizontal resize cursor. A press in the zone starts the change, each drag changes the width of the column live
 * through [setWidth] (in unscaled pixels, which the model stores), within [minWidth] and [maxWidth], and the release ends it. Nothing here
 * works while the Queue block has no column of its own, which is when [edgeX] is null: with one column nothing changes.
 *
 * @param component the view that holds the listeners; its cursor is the one that changes
 * @param edgeX the x of the separator line in the coordinates of the view, or null while the Queue block has no column of its own
 * @param columnWidth the width of the Queue column now, padding included, in pixels
 * @param onRight whether the Queue column is the last one, so that a drag to the left makes it wider
 * @param minWidth the narrowest column, in pixels
 * @param maxWidth the widest column, in pixels: one project column of the minimum width must still fit
 * @param setWidth stores the width of the column in unscaled pixels
 * @param otherCursor the cursor of the view away from the handle, the default one unless something else of the view wants another, as the click area of a row does
 */
internal class QueueResizing(
    private val component: JComponent,
    parentDisposable: Disposable,
    private val edgeX: () -> Int?,
    private val columnWidth: () -> Int,
    private val onRight: () -> Boolean,
    private val minWidth: () -> Int,
    private val maxWidth: () -> Int,
    private val setWidth: (unscaled: Int) -> Unit,
    private val otherCursor: () -> Cursor = { Cursor.getDefaultCursor() },
) {
    // The press that started a change: where it was, and how wide the column was.
    private var pressX = 0
    private var pressWidth = 0
    private var changing = false

    // Whether this change stored a width already: until it did, a drag that keeps the width as it is shown stores nothing.
    private var stored = false

    /** Whether the x of a point of the view is in the zone of the handle, which it is not while the Queue block has no column of its own. */
    internal fun inZone(x: Int): Boolean {
        val edge = edgeX() ?: return false
        return kotlin.math.abs(x - edge) <= JBUIScale.scale(ZONE)
    }

    internal val listener =
        object : MouseAdapter() {
            override fun mouseMoved(event: MouseEvent) = showCursorAt(event.x)

            override fun mouseEntered(event: MouseEvent) = showCursorAt(event.x)

            override fun mouseExited(event: MouseEvent) {
                if (!changing) component.cursor = Cursor.getDefaultCursor()
            }

            override fun mousePressed(event: MouseEvent) {
                if (event.button != MouseEvent.BUTTON1 || !inZone(event.x)) return
                changing = true
                stored = false
                pressX = event.x
                pressWidth = columnWidth()
            }

            override fun mouseDragged(event: MouseEvent) {
                if (!changing) return
                val moved = event.x - pressX
                val wanted = pressWidth + if (onRight()) -moved else moved
                val width = wanted.coerceIn(minWidth(), maxOf(maxWidth(), minWidth()))
                // The width that is shown is not the stored one while the view is too narrow for it, and a scaled width does not always come back to the same unscaled one: a press that
                // has not moved the edge must not overwrite the choice of the user with the width that is shown.
                if (!stored && width == pressWidth) return
                stored = true
                setWidth((width / JBUIScale.scale(1f)).roundToInt())
            }

            override fun mouseReleased(event: MouseEvent) {
                if (!changing) return
                changing = false
                showCursorAt(event.x)
            }
        }

    private fun showCursorAt(x: Int) {
        component.cursor = if (changing || inZone(x)) Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR) else otherCursor()
    }

    init {
        component.addMouseListener(listener)
        component.addMouseMotionListener(listener)
        Disposer.register(parentDisposable) {
            component.removeMouseListener(listener)
            component.removeMouseMotionListener(listener)
        }
    }

    private companion object {
        // Unscaled pixels on each side of the line.
        const val ZONE = 3
    }
}
