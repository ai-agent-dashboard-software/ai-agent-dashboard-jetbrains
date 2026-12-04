package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.diagnostic.logger
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Timing lines in the log of the IDE for the opening of the menu of a project, one set for each opening, so that a log of a build shows where
 * a late menu lost its time: before the platform asked the group for its items, in the group, or after it. A line names no project, title
 * or session.
 *
 * The click is noted when the menu is asked for ([clicked]); the platform then asks the group for its items off the event dispatch thread
 * and the call that opens the menu returns when all items are there ([shown]). The time from the click to the first call of the group
 * ([updateStarted]) is the wait for a thread of the pool and for the read lock, and [updateDone] is the time that the group itself used.
 */
internal object ProjectMenuTiming {
    private val LOG = logger<ProjectMenuTiming>()
    private val clickedAt = AtomicLong(0L)

    /** The menu of a project is asked for now. */
    fun clicked() {
        clickedAt.set(System.nanoTime())
    }

    /** The group of the sessions is asked to update for the first time since the click; the start of that call, or 0 for a call that is not the first. */
    fun updateStarted(): Long {
        val at = clickedAt.getAndSet(0L)
        if (at == 0L) return 0L
        val now = System.nanoTime()
        LOG.info("The menu of a project: its group of sessions was asked for its items ${millis(now - at)} ms after the click")
        return now
    }

    /** The group of the sessions has answered the call that [updateStarted] noted at [started]. */
    fun updateDone(
        started: Long,
        loading: Boolean,
    ) {
        if (started == 0L) return
        LOG.info(
            "The menu of a project: its group of sessions answered in ${millis(
                System.nanoTime() - started,
            )} ms, sessions loading: $loading",
        )
    }

    /** The menu is shown: the history of the project was prepared in [prepared] and the menu was shown [sinceClick] after the click, in nanoseconds. */
    fun shown(
        prepared: Long,
        sinceClick: Long,
    ) {
        LOG.info(
            "The menu of a project: the history was prepared in ${millis(
                prepared,
            )} ms, the menu was shown ${millis(sinceClick)} ms after the click",
        )
    }

    private fun millis(nanos: Long): Long = TimeUnit.NANOSECONDS.toMillis(nanos)
}
