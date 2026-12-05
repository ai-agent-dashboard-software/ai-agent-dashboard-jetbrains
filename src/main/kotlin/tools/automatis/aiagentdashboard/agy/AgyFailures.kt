package tools.automatis.aiagentdashboard.agy

/**
 * The turns that ended with an error, as the events [AgyEvent.StopFailure] of the hook say, for the Antigravity processes of one terminal shell.
 *
 * Only a count is kept for each process id of a line, which is all that the tracker needs: it compares the count with the one it saw at the
 * start of the turn, so a failure is used once, an earlier failure never belongs to a later turn, and a turn that was interrupted (it has no
 * line) never inherits one. A line names the parent of the script and the processes above it, as for a question, and the count of each of them
 * rises, so the process that the terminal runs is among them. At most [MAX_PROCESSES] ids are kept: the oldest are forgotten.
 */
internal class AgyFailures {
    // In the order of the first failure of each process id.
    private val counts = LinkedHashMap<Long, Int>()

    /** The counts, to tell a change of them. */
    val snapshot: Map<Long, Int> get() = LinkedHashMap(counts)

    fun accept(line: AgyHookLine) {
        if (line.event != AgyEvent.StopFailure) return
        for (pid in line.processes) counts[pid] = (counts[pid] ?: 0) + 1
        while (counts.size > MAX_PROCESSES) counts.remove(counts.keys.first())
    }

    /** How many failed turns the hook has reported for the process [pid]. */
    fun of(pid: Long): Int = counts[pid] ?: 0

    fun reset() = counts.clear()

    private companion object {
        const val MAX_PROCESSES = 64
    }
}
