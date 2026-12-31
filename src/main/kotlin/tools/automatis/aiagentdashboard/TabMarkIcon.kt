package tools.automatis.aiagentdashboard

import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import javax.swing.Icon

/**
 * The icon of an agent before the name of its tab in the Terminal tool window: the icon of its state, the one of its row in the panel
 * ([AiAgentDashboardIcons.terminal]), and the mark of its harness where the row shows the robot. A tab has room for one icon, and the robot says
 * nothing that the mark does not say.
 *
 * The box has one size for every state and every harness, the larger of a mark and of a state icon, with the picture in its middle, so a change
 * of the state moves no tab. The width of a mark depends on the scale of the screen, and an icon is asked for its width without a component, so
 * the icon is made for a scale ([systemScale]), the one of the screen of the tab row, and paints with it. A tab row that moves to a screen with
 * another scale gets another icon, and until then the picture stays inside its box.
 *
 * The icon of work is animated by the platform: it asks the component that paints it to paint again, and this icon passes that component on. Two icons
 * that show the same for the same scale are equal, so a tab that has the icon already is not touched.
 */
internal class TabMarkIcon(
    harness: Harness,
    state: AgentState,
    private val systemScale: Float,
) : Icon {
    // The one of the two that the icon shows. NONE beside a harness is the moment before the first look at a new agent.
    private val mark: HarnessMark? = if (state == AgentState.IDLE || state == AgentState.NONE) HarnessMarks.icon(harness) else null
    private val state: AgentState? = state.takeIf { mark == null }

    // The state icons all take the space of one icon. The robot is asked for it, because it is not animated.
    private val stateBox: Icon get() = AiAgentDashboardIcons.terminal(AgentState.IDLE)

    override fun getIconWidth(): Int = maxOf(HarnessMarks.width(systemScale), stateBox.iconWidth)

    override fun getIconHeight(): Int = maxOf(HarnessMarks.height(systemScale), stateBox.iconHeight)

    override fun paintIcon(
        c: Component?,
        g: Graphics,
        x: Int,
        y: Int,
    ) {
        if (state != null) {
            val icon = AiAgentDashboardIcons.terminal(state)
            icon.paintIcon(c, g, x + (iconWidth - icon.iconWidth) / 2, y + (iconHeight - icon.iconHeight) / 2)
            return
        }
        val graphics = g.create() as Graphics2D
        try {
            val left = x + (iconWidth - HarnessMarks.width(systemScale)) / 2
            mark?.paintWith(graphics, left, y, systemScale, top = HarnessMarks.grid(systemScale).topInset(iconHeight))
        } finally {
            graphics.dispose()
        }
    }

    override fun equals(other: Any?): Boolean =
        other is TabMarkIcon && other.state == state && other.mark === mark && other.systemScale == systemScale

    override fun hashCode(): Int = 31 * (31 * state.hashCode() + mark.hashCode()) + systemScale.hashCode()

    override fun toString(): String = "TabMarkIcon(${state ?: mark?.letters})"
}
