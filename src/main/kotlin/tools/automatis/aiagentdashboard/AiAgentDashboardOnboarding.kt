package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.platform.util.coroutines.childScope
import com.intellij.ui.EditorNotificationPanel
import com.intellij.ui.InlineBanner
import com.intellij.ui.InplaceButton
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import java.awt.Component
import java.awt.Container
import java.awt.Dimension
import java.awt.event.KeyEvent
import javax.swing.JPanel
import javax.swing.KeyStroke

/**
 * The one-time message at the top of the panel: it says which terminals the panel shows now and how to switch Focus Mode, with one whole
 * text for each state of the mode, and the text follows the mode while the message is visible. It is the information banner of the platform ([InlineBanner], which the IDE uses for such messages and which the themes,
 * the Islands themes too, draw), with the close control that the banner has. Closing it in any project window closes it in all of
 * them at once and for good, see [AiAgentDashboardModel.dismissOnboarding]. It has no settings and no second action. It never takes
 * the keyboard focus, never raises a window and never moves the focus; the user reaches the close control with the Tab key.
 *
 * **The size.** The text wraps to the width of the panel. The message takes at most [MAX_SHARE_OF_PANEL] of the height of the
 * panel; when the text, wrapped to the width, needs more, or when the panel is narrower than the banner can be, the message is not
 * shown, so that the list always has the room, and it is shown again when the panel gets room for it. It is not closed by that: only the close control closes it.
 *
 * @param dashboardModel the model that tells whether Focus Mode is on and whether the message was closed
 * @param parentDisposable ends the coroutines of the message when it is disposed
 */
internal class AiAgentDashboardOnboarding(
    private val dashboardModel: AiAgentDashboardModel,
    parentDisposable: Disposable,
) : JPanel(null) {
    internal val banner: InlineBanner = InlineBanner(EditorNotificationPanel.Status.Info)

    init {
        isOpaque = false
        isFocusable = false
        // The visibility of this panel is the dismissal: only this class changes it. The fit to the panel changes only the banner inside.
        isVisible = !dashboardModel.onboardingDismissed.value
        banner.setCloseAction { dashboardModel.dismissOnboarding() }
        prepare(banner)
        add(banner)
        val scope = service<AiAgentDashboardCoroutineScope>().scope.childScope("AiAgentDashboardOnboarding", Dispatchers.EDT)
        Disposer.register(parentDisposable) { scope.cancel() }
        // Started undispatched, so a message that is created on the EDT shows the current state at once.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { dashboardModel.focusMode.collect { showText(it) } }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { dashboardModel.onboardingDismissed.collect { close(it) } }
        // The name does not change; the explicit getter: inside the class the name stands for the protected field, which is null until the
        // getter creates the context.
        getAccessibleContext().accessibleName = AiAgentDashboardBundle.message("aiAgentDashboard.onboarding.name")
    }

    // The Tab key passes every component of the banner but its close control, the one that the user can press. The control has no key of
    // its own, so Enter and Space close the message as a press of it does. Called again after the text changes, because a component that the
    // banner makes then is new.
    private fun prepare(component: Component) {
        if (component is InplaceButton) {
            component.isFocusable = true
            for (key in listOf(KeyEvent.VK_ENTER, KeyEvent.VK_SPACE)) {
                component.registerKeyboardAction({ dashboardModel.dismissOnboarding() }, KeyStroke.getKeyStroke(key, 0), WHEN_FOCUSED)
            }
        } else {
            component.isFocusable = false
        }
        if (component is Container) component.components.forEach(::prepare)
    }

    // The text of the state of Focus Mode. A message that is closed is never shown again, so it keeps its last text.
    private fun showText(focusMode: Boolean) {
        if (!isVisible) return
        val text = bundledMessage(focusMode)
        banner.setMessage(text)
        prepare(banner)
        getAccessibleContext().accessibleDescription = text
        revalidate()
        repaint()
    }

    // Hiding a component does not ask for a layout (a JComponent revalidates only when it is shown), and the list has to take the room
    // of the message; the repaint of the hidden area is done by the hiding itself.
    private fun close(dismissed: Boolean) {
        if (isVisible == !dismissed) return
        isVisible = !dismissed
        revalidate()
    }

    // The banner wraps its text only after it was laid out at a width, so the height for a width is read after two passes of the layout at
    // that width. This leaves the banner at that width and at a great height: [doLayout] sets its final bounds at once.
    private fun measure(width: Int): Int {
        val inner = maxOf(width - 2 * JBUI.scale(MARGIN), 1)
        banner.setSize(inner, Short.MAX_VALUE.toInt())
        repeat(2) { layOutTree(banner) }
        return banner.preferredSize.height + 2 * JBUI.scale(MARGIN)
    }

    // The height for a query of the size: the banner that the panel shows is measured and put back, with the layout of its children, as
    // [doLayout] gave them, so that the query leaves the panel as it was.
    private fun heightFor(width: Int): Int {
        val bounds = banner.bounds
        val height = measure(width)
        banner.bounds = bounds
        if (!bounds.isEmpty) layOutTree(banner)
        return height
    }

    private fun layOutTree(container: Container) {
        container.doLayout()
        container.components.filterIsInstance<Container>().forEach(::layOutTree)
    }

    // The room that the message needs: the height that its text needs at the width is at most the share of the height of the panel, and
    // the width is not below the least width of the banner, which does not get narrower. A panel that has no height yet, which is the case
    // before its first layout, has room in height.
    private fun roomFor(
        width: Int,
        height: Int,
    ): Boolean {
        val wideEnough = width >= banner.minimumSize.width + 2 * JBUI.scale(MARGIN)
        val lowEnough = parent?.height?.takeIf { it > 0 }?.let { height <= it * MAX_SHARE_OF_PANEL } ?: true
        return wideEnough && lowEnough
    }

    override fun getPreferredSize(): Dimension {
        if (!isVisible) return Dimension(0, 0)
        val width = width.takeIf { it > 0 } ?: parent?.width?.takeIf { it > 0 } ?: JBUI.scale(DEFAULT_WIDTH)
        val height = heightFor(width)
        return Dimension(width, if (roomFor(width, height)) height else 0)
    }

    override fun getMinimumSize(): Dimension = Dimension(0, 0)

    override fun doLayout() {
        if (!isVisible) return
        val height = measure(width)
        banner.isVisible = roomFor(width, height)
        val margin = JBUI.scale(MARGIN)
        banner.setBounds(margin, margin, maxOf(width - 2 * margin, 0), maxOf(height - 2 * margin, 0))
        layOutTree(banner)
    }

    companion object {
        /** The share of the height of the panel that the message may take; a message that needs more is not shown. */
        const val MAX_SHARE_OF_PANEL = 0.4

        // Unscaled pixels: the margin around the banner, and the width that is assumed before a first layout.
        private const val MARGIN = 6
        private const val DEFAULT_WIDTH = 300

        /** The text of the message for the state of Focus Mode: two sentences that each end with a full stop, as the rules of the platform ask. */
        internal fun bundledMessage(focusMode: Boolean): String =
            AiAgentDashboardBundle.message(if (focusMode) "aiAgentDashboard.onboarding.focusOn" else "aiAgentDashboard.onboarding.focusOff")
    }
}
