package tools.automatis.aiagentdashboard.agent

import tools.automatis.aiagentdashboard.harness.ProcessId

/**
 * What one read of the files of an agent says of the turn that has just ended.
 *
 * @property failed whether the turn ended with an error
 * @property sessionId the id of the session (the thread) that the turn belongs to, in the shape of the resume command of the agent, or null when the read
 * cannot tie the turn to one session for certain. It is never the session of another terminal: a turn that matches more than one session has none.
 */
internal data class TurnOutcome(
    val failed: Boolean,
    val sessionId: String? = null,
) {
    companion object {
        /** Nothing is known of the turn. */
        val None = TurnOutcome(false)
    }
}

/**
 * Tells how the turn that has just ended in an agent ended, for the agents whose title and live markers do not: Grok and Codex write the
 * outcome of each turn into a file of their own, which the plugin reads once, when the title says that the turn is over. The same read gives the session
 * that the turn belongs to, see [outcome].
 */
internal fun interface TurnFailures {
    /**
     * Whether the last turn of the agent process [process] of the harness [harnessId] ended with an error. The plugin saw the title of the terminal
     * leave rest for work at [since] and return to rest at [ended] (times in milliseconds since 1970), and a record of the turn is dated a little before
     * the title, see [WINDOW_BEFORE_MILLIS]. It is false whenever it is not certain: no file, a file of another shape, a
     * process that cannot be tied to one session, a turn that is not over, an interrupt. It reads files, so call it off the event dispatch
     * thread; it never throws.
     */
    fun failed(
        harnessId: String,
        process: ProcessId,
        since: Long,
        ended: Long,
    ): Boolean

    /**
     * The same read as [failed], with the session that the turn belongs to besides. A reader that knows no session gives none; the default is
     * [failed] alone.
     */
    fun outcome(
        harnessId: String,
        process: ProcessId,
        since: Long,
        ended: Long,
    ): TurnOutcome = TurnOutcome(failed(harnessId, process, since, ended))

    companion object {
        /** No agent has a file that tells: no turn failed. */
        val None = TurnFailures { _, _, _, _ -> false }

        /**
         * How much earlier than the title a record of the same moment may be dated, and how much later: the agents write the record 0 to 20 ms before the title
         * changes (measured for Codex through its managed app server, and for Grok), and the plugin sees the title a moment after that, and on a busy computer
         * some time. The windows are wide enough for that and narrow enough to tell the turns of two sessions apart.
         */
        const val WINDOW_BEFORE_MILLIS = 2_000L
        const val WINDOW_AFTER_MILLIS = 500L
    }
}
