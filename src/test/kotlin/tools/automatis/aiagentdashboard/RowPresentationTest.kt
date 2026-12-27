package tools.automatis.aiagentdashboard

import junit.framework.TestCase
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState

/** The number after the name of a collapsed project, which the columns show, and the terminals that Focus Mode lists. */
class RowPresentationTest : TestCase() {
    private val shell = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val agent = TerminalEntry("t2", "claude", TerminalState.RUNNING, Harness("claude-code", "Claude Code"))
    private val other = TerminalEntry("t3", "build", TerminalState.NOT_STARTED)

    private fun project(vararg terminals: TerminalEntry) = ProjectEntry("/p", "p", "/p", terminals = terminals.toList())

    // The terminal that a click on a project row switches to: the longest wait of the most important waiting state, else the first one that is listed.
    private fun waiting(
        id: String,
        state: AgentState,
        since: Long?,
    ) = agent.copy(id = id, agentState = state, waitingSince = since)

    fun testAClickOnAProjectWithoutAWaitingTerminalGoesToTheFirstListedTerminalAsBefore() {
        val working = agent.copy(id = "w", agentState = AgentState.WORKING)
        val idle = agent.copy(id = "i", agentState = AgentState.IDLE)
        val entry = project(shell, working, idle)

        assertSame("without Focus Mode the first terminal", shell, RowPresentation.clickTarget(entry, focusMode = false, focused = null))
        assertSame(
            "Focus Mode: the first terminal that it lists",
            idle,
            RowPresentation.clickTarget(entry, focusMode = true, focused = null),
        )
        assertSame(
            "the terminal that keeps the focus is listed",
            working,
            RowPresentation.clickTarget(entry, true, TerminalTarget(entry.id, "w")),
        )
        assertSame("Focus Mode lists none: the first terminal", shell, RowPresentation.clickTarget(project(shell, working), true, null))
        assertNull("no terminal", RowPresentation.clickTarget(project(), focusMode = true, focused = null))
    }

    fun testAClickOnAProjectWithOneWaitingTerminalGoesToItWhereverItStands() {
        val turn = waiting("turn", AgentState.YOUR_TURN, 10)
        val entry = project(shell, agent.copy(id = "i", agentState = AgentState.IDLE), turn)

        assertSame(turn, RowPresentation.clickTarget(entry, focusMode = false, focused = null))
        assertSame(turn, RowPresentation.clickTarget(entry, focusMode = true, focused = null))
    }

    fun testAClickOnAProjectGoesToTheStateThatItsIconShowsAsksThenFailedThenFinishedWhateverTheTimes() {
        val finished = waiting("finished", AgentState.FINISHED, 100)
        val failed = waiting("failed", AgentState.FAILED, 200)
        val asks = waiting("asks", AgentState.YOUR_TURN, 300)

        for (focusMode in listOf(true, false)) {
            for ((entry, target) in listOf(
                project(shell, finished, failed, asks) to asks,
                project(asks, failed, finished) to asks,
                project(shell, finished, failed) to failed,
                project(shell, finished) to finished,
            )) {
                assertSame(target, RowPresentation.clickTarget(entry, focusMode, focused = null))
                assertEquals("the icon of the collapsed project", target.agentState, entry.agentSummary)
            }
        }
    }

    fun testAClickOnAProjectWithSeveralTerminalsInOneWaitingStateGoesToTheOneThatWaitedLongest() {
        for (state in listOf(AgentState.YOUR_TURN, AgentState.FAILED, AgentState.FINISHED)) {
            val newer = waiting("newer", state, 300)
            val oldest = waiting("oldest", state, 100)
            val middle = waiting("middle", state, 200)

            assertSame(oldest, RowPresentation.clickTarget(project(shell, newer, oldest, middle), focusMode = true, focused = null))
            assertSame(oldest, RowPresentation.clickTarget(project(newer, middle, oldest), focusMode = false, focused = null))
        }
    }

    fun testAWaitingTerminalWithAnUnknownStartCountsAsTheOldestOfItsStateAndATieKeepsTheOrderOfTheTerminals() {
        val known = waiting("known", AgentState.FINISHED, 5)
        val unknown = waiting("unknown", AgentState.FINISHED, null)
        val twin = waiting("twin", AgentState.FINISHED, 5)
        val asks = waiting("asks", AgentState.YOUR_TURN, 500)

        assertSame(unknown, RowPresentation.clickTarget(project(known, unknown), focusMode = true, focused = null))
        assertSame("an unknown start does not beat a question", asks, RowPresentation.clickTarget(project(unknown, asks), true, null))
        assertSame(
            "a tie: the first of the terminals",
            known,
            RowPresentation.clickTarget(project(known, twin), focusMode = true, focused = null),
        )
        assertSame(twin, RowPresentation.clickTarget(project(twin, known), focusMode = true, focused = null))
        assertSame(
            "two unknown starts: the first",
            unknown,
            RowPresentation.clickTarget(project(unknown, unknown.copy(id = "u2")), true, null),
        )
    }

    fun testWithoutFocusModeEveryTerminalIsListedAndAProjectHasNoNumberUnlessItIsCollapsed() {
        val entry = project(shell, agent, other)

        assertEquals(entry.terminals, RowPresentation.shownTerminals(entry, focusMode = false, focused = null))
        assertNull(RowPresentation.projectCount(entry, collapsed = false))
        assertEquals("3", RowPresentation.projectCount(entry, collapsed = true))
    }

    fun testAProjectWithoutTerminalsAndAHiddenProjectShowNoNumber() {
        assertNull(RowPresentation.projectCount(project(), collapsed = true))
        assertNull(RowPresentation.projectCount(project(shell).copy(hidden = true), collapsed = true))
    }

    fun testFocusModeListsTheTerminalsWhereAnAgentRunsAndDoesNotWorkForEveryState() {
        val listed = setOf(AgentState.YOUR_TURN, AgentState.FINISHED, AgentState.FAILED, AgentState.IDLE, AgentState.EXTERNAL_WAIT)
        // The state of a terminal without a harness is none, so every other state is the state of a terminal with a harness.
        for (state in AgentState.entries - AgentState.NONE) {
            val terminal = agent.copy(id = "state-${state.name}", agentState = state)
            val entry = project(shell, terminal, other)
            val expected = if (state in listed) listOf(terminal) else emptyList()

            assertEquals(state.name, expected, RowPresentation.shownTerminals(entry, focusMode = true, focused = null))
            assertEquals(state.name, state in listed, terminal.listedByAgentState)
        }
    }

    fun testFocusModeDoesNotListATerminalWithoutAHarnessWhateverItsStateIs() {
        for (state in AgentState.entries) {
            val bare = shell.copy(agentState = state)

            assertEquals(
                state.name,
                emptyList<TerminalEntry>(),
                RowPresentation.shownTerminals(project(bare), focusMode = true, focused = null),
            )
        }
    }

    fun testFocusModeListsAHarnessThatGivesNoSignalAsIdleBecauseThePluginCannotKnowThatItWorks() {
        // Kimi Code, Antigravity and Gemini CLI: the state machine gives a harness without an observation the state idle.
        val silent = TerminalEntry("t9", "gemini", TerminalState.RUNNING, Harness("gemini-cli", "Gemini CLI"), AgentState.IDLE)

        assertEquals(listOf(silent), RowPresentation.shownTerminals(project(shell, silent), focusMode = true, focused = null))
        assertEquals(AgentState.NONE, RowPresentation.projectSummary(project(shell, silent), collapsed = false, focusMode = true))
    }

    fun testFocusModeKeepsTheOrderOfTheUserAndListsNothingForAProjectWithoutTerminals() {
        val finished = agent.copy(id = "f", agentState = AgentState.FINISHED)
        val asking = agent.copy(id = "a", agentState = AgentState.YOUR_TURN)
        val working = agent.copy(id = "w", agentState = AgentState.WORKING)
        val entry = project(finished, working, shell, asking)

        assertEquals(listOf(finished, asking), RowPresentation.shownTerminals(entry, focusMode = true, focused = null))
        assertEquals(emptyList<TerminalEntry>(), RowPresentation.shownTerminals(project(), focusMode = true, focused = null))
    }

    fun testWithFocusModeTheSummaryIsTheOneOfTheTerminalsThatAreNotListedWhateverTheCollapsedStateIs() {
        val working = agent.copy(id = "w", agentState = AgentState.WORKING)
        val asking = agent.copy(id = "a", agentState = AgentState.YOUR_TURN)
        val entry = project(shell, working, asking)

        for (collapsed in listOf(false, true)) {
            assertEquals(AgentState.WORKING, RowPresentation.projectSummary(entry, collapsed, focusMode = true))
        }
        assertEquals(
            "without the mode the summary of all the terminals, while collapsed",
            AgentState.YOUR_TURN,
            RowPresentation.projectSummary(entry, collapsed = true, focusMode = false),
        )
        assertEquals(AgentState.NONE, RowPresentation.projectSummary(entry, collapsed = false, focusMode = false))
    }

    fun testWithFocusModeNothingIsShownWhenNoAgentWorksAndTheAskingAgentsAreNotSummarised() {
        val asking = agent.copy(id = "a", agentState = AgentState.YOUR_TURN)
        val clock = agent.copy(id = "c", agentState = AgentState.EXTERNAL_WAIT)

        assertEquals(AgentState.NONE, RowPresentation.projectSummary(project(shell, asking, clock), collapsed = true, focusMode = true))
        assertEquals(AgentState.NONE, RowPresentation.projectSummary(project(), collapsed = true, focusMode = true))
    }

    fun testTheSummaryOfAHiddenProjectIsNothingInFocusModeToo() {
        val working = agent.copy(id = "w", agentState = AgentState.WORKING)

        assertEquals(
            AgentState.NONE,
            RowPresentation.projectSummary(project(working).copy(hidden = true), collapsed = true, focusMode = true),
        )
    }

    // The two cannot disagree, exactly: a terminal that the usual rule lists, see listedByAgentState, is never counted in the summary,
    // and the summary counts every terminal that the usual rule does not list. The one terminal that can be both listed and counted is
    // the focused one that the usual rule hides: Focus Mode lists it, and the project row still shows the work of its agent.
    fun testATerminalListedByTheUsualRuleIsNeverSummarisedAndTheOnlyOneBothListedAndSummarisedIsTheFocusedOneThatTheRuleHides() {
        for (state in AgentState.entries) {
            for (harness in listOf(null, Harness("claude-code", "Claude Code"))) {
                for (focusedTerminal in listOf(false, true)) {
                    val terminal = TerminalEntry("t", "tab", TerminalState.RUNNING, harness, state)
                    val entry = project(terminal)
                    val focused = if (focusedTerminal) TerminalTarget(entry.id, "t") else null
                    val what = "$state $harness focused $focusedTerminal"

                    val listed = RowPresentation.shownTerminals(entry, focusMode = true, focused = focused).isNotEmpty()
                    val summarised = RowPresentation.projectSummary(entry, collapsed = false, focusMode = true) != AgentState.NONE

                    assertEquals(what, terminal.listedByAgentState || focusedTerminal, listed)
                    if (terminal.listedByAgentState) assertFalse(what, summarised)
                    if (listed && summarised) assertTrue(what, focusedTerminal && !terminal.listedByAgentState)
                }
            }
        }
    }

    fun testFocusModeListsTheFocusedTerminalWhateverItsStateAndWithoutAHarnessAndOnlyWhenItIsTheOneThatHasTheFocus() {
        val working = agent.copy(id = "w", agentState = AgentState.WORKING)
        val other = agent.copy(id = "x", agentState = AgentState.WORKING)
        val entry = project(working, other, shell)

        for (state in AgentState.entries) {
            val terminal = agent.copy(id = "state-${state.name}", agentState = state)
            val project = project(terminal)
            assertTrue(state.name, RowPresentation.isListed(project.id, terminal, TerminalTarget(project.id, terminal.id)))
            assertEquals(state.name, terminal.listedByAgentState, RowPresentation.isListed(project.id, terminal, null))
            assertEquals(
                "another terminal has the focus",
                terminal.listedByAgentState,
                RowPresentation.isListed(project.id, terminal, TerminalTarget(project.id, "other")),
            )
            assertEquals(
                "a terminal of another project has the focus",
                terminal.listedByAgentState,
                RowPresentation.isListed(project.id, terminal, TerminalTarget("/q", terminal.id)),
            )
        }
        assertEquals(listOf(working), RowPresentation.shownTerminals(entry, focusMode = true, focused = TerminalTarget(entry.id, "w")))
        assertEquals(listOf(shell), RowPresentation.shownTerminals(entry, focusMode = true, focused = TerminalTarget(entry.id, shell.id)))
        assertEquals(
            "without the mode every terminal is listed",
            entry.terminals,
            RowPresentation.shownTerminals(entry, focusMode = false, focused = TerminalTarget(entry.id, "w")),
        )
    }

    fun testFocusModeListsTheTerminalThatIsRenamedWhateverItsStateAndTheFocusAndOnlyThatOne() {
        for (state in AgentState.entries) {
            for (harness in listOf(null, Harness("claude-code", "Claude Code"))) {
                val terminal = TerminalEntry("t", "tab", TerminalState.RUNNING, harness, state)
                val project = project(terminal, shell)
                val what = "$state $harness"

                assertTrue(what, RowPresentation.isListed(project.id, terminal, null, TerminalTarget(project.id, "t")))
                assertEquals(what, terminal.listedByAgentState, RowPresentation.isListed(project.id, terminal, null, null))
                assertEquals(
                    "$what: another terminal is renamed",
                    terminal.listedByAgentState,
                    RowPresentation.isListed(project.id, terminal, null, TerminalTarget(project.id, shell.id)),
                )
                assertEquals(
                    "$what: a terminal of another project is renamed",
                    terminal.listedByAgentState,
                    RowPresentation.isListed(project.id, terminal, null, TerminalTarget("/q", "t")),
                )
            }
        }
        val working = agent.copy(id = "w", agentState = AgentState.WORKING)
        val entry = project(working, shell)
        val renamed = TerminalTarget(entry.id, "w")
        assertEquals(listOf(working), RowPresentation.shownTerminals(entry, focusMode = true, focused = null, renaming = renamed))
        assertEquals(
            "the focus lists another terminal, the rename this one",
            listOf(working, shell),
            RowPresentation.shownTerminals(entry, focusMode = true, focused = TerminalTarget(entry.id, shell.id), renaming = renamed),
        )
        assertEquals(emptyList<TerminalEntry>(), RowPresentation.shownTerminals(entry, focusMode = true, focused = null, renaming = null))
        assertEquals(
            "without the mode every terminal is listed",
            entry.terminals,
            RowPresentation.shownTerminals(entry, focusMode = false, focused = null, renaming = renamed),
        )
    }

    fun testTheRowOfATerminalChangesWithWhatItShowsButNotWithTheStateOfTheAgent() {
        val before = agent.copy(agentState = AgentState.IDLE)

        assertFalse(RowPresentation.terminalRowChanged(before, before.copy(agentState = AgentState.WORKING)))
        assertFalse(RowPresentation.terminalRowChanged(before, before.copy()))
        assertTrue("the name of the tab", RowPresentation.terminalRowChanged(before, before.copy(title = "renamed")))
        assertTrue(
            "the grey of a terminal without a shell",
            RowPresentation.terminalRowChanged(before, before.copy(state = TerminalState.EXITED)),
        )
        assertTrue("the name of the harness", RowPresentation.terminalRowChanged(before, before.copy(harness = Harness("codex", "Codex"))))
        assertTrue("no harness", RowPresentation.terminalRowChanged(before, before.copy(harness = null)))
    }

    fun testTheRowOfAProjectChangesWithItsOwnFieldsAndItsLocationHintButNotWithItsTerminals() {
        val before = project(shell, other)

        assertFalse(
            "the terminals are rows of their own",
            RowPresentation.projectRowChanged(before, project(shell.copy(harness = agent.harness), agent), listOf(before), listOf(before)),
        )
        assertTrue(
            "the name",
            RowPresentation.projectRowChanged(before, before.copy(name = "q"), listOf(before), listOf(before.copy(name = "q"))),
        )
        assertTrue(
            "the minimized mark",
            RowPresentation.projectRowChanged(before, before.copy(minimized = true), listOf(before), listOf(before.copy(minimized = true))),
        )
        val sameName = ProjectEntry("/q/p", "p", "/q/p")
        assertTrue(
            "a project with the same name appears",
            RowPresentation.projectRowChanged(before, before, listOf(before), listOf(before, sameName)),
        )
    }
}
