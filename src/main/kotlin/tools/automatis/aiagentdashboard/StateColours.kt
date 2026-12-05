package tools.automatis.aiagentdashboard

import com.intellij.ui.JBColor
import tools.automatis.aiagentdashboard.model.AgentState

/**
 * The colour of each state that waits for the user, the one place for the frames of the terminals and the flash of a row. They are the
 * fills of the marks in `icons/state` (light, then dark), so a frame or a flash has the colour of the mark that the row shows;
 * a test compares them with the files.
 */
internal object StateColours {
    private val YOUR_TURN = JBColor(0xEDA200, 0xF2C55C)
    private val FAILED = JBColor(0xDB3B4B, 0xDB5C5C)
    private val FINISHED = JBColor(0x6C707E, 0xCED0D6)

    /** The colour of the mark of [state], or null for a state that does not wait for the user. */
    fun of(state: AgentState): JBColor? =
        when (state) {
            AgentState.YOUR_TURN -> YOUR_TURN
            AgentState.FAILED -> FAILED
            AgentState.FINISHED -> FINISHED
            else -> null
        }
}
