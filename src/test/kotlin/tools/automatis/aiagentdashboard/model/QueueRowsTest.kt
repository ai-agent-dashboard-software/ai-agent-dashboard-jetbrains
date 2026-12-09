package tools.automatis.aiagentdashboard.model

import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.Harness

/** What the Queue block lists and in which order: the waiting terminals of the projects that are not hidden, the oldest wait first. */
class QueueRowsTest {
    private val claude = Harness("claude-code", "Claude Code")

    private fun terminal(
        id: String,
        state: AgentState,
        since: Long? = null,
    ) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, claude, state, waitingSince = since)

    private fun project(
        id: String,
        vararg terminals: TerminalEntry,
        hidden: Boolean = false,
    ) = ProjectEntry("/work/$id", id, "/work/$id", terminals.toList(), hidden)

    private fun idsOf(rows: List<QueueRow>) = rows.map { it.project.name + "/" + it.terminal.id }

    @Test
    fun onlyTheTerminalsThatWaitForTheUserAreListed() {
        val rows =
            queueRowsOf(
                listOf(
                    project(
                        "a",
                        terminal("turn", AgentState.YOUR_TURN, 10),
                        terminal("done", AgentState.FINISHED, 20),
                        terminal("failed", AgentState.FAILED, 30),
                        terminal("working", AgentState.WORKING),
                        terminal("idle", AgentState.IDLE),
                        terminal("external", AgentState.EXTERNAL_WAIT),
                        terminal("none", AgentState.NONE),
                    ),
                ),
            )

        assertEquals(listOf("a/turn", "a/done", "a/failed"), idsOf(rows))
    }

    @Test
    fun theHiddenProjectsCountOnlyTheTerminalsThatWaitForTheUser() {
        val projects =
            listOf(
                project("shown", terminal("t0", AgentState.YOUR_TURN, 1)),
                project(
                    "h1",
                    terminal("t1", AgentState.YOUR_TURN, 1),
                    terminal("t2", AgentState.FINISHED),
                    terminal("t3", AgentState.WORKING),
                    terminal("t4", AgentState.IDLE),
                    hidden = true,
                ),
                project("h2", terminal("t5", AgentState.FAILED, 3), terminal("t6", AgentState.NONE), hidden = true),
                project("h3", terminal("t7", AgentState.EXTERNAL_WAIT), hidden = true),
            )

        assertEquals(listOf(1, 2, 1, 0), projects.map { it.waitingCount() })
        assertEquals("only the hidden projects, only the waiting states", 3, hiddenWaitingCount(projects))
        assertEquals(0, hiddenWaitingCount(projects.filterNot { it.hidden }))
    }

    @Test
    fun theTerminalsOfAHiddenProjectAreNotListed() {
        val rows =
            queueRowsOf(
                listOf(
                    project("shown", terminal("t1", AgentState.YOUR_TURN, 5)),
                    project("hidden", terminal("t2", AgentState.YOUR_TURN, 1), hidden = true),
                ),
            )

        assertEquals(listOf("shown/t1"), idsOf(rows))
    }

    @Test
    fun theOldestWaitIsFirstWhateverTheProjectOrder() {
        val rows =
            queueRowsOf(
                listOf(
                    project("a", terminal("late", AgentState.FINISHED, 300), terminal("early", AgentState.YOUR_TURN, 100)),
                    project("b", terminal("middle", AgentState.FAILED, 200)),
                ),
            )

        assertEquals(listOf("a/early", "b/middle", "a/late"), idsOf(rows))
    }

    @Test
    fun aTerminalThatStartsToWaitGoesToTheEndAndTheRowsBeforeItStay() {
        val before = listOf(project("a", terminal("t1", AgentState.YOUR_TURN, 100), terminal("t2", AgentState.FINISHED, 200)))
        val after =
            listOf(
                project(
                    "a",
                    terminal("t0", AgentState.YOUR_TURN, 300),
                    terminal("t1", AgentState.YOUR_TURN, 100),
                    terminal("t2", AgentState.FINISHED, 200),
                ),
            )

        assertEquals(listOf("a/t1", "a/t2"), idsOf(queueRowsOf(before)))
        assertEquals(listOf("a/t1", "a/t2", "a/t0"), idsOf(queueRowsOf(after)))
    }

    @Test
    fun aWaitWhoseStartWasNotSeenCountsAsTheOldestAndEqualStartsKeepTheOrderOfTheProjectsAndTerminals() {
        val rows =
            queueRowsOf(
                listOf(
                    project("a", terminal("seen", AgentState.YOUR_TURN, 100), terminal("tie1", AgentState.FINISHED, 500)),
                    project("b", terminal("unknown", AgentState.YOUR_TURN, null), terminal("tie2", AgentState.FINISHED, 500)),
                ),
            )

        assertEquals(listOf("b/unknown", "a/seen", "a/tie1", "b/tie2"), idsOf(rows))
    }

    @Test
    fun noProjectGivesNoRow() {
        assertEquals(emptyList<QueueRow>(), queueRowsOf(emptyList()))
        assertEquals(emptyList<QueueRow>(), queueRowsOf(listOf(project("a", terminal("t", AgentState.WORKING)))))
    }

    @Test
    fun aReadYourTurnStaysInTheQueueAtItsPlaceAndAReadFinishedIsNotThereBecauseItIsIdle() {
        val asking = terminal("asking", AgentState.YOUR_TURN, 100).copy(unread = false)
        val later = terminal("later", AgentState.FINISHED, 200).copy(unread = true)
        val looked = terminal("looked", AgentState.IDLE)

        assertEquals(listOf("a/asking", "a/later"), idsOf(queueRowsOf(listOf(project("a", later, asking, looked)))))
    }
}
