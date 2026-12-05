package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import tools.automatis.aiagentdashboard.waitFor

/**
 * What the model remembers of the agents of each project, what it keeps across a restart, what it offers after it, and what it never
 * touches. The models of the tests list only the projects that the tests open themselves, and a restart is a new model over the same
 * stored state, which the platform keeps for the test.
 */
class AiAgentDashboardAgentsTest : BasePlatformTestCase() {
    private lateinit var alpha: NamedProject
    private lateinit var beta: NamedProject
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val first = "11111111-1111-1111-1111-111111111111"
    private val second = "22222222-2222-2222-2222-222222222222"
    private val expansion get() = service<AiAgentDashboardExpansionState>()
    private val alphaId get() = alpha.basePath!!
    private val betaId get() = beta.basePath!!

    override fun setUp() {
        super.setUp()
        alpha = NamedProject(project, "/agents/alpha")
        beta = NamedProject(project, "/agents/beta")
        TestTerminalService.install(project, testRootDisposable)
    }

    // A model over the stored state: the first one of a test is the run, the next ones are the restarts that follow.
    private fun newModel(): AiAgentDashboardModel =
        newTestModel(testRootDisposable).also {
            it.projectClosed(project)
            it.projectOpened(alpha)
            it.projectOpened(beta)
        }

    private fun running(
        id: String,
        name: String,
        harness: Harness?,
        sessionId: String? = null,
        noSession: Boolean = false,
    ) = TerminalEntry(
        id,
        name,
        TerminalState.RUNNING,
        harness,
        if (harness == null) AgentState.NONE else AgentState.IDLE,
        name,
        sessionId,
        conversationStarted = sessionId != null,
        noSessionOfItsOwn = noSession,
    )

    private fun claudeAt(
        id: String,
        sessionId: String,
        tabPosition: Int,
    ) = TerminalEntry(
        id,
        "Local",
        TerminalState.RUNNING,
        claude,
        AgentState.IDLE,
        "Local",
        sessionId,
        tabPosition,
        conversationStarted = true,
    )

    private fun notStarted(
        id: String,
        name: String,
    ) = TerminalEntry(id, name, TerminalState.NOT_STARTED, tabName = name)

    private fun stored(id: String = alphaId): List<AgentRecord> = expansion.agentRecords(id)

    private fun stepsOf(
        model: AiAgentDashboardModel,
        id: String = alphaId,
    ): List<RestoreStep> = model.restorable.value[id].orEmpty()

    // The end of a run: the closing starts, then the processes end and the tabs close, then the project is gone.
    private fun closeProject(
        model: AiAgentDashboardModel,
        opened: Project = alpha,
    ) {
        model.projectClosing(opened)
        model.setTerminals(opened, emptyList())
        model.projectClosed(opened)
    }

    // ---- remember, restart, offer

    fun testTheAgentsThatRunAreRememberedAndOfferedAfterARestartInTheOrderOfTheTabs() {
        val run = newModel()
        run.setTerminals(
            alpha,
            listOf(
                running("a", "Local", claude, first),
                running("b", "build", codex),
                running("c", "Local (2)", claude, second),
                running("d", "plain", null),
            ),
        )
        assertEquals(
            listOf(
                AgentRecord("Local", 0, "claude-code", first),
                AgentRecord("build", 0, "codex", null),
                AgentRecord("Local (2)", 0, "claude-code", second),
            ),
            stored(),
        )
        closeProject(run)

        val restart = newModel()
        restart.setTerminals(
            alpha,
            listOf(notStarted("x1", "Local"), notStarted("x2", "build"), notStarted("x3", "Local (2)"), notStarted("x4", "plain")),
        )
        assertEquals("the tabs are not listed yet", emptyMap<String, List<RestoreStep>>(), restart.restorable.value)
        restart.tabsListed(alphaId, null)

        assertEquals(listOf("x1", "x2", "x3"), stepsOf(restart).map { it.terminalId })
        assertEquals(
            listOf("claude --resume $first", "codex resume --last", "claude --resume $second"),
            stepsOf(restart).map { it.commandLine },
        )
        assertEquals("the records are as they were", 3, stored().size)
    }

    fun testNothingIsOfferedWhenNoTabMatchesAndTheRecordIsDroppedWhenTheTabsAreListed() {
        val run = newModel()
        run.setTerminals(alpha, listOf(running("a", "Local", claude, first)))
        closeProject(run)

        val restart = newModel()
        restart.setTerminals(alpha, listOf(notStarted("x1", "another")))
        restart.tabsListed(alphaId, null)

        assertEquals(emptyMap<String, List<RestoreStep>>(), restart.restorable.value)
        assertEquals(emptyList<AgentRecord>(), stored())
    }

    fun testTheRecordsStayWhileTheTerminalToolWindowWasNotShownAndNoTabExists() {
        val run = newModel()
        run.setTerminals(alpha, listOf(running("a", "Local", claude, first)))
        closeProject(run)

        val restart = newModel()
        restart.setTerminals(alpha, emptyList())
        restart.setTerminals(alpha, emptyList())

        assertEquals(listOf(AgentRecord("Local", 0, "claude-code", first)), stored())
        assertEquals(emptyMap<String, List<RestoreStep>>(), restart.restorable.value)
    }

    fun testARestartThatHappensTwiceWithoutARestoreKeepsTheRecordsOfTheTabsThatWereNotUsed() {
        val run = newModel()
        run.setTerminals(alpha, listOf(running("a", "Local", claude, first), running("b", "build", codex)))
        closeProject(run)

        val second = newModel()
        second.setTerminals(alpha, listOf(notStarted("x1", "Local"), notStarted("x2", "build")))
        second.tabsListed(alphaId, null)
        closeProject(second)

        val third = newModel()
        third.setTerminals(alpha, listOf(notStarted("y1", "Local"), notStarted("y2", "build")))
        third.tabsListed(alphaId, null)

        assertEquals(listOf("y1", "y2"), stepsOf(third).map { it.terminalId })
    }

    // ---- when the agent ends, and when the IDE ends

    fun testARecordIsRemovedWhenTheAgentEndsWhileTheIdeRuns() {
        val model = newModel()
        model.setTerminals(alpha, listOf(running("a", "Local", claude, first), running("b", "build", codex)))

        model.setTerminals(alpha, listOf(running("a", "Local", null), running("b", "build", codex)))

        assertEquals(listOf(AgentRecord("build", 0, "codex", null)), stored())
    }

    fun testARecordIsRemovedWhenTheTabIsClosedWhileTheIdeRuns() {
        val model = newModel()
        model.setTerminals(alpha, listOf(running("a", "Local", claude, first), running("b", "build", codex)))

        model.setTerminals(alpha, listOf(running("b", "build", codex)))

        assertEquals(listOf(AgentRecord("build", 0, "codex", null)), stored())
    }

    fun testTheRecordsSurviveTheEndOfTheProjectBecauseTheyAreFrozenWhenItsClosingStarts() {
        val model = newModel()
        model.setTerminals(alpha, listOf(running("a", "Local", claude, first), running("b", "build", codex)))
        val before = stored()

        model.projectClosing(alpha)
        // The processes end because of the shutdown: the harnesses go, the shells exit, the tabs close.
        model.setTerminals(alpha, listOf(running("a", "Local", null), TerminalEntry("b", "build", TerminalState.EXITED)))
        model.setTerminals(alpha, emptyList())
        model.projectClosed(alpha)

        assertEquals(before, stored())
    }

    fun testTheFreezeOfOneProjectDoesNotTouchTheRecordsOfAnother() {
        val model = newModel()
        model.setTerminals(alpha, listOf(running("a", "Local", claude, first)))
        model.setTerminals(beta, listOf(running("b", "Local", codex)))

        model.projectClosing(alpha)
        model.setTerminals(alpha, emptyList())
        model.setTerminals(beta, listOf(running("b", "Local", null)))

        assertEquals("alpha is frozen", listOf(AgentRecord("Local", 0, "claude-code", first)), stored(alphaId))
        assertEquals("beta follows its agents", emptyList<AgentRecord>(), stored(betaId))
    }

    fun testNothingIsOfferedForAProjectThatStartsToClose() {
        val run = newModel()
        run.setTerminals(alpha, listOf(running("a", "Local", claude, first)))
        closeProject(run)
        val restart = newModel()
        restart.setTerminals(alpha, listOf(notStarted("x1", "Local")))
        restart.tabsListed(alphaId, null)
        assertEquals(1, stepsOf(restart).size)

        restart.projectClosing(alpha)

        assertEquals(emptyMap<String, List<RestoreStep>>(), restart.restorable.value)
        assertEquals(listOf(AgentRecord("Local", 0, "claude-code", first)), stored())
    }

    fun testAProjectThatOpensAgainAfterItWasFrozenFollowsItsAgentsAgain() {
        val model = newModel()
        model.setTerminals(alpha, listOf(running("a", "Local", claude, first)))
        closeProject(model)

        model.projectOpened(alpha)
        model.setTerminals(alpha, listOf(running("a2", "Local", claude, second)))

        assertEquals(listOf(AgentRecord("Local", 0, "claude-code", second)), stored())
    }

    // ---- the limits

    fun testTheRecordsOfAgentsCountForTheLimitOfTheStoredProjectsAndAForgottenProjectLosesThem() {
        val model = newModel()
        for (index in 0 until MAX_STORED_PROJECTS + 30) {
            val opened = NamedProject(project, "/agents/p%03d".format(index))
            model.projectOpened(opened)
            model.setTerminals(opened, listOf(running("t", "Local", codex)))
            closeProject(model, opened)
            assertTrue("after project $index", expansion.state.agents.size <= MAX_STORED_PROJECTS)
        }

        // The projects that were used last keep their records, and the 30 that were used first lost them.
        assertEquals(emptyList<AgentRecord>(), stored("/agents/p000"))
        assertEquals(emptyList<AgentRecord>(), stored("/agents/p029"))
        assertEquals(listOf(AgentRecord("Local", 0, "codex", null)), stored("/agents/p%03d".format(MAX_STORED_PROJECTS + 29)))
        assertEquals(MAX_STORED_PROJECTS, expansion.state.agents.size)
    }

    // ---- a plugin that is unloaded and loaded again is not a restart

    fun testANewModelOverTerminalsThatKeepRunningOffersNothingAndKeepsTheRecords() {
        val before = newModel()
        before.setTerminals(alpha, listOf(running("a", "Local", claude, first)))

        // The plugin was unloaded and loaded again: the terminals run, and the agents are not found yet.
        val after = newModel()
        after.tabsListed(alphaId, null)
        after.setTerminals(alpha, listOf(running("a2", "Local", null)))
        after.setTerminals(alpha, listOf(running("a2", "Local", claude, first)))

        assertEquals(emptyMap<String, List<RestoreStep>>(), after.restorable.value)
        assertEquals(listOf(AgentRecord("Local", 0, "claude-code", first)), stored())
    }

    // ---- the tabs that the user starts

    fun testATabThatTheUserStartsIsNotOfferedAnymoreAndItsRecordIsDropped() {
        val run = newModel()
        run.setTerminals(alpha, listOf(running("a", "Local", claude, first), running("b", "build", codex)))
        closeProject(run)
        val restart = newModel()
        restart.setTerminals(alpha, listOf(notStarted("x1", "Local"), notStarted("x2", "build")))
        restart.tabsListed(alphaId, null)

        restart.setTerminals(alpha, listOf(running("x1", "Local", null), notStarted("x2", "build")))

        assertEquals(listOf("x2"), stepsOf(restart).map { it.terminalId })
        assertEquals(listOf(AgentRecord("build", 0, "codex", null)), stored())
    }

    // The tracker attached to a tool window that was shown already, so its first snapshot shows the tab that the IDE started as running, and the
    // listing that names it comes later.
    fun testTheTabThatTheIdeStartedItselfSeenAsRunningInTheFirstSnapshotIsOfferedWhenTheListingNamesIt() {
        val run = newModel()
        run.setTerminals(alpha, listOf(running("a", "Local", claude, first), running("b", "build", codex)))
        closeProject(run)
        val restart = newModel()
        restart.setTerminals(alpha, listOf(running("x1", "Local", null), notStarted("x2", "build")))
        assertEquals(2, stored().size)

        restart.tabsListed(alphaId, "x1")

        assertEquals(listOf("x1", "x2"), stepsOf(restart).map { it.terminalId })
        assertEquals(listOf(true, false), stepsOf(restart).map { it.ideStarted })
    }

    fun testClosingOneOfSeveralTabsOfTheSameNameDoesNotGiveItsSessionToAnotherTab() {
        val run = newModel()
        run.setTerminals(
            alpha,
            listOf(
                running("a", "Local", claude, first),
                running("b", "Local", claude, second),
                running("c", "Local", claude, "33333333-3333-3333-3333-333333333333"),
            ),
        )
        closeProject(run)
        val restart = newModel()
        restart.setTerminals(alpha, listOf(notStarted("x1", "Local"), notStarted("x2", "Local"), notStarted("x3", "Local")))
        restart.tabsListed(alphaId, null)

        restart.setTerminals(alpha, listOf(notStarted("x2", "Local"), notStarted("x3", "Local")))
        restart.setTerminals(alpha, listOf(notStarted("x2", "Local"), notStarted("x3", "Local")))

        assertEquals(
            listOf("x2" to "claude --resume $second", "x3" to "claude --resume 33333333-3333-3333-3333-333333333333"),
            stepsOf(restart).map { it.terminalId to it.commandLine },
        )
        assertEquals(listOf(0, 1), stored().map { it.ordinal })
    }

    fun testATerminalInTheEditorAreaIsNeitherRecordedNorMatchedAheadOfATabOfTheToolWindow() {
        val run = newModel()
        run.setTerminals(
            alpha,
            listOf(
                TerminalEntry("e", "Local", TerminalState.RUNNING, codex, AgentState.IDLE, "Local", null, tabPosition = -1),
                running("a", "Local", claude, first),
            ),
        )
        assertEquals(listOf(AgentRecord("Local", 0, "claude-code", first)), stored())
        closeProject(run)

        val restart = newModel()
        restart.setTerminals(alpha, listOf(notStarted("x1", "Local")))
        restart.tabsListed(alphaId, null)

        assertEquals(listOf("claude --resume $first"), stepsOf(restart).map { it.commandLine })
    }

    // The editor terminal was found before the tab of the tool window, and then it moved into the tool window behind that tab: both are named Local.
    fun testTheOrdinalsOfTheRecordsFollowTheOrderOfTheTabsAndNotTheOrderOfTheList() {
        val run = newModel()
        run.setTerminals(
            alpha,
            listOf(
                claudeAt("moved", first, tabPosition = 1),
                claudeAt("front", second, tabPosition = 0),
            ),
        )
        assertEquals(listOf(AgentRecord("Local", 0, "claude-code", second), AgentRecord("Local", 1, "claude-code", first)), stored())
        closeProject(run)

        val restart = newModel()
        restart.setTerminals(alpha, listOf(notStarted("x1", "Local"), notStarted("x2", "Local")))
        restart.tabsListed(alphaId, null)

        assertEquals(
            listOf("x1" to "claude --resume $second", "x2" to "claude --resume $first"),
            stepsOf(restart).map { it.terminalId to it.commandLine },
        )
    }

    fun testAClaudeCodeThatHadNoTurnIsNotStoredAndNothingIsOfferedForItAfterARestart() {
        val run = newModel()
        run.setTerminals(
            alpha,
            listOf(
                running("a", "Local", claude, first).copy(conversationStarted = false),
                running("b", "build", claude, second),
            ),
        )
        assertEquals(listOf(AgentRecord("build", 0, "claude-code", second)), stored())
        closeProject(run)

        val restart = newModel()
        restart.setTerminals(alpha, listOf(notStarted("x1", "Local"), notStarted("x2", "build")))
        restart.tabsListed(alphaId, null)

        assertEquals(listOf("x2" to "claude --resume $second"), stepsOf(restart).map { it.terminalId to it.commandLine })
    }

    fun testTheTabThatTheIdeStartsItselfIsStillOffered() {
        val run = newModel()
        run.setTerminals(alpha, listOf(running("a", "Local", claude, first), running("b", "build", codex)))
        closeProject(run)
        val restart = newModel()
        restart.setTerminals(alpha, listOf(notStarted("x1", "Local"), notStarted("x2", "build")))
        restart.tabsListed(alphaId, "x1")

        restart.setTerminals(alpha, listOf(running("x1", "Local", null), notStarted("x2", "build")))

        assertEquals(listOf("x1", "x2"), stepsOf(restart).map { it.terminalId })
    }

    // ---- the terminals that cannot be restored

    fun testTwoTerminalsOfOneNonClaudeHarnessAreOfferedAsSkippedAndClaudeCodeWithIdsRestoresBoth() {
        val run = newModel()
        run.setTerminals(
            alpha,
            listOf(
                running("a", "one", codex),
                running("b", "two", codex),
                running("c", "three", claude, first),
                running("d", "four", claude, second),
            ),
        )
        closeProject(run)
        val restart = newModel()
        restart.setTerminals(alpha, listOf("one", "two", "three", "four").mapIndexed { index, name -> notStarted("x$index", name) })
        restart.tabsListed(alphaId, null)

        val steps = stepsOf(restart)

        assertEquals(
            listOf(null, null, "claude --resume $first", "claude --resume $second"),
            steps.map { it.commandLine },
        )
        assertEquals(
            listOf(RestoreOutcome.SEVERAL_TERMINALS, RestoreOutcome.SEVERAL_TERMINALS, null, null),
            steps.map { it.skip },
        )
    }

    fun testAgentsThatHadNoSessionOfTheirOwnAreOfferedAsFreshStartsAndKeepTheirRecordsAfterTheRestart() {
        val run = newModel()
        run.setTerminals(
            alpha,
            listOf(
                running("a", "one", codex, noSession = true),
                running("b", "two", codex, noSession = true),
                running("c", "three", codex),
            ),
        )
        closeProject(run)
        val restart = newModel()
        restart.setTerminals(alpha, listOf("one", "two", "three").mapIndexed { index, name -> notStarted("x$index", name) })
        restart.tabsListed(alphaId, null)

        val steps = stepsOf(restart)

        assertEquals(listOf("codex", "codex", "codex resume --last"), steps.map { it.commandLine })
        assertEquals(listOf(true, true, false), steps.map { it.freshStart })
        assertEquals(listOf(null, null, null), steps.map { it.skip })
    }

    // ---- the project and the terminals that the restore acts on

    private fun reportsOf(model: AiAgentDashboardModel): MutableList<RestoreReport> {
        val reports = mutableListOf<RestoreReport>()
        val job: Job = CoroutineScope(Dispatchers.Unconfined).launch { model.restoreReports.collect { reports += it } }
        Disposer.register(testRootDisposable, Disposable { job.cancel() })
        return reports
    }

    // The restore starts the terminal service of the project, which is the one of the real project of the test: it is the acting project.
    fun testTheRestoreOfAProjectActsOnItsOwnTerminalsAndTouchesNothingOfAnotherProject() {
        val actingId = AiAgentDashboardModel.idOf(project)
        val run = newTestModel(testRootDisposable).also { it.projectOpened(beta) }
        run.setTerminals(project, listOf(running("a", "Local", claude, first)))
        run.setTerminals(beta, listOf(running("b", "Local", codex)))
        closeProject(run, project)
        closeProject(run, beta)
        val restart = newTestModel(testRootDisposable).also { it.projectOpened(beta) }
        restart.setTerminals(project, listOf(notStarted("x1", "Local")))
        restart.setTerminals(beta, listOf(notStarted("y1", "Local")))
        restart.tabsListed(actingId, null)
        restart.tabsListed(betaId, null)
        val reports = reportsOf(restart)
        val betaBefore = stepsOf(restart, betaId)
        assertEquals(listOf("claude --resume $first"), stepsOf(restart, actingId).map { it.commandLine })

        restart.restoreAgents(actingId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf(actingId), reports.map { it.projectId })
        assertEquals(listOf("x1"), reports.single().results.map { it.step.terminalId })
        assertEquals("the other project has what it had", betaBefore, stepsOf(restart, betaId))
        assertEquals(listOf(AgentRecord("Local", 0, "codex", null)), stored(betaId))
    }

    fun testARestoreWithNothingToRestoreStartsNothing() {
        val model = newModel()
        val reports = reportsOf(model)

        model.restoreAgents(alphaId)
        model.restoreAgent(TerminalTarget(alphaId, "nothing"))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(emptyList<RestoreReport>(), reports)
    }
}
