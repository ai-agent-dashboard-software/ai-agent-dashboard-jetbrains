package tools.automatis.aiagentdashboard.history

import java.time.Duration
import java.time.Instant

/**
 * Tells whether the process named by a live marker of an agent still runs. The id of a process that has ended is used again for another
 * one, so a marker that outlives its process (the agent was killed) can name a pid that now belongs to an unrelated program; the start
 * time that the marker records tells them apart.
 */
internal fun interface ProcessLiveness {
    /**
     * Whether the process [pid] runs and, when [startedAt] is given, started at that moment, give or take [START_TOLERANCE] (the
     * systems round the start time).
     */
    fun isAlive(
        pid: Long,
        startedAt: Instant?,
    ): Boolean

    /**
     * Whether the process [pid] runs and was already running at [markedAt], the moment when the agent wrote its marker. A marker is
     * written some time after the process starts, so the process may start any time before it, but not after it.
     */
    fun isAliveAt(
        pid: Long,
        markedAt: Instant,
    ): Boolean = isAlive(pid, null)

    companion object {
        /** The tolerance of a start time. */
        val START_TOLERANCE: Duration = Duration.ofSeconds(2)

        /** The processes of this system, as the JDK reports them. */
        val SYSTEM: ProcessLiveness =
            object : ProcessLiveness {
                override fun isAlive(
                    pid: Long,
                    startedAt: Instant?,
                ): Boolean {
                    val handle = ProcessHandle.of(pid).orElse(null)?.takeIf { it.isAlive } ?: return false
                    if (startedAt == null) return true
                    val started = handle.info().startInstant().orElse(null) ?: return true
                    return Duration.between(startedAt, started).abs() <= START_TOLERANCE
                }

                override fun isAliveAt(
                    pid: Long,
                    markedAt: Instant,
                ): Boolean {
                    val handle = ProcessHandle.of(pid).orElse(null)?.takeIf { it.isAlive } ?: return false
                    val started = handle.info().startInstant().orElse(null) ?: return true
                    return started <= markedAt.plus(START_TOLERANCE)
                }
            }
    }
}
