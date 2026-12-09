package tools.automatis.aiagentdashboard.model

import tools.automatis.aiagentdashboard.notification.waitsForUser

/** The side of the panel that the Queue block stands on while the panel has two or more columns. */
enum class QueueSide {
    /** The block takes the first column. */
    LEFT,

    /** The block takes the last column. */
    RIGHT,
}

/** One row of the Queue block: a terminal whose agent waits for the user, and the project that it belongs to. */
internal data class QueueRow(
    val project: ProjectEntry,
    val terminal: TerminalEntry,
)

/**
 * What the Queue block lists for [projects]: one row for each terminal whose agent waits for the user (see [waitsForUser]: Your Turn,
 * Finished, Failed) in a project that is not hidden, which are the terminals that give a notification and count in the Dock. The list
 * is ordered by [TerminalEntry.waitingSince], oldest first, so a terminal that starts to wait goes to the end and a row never jumps over
 * another one. A terminal whose start of the wait the plugin did not see has none, and counts as the oldest: it waited before the plugin
 * looked. The sort is stable, so terminals that began to wait together stay in the order of the projects and of the terminals of a project.
 */
internal fun queueRowsOf(projects: List<ProjectEntry>): List<QueueRow> =
    projects
        .asSequence()
        .filterNot { it.hidden }
        .flatMap { project ->
            project.terminals
                .asSequence()
                .filter { it.agentState.waitsForUser() }
                .map { QueueRow(project, it) }
        }.sortedBy { it.terminal.waitingSince ?: Long.MIN_VALUE }
        .toList()

/** The number of the terminals of this project whose agent waits for the user, see [waitsForUser]. */
internal fun ProjectEntry.waitingCount(): Int = terminals.count { it.agentState.waitsForUser() }

/**
 * The number of the terminals that wait for the user in the hidden projects of [projects]. A hidden project is silent: its terminals are no rows of the Queue and give no
 * notification, sound or Dock number; only the button of the hidden projects and its popup tell that they wait.
 */
internal fun hiddenWaitingCount(projects: List<ProjectEntry>): Int = projects.filter { it.hidden }.sumOf { it.waitingCount() }
