package tools.automatis.aiagentdashboard.harness

import java.time.Instant

/**
 * A process of one run: its id and the time it started, because an id can be used again for another process. The
 * start time is null when the JDK does not report it; such a process is not told apart from another one.
 */
data class ProcessId(
    val pid: Long,
    val startInstant: Instant?,
)

/** The harness that a process of a tree is, and that process. */
data class HarnessMatch(
    val harness: Harness,
    val process: ProcessId,
)

/**
 * What one reading of a tree says about the harness: the [match] among the readable processes, or null, and the
 * processes that run but cannot be read and are strictly closer to the shell than the match, or anywhere in the tree
 * when there is no match; only processes with a known start time are listed. A harness that was found before and is
 * among them is the same process and still runs, and nothing readable is as close to the shell as it.
 */
data class HarnessReading(
    val match: HarnessMatch?,
    val unreadable: Set<ProcessId> = emptySet(),
)
