package tools.automatis.aiagentdashboard

import com.intellij.testFramework.ApplicationRule
import com.intellij.testFramework.runInEdtAndWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.ClassRule
import org.junit.Test
import java.awt.Dimension
import java.awt.GraphicsEnvironment
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.JToolTip
import javax.swing.ToolTipManager

/**
 * What [ToolTipTracking] does to the keyboard tooltip of another component when the view is hidden under the pointer. The manager
 * of Swing shows a tooltip only for a component in a window that is shown, so the test opens a real frame and is skipped where
 * the toolkit is headless. The class is a JUnit 4 class, because a JUnit 3 test case cannot be skipped by an assumption: the runner
 * reports the assumption as a failure.
 *
 * In the JDK the keyboard tooltip is not an action of the action map of the component. `registerComponent` adds a key listener of
 * the manager to the component, and that listener calls the private `show(JComponent)` of the manager for Ctrl+F1. The test calls
 * the key listeners that the manager registered with a real Ctrl+F1 event.
 */
class ToolTipTrackingKeyboardTipTest {
    private val manager = ToolTipManager.sharedInstance()
    private val delay = manager.initialDelay

    @Before
    fun assumeTheToolkitCanShowAWindow() {
        assumeFalse("the manager shows a tooltip only in a window that is shown", GraphicsEnvironment.isHeadless())
    }

    // The pointer rests on the view, whose tooltip is pending, and another registered component shows its tooltip from the keyboard:
    // the key listener of the manager calls `show(JComponent)`, which makes the manager track that component, sends the view no event,
    // and does not remove the manager from the motion listeners of the view. The view is then hidden. The exit that ends its tracking
    // is `ToolTipManager.mouseExited`, which clears whatever the manager tracks and keeps a tooltip only for an event whose source is
    // the tracked component or for the window of the tooltip. So the tooltip of the other component closes. This pins that JDK limit,
    // which ToolTipTracking documents; no event of the public API ends the tracking of a given component only.
    //
    // The frame is shown on the screen of the person who runs the test, so the real pointer can send mouse events to it. The whole
    // test is one task of the event dispatch thread and pumps no event: the events of the real pointer wait in the queue until the
    // task ends, and they cannot change the state of the manager between the steps. The manager shows the keyboard tooltip
    // synchronously in `show(JComponent)`, and the hierarchy event of the hidden view is dispatched synchronously, so no step waits.
    @Test
    fun hidingTheViewClosesTheKeyboardTooltipOfAnotherComponentThatTheManagerTracks() =
        runInEdtAndWait {
            val view = JPanel()
            val other = WithTips()
            val frame = JFrame()
            var tracking: ToolTipTracking? = null
            // The tooltip of the view stays pending for the whole test.
            manager.initialDelay = 60_000
            try {
                frame.contentPane.layout = BoxLayout(frame.contentPane, BoxLayout.Y_AXIS)
                frame.contentPane.add(view)
                frame.contentPane.add(other)
                view.preferredSize = Dimension(200, 100)
                other.preferredSize = Dimension(200, 100)
                frame.pack()
                frame.isVisible = true
                // The setter registers the component with the manager, which adds its key listener to it.
                other.toolTipText = "keyboard tooltip"
                tracking = ToolTipTracking(view)
                view.dispatchEvent(mouseEvent(view, MouseEvent.MOUSE_ENTERED))
                view.dispatchEvent(mouseEvent(view, MouseEvent.MOUSE_MOVED))
                assertTrue("the manager tracks the view", manager in view.mouseMotionListeners)

                val ctrlF1 =
                    KeyEvent(
                        other,
                        KeyEvent.KEY_PRESSED,
                        System.currentTimeMillis(),
                        InputEvent.CTRL_DOWN_MASK,
                        KeyEvent.VK_F1,
                        KeyEvent.CHAR_UNDEFINED,
                    )
                other.keyListeners.forEach { it.keyPressed(ctrlF1) }
                assertTrue("the manager shows the keyboard tooltip of the other component", other.tipIsShowing())
                assertTrue("the manager still lists itself in the view", manager in view.mouseMotionListeners)

                view.isVisible = false

                assertFalse("the view is hidden", view.isShowing)
                assertFalse("the exit that ends the tracking of the view closes the tooltip of the other component", other.tipIsShowing())
                tracking.release()
                tracking = null
                assertEquals(emptyList<Any>(), (view.mouseListeners.toList() + view.mouseMotionListeners).filter { it is ToolTipManager })
            } finally {
                try {
                    tracking?.release()
                    other.toolTipText = null
                } finally {
                    try {
                        frame.dispose()
                    } finally {
                        manager.initialDelay = delay
                    }
                }
            }
        }

    private fun mouseEvent(
        component: JComponent,
        id: Int,
    ) = MouseEvent(component, id, System.currentTimeMillis(), 0, 5, 5, 1, false)

    /** A component that keeps the tooltips that the manager made for it. */
    private class WithTips : JPanel() {
        private val tips = mutableListOf<JToolTip>()

        fun tipIsShowing() = tips.any { it.isShowing }

        override fun createToolTip(): JToolTip = super.createToolTip().also { tips.add(it) }
    }

    companion object {
        @ClassRule
        @JvmField
        val application = ApplicationRule()
    }
}
