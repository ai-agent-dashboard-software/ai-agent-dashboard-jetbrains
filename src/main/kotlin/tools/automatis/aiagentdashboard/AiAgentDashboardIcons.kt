package tools.automatis.aiagentdashboard

import com.intellij.notification.Notification
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.AnimatedIcon
import com.intellij.util.IconUtil
import org.jetbrains.plugins.terminal.TerminalIcons
import tools.automatis.aiagentdashboard.model.AgentState
import java.awt.Component
import java.awt.Graphics
import javax.swing.Icon

object AiAgentDashboardIcons {
    /** The class-path location of the tool window icon. The tests check the files that belong to it. */
    const val TOOL_WINDOW_ICON_PATH = "/icons/aiAgentDashboard.svg"

    /**
     * The class-path directory of the icons of the states of a harness: `idle`, `works-1` to `works-8`, `your-turn-attention`,
     * `external-wait` and `unread`. Each is `<name>.svg`, with `<name>_dark.svg` for dark themes, both 16 by 16. The tests check the files.
     */
    const val STATE_ICON_DIRECTORY = "/icons/state/"

    /** The number of the pictures of the icon of work, `works-1` to `works-<n>`. */
    const val WORKING_FRAMES = 8

    /** The time that each picture of the icon of work stays, in milliseconds. */
    const val WORKING_FRAME_DELAY = 125

    // The share of the colour of the Terminal tool window icon that a terminal without a harness shows.
    private const val WITHOUT_HARNESS_ALPHA = 0.5f

    /**
     * The icon of the product on the tool window stripe. The platform picks `aiAgentDashboard@20x20.svg` for the standard
     * view and `aiAgentDashboard.svg` for Compact Mode, and the `_dark` variants for dark themes.
     */
    @JvmField
    val ToolWindow: Icon = IconLoader.getIcon(TOOL_WINDOW_ICON_PATH, AiAgentDashboardIcons::class.java)

    /** The class-path location of the icon of the Focus Mode button. The tests check the files that belong to it. */
    const val FOCUS_MODE_ICON_PATH = "/icons/focusMode.svg"

    /**
     * The focus frame of the Focus Mode button in the title of the tool window, four corner brackets and a dot, in the neutral
     * colours of the toolbar, with `focusMode_dark.svg` for dark themes, both 16 by 16.
     */
    @JvmField
    val FocusMode: Icon = IconLoader.getIcon(FOCUS_MODE_ICON_PATH, AiAgentDashboardIcons::class.java)

    // The icons are 16 by 16 and the row icon of a terminal can be smaller, so each one is scaled by the platform to the width
    // of the terminal icon, which keeps the space and the baseline of the row. The row icon reports the size of the terminal icon
    // itself, because an icon that is not loaded yet (a headless IDE never loads one) reports a size of one pixel, and the scale
    // taken from it would be wrong.
    private val stateIcons: Map<AgentState, Icon> by lazy {
        val frame = TerminalIcons.OpenTerminal_13x13

        fun sized(name: String): Icon {
            val icon = IconLoader.getIcon("$STATE_ICON_DIRECTORY$name.svg", AiAgentDashboardIcons::class.java)
            return TerminalSizedIcon(IconUtil.scaleByIconWidth(icon, null, frame), frame)
        }
        // One icon for all rows, so that every row that works shows the same picture at the same time.
        val working = AnimatedIcon(WORKING_FRAME_DELAY, *Array(WORKING_FRAMES) { sized("works-${it + 1}") })
        mapOf(
            AgentState.NONE to IconLoader.getTransparentIcon(frame, WITHOUT_HARNESS_ALPHA),
            AgentState.IDLE to sized("idle"),
            AgentState.WORKING to working,
            AgentState.YOUR_TURN to sized("your-turn-attention"),
            AgentState.EXTERNAL_WAIT to sized("external-wait"),
            AgentState.FINISHED to sized("unread"),
        )
    }

    /**
     * The icon of the row of a terminal whose harness is in [state]: the one place that decides it. A terminal without a harness shows the icon of the Terminal tool window, drawn fainter. The icon of work is an
     * [AnimatedIcon]: the platform asks a component that paints it to paint it again after [WORKING_FRAME_DELAY] milliseconds,
     * and only while the component is shown and paints it, so nothing runs while no row works.
     */
    fun terminal(state: AgentState): Icon = stateIcons.getValue(state)
}

/** Paints [mark] and takes the space of [frame]. */
private class TerminalSizedIcon(
    private val mark: Icon,
    private val frame: Icon,
) : Icon {
    override fun paintIcon(
        c: Component?,
        g: Graphics,
        x: Int,
        y: Int,
    ) = mark.paintIcon(c, g, x, y)

    override fun getIconWidth(): Int = frame.iconWidth

    override fun getIconHeight(): Int = frame.iconHeight
}

/** Gives the notification the icon of the plugin, the one of its tool window, instead of the default one of its type. Returns the notification. */
internal fun Notification.withPluginIcon(): Notification = setIcon(AiAgentDashboardIcons.ToolWindow)
