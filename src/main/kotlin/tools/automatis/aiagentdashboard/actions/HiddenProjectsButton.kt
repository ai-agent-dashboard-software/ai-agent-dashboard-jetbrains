package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.impl.ActionButtonWithText
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.platform.util.coroutines.childScope
import com.intellij.util.ui.JBInsets
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.AiAgentDashboardCoroutineScope
import tools.automatis.aiagentdashboard.CountPill
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.hiddenWaitingCount
import tools.automatis.aiagentdashboard.model.waitingCount
import java.awt.Component
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Rectangle
import javax.swing.Icon
import javax.swing.JLabel

/**
 * The button of the hidden projects in the title of the tool window: the button of the platform with an icon and a text, which looks as the other buttons of the title (the hover and pressed backgrounds, the
 * height, the popup under it), and the pill of [waiting], the number of the terminals that wait in the hidden projects, after its text; no pill while it is 0. The room of the pill is added to the
 * room of the button, and the pill is painted after the text. While the button is on the screen it follows the model, so a wait that starts or ends in a hidden project changes the pill at once, without
 * an action and without waiting for the next update of the toolbar.
 */
internal class HiddenProjectsButton(
    action: AnAction,
    presentation: Presentation,
    place: String,
    minimumSize: Dimension,
    private val waitingOf: () -> Int = { hiddenWaitingCount(service<AiAgentDashboardModel>().projects.value) },
    private val changes: () -> kotlinx.coroutines.flow.Flow<Int> = {
        service<AiAgentDashboardModel>().projects.map {
            hiddenWaitingCount(
                it,
            )
        }
    },
) : ActionButtonWithText(action, presentation, place, minimumSize) {
    private var scope: CoroutineScope? = null

    /** The number of the terminals that wait in the hidden projects. */
    var waiting: Int = 0
        set(value) {
            if (field == value) return
            field = value
            revalidate()
            repaint()
        }

    private fun number(): String? = waiting.takeIf { it > 0 }?.toString()

    // The room of the pill: the gap before it and its width.
    private fun pillRoom(): Int = number()?.let { JBUI.scale(PILL_GAP) + CountPill.size(this, it, font).width } ?: 0

    override fun getPreferredSize(): Dimension {
        val size = super.getPreferredSize()
        return Dimension(size.width + pillRoom(), size.height)
    }

    // The icon and the text are laid out in the room that the button has without the room of the pill.
    override fun getButtonRect(): Rectangle {
        val rect = super.getButtonRect()
        rect.width -= pillRoom()
        return rect
    }

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val number = number() ?: return
        // The toolbar gives the button its preferred width, so the text ends where the room of the icon and the text ends, before the room of the pill.
        val view = getButtonRect()
        JBInsets.removeFrom(view, insets)
        JBInsets.removeFrom(view, margins)
        val size = CountPill.size(this, number, font)
        CountPill.paint(g, view.x + view.width + JBUI.scale(PILL_GAP), (height - size.height) / 2, size, number, font)
    }

    override fun addNotify() {
        super.addNotify()
        waiting = waitingOf()
        val own = service<AiAgentDashboardCoroutineScope>().scope.childScope("HiddenProjectsButton", Dispatchers.EDT)
        scope = own
        own.launch { changes().distinctUntilChanged().collect { waiting = it } }
    }

    override fun removeNotify() {
        scope?.cancel()
        scope = null
        super.removeNotify()
    }

    private companion object {
        // Unscaled pixels: the room between the text and the pill.
        const val PILL_GAP = 6
    }
}

/**
 * The icon at the right end of the row of a hidden project in the popup: the [CountPill] of the number of the terminals of the [project] that wait, read from the model each time it is asked (the
 * [project] as it was when the popup opened is read when the model does not list it), and nothing while nobody waits.
 */
internal class WaitingPillIcon(
    private val project: ProjectEntry,
) : Icon {
    /** The number of the terminals of the project that wait for the user now. */
    fun count(): Int =
        (
            service<AiAgentDashboardModel>()
                .projects.value
                .firstOrNull { it.id == project.id } ?: project
        ).waitingCount()

    private val label = JLabel()

    private fun number(): String? = count().takeIf { it > 0 }?.toString()

    override fun getIconWidth(): Int = number()?.let { CountPill.size(label, it, UIUtil.getLabelFont()).width } ?: 0

    override fun getIconHeight(): Int = JBUI.scale(CountPill.HEIGHT)

    override fun paintIcon(
        c: Component?,
        g: Graphics,
        x: Int,
        y: Int,
    ) {
        val number = number() ?: return
        val component = c ?: label
        CountPill.paint(
            g,
            x,
            y,
            CountPill.size(component, number, component.font ?: UIUtil.getLabelFont()),
            number,
            component.font ?: UIUtil.getLabelFont(),
        )
    }
}
