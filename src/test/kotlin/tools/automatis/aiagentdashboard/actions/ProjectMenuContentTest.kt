package tools.automatis.aiagentdashboard.actions

import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CustomizedDataContext
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DataSnapshotProvider
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.impl.PresentationFactory
import com.intellij.openapi.actionSystem.impl.Utils
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import tools.automatis.aiagentdashboard.history.HistoryEnvironment
import tools.automatis.aiagentdashboard.history.HistoryTerminal
import tools.automatis.aiagentdashboard.history.SessionHistory
import tools.automatis.aiagentdashboard.history.SessionReader
import tools.automatis.aiagentdashboard.history.StoredSession
import tools.automatis.aiagentdashboard.model.AgentRecord
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.RestoreStep
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import javax.swing.JPanel

/**
 * What the menu of a project lists, as the platform expands it, for the states of the history that a user meets: the sessions are not read
 * yet, the machine has no store of an agent, the project has no session, the project has sessions; each for a project in the list and for one
 * in the Hidden group. Only the history differs from the real menu, whose first group takes the history of the project of the model: the other
 * children are the real ones of the menu.
 */
class ProjectMenuContentTest : BasePlatformTestCase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val folder: Path by lazy { Files.createTempDirectory("tmp_project_menu").toRealPath() }
    private val shown = ProjectEntry("/work/alpha", "alpha", "/work/alpha")
    private val hidden = shown.copy(hidden = true)

    override fun tearDown() {
        try {
            scope.cancel()
            Files.deleteIfExists(folder)
        } finally {
            super.tearDown()
        }
    }

    private fun agents(vararg ids: String): List<Harness> = ids.map { id -> harnessCatalogue.first { it.harness.id == id }.harness }

    private fun step(
        terminal: String,
        harnessId: String,
    ) = RestoreStep(terminal, "tab $terminal", agents(harnessId).single(), "cmd $terminal", null, false)

    private fun historyOf(
        sessions: List<StoredSession>,
        looked: Boolean,
        storesExist: Boolean,
        elsewhere: Boolean = false,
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

                override fun processesUnder(shellPids: List<Long>) = emptyMap<Long, Set<Long>>()

                override fun sessionFound(
                    terminalId: String,
                    harnessId: String,
                    sessionId: String,
                ) = Unit
            }
        return SessionHistory(readers, environment, { 0L }, { _, _ -> true }, { 0L }, scope, storesExist = { storesExist })
            .also { if (looked) it.refreshNow() }
    }

    private fun session(
        harness: String,
        n: Int,
    ) = StoredSession(
        harness,
        "%08d-0000-4000-8000-%012d".format(n, 0),
        "title $n",
        folder,
        Instant.now().minusSeconds(n * 60L),
        null,
        null,
    )

    // The items of the menu of the project, top to bottom: the title of a separator in angle brackets, a submenu with an arrow.
    private fun menuOf(
        entry: ProjectEntry,
        history: SessionHistory,
        installed: List<Harness>? = emptyList(),
        steps: List<RestoreStep> = emptyList(),
    ): List<String> {
        val real = ActionManager.getInstance().getAction("AiAgentDashboard.TreePopup") as ActionGroup
        val root = DefaultActionGroup()
        root.add(SessionHistoryGroup({ installed }, { steps }, { history }))
        real.getChildren(null).drop(1).forEach { root.add(it) }
        val context =
            CustomizedDataContext.withSnapshot(
                DataManager.getInstance().getDataContext(JPanel()),
                DataSnapshotProvider { sink -> sink[AiAgentDashboardPanel.TARGET_PROJECT] = entry },
            )
        val factory = PresentationFactory()
        val items = Utils.expandActionGroup(root, factory, context, ActionPlaces.POPUP, ActionUiKind.NONE)
        return items.map { item -> describe(item, factory, context) }
    }

    private fun describe(
        item: AnAction,
        factory: PresentationFactory,
        context: DataContext,
    ): String =
        when {
            item is Separator -> {
                if (item.text.isNullOrEmpty()) "-" else "<${item.text}>"
            }

            item is ActionGroup && item.isPopup -> {
                factory.getPresentation(item).text + " > [" +
                    Utils
                        .expandActionGroup(item, factory, context, ActionPlaces.POPUP, ActionUiKind.NONE)
                        .joinToString(", ") { describe(it, factory, context) } + "]"
            }

            else -> {
                factory.getPresentation(item).text
            }
        }

    fun testMachineWithoutAnyStoreHasOnlyHideProjectWhetherLookedOrNot() {
        for (looked in listOf(false, true)) {
            assertEquals("looked=$looked", listOf("Hide Project"), menuOf(shown, historyOf(emptyList(), looked, storesExist = false)))
        }
    }

    fun testProjectWithoutSessionsHasOnlyHideProject() {
        assertEquals(listOf("Hide Project"), menuOf(shown, historyOf(emptyList(), looked = true, storesExist = true)))
    }

    fun testHiddenProjectHasOnlyShowProjectInBothEmptyStates() {
        assertEquals(listOf("Show Project"), menuOf(hidden, historyOf(emptyList(), looked = true, storesExist = false)))
        assertEquals(listOf("Show Project"), menuOf(hidden, historyOf(emptyList(), looked = true, storesExist = true)))
        assertEquals(listOf("Show Project"), menuOf(hidden, historyOf(emptyList(), looked = false, storesExist = false)))
    }

    // The first look is not done, the agents are known.
    fun testBeforeTheFirstLookTheMenuHasLoadingWhereTheClosedSessionsWouldBeAndInTheSubmenusOfTheAgents() {
        val history = historyOf(listOf(session("claude-code", 1)), looked = false, storesExist = true)
        val installed = agents("claude-code", "grok")

        assertEquals(
            listOf(
                "<Recently Closed>",
                "Loading…",
                "<Agents>",
                "Claude Code > [New Session, -, Loading…]",
                "Grok > [New Session, -, Loading…]",
                "<Project>",
                "Hide Project",
            ),
            menuOf(shown, history, installed),
        )
        assertEquals(
            listOf(
                "<Recently Closed>",
                "Loading…",
                "<Agents>",
                "Claude Code > [New Session, -, Loading…]",
                "Grok > [New Session, -, Loading…]",
                "<Project>",
                "Show Project",
            ),
            menuOf(hidden, history, installed),
        )
    }

    // The agents are not known either: the menu does not wait for the search.
    fun testBeforeTheFirstLookAndTheFirstSearchTheMenuHasLoadingInBothParts() {
        val history = historyOf(listOf(session("claude-code", 1)), looked = false, storesExist = true)

        assertEquals(
            listOf("<Recently Closed>", "Loading…", "<Agents>", "Loading…", "<Project>", "Hide Project"),
            menuOf(shown, history, installed = null),
        )
    }

    fun testNoInstalledAgentAndNoSessionHasOnlyTheOtherItems() {
        assertEquals(listOf("Hide Project"), menuOf(shown, historyOf(emptyList(), looked = true, storesExist = true), emptyList()))
        assertEquals(listOf("Show Project"), menuOf(hidden, historyOf(emptyList(), looked = true, storesExist = true), emptyList()))
    }

    fun testInstalledAgentsWithoutSessionsHaveOnlyNewSession() {
        val history = historyOf(emptyList(), looked = true, storesExist = true)

        assertEquals(
            listOf("<Agents>", "Claude Code > [New Session]", "Codex > [New Session]", "<Project>", "Hide Project"),
            menuOf(shown, history, agents("claude-code", "codex")),
        )
    }

    fun testMachineWithoutStoresStillOffersNewSessionOfTheInstalledAgents() {
        val history = historyOf(emptyList(), looked = false, storesExist = false)

        assertEquals(
            listOf("<Agents>", "Grok > [New Session]", "<Project>", "Hide Project"),
            menuOf(shown, history, agents("grok")),
        )
    }

    fun testAgentsWithSessionsHaveNewSessionASeparatorAndTheSessionsAndTheClosedOnesAreAbove() {
        val history = historyOf(listOf(session("claude-code", 1), session("codex", 2)), looked = true, storesExist = true)

        val items = menuOf(shown, history, agents("claude-code", "codex", "grok"))

        assertEquals(
            listOf(
                "<Recently Closed>",
                "title 1 · Claude · 1m",
                "title 2 · Codex · 2m",
                "<Agents>",
                "Claude Code > [New Session, -, title 1 · 1m]",
                "Codex > [New Session, -, title 2 · 2m]",
                "Grok > [New Session]",
                "<Project>",
                "Hide Project",
            ),
            items,
        )
        assertFalse("Loading…" in items)
    }

    fun testAnAgentThatWasNotFoundKeepsItsSessionsAndHasNoNewSession() {
        val history = historyOf(listOf(session("kimi-code", 1)), looked = true, storesExist = true)

        val items = menuOf(shown, history, agents("codex"))

        assertEquals(listOf("Codex > [New Session]", "Kimi Code > [title 1 · 1m]"), items.filter { it.contains(" > [") })
    }

    fun testAProjectOfAnotherMachineHasNoAgentsAndNoTitles() {
        val history = historyOf(listOf(session("claude-code", 1)), looked = true, storesExist = true, elsewhere = true)

        assertEquals(listOf("Hide Project"), menuOf(shown, history, agents("claude-code")))
    }

    fun testWhatCanBeRestoredIsFirstWithRestoreAllAndTheRestoreAgentsItemIsGone() {
        val history = historyOf(emptyList(), looked = true, storesExist = true)

        val two = menuOf(shown, history, agents("grok"), listOf(step("a", "grok"), step("b", "codex")))
        val one = menuOf(shown, history, emptyList(), listOf(step("a", "grok")))

        assertEquals(
            listOf(
                "<Recently Closed>",
                "Restore All",
                "tab a · Grok",
                "tab b · Codex",
                "<Agents>",
                "Grok > [New Session]",
                "<Project>",
                "Hide Project",
            ),
            two,
        )
        assertEquals(listOf("<Recently Closed>", "tab a · Grok", "<Project>", "Hide Project"), one)
        assertFalse(two.contains("Restore Agents"))
    }

    fun testRestoreItemsAreThereWhileTheHistoryLoadsAndLoadingIsOnlyInTheSubmenus() {
        val history = historyOf(listOf(session("codex", 1)), looked = false, storesExist = true)

        val items = menuOf(shown, history, agents("codex"), listOf(step("a", "codex"), step("b", "grok")))

        assertEquals(
            listOf(
                "<Recently Closed>",
                "Restore All",
                "tab a · Codex",
                "tab b · Grok",
                "<Agents>",
                "Codex > [New Session, -, Loading…]",
                "<Project>",
                "Hide Project",
            ),
            items,
        )
    }

    fun testTheAgentOfTheModelThatCanBeRestoredIsTheFirstItemAndRestoreAgentsIsNotInTheMenu() {
        TestTerminalService.install(project, testRootDisposable)
        val model = service<AiAgentDashboardModel>()
        val id = AiAgentDashboardModel.idOf(project)
        service<AiAgentDashboardExpansionState>().setAgentRecords(
            id,
            listOf(AgentRecord("one", 0, "claude-code", "11111111-1111-1111-1111-111111111111")),
        )
        com.intellij.openapi.util.Disposer.register(testRootDisposable) {
            model.setTerminals(project, emptyList())
            service<AiAgentDashboardExpansionState>().loadState(AiAgentDashboardExpansionState.State())
        }
        model.projectClosed(project)
        model.projectOpened(project)
        model.setTerminals(project, listOf(TerminalEntry("t1", "one", TerminalState.NOT_STARTED)))
        model.tabsListed(id, null)

        val steps = model.restorable.value[id].orEmpty()
        val items = menuOf(ProjectEntry(id, "this", id), historyOf(emptyList(), looked = true, storesExist = true), emptyList(), steps)

        assertEquals(listOf("<Recently Closed>", "one · Claude", "<Project>", "Hide Project"), items)
    }
}
