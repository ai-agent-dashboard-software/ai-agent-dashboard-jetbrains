package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import tools.automatis.aiagentdashboard.history.ClosedSession
import tools.automatis.aiagentdashboard.history.HistoryEnvironment
import tools.automatis.aiagentdashboard.history.HistoryTerminal
import tools.automatis.aiagentdashboard.history.ProcessLiveness
import tools.automatis.aiagentdashboard.history.SessionHistory
import tools.automatis.aiagentdashboard.history.SessionReader
import tools.automatis.aiagentdashboard.history.StoredSession
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.RestoreStep
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * The group of the sessions at the top of the menu of a project: what it lists for which target, in which order, and how an item reads. The
 * history is a real one over fake readers, so the group reads what a menu would.
 */
class SessionHistoryGroupTest : BasePlatformTestCase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val folder: Path by lazy { Files.createTempDirectory("tmp_history_group").toRealPath() }
    private val now: Instant = Instant.parse("2026-12-03T12:00:00Z")
    private val target = ProjectEntry("/work/alpha", "alpha", "/work/alpha")

    override fun tearDown() {
        try {
            scope.cancel()
            Files.deleteIfExists(folder)
        } finally {
            super.tearDown()
        }
    }

    private fun id(n: Int) = "%08d-0000-4000-8000-%012d".format(n, 0)

    private fun stored(
        harness: String,
        n: Int,
        minutesAgo: Long,
        live: Boolean? = null,
    ) = StoredSession(harness, id(n), "title $n", folder, now.minusSeconds(minutesAgo * 60), live, if (live == true) 4242L else null)

    private fun harness(id: String): Harness = harnessCatalogue.first { it.harness.id == id }.harness

    private val threeInstalled = listOf("claude-code", "codex", "kimi-code").map(::harness)

    private fun step(
        terminal: String,
        harnessId: String,
        sessionId: String? = null,
    ) = RestoreStep(terminal, "tab $terminal", harness(harnessId), "cmd $terminal", null, false, sessionId = sessionId)

    private fun historyOf(
        vararg sessions: StoredSession,
        looked: Boolean = true,
        storesExist: Boolean = true,
        elsewhere: Boolean = false,
        closed: List<ClosedSession> = emptyList(),
    ): SessionHistory {
        val readers =
            sessions.groupBy { it.harnessId }.map { (harness, list) ->
                object : SessionReader {
                    override val harnessId = harness

                    override fun sessions(
                        folder: Path,
                        limit: Int,
                    ) = list
                }
            }
        val environment =
            object : HistoryEnvironment {
                override fun folder() = folder

                override fun terminals() =
                    if (elsewhere) {
                        listOf(HistoryTerminal("t1", running = true, shellPid = null, harnessId = null, sessionId = null))
                    } else {
                        emptyList()
                    }

                override fun closed() = closed

                override fun processesUnder(shellPids: List<Long>) = emptyMap<Long, Set<Long>>()

                override fun sessionFound(
                    terminalId: String,
                    harnessId: String,
                    sessionId: String,
                ) = Unit
            }
        val liveness = ProcessLiveness { _, _ -> true }
        return SessionHistory(readers, environment, { 0L }, liveness, { 0L }, scope, storesExist = { storesExist })
            .also { if (looked) it.refreshNow() }
    }

    private fun contextOf(project: ProjectEntry?) = SimpleDataContext.builder().add(AiAgentDashboardPanel.TARGET_PROJECT, project).build()

    private fun contextOf(terminal: TerminalTarget?) =
        SimpleDataContext.builder().add(AiAgentDashboardPanel.TARGET_TERMINAL, terminal).build()

    private fun groupOver(
        history: SessionHistory?,
        installed: List<Harness>? = threeInstalled,
        steps: List<RestoreStep> = emptyList(),
        terminalOffers: (TerminalTarget) -> Boolean = { false },
    ) = SessionHistoryGroup({ installed }, { steps }, { history }, terminalOffers)

    // The children as a menu shows them: the title of a separator in angle brackets, a plain separator as a dash, a submenu with its items.
    private fun shape(children: List<AnAction>): List<Any> =
        children.map {
            when (it) {
                is Separator -> if (it.text.isNullOrEmpty()) "-" else "<${it.text}>"
                is DefaultActionGroup -> it.templatePresentation.text to shape(it.getChildren(null).toList())
                is OpenSessionAction -> "session"
                is NewSessionAction -> "New Session"
                is RestoreAllAction -> "Restore All"
                is RestoreAgentItem -> "restore"
                else -> "Loading\u2026"
            }
        }

    private fun updated(
        action: AnAction,
        context: DataContext,
    ): Presentation {
        val event = TestActionEvent.createTestEvent(action, context)
        ActionUtil.updateAction(action, event)
        return event.presentation
    }

    private fun childrenOf(
        group: SessionHistoryGroup,
        context: DataContext,
    ): List<AnAction> = group.getChildren(TestActionEvent.createTestEvent(group, context)).toList()

    private val threeAgents
        get() =
            historyOf(
                stored("claude-code", 1, 12),
                stored("claude-code", 2, 300),
                stored("codex", 3, 120),
                stored("kimi-code", 4, 60 * 24),
                stored("kimi-code", 5, 60 * 24 * 21),
            )

    fun testGroupOnlyForProjectTargetAndForTerminalThatOffersTheSessions() {
        val group = groupOver(threeAgents)

        assertTrue(updated(group, contextOf(target)).isEnabledAndVisible)
        assertFalse(updated(group, contextOf(null as ProjectEntry?)).isEnabledAndVisible)
        assertFalse(updated(group, contextOf(TerminalTarget("/work/alpha", "t1"))).isEnabledAndVisible)
        assertEquals(emptyList<AnAction>(), childrenOf(group, contextOf(TerminalTarget("/work/alpha", "t1"))))
    }

    private val shellTerminal = TerminalTarget("/work/alpha", "t1")

    private fun menuOfTheTerminal(
        history: SessionHistory? = threeAgents,
        steps: List<RestoreStep> = emptyList(),
    ) = groupOver(history, steps = steps, terminalOffers = { it == shellTerminal })

    fun testTheMenuOfATerminalAtItsPromptHasTheGroupOfTheProjectUnderTheTitleTerminal() {
        val group = menuOfTheTerminal()
        val context = contextOf(shellTerminal)

        assertTrue(updated(group, context).isEnabledAndVisible)
        assertEquals(
            listOf("<Recently Closed>", "session", "session", "session", "<Agents>", "Claude Code", "Codex", "Kimi Code", "<Terminal>"),
            shape(childrenOf(group, context)).map { if (it is Pair<*, *>) it.first else it },
        )
        assertFalse("another terminal", updated(group, contextOf(TerminalTarget("/work/alpha", "t2"))).isEnabledAndVisible)
    }

    // The agents to restore are for the other terminals: inside one terminal the first part is the newest closed sessions.
    fun testTheMenuOfATerminalLeavesOutWhatRestoresOtherTerminals() {
        val group = menuOfTheTerminal(steps = listOf(step("t2", "codex"), step("t3", "grok")))

        val children = childrenOf(group, contextOf(shellTerminal))

        assertTrue(children.none { it is RestoreAllAction || it is RestoreAgentItem })
        assertEquals(3, children.count { it is OpenSessionAction })
        assertFalse(children.any { it is Separator && it.text.isNullOrEmpty() })
    }

    fun testEveryItemOfTheMenuOfATerminalIsForThatTerminal() {
        val children = childrenOf(menuOfTheTerminal(), contextOf(shellTerminal))
        val menus = children.filterIsInstance<DefaultActionGroup>()
        val items =
            children.filterIsInstance<OpenSessionAction>() +
                menus.flatMap { it.getChildren(null).toList() }.filter { it is OpenSessionAction || it is NewSessionAction }

        assertTrue(items.isNotEmpty())
        assertTrue(items.all { updated(it, contextOf(shellTerminal)).description?.contains("this terminal") == true })
    }

    fun testTheMenuOfATerminalIsToldThatItShowsLoadingAsTheMenuOfAProjectIs() {
        val state = tools.automatis.aiagentdashboard.ProjectMenuState()
        val context =
            SimpleDataContext
                .builder()
                .add(AiAgentDashboardPanel.TARGET_TERMINAL, shellTerminal)
                .add(AiAgentDashboardPanel.PROJECT_MENU_STATE, state)
                .build()

        val children = childrenOf(menuOfTheTerminal(historyOf(stored("claude-code", 1, 12), looked = false)), context)

        assertSame(LoadingSessionsAction, children[1])
        assertTrue(state.loadingShown)
    }

    fun testATerminalOfAProjectWithNothingToStartHasNoGroupAndNoSeparator() {
        val group = groupOver(historyOf(), installed = emptyList(), terminalOffers = { true })

        assertFalse(updated(group, contextOf(shellTerminal)).isEnabledAndVisible)
        assertEquals(emptyList<AnAction>(), childrenOf(group, contextOf(shellTerminal)))
    }

    fun testTopThreeThenAgentSubmenusEachUnderItsTitle() {
        val children = childrenOf(groupOver(threeAgents), contextOf(target))

        assertEquals(
            listOf("Recently Closed", "item", "item", "item", "Agents", "menu", "menu", "menu", "Project"),
            children.map {
                when (it) {
                    is OpenSessionAction -> "item"
                    is Separator -> it.text
                    is DefaultActionGroup -> "menu"
                    else -> it.javaClass.simpleName
                }
            },
        )
        val menus = children.filterIsInstance<DefaultActionGroup>()
        assertEquals(listOf("Claude Code", "Codex", "Kimi Code"), menus.map { it.templatePresentation.text })
        assertTrue(menus.all { it.isPopup })
        assertEquals("New Session, a separator and the sessions", listOf(4, 3, 4), menus.map { it.childrenCount })
    }

    fun testItemTextTitleAgentAge() {
        val group = groupOver(threeAgents)
        val children = childrenOf(group, contextOf(target))
        val items = children.filterIsInstance<OpenSessionAction>().map { updated(it, contextOf(target)) }

        // Each item is read at its own moment, so the age is made with the clock of the action: the day and the week are far from the minutes.
        assertEquals(3, items.size)
        assertTrue(items.all { it.text.matches(Regex("title \\d · (Claude|Codex|Kimi) · (now|\\d+[mhdw])")) })
        assertEquals(listOf("title 1", "title 3", "title 2"), items.map { it.text.substringBefore(" ·") })
    }

    fun testNoSessionsAndNoInstalledAgentNoGroupNoSeparator() {
        val group = groupOver(historyOf(), installed = emptyList())

        assertFalse(updated(group, contextOf(target)).isEnabledAndVisible)
        assertEquals(emptyList<AnAction>(), childrenOf(group, contextOf(target)))
        assertFalse("a project that is not open", updated(groupOver(null), contextOf(target)).isEnabledAndVisible)
    }

    fun testBeforeTheFirstLookTheMenuHasAGreyLoadingItemUnderTheFirstTitle() {
        val group = groupOver(historyOf(stored("claude-code", 1, 12), looked = false))

        assertTrue(updated(group, contextOf(target)).isEnabledAndVisible)
        val children = childrenOf(group, contextOf(target))
        assertEquals(
            listOf("Recently Closed", "Loading\u2026", "Agents", "Project"),
            children.filter { it !is DefaultActionGroup }.map { if (it is Separator) it.text else "Loading\u2026" },
        )
        val item = updated(children[1], contextOf(target))
        assertEquals("Loading\u2026", item.text)
        assertFalse(item.isEnabled)
        assertTrue(item.isVisible)
    }

    fun testTheMenuIsToldThatItShowsLoadingOnlyWhenItDoes() {
        val state = tools.automatis.aiagentdashboard.ProjectMenuState()
        val context =
            SimpleDataContext
                .builder()
                .add(AiAgentDashboardPanel.TARGET_PROJECT, target)
                .add(AiAgentDashboardPanel.PROJECT_MENU_STATE, state)
                .build()
        val history = historyOf(stored("claude-code", 1, 12), looked = false)
        val group = groupOver(history)

        history.refreshNow()
        childrenOf(group, context)
        assertFalse("sessions are there", state.loadingShown)

        val loadingState = tools.automatis.aiagentdashboard.ProjectMenuState()
        val loadingContext =
            SimpleDataContext
                .builder()
                .add(AiAgentDashboardPanel.TARGET_PROJECT, target)
                .add(AiAgentDashboardPanel.PROJECT_MENU_STATE, loadingState)
                .build()
        childrenOf(groupOver(historyOf(stored("claude-code", 1, 12), looked = false)), loadingContext)
        assertTrue(loadingState.loadingShown)
    }

    fun testLoadingIsNotEmptyAndEndsWithTheLook() {
        val history = historyOf(stored("claude-code", 1, 12), looked = false)
        val group = groupOver(history)
        assertSame(LoadingSessionsAction, childrenOf(group, contextOf(target))[1])

        history.refreshNow()

        assertEquals(
            listOf("Recently Closed", "Agents", "Project"),
            childrenOf(group, contextOf(target)).filterIsInstance<Separator>().map { it.text },
        )
    }

    fun testMachineWithoutStoresAndWithoutAgentsShowsNoLoadingAtAll() {
        val group = groupOver(historyOf(looked = false, storesExist = false), installed = emptyList())

        assertFalse(updated(group, contextOf(target)).isEnabledAndVisible)
        assertEquals(emptyList<AnAction>(), childrenOf(group, contextOf(target)))
    }

    fun testSessionsThatAllRunLeaveOnlyTheAgentMenus() {
        val children = childrenOf(groupOver(historyOf(stored("claude-code", 1, 5, live = true))), contextOf(target))

        assertEquals(
            listOf("Separator", "DefaultActionGroup", "DefaultActionGroup", "DefaultActionGroup", "Separator"),
            children.map {
                it.javaClass.simpleName
            },
        )
        assertEquals(listOf("Agents", "Project"), children.filterIsInstance<Separator>().map { it.text })
    }

    fun testAnInstalledAgentWithoutSessionsHasOnlyNewSession() {
        val children = childrenOf(groupOver(historyOf(), installed = listOf(harness("gemini-cli"), harness("grok"))), contextOf(target))

        // The catalogue puts Gemini CLI before Grok.
        assertEquals(
            listOf("<Agents>", "Gemini CLI" to listOf("New Session"), "Grok" to listOf("New Session"), "<Project>"),
            shape(children),
        )
    }

    fun testAnInstalledAgentWithSessionsHasNewSessionASeparatorAndTheSessions() {
        val children =
            childrenOf(
                groupOver(historyOf(stored("codex", 1, 5), stored("codex", 2, 9)), installed = listOf(harness("codex"))),
                contextOf(target),
            )

        assertEquals(
            listOf(
                "<Recently Closed>",
                "session",
                "session",
                "<Agents>",
                "Codex" to listOf("New Session", "-", "session", "session"),
                "<Project>",
            ),
            shape(children),
        )
    }

    fun testAnAgentThatWasNotFoundKeepsItsSessionsAndHasNoNewSession() {
        val children = childrenOf(groupOver(historyOf(stored("kimi-code", 1, 5)), installed = listOf(harness("codex"))), contextOf(target))

        assertEquals(
            listOf(
                "<Recently Closed>",
                "session",
                "<Agents>",
                "Codex" to listOf("New Session"),
                "Kimi Code" to listOf("session"),
                "<Project>",
            ),
            shape(children),
        )
    }

    fun testWhileTheHistoryLoadsTheAgentsStandAndLoadingIsInTheirSubmenusToo() {
        val state = tools.automatis.aiagentdashboard.ProjectMenuState()
        val context =
            SimpleDataContext
                .builder()
                .add(AiAgentDashboardPanel.TARGET_PROJECT, target)
                .add(AiAgentDashboardPanel.PROJECT_MENU_STATE, state)
                .build()
        val group = groupOver(historyOf(stored("codex", 1, 5), looked = false), installed = listOf(harness("codex"), harness("grok")))

        assertEquals(
            listOf(
                "<Recently Closed>",
                "Loading\u2026",
                "<Agents>",
                "Codex" to listOf("New Session", "-", "Loading\u2026"),
                "Grok" to listOf("New Session", "-", "Loading\u2026"),
                "<Project>",
            ),
            shape(childrenOf(group, context)),
        )
        assertTrue(state.loadingShown)
    }

    fun testBeforeTheFirstSearchTheAgentsPartHasOnlyLoadingAndTheMenuDoesNotWait() {
        val state = tools.automatis.aiagentdashboard.ProjectMenuState()
        val context =
            SimpleDataContext
                .builder()
                .add(AiAgentDashboardPanel.TARGET_PROJECT, target)
                .add(AiAgentDashboardPanel.PROJECT_MENU_STATE, state)
                .build()
        val group = groupOver(historyOf(stored("codex", 1, 5)), installed = null)

        assertTrue(updated(group, context).isEnabledAndVisible)
        assertEquals(listOf("<Recently Closed>", "session", "<Agents>", "Loading\u2026", "<Project>"), shape(childrenOf(group, context)))
        assertTrue("the menu is opened again when the search ends", state.loadingShown)
    }

    fun testAProjectThatIsNotOfThisMachineHasNoAgentsAndNoGroup() {
        val group = groupOver(historyOf(stored("codex", 1, 5), elsewhere = true))

        assertFalse(updated(group, contextOf(target)).isEnabledAndVisible)
        assertEquals(emptyList<AnAction>(), childrenOf(group, contextOf(target)))
    }

    fun testWhatCanBeRestoredComesFirstWithRestoreAllWhenThereAreTwoOrMore() {
        val steps = listOf(step("t1", "codex"), step("t2", "grok"))
        val children = childrenOf(groupOver(historyOf(stored("codex", 1, 5)), steps = steps), contextOf(target))

        assertEquals(
            listOf(
                "<Recently Closed>",
                "Restore All",
                "restore",
                "restore",
                "<Agents>",
                "Claude Code" to listOf("New Session"),
                "Codex" to listOf("New Session", "-", "session"),
                "Kimi Code" to listOf("New Session"),
                "<Project>",
            ),
            shape(children),
        )
    }

    private fun closedAt(
        harness: String,
        n: Int,
        at: Long,
    ) = ClosedSession(harness, id(n), null, null, at)

    fun testTheSessionsClosedInThisRunComeFirstThenAPlainSeparatorThenWhatCanBeRestored() {
        val steps = listOf(step("t1", "codex"), step("t2", "grok"))
        val history =
            historyOf(
                stored("claude-code", 1, 5),
                stored("claude-code", 2, 500),
                stored("codex", 3, 300),
                closed = listOf(closedAt("claude-code", 2, 20), closedAt("codex", 3, 10)),
            )
        val children = childrenOf(groupOver(history, steps = steps), contextOf(target))

        assertEquals(
            listOf("<Recently Closed>", "session", "session", "-", "Restore All", "restore", "restore", "<Agents>"),
            shape(children).take(8),
        )
        val sessions = children.filterIsInstance<OpenSessionAction>().map { updated(it, contextOf(target)).text.substringBefore(" \u00B7") }
        assertEquals("the one that was closed last first, and no other session that is not closed", listOf("title 2", "title 3"), sessions)
    }

    fun testAtMostThreeClosedSessionsAreListedBeforeTheRestorableAgents() {
        val steps = listOf(step("t1", "grok"))
        val history =
            historyOf(
                *(1..4).map { stored("codex", it, 60L * it) }.toTypedArray(),
                closed = (1..4).map { closedAt("codex", it, it.toLong()) },
            )
        val children = childrenOf(groupOver(history, steps = steps), contextOf(target))

        assertEquals(listOf("<Recently Closed>", "session", "session", "session", "-", "restore", "<Agents>"), shape(children).take(7))
        val titles = children.filterIsInstance<OpenSessionAction>().map { updated(it, contextOf(target)).text.substringBefore(" \u00B7") }
        assertEquals(listOf("title 4", "title 3", "title 2"), titles)
    }

    fun testASessionThatIsAlsoARestorableStepIsListedOnce() {
        val steps = listOf(step("t1", "codex", sessionId = id(3)), step("t2", "grok"))
        val history =
            historyOf(
                stored("codex", 3, 300),
                stored("codex", 4, 400),
                closed = listOf(closedAt("codex", 3, 20), closedAt("codex", 4, 10)),
            )
        val children = childrenOf(groupOver(history, steps = steps), contextOf(target))

        assertEquals(listOf("<Recently Closed>", "session", "-", "Restore All", "restore", "restore", "<Agents>"), shape(children).take(7))
        assertEquals(
            listOf("title 4"),
            children.filterIsInstance<OpenSessionAction>().map { updated(it, contextOf(target)).text.substringBefore(" \u00B7") },
        )
    }

    fun testWithoutAnAgentToRestoreTheThreeNewestClosedSessionsComeInTheOrderOfTheClosing() {
        val history =
            historyOf(
                stored("claude-code", 1, 5),
                stored("claude-code", 2, 500),
                stored("codex", 3, 300),
                stored("codex", 4, 10),
                closed = listOf(closedAt("claude-code", 2, 20), closedAt("codex", 3, 10)),
            )
        val children = childrenOf(groupOver(history), contextOf(target))

        assertEquals(listOf("<Recently Closed>", "session", "session", "session", "<Agents>"), shape(children).take(5))
        assertEquals(
            listOf("title 2", "title 3", "title 1"),
            children.filterIsInstance<OpenSessionAction>().map { updated(it, contextOf(target)).text.substringBefore(" \u00B7") },
        )
    }

    fun testOneAgentThatCanBeRestoredHasNoRestoreAllAndNoClosedSessions() {
        val children = childrenOf(groupOver(historyOf(stored("codex", 1, 5)), steps = listOf(step("t1", "codex"))), contextOf(target))

        assertEquals(listOf("<Recently Closed>", "restore"), shape(children).take(2))
    }

    fun testTheRestoreItemsHaveNoLimitAndDoNotWaitForTheHistory() {
        val steps = (1..6).map { step("t$it", "codex") }
        val children = childrenOf(groupOver(historyOf(stored("codex", 1, 5), looked = false), steps = steps), contextOf(target))

        assertEquals(listOf("<Recently Closed>", "Restore All") + List(6) { "restore" }, shape(children).take(8))
        assertFalse("loading is only where the closed sessions would be", shape(children).take(8).contains("Loading\u2026"))
    }

    fun testARestoreItemReadsTheTitleOfItsSessionFromTheHistoryElseTheLabelOfTheTab() {
        val steps = listOf(step("t1", "codex", sessionId = id(1)), step("t2", "codex", sessionId = id(99)), step("t3", "grok"))
        val children = childrenOf(groupOver(historyOf(stored("codex", 1, 5)), steps = steps), contextOf(target))

        val texts = children.filterIsInstance<RestoreAgentItem>().map { updated(it, contextOf(target)).text }

        assertEquals(listOf("title 1 \u00B7 Codex", "tab t2 \u00B7 Codex", "tab t3 \u00B7 Grok"), texts)
    }

    fun testTheMenuIsOpenedAgainAlsoWhenOnlyTheSubmenusSayLoadingBecauseThereAreRestoreItems() {
        val state = tools.automatis.aiagentdashboard.ProjectMenuState()
        val context =
            SimpleDataContext
                .builder()
                .add(AiAgentDashboardPanel.TARGET_PROJECT, target)
                .add(AiAgentDashboardPanel.PROJECT_MENU_STATE, state)
                .build()
        val steps = listOf(step("t1", "codex"), step("t2", "grok"))
        val group = groupOver(historyOf(stored("codex", 1, 5), looked = false), steps = steps)

        val shape = shape(childrenOf(group, context))

        assertFalse("no Loading in the part of the restore items", shape.take(4).contains("Loading\u2026"))
        assertTrue("the submenus have it", shape.any { it is Pair<*, *> && (it.second as List<*>).contains("Loading\u2026") })
        assertTrue(state.loadingShown)
    }

    fun testTheMenuIsNotOpenedAgainWhenNothingSaysLoading() {
        val state = tools.automatis.aiagentdashboard.ProjectMenuState()
        val context =
            SimpleDataContext
                .builder()
                .add(AiAgentDashboardPanel.TARGET_PROJECT, target)
                .add(AiAgentDashboardPanel.PROJECT_MENU_STATE, state)
                .build()

        childrenOf(groupOver(historyOf(stored("codex", 1, 5)), steps = listOf(step("t1", "codex"), step("t2", "grok"))), context)

        assertFalse(state.loadingShown)
    }

    fun testRestoreItemsCallTheModelWithTheirTerminal() {
        val all = mutableListOf<String>()
        val one = mutableListOf<tools.automatis.aiagentdashboard.TerminalTarget>()
        val action = RestoreAllAction("/work/alpha") { all += it }
        val item =
            RestoreAgentItem(tools.automatis.aiagentdashboard.TerminalTarget("/work/alpha", "t2"), harness("codex"), "x") { one += it }

        action.actionPerformed(TestActionEvent.createTestEvent(action, contextOf(target)))
        item.actionPerformed(TestActionEvent.createTestEvent(item, contextOf(target)))

        assertEquals(listOf("/work/alpha"), all)
        assertEquals(listOf(tools.automatis.aiagentdashboard.TerminalTarget("/work/alpha", "t2")), one)
    }

    fun testNewSessionCallsTheModelWithTheProjectAndTheAgent() {
        val opened = mutableListOf<Pair<String, String>>()
        val action =
            NewSessionAction("/work/alpha", "codex", open = { project, harness -> opened.add(project to harness) }) { block ->
                kotlinx.coroutines.runBlocking { block() }
            }

        val presentation = updated(action, contextOf(target))
        action.actionPerformed(TestActionEvent.createTestEvent(action, contextOf(target)))

        assertEquals("New Session", presentation.text)
        assertEquals(listOf("/work/alpha" to "codex"), opened)
    }

    fun testTheGroupIsFirstInTheMenuOfTheRows() {
        val popup = ActionManager.getInstance().getAction("AiAgentDashboard.TreePopup") as DefaultActionGroup
        val first = popup.getChildren(ActionManager.getInstance()).first()

        assertTrue(first is SessionHistoryGroup)
    }
}
