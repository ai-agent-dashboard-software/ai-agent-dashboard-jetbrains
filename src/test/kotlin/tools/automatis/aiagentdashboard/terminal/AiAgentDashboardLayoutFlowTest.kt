package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentRecord
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import tools.automatis.aiagentdashboard.model.RestoreReport
import tools.automatis.aiagentdashboard.model.SavedPane
import tools.automatis.aiagentdashboard.model.SavedSplit
import tools.automatis.aiagentdashboard.model.TabPlace
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.waitFor
import java.awt.Component
import java.time.Instant
import javax.swing.JPanel
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The layout of the panes of the Terminal tool window together with the restore of the agents: the model of the application, the terminal service of
 * the project with the real tracker and the real keeper of the layout, a source and panes that the test drives. A restart is the same stored state
 * with tabs that are not started. The panes start the shell of a tab that they select, as the platform does.
 */
class AiAgentDashboardLayoutFlowTest : BasePlatformTestCase() {
    private val model get() = service<AiAgentDashboardModel>()
    private val expansion get() = service<AiAgentDashboardExpansionState>()
    private val projectId get() = AiAgentDashboardModel.idOf(project)
    private val source = FakeTerminalSource()
    private val reports = mutableListOf<RestoreReport>()
    private val grok = Harness("grok", "Grok")
    private val codex = Harness("codex", "Codex")
    private val shells = mutableMapOf<Long, Pair<FakeTerminal, Harness>>()
    private var nextPid = 100L
    private val timerTasks = mutableListOf<() -> Unit>()
    private var runMarked = false
    private val focus = TestFocus()

    private class TestFocus : LayoutFocus {
        var owner: Component? = null
        var gaveBack: Component? = null

        override fun whenSettled(task: () -> Unit) = task()

        override fun owner() = owner

        override fun giveBack(
            before: Component,
            isTerminal: (Component) -> Boolean,
        ) {
            gaveBack = before
        }
    }

    override fun setUp() {
        super.setUp()
        val before =
            listOf(
                TerminalServiceParts.source,
                TerminalServiceParts.timings,
                TerminalServiceParts.harnessesOf,
                TerminalServiceParts.detectionPeriod,
                TerminalServiceParts.layoutRun,
                TerminalServiceParts.layoutTimer,
                TerminalServiceParts.layoutFocus,
            )
        Disposer.register(testRootDisposable) {
            @Suppress("UNCHECKED_CAST")
            run {
                TerminalServiceParts.source =
                    before[0] as (com.intellij.openapi.project.Project, CoroutineScope, Disposable) -> TerminalSource
                TerminalServiceParts.timings = before[1] as RestoreTimings
                TerminalServiceParts.harnessesOf = before[2] as (List<Long>) -> Map<Long, HarnessReading>
                TerminalServiceParts.detectionPeriod = before[3] as kotlin.time.Duration
                TerminalServiceParts.layoutRun = before[4] as (com.intellij.openapi.project.Project) -> LayoutRun
                TerminalServiceParts.layoutTimer = before[5] as (CoroutineScope) -> LayoutTimer
                TerminalServiceParts.layoutFocus = before[6] as (com.intellij.openapi.project.Project) -> LayoutFocus
            }
            expansion.loadState(AiAgentDashboardExpansionState.State())
        }
        TerminalServiceParts.source = { _, _, _ -> source }
        TerminalServiceParts.timings = RestoreTimings(sessionStart = 5.seconds, shellIntegration = 2.seconds, harnessFound = 10.seconds)
        TerminalServiceParts.detectionPeriod = 20.milliseconds
        TerminalServiceParts.harnessesOf = { pids ->
            pids.associateWith { pid ->
                HarnessReading(
                    shells[pid]
                        ?.takeIf { it.first.sent.isNotEmpty() }
                        ?.let { HarnessMatch(it.second, ProcessId(pid + 1, Instant.ofEpochSecond(pid + 1))) },
                )
            }
        }
        TerminalServiceParts.layoutRun =
            { _ ->
                object : LayoutRun {
                    override fun started() = runMarked

                    override fun start() {
                        runMarked = true
                    }

                    override fun clear() {
                        runMarked = false
                    }
                }
            }
        TerminalServiceParts.layoutTimer =
            {
                LayoutTimer { _, task ->
                    timerTasks += task
                    AutoCloseable { timerTasks -= task }
                }
            }
        TerminalServiceParts.layoutFocus = { focus }
        val job: Job = CoroutineScope(Dispatchers.Unconfined).launch { model.restoreReports.collect { reports += it } }
        Disposer.register(testRootDisposable, Disposable { job.cancel() })
    }

    private fun tab(
        name: String,
        harness: Harness = codex,
    ) = FakeTerminal(name, TerminalState.NOT_STARTED).also {
        it.shellPidWhenStarted = nextPid++
        shells[it.shellPidWhenStarted!!] = it to harness
    }

    private fun restartedWith(
        panes: FakePanes,
        vararg tabs: FakeTerminal,
        parent: Disposable = testRootDisposable,
    ): AiAgentDashboardTerminalService {
        source.existing(*tabs)
        source.panes = panes
        val service = TestTerminalService.install(project, parent)
        model.projectClosed(project)
        model.projectOpened(project)
        waitFor("the terminals of the project in the model") {
            model.projects.value
                .firstOrNull { it.id == projectId }
                ?.terminals
                ?.size == tabs.size
        }
        return service
    }

    private fun place(
        name: String,
        ordinal: Int = 0,
    ) = TabPlace(name, ordinal)

    // Two panes: Local and plain on the left, build and extra on the right, where build is selected.
    private fun storedLayout() =
        SavedSplit(
            false,
            0.4f,
            SavedPane(listOf(place("Local"), place("plain")), null),
            SavedPane(listOf(place("build"), place("extra")), place("build")),
        )

    // The IDE lists the tabs, and the layout is decided: its calls of the platform are made by the event queue, which the test runs.
    private fun listTabsAndSettle() {
        source.listTabs()
        waitFor("the layout to be decided") { project.service<AiAgentDashboardTerminalService>().layoutSettled }
    }

    // The shell of a tab that the panes select runs, with its process id, as the IDE starts it.
    private fun startShell(tab: FakeTerminal) {
        tab.start(tab.title)
        tab.shellPidWhenStarted?.let { tab.shellPid = it }
    }

    private fun fire() {
        val tasks = timerTasks.toList()
        timerTasks.clear()
        tasks.forEach { it() }
    }

    private fun stepsOf() = model.restorable.value[projectId].orEmpty()

    fun testTheRecordsAreBoundToTheTabsBeforeTheLayoutIsBuiltAndNoRecordIsLostWhenTheLayoutStartsTabs() {
        expansion.setAgentRecords(projectId, listOf(AgentRecord("Local", 0, "grok", null), AgentRecord("build", 0, "codex", null)))
        expansion.setTerminalLayout(projectId, storedLayout())
        val local = tab("Local", grok)
        val build = tab("build", codex)
        val plain = tab("plain")
        val extra = tab("extra")
        val panes = FakePanes(local, build, plain, extra)
        panes.onBuild = ::startShell
        var offeredWhenTheLayoutBegan: Int? = null
        panes.beforeCall = { if (offeredWhenTheLayoutBegan == null) offeredWhenTheLayoutBegan = stepsOf().size }
        restartedWith(panes, local, build, plain, extra)
        assertEquals("nothing is offered before the tabs are listed", emptyList<Any>(), stepsOf())

        listTabsAndSettle()

        assertEquals("the records were bound, and offered, before the first call that changes the panes", 2, offeredWhenTheLayoutBegan)
        assertTrue("the panes are built", panes.read() is PaneSplit)
        waitFor("the shell of the selected tab of the new pane") { build.state == TerminalState.RUNNING }
        // The tab that the layout started is the tab of the IDE, not the tab of the user: its record is kept and offered.
        assertEquals(setOf("Local", "build"), expansion.agentRecords(projectId).map { it.name }.toSet())
        assertEquals(2, stepsOf().size)
        assertEquals(listOf(false, true), stepsOf().map { it.ideStarted })
    }

    fun testTheRestoreOfTheAgentsTypesIntoTheTabThatTheLayoutStartedAndIntoTheTabThatItDidNot() {
        expansion.setAgentRecords(projectId, listOf(AgentRecord("Local", 0, "grok", null), AgentRecord("build", 0, "codex", null)))
        expansion.setTerminalLayout(projectId, storedLayout())
        val local = tab("Local", grok)
        val build = tab("build", codex)
        val plain = tab("plain")
        val extra = tab("extra")
        val panes = FakePanes(local, build, plain, extra)
        panes.onBuild = ::startShell
        restartedWith(panes, local, build, plain, extra)
        listTabsAndSettle()
        waitFor("the shell of the tab that the layout started") { build.state == TerminalState.RUNNING }

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf("grok -c"), local.sent)
        assertEquals(listOf("codex resume --last"), build.sent)
        assertEquals(listOf(RestoreOutcome.RESTORED, RestoreOutcome.RESTORED), reports.single().results.map { it.outcome })
        assertEquals(emptyList<String>(), plain.sent)
        assertEquals(emptyList<String>(), extra.sent)
    }

    fun testATabThatTheUserStartsAfterTheLayoutIsTheTabOfTheUserAndItsRecordGoes() {
        expansion.setAgentRecords(projectId, listOf(AgentRecord("Local", 0, "grok", null), AgentRecord("plain", 0, "codex", null)))
        expansion.setTerminalLayout(projectId, storedLayout())
        val local = tab("Local", grok)
        val build = tab("build")
        val plain = tab("plain")
        val extra = tab("extra")
        val panes = FakePanes(local, build, plain, extra)
        panes.onBuild = ::startShell
        restartedWith(panes, local, build, plain, extra)
        listTabsAndSettle()
        waitFor("the shell of the tab that the layout started") { build.state == TerminalState.RUNNING }
        assertEquals(2, stepsOf().size)

        // The tab plain was announced to the records, and the layout did not start it: the user does, and that is no restore of the IDE.
        plain.start("plain")

        waitFor("the record of the tab that the user started to go") {
            expansion.agentRecords(projectId).map { it.name } == listOf("Local") && stepsOf().map { it.title } == listOf("Local")
        }
    }

    fun testTheFocusIsGivenBackToTheComponentThatHadIt() {
        expansion.setTerminalLayout(projectId, storedLayout())
        val owner = JPanel()
        focus.owner = owner
        val tabs = listOf(tab("Local"), tab("build"), tab("plain"), tab("extra"))
        restartedWith(FakePanes(*tabs.toTypedArray()), *tabs.toTypedArray())

        listTabsAndSettle()

        assertSame(owner, focus.gaveBack)
    }

    fun testALayoutThatThisRunOfTheIdeDecidedAlreadyIsNotBuiltAgainByTheNextVersionOfThePlugin() {
        expansion.setTerminalLayout(projectId, storedLayout())
        runMarked = true
        val tabs = listOf(tab("Local"), tab("build"), tab("plain"), tab("extra"))
        val panes = FakePanes(*tabs.toTypedArray())
        restartedWith(panes, *tabs.toTypedArray())

        listTabsAndSettle()

        assertTrue(panes.read() is PaneTabs)
        assertEquals(emptyList<String>(), panes.calls)
    }

    fun testAChangeOfTheUserIsStoredAfterTheDelayAndTheFlatWindowBeforeTheListingIsNot() {
        expansion.setTerminalLayout(projectId, storedLayout())
        val tabs = listOf(tab("Local"), tab("build"), tab("plain"), tab("extra"))
        val panes = FakePanes(*tabs.toTypedArray())
        restartedWith(panes, *tabs.toTypedArray())

        // The IDE restores the tabs one by one into one pane, and every event reaches the keeper.
        panes.userSelects(tabs[0])
        panes.userOpens(tab("late"))
        fire()
        assertEquals("the stored layout is untouched by the flat window", storedLayout(), expansion.terminalLayout(projectId))

        listTabsAndSettle()
        fire()
        assertEquals(
            "what the layout built is the stored layout",
            storedLayout().first,
            (expansion.terminalLayout(projectId) as SavedSplit).first,
        )
        panes.userDrags(tabs[0], tabs[1], 0.7f)
        assertEquals("the change is stored after the delay", 0.4f, (expansion.terminalLayout(projectId) as SavedSplit).proportion)
        fire()
        assertEquals(0.7f, (expansion.terminalLayout(projectId) as SavedSplit).proportion)
    }

    fun testNothingIsStoredAfterTheProjectStartsToCloseAndTheMarkOfTheRunIsCleared() {
        val tabs = listOf(tab("Local"), tab("build"), tab("plain"))
        val panes = FakePanes(*tabs.toTypedArray())
        restartedWith(panes, *tabs.toTypedArray())
        listTabsAndSettle()
        panes.userSplits(tabs[2], vertical = true)
        assertEquals(1, timerTasks.size)

        model.projectClosing(project)
        // The split that waited for its delay is stored when the closing starts; what happens to the panes after that is not.
        val stored = expansion.terminalLayout(projectId)
        assertNotNull(stored)
        fire()
        panes.userDrags(tabs[0], tabs[2], 0.9f)
        panes.flatten()
        fire()

        assertEquals(stored, expansion.terminalLayout(projectId))
        assertFalse(runMarked)
    }

    fun testAnIdeThatWasClosedBeforeTheToolWindowWasShownKeepsTheStoredLayoutOfTheProject() {
        expansion.setTerminalLayout(projectId, storedLayout())
        val panes = FakePanes()
        restartedWith(panes)

        // The tool window was never shown: no tabs, no listing. Whatever the IDE does with it, and the closing of the project, stores nothing.
        panes.flatten()
        fire()
        model.projectClosing(project)
        fire()

        assertEquals(storedLayout(), expansion.terminalLayout(projectId))
    }

    // An update of the plugin ends the service of an open project and starts another one: nothing of the first may stay in the IDE, and the second
    // must not arrange the panes again.
    fun testAServiceThatEndsLeavesNoListenerOnThePanesAndNoTimerAndTheNextOneDoesNotArrangeAgain() {
        expansion.setTerminalLayout(projectId, storedLayout())
        val tabs = listOf(tab("Local"), tab("build"), tab("plain"), tab("extra"))
        val panes = FakePanes(*tabs.toTypedArray())
        val first = Disposer.newDisposable(testRootDisposable, "first service")
        restartedWith(panes, *tabs.toTypedArray(), parent = first)
        listTabsAndSettle()
        panes.userDrags(tabs[0], tabs[1], 0.6f)
        assertEquals(1, timerTasks.size)
        assertEquals(1, panes.openListeners)

        Disposer.dispose(first)

        assertEquals(0, panes.openListeners)
        assertEquals(0, timerTasks.size)
        assertTrue("the mark of the run stays for the next version of the plugin", runMarked)
        assertEquals(
            "the change that was not stored yet is not stored by an ended service",
            0.4f,
            (expansion.terminalLayout(projectId) as SavedSplit).proportion,
        )
        panes.flatten()
        panes.calls.clear()
        val second = Disposer.newDisposable(testRootDisposable, "second service")
        source.panes = panes
        TestTerminalService.install(project, second).start()
        listTabsAndSettle()
        assertEquals(emptyList<String>(), panes.calls)
        assertTrue(panes.read() is PaneTabs)
    }

    // The plugin is installed or updated while the Terminal tool window is shown, and the user splits it: nothing was stored, and nothing of the tool
    // window was restored by the IDE for the plugin to see.
    fun testASplitThatIsMadeAfterThePluginStartedOnAShownToolWindowIsStored() {
        val tabs = listOf(tab("Local"), tab("build"), tab("plain"))
        val panes = FakePanes(*tabs.toTypedArray())
        restartedWith(panes, *tabs.toTypedArray())
        listTabsAndSettle()
        assertNull(expansion.terminalLayout(projectId))

        panes.userSplits(tabs[2], vertical = false)
        fire()

        assertEquals(listOf(place("plain")), ((expansion.terminalLayout(projectId) as SavedSplit).second as SavedPane).tabs)
    }

    // The same for a tool window that the plugin never saw shown: the tabs are never listed, and the split of the user is the layout.
    fun testASplitThatIsMadeBeforeTheTabsAreListedIsStoredAndNotArrangedOverByTheListing() {
        expansion.setTerminalLayout(projectId, storedLayout())
        val tabs = listOf(tab("Local"), tab("build"), tab("plain"), tab("extra"))
        val panes = FakePanes(*tabs.toTypedArray())
        restartedWith(panes, *tabs.toTypedArray())

        panes.userSplits(tabs[1], vertical = true)
        fire()
        val stored = expansion.terminalLayout(projectId) as SavedSplit
        assertTrue(stored.vertical)
        listTabsAndSettle()

        assertEquals(stored, expansion.terminalLayout(projectId))
        assertEquals(emptyList<String>(), panes.calls)
    }

    // An update of the plugin while the IDE runs: the service of the old version is frozen as a project that closes is, and the new version starts its own
    // service on the same tool window. The new keeper is not off, and it stores what the user does.
    fun testAKeeperThatStartsAfterAnOldOneWasFrozenIsNotOffAndStoresTheSplitOfTheUser() {
        val tabs = listOf(tab("Local"), tab("build"), tab("plain"))
        val panes = FakePanes(*tabs.toTypedArray())
        val old = restartedWith(panes, *tabs.toTypedArray())
        listTabsAndSettle()
        old.layoutProjectClosing()
        runMarked = false

        val next = Disposer.newDisposable(testRootDisposable, "new version")
        val service = TestTerminalService.install(project, next)
        service.start()
        source.listTabs()
        waitFor("the keeper of the new version to settle") { service.layoutSettled }
        panes.userSplits(tabs[2], vertical = false)
        fire()

        assertEquals(listOf(place("plain")), ((expansion.terminalLayout(projectId) as SavedSplit).second as SavedPane).tabs)
    }
}
