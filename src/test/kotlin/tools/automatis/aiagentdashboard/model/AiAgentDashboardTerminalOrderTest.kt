package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.components.service
import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters
import com.intellij.util.xmlb.XmlSerializer
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.terminal.TestTerminalService

/**
 * The order of the terminals of a project: what the model publishes, what it stores for the next start, and what leaves the
 * stored list as it is. The models of the tests list only the projects that the tests open themselves.
 */
class AiAgentDashboardTerminalOrderTest : BasePlatformTestCase() {
    private lateinit var alpha: NamedProject
    private lateinit var beta: NamedProject
    private val claude = Harness("claude-code", "Claude Code")
    private val expansionState get() = service<AiAgentDashboardExpansionState>()

    override fun setUp() {
        super.setUp()
        alpha = NamedProject(project, "/order/alpha")
        beta = NamedProject(project, "/order/beta")
        TestTerminalService.install(project, testRootDisposable)
    }

    private fun newModel(): AiAgentDashboardModel =
        newTestModel(testRootDisposable).also {
            it.projectClosed(project)
            it.projectOpened(alpha)
            it.projectOpened(beta)
        }

    private fun terminal(
        id: String,
        title: String,
        harness: Harness? = null,
    ) = TerminalEntry(id, title, TerminalState.RUNNING, harness)

    private fun titlesOf(
        model: AiAgentDashboardModel,
        project: NamedProject = alpha,
    ): List<String> =
        model.projects.value
            .first { it.id == project.basePath }
            .terminals
            .map { it.title }

    private fun terminalsOf(projects: List<ProjectEntry>): List<TerminalEntry> = projects.first { it.id == alpha.basePath }.terminals

    private fun idsOf(model: AiAgentDashboardModel): List<String> = terminalsOf(model.projects.value).map { it.id }

    private fun storedAlpha(): List<String> = expansionState.terminalOrder(alpha.basePath!!)

    fun testWithoutAStoredOrderTheTerminalsAreInTheOrderOfTheIde() {
        val model = newModel()

        model.setTerminals(alpha, listOf(terminal("t1", "b"), terminal("t2", "a"), terminal("t3", "c")))

        assertEquals(listOf("t1", "t2", "t3"), idsOf(model))
        assertEquals(emptyList<String>(), storedAlpha())
    }

    fun testATerminalIsMovedBeforeAnotherAndToTheEnd() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))

        model.moveTerminal(alpha.basePath!!, "t3", "t1")
        assertEquals(listOf("t3", "t1", "t2"), idsOf(model))

        model.moveTerminal(alpha.basePath!!, "t3", null)
        assertEquals(listOf("t1", "t2", "t3"), idsOf(model))

        model.moveTerminal(alpha.basePath!!, "t1", "t3")
        assertEquals(listOf("t2", "t1", "t3"), idsOf(model))
    }

    fun testAMoveStoresTheNamesOfAllTheTerminalsOfTheProjectInTheNewOrder() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))

        model.moveTerminal(alpha.basePath!!, "t3", "t1")

        assertEquals(listOf("c", "a", "b"), storedAlpha())
        assertEquals(emptyList<String>(), expansionState.terminalOrder(beta.basePath!!))
    }

    fun testTheOrderIsTheSameInEveryObserverOfTheModelAndStaysAfterTheIdePublishesTheTerminalsAgain() {
        val model = newModel()
        val flow = model.projects
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        model.moveTerminal(alpha.basePath!!, "t3", "t1")

        assertEquals(listOf("t3", "t1", "t2"), terminalsOf(flow.value).map { it.id })

        // The tracker always publishes the terminals in the order of the IDE, also when only a state changed.
        model.setTerminals(alpha, listOf(terminal("t1", "a", claude), terminal("t2", "b"), terminal("t3", "c")))

        assertEquals(listOf("t3", "t1", "t2"), idsOf(model))
        assertEquals(claude, terminalsOf(flow.value)[1].harness)
    }

    fun testAnUpdateThatChangesNothingPublishesTheSameListAndStoresNothing() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        model.moveTerminal(alpha.basePath!!, "t3", "t1")
        val published = model.projects.value
        val count = expansionState.stateModificationCount

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))

        assertSame(published, model.projects.value)
        assertEquals(count, expansionState.stateModificationCount)
    }

    fun testAMoveThatLeavesTheOrderAsItIsOrNamesSomethingThatIsNotListedChangesNothing() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        val published = model.projects.value
        val count = expansionState.stateModificationCount

        model.moveTerminal(alpha.basePath!!, "t2", "t2")
        model.moveTerminal(alpha.basePath!!, "t2", "t3")
        model.moveTerminal(alpha.basePath!!, "t3", null)
        model.moveTerminal(alpha.basePath!!, "unknown", "t1")
        model.moveTerminal(alpha.basePath!!, "t1", "unknown")
        model.moveTerminal("/order/unknown", "t1", "t2")
        model.moveTerminal(beta.basePath!!, "t1", "t2")

        assertSame(published, model.projects.value)
        assertEquals(count, expansionState.stateModificationCount)
        assertEquals(emptyList<String>(), storedAlpha())
    }

    fun testATerminalIsNotMovedIntoAnotherProject() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b")))
        model.setTerminals(beta, listOf(terminal("u1", "x"), terminal("u2", "y")))

        model.moveTerminal(alpha.basePath!!, "t1", "u2")
        model.moveTerminal(beta.basePath!!, "t1", "u1")

        assertEquals(listOf("a", "b"), titlesOf(model))
        assertEquals(listOf("x", "y"), titlesOf(model, beta))
        assertEquals(emptyList<String>(), storedAlpha())
    }

    fun testTheOrderOfAProjectIsStoredAndALaterStartShowsItByTheNamesOfTheTerminals() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        model.moveTerminal(alpha.basePath!!, "t3", "t1")
        model.moveTerminal(alpha.basePath!!, "t2", "t1")
        assertEquals(listOf("c", "b", "a"), storedAlpha())

        // A start later: the terminals have other ids and come in the order of the IDE.
        val laterModel = newModel()
        laterModel.setTerminals(alpha, listOf(terminal("n1", "a"), terminal("n2", "b"), terminal("n3", "c")))

        assertEquals(listOf("n3", "n2", "n1"), idsOf(laterModel))
    }

    fun testTerminalsWithTheSameNameTakeTheStoredEntriesOfThatNameInTheOrderOfTheIde() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("b", "a", "a", "c"))
        val model = newModel()

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "c"), terminal("t3", "a"), terminal("t4", "b")))

        assertEquals(listOf("t4", "t1", "t3", "t2"), idsOf(model))
    }

    fun testTerminalsWithoutAStoredEntryFollowInTheOrderOfTheIde() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("c", "a"))
        val model = newModel()

        model.setTerminals(
            alpha,
            listOf(terminal("t1", "new 1"), terminal("t2", "a"), terminal("t3", "a"), terminal("t4", "c"), terminal("t5", "new 2")),
        )

        // The second "a" has no entry: only one is stored.
        assertEquals(listOf("t4", "t2", "t1", "t3", "t5"), idsOf(model))
    }

    fun testANewTerminalGoesToTheEndAndTheStoredOrderIsNotTouchedByIt() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("c", "b", "a"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        val count = expansionState.stateModificationCount

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c"), terminal("t4", "d")))

        assertEquals(listOf("t3", "t2", "t1", "t4"), idsOf(model))
        assertEquals(count, expansionState.stateModificationCount)
        assertEquals(listOf("c", "b", "a"), storedAlpha())
    }

    fun testATerminalKeepsItsPlaceWhenItIsRenamedAndItsStoredEntryIsRenamedWithIt() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("c", "b", "a"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "build"), terminal("t3", "c")))

        assertEquals(listOf("t3", "t2", "t1"), idsOf(model))
        assertEquals(listOf("c", "build", "a"), storedAlpha())
        assertEquals(listOf("c", "build", "a"), titlesOf(model))

        // A later start finds the terminal under its new name.
        val laterModel = newModel()
        laterModel.setTerminals(alpha, listOf(terminal("n1", "a"), terminal("n2", "build"), terminal("n3", "c")))
        assertEquals(listOf("n3", "n2", "n1"), idsOf(laterModel))
    }

    fun testARenameToTheNameOfAnotherTerminalDoesNotMakeThemSwap() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("b", "a"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b")))

        model.setTerminals(alpha, listOf(terminal("t1", "b"), terminal("t2", "b")))

        assertEquals(listOf("t2", "t1"), idsOf(model))
        assertEquals(listOf("b", "b"), storedAlpha())
    }

    fun testTwoTerminalsWithTheSameNameKeepTheOrderThatTheUserGaveThemWhileTheIdeRuns() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "zsh"), terminal("t2", "zsh"), terminal("t3", "zsh")))

        model.moveTerminal(alpha.basePath!!, "t3", "t1")
        model.setTerminals(alpha, listOf(terminal("t1", "zsh", claude), terminal("t2", "zsh"), terminal("t3", "zsh")))

        assertEquals(listOf("t3", "t1", "t2"), idsOf(model))
    }

    fun testARenamedTerminalThatHadNoPlaceKeepsItsPlaceEvenWhenItsNewNameHasAFreeEntryAndNothingIsStored() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("q", "a"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "x"), terminal("t2", "a")))
        assertEquals(listOf("t2", "t1"), idsOf(model))
        val count = expansionState.stateModificationCount

        model.setTerminals(alpha, listOf(terminal("t1", "q"), terminal("t2", "a")))

        assertEquals(listOf("t2", "t1"), idsOf(model))
        assertEquals(count, expansionState.stateModificationCount)
    }

    fun testTheStoredListIsNotRewrittenWhileTheTerminalsAppearOneByOneAfterARestart() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("c", "b", "a"))
        val model = newModel()
        val count = expansionState.stateModificationCount

        model.setTerminals(alpha, listOf(terminal("t1", "a")))
        assertEquals(listOf("a"), titlesOf(model))
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b")))
        assertEquals(listOf("b", "a"), titlesOf(model))
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        assertEquals(listOf("c", "b", "a"), titlesOf(model))

        assertEquals(count, expansionState.stateModificationCount)
        assertEquals(listOf("c", "b", "a"), storedAlpha())
    }

    fun testTheStoredListSurvivesTheCloseOfTheProjectAndOfItsTerminals() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        model.moveTerminal(alpha.basePath!!, "t3", "t1")
        assertEquals(listOf("c", "a", "b"), storedAlpha())

        // The terminals go away one by one, and then the project goes.
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b")))
        model.setTerminals(alpha, emptyList())
        model.projectClosed(alpha)
        // A terminal service that is disposed late can still publish.
        model.setTerminals(alpha, emptyList())

        assertEquals(listOf("c", "a", "b"), storedAlpha())

        model.projectOpened(alpha)
        model.setTerminals(alpha, listOf(terminal("n1", "a"), terminal("n2", "b"), terminal("n3", "c")))
        assertEquals(listOf("n3", "n1", "n2"), idsOf(model))
    }

    fun testTheStoredListSurvivesTheCloseOfATerminalAndTheNextMoveStoresTheTerminalsThatAreLeft() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        model.moveTerminal(alpha.basePath!!, "t3", "t1")

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t3", "c")))
        assertEquals(listOf("c", "a", "b"), storedAlpha())
        assertEquals(listOf("t3", "t1"), idsOf(model))

        model.moveTerminal(alpha.basePath!!, "t1", "t3")
        assertEquals(listOf("a", "c"), storedAlpha())
    }

    fun testADropAfterARestartKeepsTheEntriesOfTheTerminalsThatHaveNotAppearedYetAndTheyTakeTheirPlacesWhenTheyAppear() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("a", "b", "c", "d", "e"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "b"), terminal("t2", "d")))
        assertEquals(listOf("b", "d"), titlesOf(model))

        model.moveTerminal(alpha.basePath!!, "t2", "t1")

        // The live terminals first, then the entries that no terminal has taken, in their order.
        assertEquals(listOf("d", "b", "a", "c", "e"), storedAlpha())
        assertEquals(listOf("d", "b"), titlesOf(model))

        model.setTerminals(alpha, listOf(terminal("t1", "b"), terminal("t2", "d"), terminal("t3", "e"), terminal("t4", "a")))
        assertEquals(listOf("t2", "t1", "t4", "t3"), idsOf(model))
        model.setTerminals(
            alpha,
            listOf(terminal("t1", "b"), terminal("t2", "d"), terminal("t3", "e"), terminal("t4", "a"), terminal("t5", "c")),
        )
        assertEquals(listOf("t2", "t1", "t4", "t5", "t3"), idsOf(model))
        assertEquals(listOf("d", "b", "a", "c", "e"), storedAlpha())
    }

    fun testADropRemovesTheEntryOfATerminalThatWasLiveInThisSessionAndIsClosedAndKeepsTheOthers() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("a", "b", "c", "x"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t3", "c")))
        assertEquals(listOf("a", "b", "c", "x"), storedAlpha())
        model.moveTerminal(alpha.basePath!!, "t3", "t1")

        assertEquals(listOf("c", "a", "x"), storedAlpha())
    }

    fun testASecondDropKeepsTheEntriesThatNoTerminalHasTakenAndRemovesTheOnesOfTerminalsThatClosedSinceTheFirst() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("a", "b", "c", "x", "y"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        model.moveTerminal(alpha.basePath!!, "t3", "t1")
        assertEquals(listOf("c", "a", "b", "x", "y"), storedAlpha())

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t3", "c")))
        model.moveTerminal(alpha.basePath!!, "t1", "t3")

        assertEquals(listOf("a", "c", "x", "y"), storedAlpha())
    }

    fun testAnEntryThatNoTerminalHasTakenIsKeptWhenALiveTerminalIsRenamedAndTheRenameChangesOnlyItsOwnEntry() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("a", "b", "c"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b")))
        model.moveTerminal(alpha.basePath!!, "t2", "t1")
        assertEquals(listOf("b", "a", "c"), storedAlpha())

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "build")))

        assertEquals(listOf("build", "a", "c"), storedAlpha())
        assertEquals(listOf("t2", "t1"), idsOf(model))
    }

    fun testAStoredListHasAtMostTheCapAndADropDropsTheEntriesOfTheTerminalsThatHaveNotAppearedFromTheEndFirst() {
        val unmatched = (0 until MAX_STORED_TERMINAL_NAMES).map { "old $it" }
        expansionState.setTerminalOrder(alpha.basePath!!, unmatched)
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))

        model.moveTerminal(alpha.basePath!!, "t3", "t1")

        val stored = storedAlpha()
        assertEquals(MAX_STORED_TERMINAL_NAMES, stored.size)
        assertEquals(listOf("c", "a", "b"), stored.take(3))
        assertEquals(unmatched.take(MAX_STORED_TERMINAL_NAMES - 3), stored.drop(3))
        assertEquals(listOf("c", "a", "b"), titlesOf(model))
    }

    fun testALongStoredListIsCutToTheCapWhenItIsStoredAndWhenItIsLoaded() {
        expansionState.setTerminalOrder(alpha.basePath!!, (0 until MAX_STORED_TERMINAL_NAMES + 50).map { "n $it" })

        assertEquals((0 until MAX_STORED_TERMINAL_NAMES).map { "n $it" }, storedAlpha())
    }

    fun testANewTerminalThatIsNamedLikeTheStoredEntryOfAClosedTerminalTakesThatPlace() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("b", "a"))
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b")))
        assertEquals(listOf("t2", "t1"), idsOf(model))

        model.setTerminals(alpha, listOf(terminal("t1", "a")))
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t3", "b")))

        assertEquals(listOf("t3", "t1"), idsOf(model))
        assertEquals(listOf("b", "a"), storedAlpha())
    }

    fun testAStoredNameIsAtMostTheBoundLongAndATerminalWithALongTitleIsFoundAgainByIt() {
        val long = "a".repeat(100_000)
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "x"), terminal("t2", long)))

        model.moveTerminal(alpha.basePath!!, "t2", "t1")

        assertEquals(listOf("a".repeat(MAX_STORED_TERMINAL_NAME_LENGTH), "x"), storedAlpha())
        val laterModel = newModel()
        laterModel.setTerminals(alpha, listOf(terminal("n1", "x"), terminal("n2", "a".repeat(5_000))))
        assertEquals(listOf("n2", "n1"), idsOf(laterModel))
    }

    fun testARenameToALongTitleStoresTheBoundedNameAndABoundIsNotCutInTheMiddleOfASurrogatePair() {
        val pair = "\uD83D\uDE00"
        val title = "b".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 1) + pair
        val model = newModel()
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("x", "y"))
        model.setTerminals(alpha, listOf(terminal("t1", "x"), terminal("t2", "y")))

        model.setTerminals(alpha, listOf(terminal("t1", title), terminal("t2", "y")))

        assertEquals(listOf("b".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 1), "y"), storedAlpha())
        assertEquals(listOf(title, "y"), titlesOf(model))
    }

    fun testTheTerminalsOfAProjectThatIsNotListedStoreNothing() {
        val model = newModel()
        val count = expansionState.stateModificationCount

        model.setTerminals(NamedProject(project, "/order/unknown"), listOf(terminal("t1", "a")))

        assertEquals(count, expansionState.stateModificationCount)
    }

    fun testTheOrdersOfTwoProjectsAreIndependent() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b")))
        model.setTerminals(beta, listOf(terminal("u1", "a"), terminal("u2", "b")))

        model.moveTerminal(beta.basePath!!, "u2", "u1")

        assertEquals(listOf("a", "b"), titlesOf(model))
        assertEquals(listOf("b", "a"), titlesOf(model, beta))
        assertEquals(listOf("b", "a"), expansionState.terminalOrder(beta.basePath!!))
    }

    fun testAStateWithoutAStoredTerminalOrderLoadsAndShowsTheOrderOfTheIde() {
        val xml = """<component hiddenGroupExpanded="true"><ordered path="/order/beta" /><ordered path="/order/alpha" /></component>"""
        expansionState.loadState(
            XmlSerializer.deserialize(JDOMUtil.load(xml), AiAgentDashboardExpansionState.State::class.java),
        )
        val model = newModel()

        model.setTerminals(alpha, listOf(terminal("t1", "b"), terminal("t2", "a")))

        assertEquals(listOf("b", "a"), titlesOf(model))
        assertEquals(listOf("/order/beta", "/order/alpha"), model.projects.value.map { it.id })
    }

    // A terminal with an agent shows the title of the agent as its label, but the IDE stores the name of the tab, and a restored tab has it.
    private fun agentTab(
        id: String,
        label: String,
        tabName: String,
    ) = TerminalEntry(id, label, TerminalState.RUNNING, claude, AgentState.IDLE, tabName = tabName)

    private fun restoredTab(
        id: String,
        tabName: String,
    ) = TerminalEntry(id, tabName, TerminalState.NOT_STARTED, tabName = tabName)

    fun testTheOrderOfATerminalWithAnAgentSurvivesARestartThroughTheStateFile() {
        val model = newModel()
        model.setTerminals(
            alpha,
            listOf(terminal("t1", "Local"), agentTab("t2", "\u2733 Fix the build", "Local (2)"), terminal("t3", "Local (3)")),
        )
        model.moveTerminal(alpha.basePath!!, "t2", "t1")

        assertEquals(listOf("Local (2)", "Local", "Local (3)"), expansionState.terminalOrder(alpha.basePath!!))
        reloadStateThroughTheFile()
        val restarted = newModel()
        restarted.setTerminals(alpha, listOf(restoredTab("r1", "Local"), restoredTab("r2", "Local (2)"), restoredTab("r3", "Local (3)")))

        assertEquals(listOf("r2", "r1", "r3"), idsOf(restarted))
    }

    fun testAStateFileOfTheFirstVersionLoadsAndKeepsTheOrderWhereTheNamesMatch() {
        // The first version stored the label of each terminal, which for a terminal with an agent is the title of the agent.
        val xml =
            """<component><terminals path="/order/alpha"><terminal name="Local (3)" /><terminal name="&#x2733; Fix the build" /><terminal name="Local" /></terminals></component>"""
        expansionState.loadState(
            XmlSerializer.deserialize(JDOMUtil.load(xml), AiAgentDashboardExpansionState.State::class.java),
        )
        val model = newModel()

        model.setTerminals(alpha, listOf(restoredTab("r1", "Local"), restoredTab("r2", "Local (2)"), restoredTab("r3", "Local (3)")))

        assertEquals(listOf("r3", "r1", "r2"), idsOf(model))
    }

    // What the platform stores and loads: the state is written as XML and read as XML, as the component's file is. The state that
    // the file gives back replaces the state of the service, as the next start of the IDE does.
    private fun reloadStateThroughTheFile() {
        val filter = SkipDefaultValuesSerializationFilters(AiAgentDashboardExpansionState.State())
        val xml = JDOMUtil.write(XmlSerializer.serialize(expansionState.state, filter))
        expansionState.loadState(XmlSerializer.deserialize(JDOMUtil.load(xml), AiAgentDashboardExpansionState.State::class.java))
    }

    fun testAMoveBeyondTheLimitOfTheStoredListSurvivesTheNextSnapshotAndTheStoredListStaysAtTheLimit() {
        val terminals = (1..MAX_STORED_TERMINAL_NAMES + 2).map { terminal("t$it", "n$it") }
        val model = newModel()
        model.setTerminals(alpha, terminals)

        model.moveTerminal(alpha.basePath!!, "t102", "t101")
        val moved = idsOf(model)
        model.setTerminals(alpha, terminals)

        assertEquals(listOf("t102", "t101"), moved.takeLast(2))
        assertEquals(moved, idsOf(model))
        assertEquals(terminals.take(MAX_STORED_TERMINAL_NAMES).map { it.title }, storedAlpha())

        // The next start: the first names of the limit are restored, and the terminals beyond it follow in the order of the IDE.
        reloadStateThroughTheFile()
        val restarted = newModel()
        restarted.setTerminals(alpha, terminals.reversed().take(2).reversed() + terminals.take(MAX_STORED_TERMINAL_NAMES).reversed())
        assertEquals(terminals.take(MAX_STORED_TERMINAL_NAMES).map { it.id } + listOf("t101", "t102"), idsOf(restarted))
    }

    fun testAMoveToTheFrontOfMoreTerminalsThanTheLimitKeepsEveryTerminalWhereTheUserPutItAndStoresTheFirstNames() {
        val terminals = (1..MAX_STORED_TERMINAL_NAMES + 2).map { terminal("t$it", "n$it") }
        val model = newModel()
        model.setTerminals(alpha, terminals)

        model.moveTerminal(alpha.basePath!!, "t102", "t1")
        model.setTerminals(alpha, terminals)

        assertEquals(listOf("t102") + terminals.dropLast(1).map { it.id }, idsOf(model))
        assertEquals(listOf("n102") + terminals.take(MAX_STORED_TERMINAL_NAMES - 1).map { it.title }, storedAlpha())
    }

    fun testARenameOfAnyContentNeverMovesALiveTerminal() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        model.moveTerminal(alpha.basePath!!, "t3", "t1")
        val expected = listOf("t3", "t1", "t2")

        for (title in listOf("", "c", "a", "b", "\uFFFE", "x\u0001y", "\uD800", "z".repeat(100_000), "q".repeat(300))) {
            model.setTerminals(alpha, listOf(terminal("t1", title), terminal("t2", "b"), terminal("t3", "c")))
            assertEquals("after a rename to a title of ${title.length} units", expected, idsOf(model))
        }
        for (title in listOf("a", "", "\uFFFF")) {
            model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", title), terminal("t3", "c")))
            assertEquals(expected, idsOf(model))
        }
    }

    private val titlesXmlCannotHold =
        listOf(
            "build\uFFFE",
            "a\uFFFFb",
            "a\u0001b",
            "a\u0000b",
            "a\uD83Db",
            "a\uDE00b",
            "tail\uD83D",
            "z".repeat(10) + "\uFFFE" + "y".repeat(100_000),
        )

    fun testATitleThatXmlCannotHoldIsStoredSafelyReloadedThroughTheFileAndTheTerminalIsFoundAgainByIt() {
        for (title in titlesXmlCannotHold) {
            val model = newModel()
            model.setTerminals(alpha, listOf(terminal("t1", "x"), terminal("t2", title)))

            model.moveTerminal(alpha.basePath!!, "t2", "t1")
            assertEquals("the live order after the drop", listOf("t2", "t1"), idsOf(model))
            model.setTerminals(alpha, listOf(terminal("t1", "x"), terminal("t2", title)))
            assertEquals("the live order after a snapshot", listOf("t2", "t1"), idsOf(model))
            assertTrue("a stored name can be written to a file: ${storedAlpha()}", storedAlpha().all(::isXmlText))
            assertTrue(storedAlpha()[0].length <= MAX_STORED_TERMINAL_NAME_LENGTH)

            reloadStateThroughTheFile()
            val restarted = newModel()
            restarted.setTerminals(alpha, listOf(terminal("n1", "x"), terminal("n2", title)))
            assertEquals("found again after a reload", listOf("n2", "n1"), idsOf(restarted))
            service<AiAgentDashboardExpansionState>().loadState(AiAgentDashboardExpansionState.State())
        }
    }

    fun testTitlesThatDifferOnlyInACharacterThatXmlCannotHoldAreTheSameStoredNameAndOtherTitlesStayApart() {
        assertEquals("a\uFFFDb", storedNameOf("a\u0001b"))
        assertEquals(storedNameOf("a\u0001b"), storedNameOf("a\u0002b"))
        assertEquals(storedNameOf("a\u0001b"), storedNameOf("a\uFFFEb"))
        assertEquals(storedNameOf("a\u0001b"), storedNameOf("a\uFFFDb"))
        assertFalse(storedNameOf("a\u0001b") == storedNameOf("ab"))
        assertFalse(storedNameOf("a\u0001b") == storedNameOf("a b"))
        assertEquals("a\tb\nc\rd", storedNameOf("a\tb\nc\rd"))
        assertEquals("a\u007Fb\u0085c\uFEFFd", storedNameOf("a\u007Fb\u0085c\uFEFFd"))
        assertEquals("a\uD83D\uDE00b", storedNameOf("a\uD83D\uDE00b"))
    }

    fun testTheCutOfAStoredNameNeverSplitsAPairAndOnlyTheFirstUnitsOfATitleAreExamined() {
        val pair = "\uD83D\uDE00"
        val limit = MAX_STORED_TERMINAL_NAME_LENGTH
        assertEquals("b".repeat(limit - 1), storedNameOf("b".repeat(limit - 1) + pair))
        assertEquals("b".repeat(limit - 2) + pair, storedNameOf("b".repeat(limit - 2) + pair + "tail"))
        assertEquals("b".repeat(limit - 1) + "\uFFFD", storedNameOf("b".repeat(limit - 1) + "\uD83Dx"))
        val huge = "h".repeat(5_000_000) + "\uFFFE"
        assertEquals("h".repeat(MAX_STORED_TERMINAL_NAME_LENGTH), storedNameOf(huge))
        assertEquals("", storedNameOf(""))
    }

    private fun idsOf(
        model: AiAgentDashboardModel,
        project: NamedProject,
    ): List<String> =
        model.projects.value
            .first { it.id == project.basePath }
            .terminals
            .map { it.id }

    // A project whose path the file cannot hold: its order works as for any other project, is stored under the path, and is found
    // again after a restart.
    fun testAProjectWhoseKeyCannotBeWrittenAsItIsKeepsItsOrderThroughDropsAndRenamesAndIsFoundAgainAfterARestart() {
        val bad = NamedProject(project, "/order/bad\uFFFEkey")
        val model = newModel()
        model.projectOpened(bad)
        model.setTerminals(bad, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))

        model.moveTerminal(bad.basePath!!, "t3", "t1")
        assertEquals(listOf("t3", "t1", "t2"), idsOf(model, bad))
        model.setTerminals(bad, listOf(terminal("t1", "a2"), terminal("t2", "b"), terminal("t3", "c")))
        assertEquals(listOf("t3", "t1", "t2"), idsOf(model, bad))
        model.moveTerminal(bad.basePath!!, "t2", "t3")
        assertEquals(listOf("t2", "t3", "t1"), idsOf(model, bad))

        assertEquals(listOf("b", "c", "a2"), expansionState.terminalOrder(bad.basePath!!))
        reloadStateThroughTheFile()
        val restarted = newModel()
        restarted.projectOpened(bad)
        restarted.setTerminals(bad, listOf(terminal("n1", "a2"), terminal("n2", "b"), terminal("n3", "c")))
        assertEquals(listOf("n2", "n3", "n1"), idsOf(restarted, bad))
    }

    fun testAStoredListThatIsShorterThanTheTerminalsDoesNotMakeASnapshotFail() {
        expansionState.loadState(
            AiAgentDashboardExpansionState.State(
                terminalOrders =
                    listOf(
                        AiAgentDashboardExpansionState.OrderedTerminals(
                            alpha.basePath!!,
                            listOf(AiAgentDashboardExpansionState.TerminalName("a")),
                        ),
                    ),
            ),
        )
        val model = newModel()
        val titles = listOf("a", "b", "c", "d")
        model.setTerminals(alpha, titles.mapIndexed { index, title -> terminal("t$index", title) })

        model.moveTerminal(alpha.basePath!!, "t3", "t0")
        val expected = idsOf(model)
        for (round in 1..3) {
            model.setTerminals(alpha, titles.mapIndexed { index, title -> terminal("t$index", "$title$round") })
            assertEquals(expected, idsOf(model))
        }
        assertEquals(listOf("d", "a", "b", "c").map { it + "3" }, storedAlpha())
    }

    fun testTerminalsWithTheSameTitleAreDroppedAndRenamedWithoutAFailure() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "zsh"), terminal("t2", "zsh"), terminal("t3", "zsh")))

        model.moveTerminal(alpha.basePath!!, "t3", "t1")
        for (titles in listOf(listOf("zsh", "zsh", "zsh"), listOf("x", "zsh", "x"), listOf("zsh", "x", "zsh"), listOf("", "", ""))) {
            model.setTerminals(alpha, titles.mapIndexed { index, title -> terminal("t${index + 1}", title) })
            assertEquals(listOf("t3", "t1", "t2"), idsOf(model))
        }
    }

    fun testRenamesBeyondTheLimitOfTheStoredListChangeNeitherTheOrderNorTheStoredList() {
        val terminals = (1..MAX_STORED_TERMINAL_NAMES + 2).map { terminal("t$it", "n$it") }
        val model = newModel()
        model.setTerminals(alpha, terminals)
        model.moveTerminal(alpha.basePath!!, "t102", "t101")
        val expected = idsOf(model)
        val stored = storedAlpha()

        model.setTerminals(alpha, terminals.map { if (it.id == "t102" || it.id == "t101") terminal(it.id, "renamed ${it.id}") else it })

        assertEquals(expected, idsOf(model))
        assertEquals(stored, storedAlpha())
        model.setTerminals(alpha, terminals.map { if (it.id == "t1") terminal("t1", "first") else it })
        assertEquals(expected, idsOf(model))
        assertEquals(listOf("first") + stored.drop(1), storedAlpha())
    }

    fun testASnapshotThatNamesAnIdTwiceStillPublishesEachTerminalOnce() {
        val model = newModel()

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t1", "b"), terminal("t2", "c")))

        assertEquals(listOf("t1", "t2"), idsOf(model))
        model.setTerminals(alpha, listOf(terminal("t2", "c"), terminal("t1", "a"), terminal("t1", "b")))
        assertEquals("terminals that are not placed follow the order of the IDE", listOf("t2", "t1"), idsOf(model))
    }

    fun testWithoutAStoredOrderAndWithoutADropTheOrderIsAlwaysTheOrderOfTheLatestSnapshot() {
        val model = newModel()

        model.setTerminals(alpha, listOf(terminal("A", "a")))
        model.setTerminals(alpha, listOf(terminal("B", "b"), terminal("A", "a")))
        assertEquals(listOf("B", "A"), idsOf(model))

        model.setTerminals(alpha, listOf(terminal("A", "x"), terminal("C", "c"), terminal("B", "b")))
        assertEquals(listOf("A", "C", "B"), idsOf(model))
        assertEquals(emptyList<String>(), storedAlpha())
    }

    fun testASnapshotThatNamesAnIdTwiceMatchesTheStoredNamesOnlyByTheTitleThatIsPublished() {
        expansionState.setTerminalOrder(alpha.basePath!!, listOf("a", "b"))
        val model = newModel()

        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t1", "b"), terminal("t2", "a")))

        assertEquals(listOf("t2", "t1"), idsOf(model))
        assertEquals(listOf("a", "b"), titlesOf(model))
        assertEquals("the stored names are not overwritten", listOf("a", "b"), storedAlpha())
    }

    fun testAFailureOfTheCopyToTheStateStillLeavesTheLiveListPublishedAndTheNextSnapshotWorking() {
        val model = newModel()
        model.setTerminals(alpha, listOf(terminal("t1", "a"), terminal("t2", "b"), terminal("t3", "c")))
        val working = model.storeTerminalOrder
        model.storeTerminalOrder = { _, _ -> throw IllegalStateException("the state cannot be written") }

        assertThrows(IllegalStateException::class.java) { model.moveTerminal(alpha.basePath!!, "t3", "t1") }
        assertEquals(listOf("t3", "t1", "t2"), idsOf(model))
        assertThrows(IllegalStateException::class.java) {
            model.setTerminals(alpha, listOf(terminal("t1", "a2"), terminal("t2", "b"), terminal("t3", "c")))
        }
        assertEquals(listOf("t3", "t1", "t2"), idsOf(model))
        assertEquals(listOf("c", "a2", "b"), titlesOf(model))

        model.storeTerminalOrder = working
        model.setTerminals(alpha, listOf(terminal("t1", "a2"), terminal("t2", "b2"), terminal("t3", "c")))
        assertEquals(listOf("c", "a2", "b2"), titlesOf(model))
        assertEquals(listOf("c", "a2", "b2"), storedAlpha())
    }
}
