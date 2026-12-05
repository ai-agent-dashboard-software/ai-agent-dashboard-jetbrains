package tools.automatis.aiagentdashboard

import com.intellij.openapi.components.service
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState

/**
 * Focus Mode: a terminal is not listed while its agent works and a terminal without an agent is not listed, every
 * other terminal is, every project stays as a row with its name and the icon of work while an agent of it works, the collapsed state
 * of the projects is not used and not written, and the rows come and go as the states change.
 */
internal class AiAgentDashboardFocusModeTest : ColumnsTestCase() {
    private fun terminal(
        id: String,
        state: AgentState,
    ) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, claude, state)

    private val bare = TerminalEntry("a6", "bare", TerminalState.RUNNING)
    private val works = terminal("a3", AgentState.WORKING)
    private val asks = terminal("a1", AgentState.YOUR_TURN)
    private val idle = terminal("a4", AgentState.IDLE)
    private val done = terminal("a2", AgentState.FINISHED)
    private val clock = terminal("a5", AgentState.EXTERNAL_WAIT)

    // Four terminals are listed, in the order of the user, and two are not: the one without an agent and the one that works.
    private val busy = ProjectEntry("/work/busy", "busy", "/work/busy", terminals = listOf(bare, works, asks, idle, done, clock))

    // The user ordered the terminal that finished before the one that asks.
    private val reordered = ProjectEntry("/work/reordered", "reordered", "/work/reordered", terminals = listOf(works, done, asks))

    // Two terminals are listed and nothing works.
    private val calm = ProjectEntry("/work/calm", "calm", "/work/calm", terminals = listOf(bare, idle, clock))

    // Nothing is listed: a shell, and an agent that works.
    private val onlyWorking = ProjectEntry("/work/working", "working", "/work/working", terminals = listOf(bare, works))
    private val onlyBare = ProjectEntry("/work/bare", "bare", "/work/bare", terminals = listOf(bare))

    // A hidden project whose terminals would be listed.
    private val hiddenBusy = ProjectEntry("/work/hidden", "hidden", "/work/hidden", terminals = listOf(asks, works), hidden = true)

    private val expansionState get() = service<AiAgentDashboardExpansionState>()

    // A terminal without a harness has no state, so the state none is a shell.
    private fun withStates(
        vararg states: AgentState,
        project: ProjectEntry = ProjectEntry("/work/p", "p", "/work/p"),
    ) = project.copy(
        terminals =
            states.mapIndexed { index, state ->
                if (state == AgentState.NONE) TerminalEntry("s$index", "tab s$index", TerminalState.RUNNING) else terminal("s$index", state)
            },
    )

    private fun terminalIds(columns: AiAgentDashboardColumns): List<List<String>> =
        columns.blocks.map { block -> block.rows.mapNotNull { (it.item as? TerminalEntry)?.id } }

    private fun headerSummaries(columns: AiAgentDashboardColumns): List<AgentState> = columns.blocks.map { it.header.summary }

    fun testTheColumnsListTheTerminalsWhereAnAgentDoesNotWorkInTheOrderOfTheUser() {
        model.setFocusMode(true)
        val columns = columnsOn(MutableStateFlow(listOf(busy, reordered, calm, onlyWorking, beta, hiddenBusy)))

        assertEquals(
            listOf(
                listOf(busy, asks, idle, done, clock),
                listOf(reordered, done, asks),
                listOf(calm, idle, clock),
                listOf(onlyWorking),
                listOf(beta),
                listOf(HiddenGroup),
            ),
            itemsOf(columns),
        )
    }

    fun testEveryStateOfAnAgentIsListedExceptWorkAndAShellIsNeverListed() {
        model.setFocusMode(true)
        val states = AgentState.entries - AgentState.NONE
        val projects =
            states.map { state ->
                withStates(state, project = ProjectEntry("/work/${state.name}", state.name, "/work/${state.name}"))
            }
        val flow = MutableStateFlow(projects + withStates(AgentState.NONE, project = ProjectEntry("/work/shell", "shell", "/work/shell")))
        val columns = columnsOn(flow)

        val listed = columns.blocks.associate { (it.header.item as ProjectEntry).name to it.rows.size - 1 }
        assertEquals(
            mapOf("IDLE" to 1, "WORKING" to 0, "YOUR_TURN" to 1, "EXTERNAL_WAIT" to 1, "FINISHED" to 1, "FAILED" to 1, "shell" to 0),
            listed,
        )
        assertEquals(
            listOf(
                "IDLE",
                "tab s0",
                "WORKING",
                "YOUR_TURN",
                "tab s0",
                "EXTERNAL_WAIT",
                "tab s0",
                "FINISHED",
                "tab s0",
                "FAILED",
                "tab s0",
                "shell",
            ),
            columns.blocks.flatMap { block -> block.rows.map(::textOf) },
        )
    }

    fun testAProjectRowHasTheNameAndNoNumberAndNoArrowAlsoWhenTheProjectIsCollapsed() {
        model.setFocusMode(true)
        model.setProjectCollapsed(busy.id, true)
        model.setProjectCollapsed(onlyWorking.id, true)
        val columns = columnsOn(MutableStateFlow(listOf(busy, onlyWorking, onlyBare, beta)))

        for (block in columns.blocks) {
            val header = block.header
            val project = header.item as ProjectEntry
            assertEquals(listOf(project.name to SimpleTextAttributes.REGULAR_ATTRIBUTES), fragmentsOf(header))
            assertEquals(Arrow.NONE, header.arrow)
            assertNull(header.count)
        }
        assertEquals(listOf(5, 1, 1, 1), columns.blocks.map { it.rows.size })
    }

    fun testTheRowOfAProjectShowsTheIconOfWorkOnlyWhileAnAgentOfTheProjectWorks() {
        model.setFocusMode(true)
        val columns = columnsOn(MutableStateFlow(listOf(busy, reordered, calm, onlyWorking, onlyBare, beta, hiddenBusy)))

        assertEquals(
            listOf(
                AgentState.WORKING,
                AgentState.WORKING,
                AgentState.NONE,
                AgentState.WORKING,
                AgentState.NONE,
                AgentState.NONE,
                AgentState.NONE,
            ),
            headerSummaries(columns),
        )
        assertTrue(columns.blocks.flatMap { it.rows }.none { row -> (row.item as? TerminalEntry)?.agentState == AgentState.WORKING })
        assertTrue(columns.blocks.flatMap { it.rows }.none { (it.icon as? ColumnRow.AgentIcon)?.state == AgentState.WORKING })
    }

    // The summary is the one of the terminals that are not listed: an agent that asks is listed and is not summarised, although
    // the summary of all the terminals of the project, which a collapsed project shows, puts it first.
    fun testTheSummaryIsComputedOverTheTerminalsThatAreNotListedAndNotOverAllOfThem() {
        val asksAndIdle = ProjectEntry("/work/ai", "ai", "/work/ai", terminals = listOf(bare, asks, idle, done))
        val asksAndWorks = ProjectEntry("/work/aw", "aw", "/work/aw", terminals = listOf(asks, works))
        model.setFocusMode(true)
        val columns = columnsOn(MutableStateFlow(listOf(asksAndIdle, asksAndWorks)))

        assertEquals(listOf(AgentState.NONE, AgentState.WORKING), headerSummaries(columns))
        assertEquals(AgentState.YOUR_TURN, asksAndIdle.agentSummary)
        assertEquals(AgentState.YOUR_TURN, asksAndWorks.agentSummary)
    }

    fun testTheIconOfWorkOfAProjectRowIsTheOneOfACollapsedProjectAndGoesWhenTheLastAgentStopsWorking() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.WORKING, AgentState.WORKING, AgentState.NONE)))
        model.setProjectCollapsed("/work/p", true)
        val collapsed = columnsOn(flow).blocks[0].header.summary
        model.setProjectCollapsed("/work/p", false)
        model.setFocusMode(true)
        val columns = columnsOn(flow)
        val header = columns.blocks[0].header

        assertEquals("the summary of a collapsed project", collapsed, header.summary)
        assertEquals(AgentState.WORKING, header.summary)

        flow.value = listOf(withStates(AgentState.IDLE, AgentState.WORKING, AgentState.NONE))
        settle()
        assertEquals("one agent works still", AgentState.WORKING, header.summary)

        flow.value = listOf(withStates(AgentState.IDLE, AgentState.EXTERNAL_WAIT, AgentState.NONE))
        settle()
        assertEquals("the last one stopped", AgentState.NONE, header.summary)
    }

    fun testTheNameOfTheProjectOfTheWindowIsBoldAndAMinimizedProjectIsItalicWithTheGreyMarkInTheMode() {
        model.setFocusMode(true)
        val columns = columnsOn(MutableStateFlow(listOf(alpha, onlyBare.copy(minimized = true))))

        assertEquals(listOf("alpha" to SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES), fragmentsOf(columns.blocks[0].header))
        assertEquals(
            listOf(
                "bare" to SimpleTextAttributes.REGULAR_ITALIC_ATTRIBUTES,
                " minimized" to SimpleTextAttributes.GRAYED_ATTRIBUTES,
            ),
            fragmentsOf(columns.blocks[1].header),
        )
    }

    fun testTheCollapsedStateIsNotUsedWhileTheModeIsOnAndNotWrittenAndAppliesAgainWhenItGoesOff() {
        model.setProjectCollapsed(busy.id, true)
        val columns = columnsOn(MutableStateFlow(listOf(busy)))
        assertEquals(listOf(listOf(busy)), itemsOf(columns))
        assertEquals("busy 6", textOf(columns.blocks[0].header))
        val written = expansionState.stateModificationCount

        model.setFocusMode(true)
        settle()
        assertEquals(listOf(listOf(busy, asks, idle, done, clock)), itemsOf(columns))
        assertEquals("busy", textOf(columns.blocks[0].header))
        assertEquals(Arrow.NONE, columns.blocks[0].header.arrow)
        assertEquals(AgentState.WORKING, columns.blocks[0].header.summary)

        model.setFocusMode(false)
        settle()
        assertEquals(listOf(listOf(busy)), itemsOf(columns))
        assertEquals("busy 6", textOf(columns.blocks[0].header))
        assertEquals(Arrow.COLLAPSED, columns.blocks[0].header.arrow)
        assertEquals(AgentState.YOUR_TURN, columns.blocks[0].header.summary)
        assertEquals("only the mode was written", written + 2, expansionState.stateModificationCount)
        assertEquals(setOf(busy.id), model.collapsedProjects.value)
    }

    fun testTheHiddenGroupKeepsItsArrowAndItsNumberAndAHiddenProjectShowsNoTerminalAndNoIcon() {
        model.setHiddenGroupExpanded(true)
        model.setFocusMode(true)
        val columns = columnsOn(MutableStateFlow(listOf(onlyBare, hiddenBusy)))

        assertEquals(listOf(listOf(onlyBare), listOf(HiddenGroup, hiddenBusy)), itemsOf(columns))
        assertEquals("Hidden  1", textOf(columns.blocks[1].header))
        assertEquals("the arrow of the Hidden group is unchanged", Arrow.EXPANDED, columns.blocks[1].header.arrow)
        assertEquals("hidden", textOf(columns.blocks[1].rows[1]))
        assertEquals(AgentState.NONE, columns.blocks[1].rows[1].summary)
    }

    fun testRowsComeAndGoWithTheStateAndAFinishedTerminalStaysListedAfterTheUserLookedAtIt() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.WORKING, AgentState.WORKING, AgentState.NONE)))
        model.setFocusMode(true)
        val columns = columnsOn(flow)
        assertEquals(listOf(1), columns.blocks.map { it.rows.size })
        val header = columns.blocks[0].header
        assertEquals(AgentState.WORKING, header.summary)

        flow.value = listOf(withStates(AgentState.YOUR_TURN, AgentState.WORKING, AgentState.NONE))
        settle()
        assertEquals(listOf("s0"), terminalIds(columns)[0])
        assertEquals("another agent works still", AgentState.WORKING, header.summary)

        flow.value = listOf(withStates(AgentState.FINISHED, AgentState.FINISHED, AgentState.NONE))
        settle()
        assertEquals(listOf("s0", "s1"), terminalIds(columns)[0])
        assertEquals(AgentState.NONE, header.summary)
        val row = rowOf(columns, 0, 1)

        // The user puts the focus into the first terminal: Finished ends, and the row stays.
        flow.value = listOf(withStates(AgentState.IDLE, AgentState.FINISHED, AgentState.NONE))
        settle()
        assertEquals(listOf("s0", "s1"), terminalIds(columns)[0])
        assertSame("the row that stays is the same component", row, rowOf(columns, 0, 1))
        assertSame(header, columns.blocks[0].header)

        flow.value = listOf(withStates(AgentState.IDLE, AgentState.WORKING, AgentState.NONE))
        settle()
        assertEquals("the agent works again", listOf("s0"), terminalIds(columns)[0])
        assertEquals(AgentState.WORKING, header.summary)

        flow.value = listOf(withStates(AgentState.IDLE, AgentState.EXTERNAL_WAIT, AgentState.NONE))
        settle()
        assertEquals(listOf("s0", "s1"), terminalIds(columns)[0])
    }

    fun testAStateChangeThatChangesTheListedRowsOrTheIconLaysOutOrRepaintsAndOneThatDoesNotAsksForNothing() {
        val flow = MutableStateFlow(listOf(withStates(AgentState.WORKING, AgentState.WORKING)))
        model.setFocusMode(true)
        val columns = columnsInScrollPaneOn(flow)
        val requests = recordRepaintRequests()
        settle()
        requests.invalid.clear()
        requests.dirty.clear()

        // A terminal that works loses its agent: it stays out of the list and the summary stays.
        flow.value = listOf(withStates(AgentState.NONE, AgentState.WORKING))
        settle()
        assertEquals("no listed row and no icon changed: no layout", emptyList<Any>(), requests.invalid)
        assertEquals("and no repaint", emptyList<Any>(), requests.dirty)

        flow.value = listOf(withStates(AgentState.NONE, AgentState.IDLE))
        settle()
        assertTrue("a row appeared: the view is laid out", requests.invalid.isNotEmpty())
        assertEquals(2, columns.blocks[0].rows.size)
        assertEquals("the last agent stopped", AgentState.NONE, columns.blocks[0].header.summary)

        requests.invalid.clear()
        flow.value = listOf(withStates(AgentState.NONE, AgentState.FINISHED))
        settle()
        assertEquals("a listed row that stays: no layout", emptyList<Any>(), requests.invalid)
    }

    // The layout puts a block into the shortest column, so a block moves to another column when the rows of an earlier block change.
    fun testABlockMovesToAnotherColumnWhenAnotherProjectGetsListedTerminals() {
        val flow = MutableStateFlow(listOf("a", "b", "c", "d").map { ProjectEntry("/work/$it", it, "/work/$it") })
        model.setFocusMode(true)
        val columns = columnsOn(flow)
        layOut(columns, width = JBUI.scale(500))
        val (a, b, c, d) = columns.blocks
        assertEquals("a and c stand in the first column, b and d in the second", listOf(a.x, b.x, a.x, b.x), listOf(a.x, b.x, c.x, d.x))
        assertTrue(a.x < b.x)

        flow.value = flow.value.map { if (it.name == "b") withStates(AgentState.YOUR_TURN, AgentState.FINISHED, project = it) else it }
        settle()
        layOut(columns, width = JBUI.scale(500))

        assertEquals("b is taller than a and c now, so d stands under them", listOf(a.x, b.x, a.x, a.x), listOf(a.x, b.x, c.x, d.x))
        assertSame("the block keeps its rows", d, columns.blocks[3])
    }

    fun testAClickOnAProjectRowOfTheColumnsSwitchesToItsFirstListedTerminalOrToItsFirstTerminalOrBringsTheWindowToTheFront() {
        model.setFocusMode(true)
        val columns = columnsOn(MutableStateFlow(listOf(reordered, onlyWorking, beta))).also { layOut(it) }

        for (block in 0..2) {
            columns.pointer.pressAndRelease(released(columns, centerOf(columns, rowOf(columns, block, 0))), 1)
        }
        columns.pointer.pressAndRelease(released(columns, centerOf(columns, rowOf(columns, 0, 2))), 1)

        assertEquals(listOf(reordered.id to "a2", onlyWorking.id to "a6", reordered.id to "a1"), navigated)
        assertEquals("a project without a terminal comes to the front as a window", listOf(beta.id), raised)
    }
}
