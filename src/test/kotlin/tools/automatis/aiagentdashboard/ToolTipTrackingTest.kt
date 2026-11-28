package tools.automatis.aiagentdashboard

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.Dimension
import java.awt.event.HierarchyEvent
import java.awt.event.MouseEvent
import java.util.concurrent.TimeUnit
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ToolTipManager

/**
 * What [ToolTipTracking] does with the shared tooltip manager of Swing. The tests send real mouse events to the components, so that
 * the manager and the tracking see the same events, and shorten the delay of the manager, so that a pending tooltip is asked for
 * its text within a few milliseconds. The manager asks the component for the text when the delay of a pending tooltip ends, so a
 * component that counts those questions shows whether the manager still tracks it.
 */
class ToolTipTrackingTest : BasePlatformTestCase() {
    private val manager = ToolTipManager.sharedInstance()
    private val delay = manager.initialDelay

    override fun setUp() {
        super.setUp()
        manager.initialDelay = 1
    }

    override fun tearDown() {
        try {
            manager.initialDelay = delay
        } finally {
            super.tearDown()
        }
    }

    // A tooltip that is pending for the view must not be asked for after the view is gone. Disposing only unregisters the component:
    // the manager keeps the component and asks it for the text when the delay ends.
    fun testAPendingTooltipOfTheViewIsEndedWhenTheViewIsReleasedWithThePointerInIt() {
        val view = Counting()
        val tracking = ToolTipTracking(view)
        pointerMovesInto(view)

        tracking.release()

        assertNoQuestions(view)
        assertEquals(emptyList<Any>(), toolTipManagersOf(view))
    }

    // A view that is hidden or detached under the pointer gets no exit event, and the manager keeps it and its pending tooltip.
    // The manager skips a component that is not showing without letting go of it, so the view is shown again after the release: it
    // is asked for the tooltip only when the manager still tracks it.
    fun testAViewThatIsHiddenWithAPendingTooltipIsForgottenWhenItIsReleasedBeforeAnExitArrives() {
        val view = Counting()
        val tracking = ToolTipTracking(view)
        pointerMovesInto(view)
        view.showing = false

        tracking.release()
        view.showing = true

        assertNoQuestions(view)
    }

    // A click makes the manager track nothing and keeps it listed in the view, and so does the end of a tooltip. The pointer leaves the
    // view, enters another component and has a pending tooltip there when the view is released: that tooltip is not the business of
    // the view.
    fun testReleasingAViewThatThePointerLeftDoesNotEndTheTooltipOfAnotherComponent() {
        val view = Counting()
        val other = Counting()
        val tracking = ToolTipTracking(view)
        val otherTracking = ToolTipTracking(other)
        try {
            pointerMovesInto(view)
            view.dispatchEvent(mouseEvent(view, MouseEvent.MOUSE_PRESSED))
            view.dispatchEvent(mouseEvent(view, MouseEvent.MOUSE_EXITED))
            assertTrue("the manager still lists itself in the view", manager in view.mouseMotionListeners)
            pointerMovesInto(other)

            tracking.release()
            waitUntilAsked(other)

            assertEquals(1, other.questions)
            assertEquals(0, view.questions)
            assertEquals("the view is unregistered", emptyList<Any>(), view.mouseListeners.filter { it === manager })
        } finally {
            other.dispatchEvent(mouseEvent(other, MouseEvent.MOUSE_EXITED))
            otherTracking.release()
        }
    }

    // The view is released after a click while the pointer is in it: the manager tracks nothing and is listed in the view, so the exit
    // that is sent clears nothing that belongs to another component, and it cannot remove the manager from the view. Releasing does,
    // so that a later move cannot make the manager track the released view.
    fun testReleasingAViewAfterAClickLeavesNoListenerOfTheManagerAndAMoveDoesNotRestartTheTracking() {
        val view = Counting()
        val tracking = ToolTipTracking(view)
        pointerMovesInto(view)
        view.dispatchEvent(mouseEvent(view, MouseEvent.MOUSE_PRESSED))
        assertTrue("the manager is listed in the view", manager in view.mouseMotionListeners)

        tracking.release()
        view.dispatchEvent(mouseEvent(view, MouseEvent.MOUSE_MOVED))

        assertEquals(emptyList<Any>(), toolTipManagersOf(view))
        assertNoQuestions(view)
    }

    // The view is hidden under the pointer, and the event of Swing about it reaches the view before the pointer can enter another
    // component. The pointer enters another component, which has a pending tooltip when the view is released: that tooltip is not the
    // business of the view, and the exit that ended the tracking of the view was sent when the view was hidden.
    fun testAViewThatIsHiddenLetsGoOfTheTrackingBeforeAnotherComponentTakesOver() {
        val view = Counting()
        val other = Counting()
        val tracking = ToolTipTracking(view)
        val otherTracking = ToolTipTracking(other)
        try {
            pointerMovesInto(view)
            view.showing = false
            view.dispatchEvent(hierarchyEvent(view))
            pointerMovesInto(other)

            tracking.release()
            waitUntilAsked(other)

            assertEquals(1, other.questions)
            assertEquals(0, view.questions)
        } finally {
            other.dispatchEvent(mouseEvent(other, MouseEvent.MOUSE_EXITED))
            otherTracking.release()
        }
    }

    // A change of the hierarchy that leaves the view shown says nothing about the tracking.
    fun testAChangeOfTheHierarchyThatLeavesTheViewShownDoesNotEndTheTracking() {
        val view = Counting()
        val tracking = ToolTipTracking(view)
        pointerMovesInto(view)

        view.dispatchEvent(hierarchyEvent(view))

        waitUntilAsked(view)
        tracking.release()
    }

    // The pointer never entered the view: nothing is sent to the manager.
    fun testReleasingAViewThatThePointerNeverEnteredSendsNothing() {
        val view = Counting()
        val other = Counting()
        val tracking = ToolTipTracking(view)
        val otherTracking = ToolTipTracking(other)
        try {
            pointerMovesInto(other)

            tracking.release()
            waitUntilAsked(other)

            assertEquals(1, other.questions)
        } finally {
            other.dispatchEvent(mouseEvent(other, MouseEvent.MOUSE_EXITED))
            otherTracking.release()
        }
    }

    // The timer of the manager posts its event to the event dispatch thread, where the test runs, so the test dispatches events until the
    // question arrives, and fails after ten seconds if it does not.
    private fun waitUntilAsked(component: Counting) {
        PlatformTestUtil.waitWithEventsDispatching("the manager did not ask the component for its tooltip", { component.questions > 0 }, 10)
    }

    // A negative can only be bounded: the manager asks within a millisecond or two of the delay, so a question that does not arrive in
    // a time that is long against that does not come.
    private fun assertNoQuestions(view: Counting) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(300)
        while (System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.yield()
        }
        assertEquals("the manager asked the view for its tooltip", 0, view.questions)
    }

    // What Swing sends to a component when it or an ancestor is hidden or removed from its parent.
    private fun hierarchyEvent(component: JComponent) =
        HierarchyEvent(component, HierarchyEvent.HIERARCHY_CHANGED, component, null, HierarchyEvent.SHOWING_CHANGED.toLong())

    private fun toolTipManagersOf(component: JComponent) =
        (component.mouseListeners.toList() + component.mouseMotionListeners).filter { it is ToolTipManager }

    private fun mouseEvent(
        component: JComponent,
        id: Int,
    ) = MouseEvent(component, id, System.currentTimeMillis(), 0, 5, 5, 1, false)

    // The pointer enters the component and moves in it, as the toolkit reports it to the listeners of the component.
    private fun pointerMovesInto(component: JComponent) {
        component.size = Dimension(200, 100)
        component.dispatchEvent(mouseEvent(component, MouseEvent.MOUSE_ENTERED))
        component.dispatchEvent(mouseEvent(component, MouseEvent.MOUSE_MOVED))
    }

    /** A component that is shown, as far as the manager can tell, and counts how often the manager asks for its tooltip text. */
    private class Counting : JPanel() {
        var showing = true
        var questions = 0
            private set

        override fun isShowing(): Boolean = showing

        override fun getToolTipText(event: MouseEvent?): String? {
            questions++
            return null
        }
    }
}
