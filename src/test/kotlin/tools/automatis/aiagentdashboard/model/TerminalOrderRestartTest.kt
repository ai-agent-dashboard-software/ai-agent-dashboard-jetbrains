package tools.automatis.aiagentdashboard.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Whether the order that the user gave survives an IDE restart, with the names that the IDE gives a tab before and after it. While a
 * program runs, the label of a tab is the title that the program sets, but the IDE stores the name of the tab only (the name that the
 * user gave it, or else the default name), and a restored tab has that name as its label. So the order must be found again by the
 * name of the tab, never by the label.
 */
class TerminalOrderRestartTest {
    // A terminal of the session before the restart: the label shows the title of the agent, the IDE stores the name of the tab.
    private fun live(
        id: String,
        label: String,
        tabName: String,
    ) = TerminalEntry(id, label, TerminalState.RUNNING, tabName = tabName)

    // The same tab after the restart: no program runs, so its label is the name that the IDE stored.
    private fun restored(
        id: String,
        tabName: String,
    ) = TerminalEntry(id, tabName, TerminalState.NOT_STARTED, tabName = tabName)

    @Test
    fun theOrderOfTerminalsWithAgentsSurvivesARestartWhenTheLabelIsNotTheNameOfTheTab() {
        val session = TerminalOrder(emptyList())
        val before =
            listOf(
                live("1", "Local", "Local"),
                live("2", "✳ Fix the build", "Local (2)"),
                live("3", "codex: review", "Local (3)"),
            )
        session.update(before)
        session.place(listOf(before[2], before[0], before[1]))

        // The IDE restarts: the stored hint list is the only thing that stays, and the tabs come back in the order of the IDE.
        val afterRestart = TerminalOrder(session.hints)
        val order = afterRestart.update(listOf(restored("a", "Local"), restored("b", "Local (2)"), restored("c", "Local (3)")))

        assertEquals(listOf("c", "a", "b"), order.map { it.id })
    }

    @Test
    fun twoTerminalsWithTheSameNameKeepTheirOrderAmongThemselvesAfterARestart() {
        val session = TerminalOrder(emptyList())
        val before = listOf(live("1", "Local", "Local"), live("2", "✳ Agent", "Local"), live("3", "Other", "Other"))
        session.update(before)
        session.place(listOf(before[2], before[1], before[0]))

        assertEquals(listOf("Other", "Local", "Local"), session.hints)
        val order = TerminalOrder(session.hints).update(listOf(restored("a", "Local"), restored("b", "Local"), restored("c", "Other")))

        assertEquals(listOf("c", "a", "b"), order.map { it.id })
    }

    @Test
    fun aTitleThatTheProgramSetsNeitherChangesTheStoredNameNorMovesTheTerminal() {
        val session = TerminalOrder(emptyList())
        val tabs = listOf(live("1", "Local", "Local"), live("2", "Local (2)", "Local (2)"))
        session.update(tabs)
        session.place(listOf(tabs[1], tabs[0]))
        val hintsBefore = session.hints

        val order = session.update(listOf(live("1", "✳ Agent", "Local"), live("2", "Local (2)", "Local (2)")))

        assertEquals(listOf("2", "1"), order.map { it.id })
        assertEquals(listOf("Local (2)", "Local"), session.hints)
        assertEquals(hintsBefore, session.hints)
    }

    @Test
    fun aRenameOfTheTabStillRenamesItsEntryAndTheNewNameIsFoundAfterARestart() {
        val session = TerminalOrder(emptyList())
        val tabs = listOf(live("1", "Local", "Local"), live("2", "✳ Agent", "Local (2)"))
        session.update(tabs)
        session.place(listOf(tabs[1], tabs[0]))

        session.update(listOf(live("1", "Local", "Local"), live("2", "✳ Agent", "Build")))

        assertEquals(listOf("Build", "Local"), session.hints)
        val order = TerminalOrder(session.hints).update(listOf(restored("a", "Local"), restored("b", "Build")))
        assertEquals(listOf("b", "a"), order.map { it.id })
    }

    // The list of 1.0.0 holds the labels that the terminals had when the user moved one. The names that match a name of a tab keep
    // their places; a label that the IDE never stored, such as the title of an agent, matches nothing and the order of the IDE decides.
    @Test
    fun aListOfLabelsFromTheFirstVersionKeepsTheOrderWhereTheNamesMatchAndTheOthersFollowInTheOrderOfTheIde() {
        val oldList = listOf("Local (3)", "✳ Fix the build", "Local")

        val order =
            TerminalOrder(oldList).update(listOf(restored("a", "Local"), restored("b", "Local (2)"), restored("c", "Local (3)")))

        assertEquals(listOf("c", "a", "b"), order.map { it.id })
    }
}
