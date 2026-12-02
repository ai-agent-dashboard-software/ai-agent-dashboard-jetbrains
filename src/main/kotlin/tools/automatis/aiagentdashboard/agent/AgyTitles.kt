package tools.automatis.aiagentdashboard.agent

/**
 * The terminal titles that the title script of the plugin makes Antigravity CLI write, one for each state that the plugin tells
 * apart. The script prints them and [AgentTitle] reads them, so both use these texts.
 */
internal object AgyTitles {
    const val PREFIX = "Antigravity · "
    const val WORKING = PREFIX + "working"
    const val ASKS = PREFIX + "asks"
    const val IDLE = PREFIX + "idle"

    /** The title while the harness signs in or loads, and for a state that the script does not know. */
    const val STARTING = PREFIX + "starting"
}
