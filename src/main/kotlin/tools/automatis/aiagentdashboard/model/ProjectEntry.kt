package tools.automatis.aiagentdashboard.model

/**
 * One open project as the project list shows it.
 *
 * @property id the base path of the project, or its location hash when the project has no base path
 * @property name the project name
 * @property location the base path of the project, or null when the project has none
 * @property terminals the terminals of the project, in the order that the user chose, and those that have no place in it after them, in the order of the IDE
 * @property hidden whether the user hid the project
 * @property minimized whether the IDE window of the project is minimized in the operating system
 * @property agentSummary the most important state among the terminals of the project, see [summaryOf]; it comes from
 * [terminals], so a change of one terminal gives the new entry of that project its own summary and nothing else changes, and it
 * is not part of the equality of the entry
 * @property focusSummary the same rule over the terminals that the usual rule of Focus Mode does not list, see
 * [TerminalEntry.listedByAgentState]: what the row of the project shows in the mode, the work of an agent that the mode would hide,
 * also when that terminal is listed because it has the keyboard focus. It is not part of the equality of the entry either
 */
data class ProjectEntry(
    val id: String,
    val name: String,
    val location: String?,
    val terminals: List<TerminalEntry> = emptyList(),
    val hidden: Boolean = false,
    val minimized: Boolean = false,
) {
    val agentSummary: AgentState = summaryOf(terminals)
    val focusSummary: AgentState = summaryOf(terminals) { !it.listedByAgentState }
}
