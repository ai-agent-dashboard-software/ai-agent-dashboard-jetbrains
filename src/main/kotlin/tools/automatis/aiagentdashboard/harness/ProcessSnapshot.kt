package tools.automatis.aiagentdashboard.harness

import java.time.Instant

/**
 * One process as the JDK reports it.
 *
 * @param parentPid the process id of the parent, or 0 when the parent could not be read: the process then does not
 *   connect to a tree
 * @param command the executable path from `ProcessHandle.Info.command()`, or null when the process cannot be read
 * @param arguments `ProcessHandle.Info.arguments()`: the arguments after argv[0], empty when they cannot be read
 * @param unreadable whether the process still runs but its command cannot be read, for example a process of another
 * user: it can be a harness that is hidden from the plugin. A process that has ended is not unreadable
 * @param startInstant `ProcessHandle.Info.startInstant()`, or null when the JDK does not report it
 */
data class ProcessSnapshot(
    val pid: Long,
    val parentPid: Long,
    val command: String?,
    val arguments: List<String>,
    val unreadable: Boolean = false,
    val startInstant: Instant? = null,
)
