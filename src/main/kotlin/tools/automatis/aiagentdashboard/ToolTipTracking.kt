package tools.automatis.aiagentdashboard

import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.ToolTipManager

/**
 * Registers [component] with the shared tooltip manager of Swing and, when the component is released, takes it out and makes the
 * manager forget it, so that the manager does not keep it, and the plugin with it, after an unload. This is the manager of Swing;
 * the tooltips of the platform are the business of its own manager. Create it and call [release] on the event dispatch thread.
 *
 * `unregisterComponent` removes the listeners that `registerComponent` added, but not what the manager tracks: the component
 * under the pointer, the event of the pointer and the tooltip that is shown or about to be shown. The manager clears all of it, and
 * its timer, in `mouseExited`, for whatever component it tracks, and it offers no way to ask which one that is. So the exit is
 * sent only when the manager can be tracking [component].
 *
 * The manager starts to track a registered component on the mouse entered or moved event that the component receives, and lets
 * go on the exit event that the component receives. This class listens to the same events on the same component, so it knows
 * the same: whether the pointer has entered the component and not left it. A click, or the end of a tooltip, makes the manager
 * track nothing and keeps it listed in the component, and an exit that is sent then clears nothing that belongs to another
 * component. The component must be the one that receives the mouse events of the view, which it is when no child of it has a mouse
 * listener.
 *
 * A component that is hidden or detached under the pointer gets no exit event, and the manager still tracks it. Swing tells the
 * component that it is no longer shown, synchronously and before any other event can move the pointer into another component, so
 * the exit is sent then. A component that is disposed while it is shown and has the pointer gets the exit when it is released.
 * Releasing always removes the manager from the motion listeners of the component, whether or not an exit was sent, so that a
 * later move cannot make the manager track a released component.
 *
 * Remaining cases, in which the exit also ends the tooltip of another component, because `mouseExited` clears whatever the manager
 * tracks and the manager has no public way to say, or to be told, which component that is:
 *  - The exit event that Swing sends when the pointer leaves a component that stays shown is lost, the pointer enters another
 *    registered component, and only then is this component released. The tooltip of that other component comes back with the next
 *    move of the pointer.
 *  - The pointer rests on this component, which has a tooltip that is pending or shown. The focused, registered component
 *    of another view shows its tooltip with Ctrl+F1: the `show` method of the manager, which the key listener of the manager calls,
 *    makes the manager track that component, and it neither sends this component an event nor removes the manager from its motion
 *    listeners. This component is then hidden without being released. The user sees the keyboard tooltip of the other component
 *    close; the key shows it again. The exit cannot be limited to the component that the manager tracks: `mouseExited` keeps the
 *    tooltip only for an event whose source is the tracked component, and for the window of the tooltip, which is the opposite of
 *    what is needed. Nothing is retained in this case, the exit is what clears the event of the pointer that the manager still
 *    holds from this component.
 */
internal class ToolTipTracking(
    private val component: JComponent,
) : MouseAdapter(),
    HierarchyListener {
    private val manager = ToolTipManager.sharedInstance()
    private var pointerEntered = false

    init {
        manager.registerComponent(component)
        component.addMouseListener(this)
        component.addMouseMotionListener(this)
        component.addHierarchyListener(this)
    }

    override fun mouseEntered(event: MouseEvent) {
        pointerEntered = true
    }

    override fun mouseMoved(event: MouseEvent) {
        pointerEntered = true
    }

    override fun mouseExited(event: MouseEvent) {
        pointerEntered = false
    }

    // Swing sends the event to the component, with the flags of what changed, when the component or an ancestor is hidden, shown,
    // removed from its parent or added to it (Component.hide, show, removeNotify and addNotify).
    override fun hierarchyChanged(event: HierarchyEvent) {
        val flags = (HierarchyEvent.SHOWING_CHANGED or HierarchyEvent.DISPLAYABILITY_CHANGED).toLong()
        if (event.changeFlags and flags != 0L && !component.isShowing) endTracking()
    }

    fun release() {
        endTracking()
        component.removeMouseListener(this)
        component.removeMouseMotionListener(this)
        component.removeHierarchyListener(this)
        manager.unregisterComponent(component)
        // The manager adds itself when the pointer enters the component, and removes itself only when it clears its tracking.
        component.removeMouseMotionListener(manager)
    }

    private fun endTracking() {
        if (pointerEntered && component.mouseMotionListeners.any { it === manager }) {
            // The point is outside the component, so that the tooltip window under the pointer does not keep the tooltip.
            manager.mouseExited(MouseEvent(component, MouseEvent.MOUSE_EXITED, System.currentTimeMillis(), 0, -1, -1, 0, false))
        }
        pointerEntered = false
    }
}
