package tools.automatis.aiagentdashboard.model

import com.intellij.ide.plugins.IdeaPluginDescriptorImpl
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.components.service
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectCloseListener
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.startup.StartupActivity
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.notification.RowFlashes
import tools.automatis.aiagentdashboard.terminal.AiAgentDashboardTerminalService
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import tools.automatis.aiagentdashboard.window.ProjectSwitchWatcher
import tools.automatis.aiagentdashboard.window.ProjectSwitches
import tools.automatis.aiagentdashboard.window.TestProjectWindows
import javax.swing.JLabel

class AiAgentDashboardModelTest : BasePlatformTestCase() {
    private lateinit var terminalService: AiAgentDashboardTerminalService

    // The service that a model starts publishes into the application's model, which is the only model in the IDE.
    private val applicationModel get() = service<AiAgentDashboardModel>()

    private fun terminalsInApplicationModel() =
        applicationModel.projects.value
            .single { it.id == AiAgentDashboardModel.idOf(project) }
            .terminals
            .map { it.title }

    private fun registerTerminalToolWindowWithRestoredTab(title: String): ToolWindow {
        val manager = ToolWindowManager.getInstance(project)

        @Suppress("DEPRECATION")
        val toolWindow = manager.registerToolWindow("Terminal") {}

        @Suppress("DEPRECATION")
        Disposer.register(testRootDisposable) { manager.unregisterToolWindow("Terminal") }
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), title, false))
        return toolWindow
    }

    override fun setUp() {
        super.setUp()
        // The registered terminal service is replaced first: a model that lists the project starts the service.
        terminalService = TestTerminalService.install(project, testRootDisposable)
    }

    // A new model instance is used where the creation matters: the application service is created once, possibly
    // before the light test project of this class exists, and the scan of a new instance lists the open projects
    // without depending on the project activity or on its timing.
    fun testInitialScanListsTheOpenProject() {
        val model = newTestModel(testRootDisposable)

        assertTrue(model.projects.value.contains(AiAgentDashboardModel.entryOf(project)))
    }

    fun testProjectClosedRemovesTheEntryAndProjectOpenedRestoresIt() {
        val model = newTestModel(testRootDisposable)
        val entry = AiAgentDashboardModel.entryOf(project)

        model.projectClosed(project)
        assertFalse(model.projects.value.contains(entry))

        model.projectOpened(project)
        assertTrue(model.projects.value.contains(entry))
    }

    fun testDefaultProjectIsNotListed() {
        val model = newTestModel(testRootDisposable)
        val before = model.projects.value

        model.projectOpened(ProjectManager.getInstance().defaultProject)

        assertEquals(before, model.projects.value)
    }

    fun testClosedProjectPassedToProjectOpenedIsNotListed() {
        val model = newTestModel(testRootDisposable)
        model.projectClosed(project)

        model.projectOpened(ProjectView(project, open = false))

        assertFalse(model.projects.value.contains(AiAgentDashboardModel.entryOf(project)))
    }

    fun testDisposedProjectPassedToProjectOpenedIsNotListed() {
        val model = newTestModel(testRootDisposable)
        model.projectClosed(project)

        // Open but disposed: the platform can still report a project open for a moment while it is being disposed.
        model.projectOpened(ProjectView(project, open = true, disposed = true))

        assertFalse(model.projects.value.contains(AiAgentDashboardModel.entryOf(project)))
    }

    // The losing order of the race: the close step has run, so the platform already reports the project not open
    // (it removes the project from the open projects before it fires projectClosed), and then the open step runs.
    fun testProjectOpenedAfterProjectClosedDoesNotRelistTheProject() {
        val model = newTestModel(testRootDisposable)
        val entry = AiAgentDashboardModel.entryOf(project)
        val view = ProjectView(project, open = true)
        model.projectOpened(view)
        assertTrue(model.projects.value.contains(entry))

        view.open = false
        model.projectClosed(view)
        model.projectOpened(view)

        assertFalse(model.projects.value.contains(entry))
    }

    // The other order: the open step runs first and the close step removes its entry.
    fun testProjectClosedAfterProjectOpenedRemovesTheEntry() {
        val model = newTestModel(testRootDisposable)
        val entry = AiAgentDashboardModel.entryOf(project)
        model.projectClosed(project)
        val view = ProjectView(project, open = true)

        model.projectOpened(view)
        assertTrue(model.projects.value.contains(entry))
        view.open = false
        model.projectClosed(view)

        assertFalse(model.projects.value.contains(entry))
    }

    // The scan is the path that does not depend on the project activity or on its timing, so it must start the
    // terminals of the project too. Listing the project first starts the service that setUp installed; that service
    // is replaced by a fresh one and the published terminals are reset, so only the scan can start the new service.
    fun testInitialScanStartsTheTerminalTrackingOfAnOpenProject() {
        registerTerminalToolWindowWithRestoredTab("Restored")
        applicationModel.projectOpened(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        Disposer.dispose(terminalService)
        TestTerminalService.install(project, testRootDisposable)
        Disposer.register(testRootDisposable) { applicationModel.setTerminals(project, emptyList()) }
        applicationModel.setTerminals(project, emptyList())
        assertEquals(emptyList<String>(), terminalsInApplicationModel())

        newTestModel(testRootDisposable)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(listOf("Restored"), terminalsInApplicationModel())
    }

    fun testAProjectThatClosesStopsItsTrackingAndNothingIsPublishedAfterwards() {
        val toolWindow = registerTerminalToolWindowWithRestoredTab("Restored")
        val model = newTestModel(testRootDisposable)
        applicationModel.projectOpened(project)
        model.projectOpened(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals(listOf("Restored"), terminalsInApplicationModel())

        // The platform removes the project from the model and then disposes its services.
        applicationModel.projectClosed(project)
        Disposer.dispose(terminalService)
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Late", false))
        assertFalse(applicationModel.projects.value.any { it.id == AiAgentDashboardModel.idOf(project) })

        // A late listing of the project, as a scan that raced with the close would do, does not revive the tracking.
        applicationModel.projectOpened(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        Disposer.register(testRootDisposable) { applicationModel.setTerminals(project, emptyList()) }
        assertEquals(emptyList<String>(), terminalsInApplicationModel())
    }

    fun testTheMinimizedFlagFollowsMinimizeAndRestore() {
        val windows = TestProjectWindows()
        val model = newTestModel(testRootDisposable, windows)
        assertFalse(listedEntry(model).minimized)

        windows.minimize(project)
        assertTrue(listedEntry(model).minimized)

        windows.restore(project)
        assertFalse(listedEntry(model).minimized)
    }

    fun testEachChangeOfTheMinimizedFlagEmitsOneSnapshotAndAnUnchangedValueNone() {
        val windows = TestProjectWindows()
        val model = newTestModel(testRootDisposable, windows)
        val snapshots = mutableListOf<List<ProjectEntry>>()
        // An unconfined collector sees every value that is set, in the order in which it is set.
        val scope = CoroutineScope(Dispatchers.Unconfined)
        Disposer.register(testRootDisposable) { scope.cancel() }
        scope.launch { model.projects.collect { snapshots.add(it) } }
        snapshots.clear()

        windows.minimize(project)
        assertEquals(1, snapshots.size)
        windows.reportChange()
        windows.minimize(project)
        assertEquals(1, snapshots.size)
        windows.restore(project)
        assertEquals(2, snapshots.size)
        windows.reportChange()
        assertEquals(2, snapshots.size)
    }

    fun testAProjectThatOpensWhileItsWindowIsMinimizedIsListedWithTheFlag() {
        val windows = TestProjectWindows()
        windows.minimize(project)
        val model = newTestModel(testRootDisposable, windows)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertTrue(listedEntry(model).minimized)

        windows.restore(project)
        model.projectClosed(project)
        windows.minimize(project)
        model.projectOpened(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertTrue(listedEntry(model).minimized)
    }

    fun testAProjectThatIsListedAgainKeepsItsMinimizedFlagWithoutAnInterimFalse() {
        val windows = TestProjectWindows()
        val model = newTestModel(testRootDisposable, windows)
        windows.minimize(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        val flags = mutableListOf<Boolean>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        Disposer.register(testRootDisposable) { scope.cancel() }
        scope.launch { model.projects.collect { flags.add(listedEntry(model).minimized) } }
        flags.clear()

        model.projectOpened(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertTrue(listedEntry(model).minimized)
        assertFalse(flags.contains(false))
    }

    fun testAClosedProjectIsNotTouchedByAChangeOfAWindow() {
        val windows = TestProjectWindows()
        val model = newTestModel(testRootDisposable, windows)
        model.projectClosed(project)

        windows.minimize(project)

        assertFalse(model.projects.value.any { it.id == AiAgentDashboardModel.idOf(project) })
    }

    private fun hideInPersistentState(id: String) {
        val hiddenProjects = service<AiAgentDashboardHiddenProjects>()
        hiddenProjects.setHidden(id, true)
        Disposer.register(testRootDisposable) { hiddenProjects.setHidden(id, false) }
    }

    private fun listedEntry(model: AiAgentDashboardModel): ProjectEntry = listedEntryOf(model.projects.value)

    private fun listedEntryOf(projects: List<ProjectEntry>): ProjectEntry {
        val id = AiAgentDashboardModel.idOf(project)
        return projects.single { it.id == id }
    }

    fun testAProjectWithAStoredHiddenFlagIsListedHidden() {
        hideInPersistentState(AiAgentDashboardModel.idOf(project))

        val model = newTestModel(testRootDisposable)

        assertTrue(listedEntry(model).hidden)
    }

    fun testAProjectThatOpensAgainIsHiddenWhenItsIdIsStored() {
        val model = newTestModel(testRootDisposable)
        model.projectClosed(project)
        hideInPersistentState(AiAgentDashboardModel.idOf(project))

        model.projectOpened(project)

        assertTrue(listedEntry(model).hidden)
    }

    fun testAProjectWithoutAStoredFlagIsListedVisible() {
        assertFalse(listedEntry(newTestModel(testRootDisposable)).hidden)
    }

    fun testSetHiddenChangesThePublishedEntryAndThePersistentState() {
        val model = newTestModel(testRootDisposable)
        val id = AiAgentDashboardModel.idOf(project)
        val hiddenProjects = service<AiAgentDashboardHiddenProjects>()
        Disposer.register(testRootDisposable) { hiddenProjects.setHidden(id, false) }

        model.setHidden(id, true)
        assertTrue(listedEntry(model).hidden)
        assertTrue(hiddenProjects.isHidden(id))

        model.setHidden(id, false)
        assertFalse(listedEntry(model).hidden)
        assertFalse(hiddenProjects.isHidden(id))
    }

    fun testSetHiddenStoresTheIdOfAProjectThatIsNotOpen() {
        val model = newTestModel(testRootDisposable)
        val hiddenProjects = service<AiAgentDashboardHiddenProjects>()
        Disposer.register(testRootDisposable) { hiddenProjects.setHidden("/closed", false) }

        model.setHidden("/closed", true)

        assertTrue(hiddenProjects.isHidden("/closed"))
        assertFalse(model.projects.value.any { it.id == "/closed" })
    }

    fun testAHiddenProjectKeepsItsTerminals() {
        val model = newTestModel(testRootDisposable)
        val terminals = listOf(TerminalEntry("t1", "Local", TerminalState.RUNNING))
        val id = AiAgentDashboardModel.idOf(project)
        Disposer.register(testRootDisposable) { service<AiAgentDashboardHiddenProjects>().setHidden(id, false) }

        model.setTerminals(project, terminals)
        model.setHidden(id, true)
        model.setTerminals(project, terminals + TerminalEntry("t2", "Local (2)", TerminalState.EXITED))

        val entry = listedEntry(model)
        assertTrue(entry.hidden)
        assertEquals(listOf("Local", "Local (2)"), entry.terminals.map { it.title })
    }

    fun testTheHarnessOfATerminalIsListedWithItAndGoesWhenItIsPublishedWithout() {
        val model = newTestModel(testRootDisposable)
        val harness = Harness("claude-code", "Claude Code")
        Disposer.register(testRootDisposable) { model.setTerminals(project, emptyList()) }

        model.setTerminals(project, listOf(TerminalEntry("t1", "Local", TerminalState.RUNNING, harness)))
        assertEquals(listOf(harness), listedEntry(model).terminals.map { it.harness })

        model.setTerminals(project, listOf(TerminalEntry("t1", "Local", TerminalState.RUNNING)))
        assertEquals(listOf(null), listedEntry(model).terminals.map { it.harness })
    }

    fun testTheStateOfTheAgentIsPublishedWithTheTerminalAndEachChangeEmitsOneSnapshot() {
        val model = newTestModel(testRootDisposable)
        val harness = Harness("codex", "Codex")
        Disposer.register(testRootDisposable) { model.setTerminals(project, emptyList()) }

        fun terminal(state: AgentState) = TerminalEntry("t1", "Local", TerminalState.RUNNING, harness, state)
        val snapshots = mutableListOf<List<TerminalEntry>>()
        val collecting = CoroutineScope(Dispatchers.Unconfined)
        Disposer.register(testRootDisposable) { collecting.cancel() }
        collecting.launch { model.projects.collect { snapshots += listedEntryOf(it).terminals } }

        model.setTerminals(project, listOf(terminal(AgentState.IDLE)))
        val first = snapshots.size
        model.setTerminals(project, listOf(terminal(AgentState.IDLE)))
        assertEquals("the same state is no change", first, snapshots.size)

        model.setTerminals(project, listOf(terminal(AgentState.WORKING)))
        assertEquals(first + 1, snapshots.size)
        assertEquals(listOf(AgentState.WORKING), listedEntry(model).terminals.map { it.agentState })

        model.setTerminals(project, listOf(terminal(AgentState.YOUR_TURN)))
        assertEquals(first + 2, snapshots.size)
        assertEquals(listOf(AgentState.YOUR_TURN), listedEntry(model).terminals.map { it.agentState })
    }

    fun testNoProjectIsCollapsedAtStart() {
        val model = newTestModel(testRootDisposable)

        assertEquals(emptySet<String>(), model.collapsedProjects.value)
    }

    fun testSetProjectCollapsedAddsAndRemovesTheIdAndKeepsTheOthers() {
        val model = newTestModel(testRootDisposable)

        model.setProjectCollapsed("/a", true)
        model.setProjectCollapsed("/b", true)
        assertEquals(setOf("/a", "/b"), model.collapsedProjects.value)

        model.setProjectCollapsed("/a", false)
        assertEquals(setOf("/b"), model.collapsedProjects.value)
    }

    fun testASetterWithTheCurrentValueEmitsNothing() {
        val model = newTestModel(testRootDisposable)
        val collapsed = mutableListOf<Set<String>>()
        // An unconfined collector sees every value that is set, in the order in which it is set.
        val scope = CoroutineScope(Dispatchers.Unconfined)
        Disposer.register(testRootDisposable) { scope.cancel() }
        scope.launch { model.collapsedProjects.collect { collapsed.add(it) } }

        model.setProjectCollapsed("/a", false)
        model.setProjectCollapsed("/a", true)
        model.setProjectCollapsed("/a", true)

        assertEquals(listOf(emptySet(), setOf("/a")), collapsed)
    }

    fun testAProjectThatClosesStaysInTheCollapsedSetAndIsCollapsedWhenItOpensAgain() {
        val model = newTestModel(testRootDisposable)
        val id = AiAgentDashboardModel.idOf(project)
        model.setProjectCollapsed(id, true)
        model.setProjectCollapsed("/other", true)

        model.projectClosed(project)
        assertEquals(setOf(id, "/other"), model.collapsedProjects.value)

        model.projectOpened(project)
        assertEquals(setOf(id, "/other"), model.collapsedProjects.value)
    }

    private fun loadExpansionState(
        collapsed: List<String>,
        queueOnRight: Boolean = false,
    ) {
        service<AiAgentDashboardExpansionState>().loadState(
            AiAgentDashboardExpansionState.State(
                queueOnRight = queueOnRight,
                collapsed = collapsed.map { AiAgentDashboardExpansionState.CollapsedProject(it) },
            ),
        )
    }

    fun testAModelStartsWithTheStoredExpansionState() {
        loadExpansionState(listOf("/a", "/b"), queueOnRight = true)

        val model = newTestModel(testRootDisposable)

        assertEquals(setOf("/a", "/b"), model.collapsedProjects.value)
        assertEquals(QueueSide.RIGHT, model.queueSide.value)
    }

    fun testTheSettersWriteThroughToTheStoredState() {
        val model = newTestModel(testRootDisposable)
        val expansionState = service<AiAgentDashboardExpansionState>()

        model.setProjectCollapsed("/a", true)
        assertEquals(setOf("/a"), expansionState.collapsedProjects)

        model.setProjectCollapsed("/a", false)
        assertEquals(emptySet<String>(), expansionState.collapsedProjects)
    }

    fun testASetterWithTheCurrentValueDoesNotTouchTheStoredState() {
        loadExpansionState(listOf("/a"), queueOnRight = true)
        val model = newTestModel(testRootDisposable)
        val expansionState = service<AiAgentDashboardExpansionState>()
        val count = expansionState.stateModificationCount

        model.setProjectCollapsed("/a", true)
        model.setProjectCollapsed("/b", false)

        assertEquals(count, expansionState.stateModificationCount)
    }

    fun testAModelThatIsCreatedAfterAnotherOneSeesWhatTheOtherWrote() {
        newTestModel(testRootDisposable).setProjectCollapsed("/a", true)

        assertEquals(setOf("/a"), newTestModel(testRootDisposable).collapsedProjects.value)
    }

    fun testHidingAndShowingAProjectKeepsItsCollapsedId() {
        val model = newTestModel(testRootDisposable)
        val id = AiAgentDashboardModel.idOf(project)
        Disposer.register(testRootDisposable) { service<AiAgentDashboardHiddenProjects>().setHidden(id, false) }
        model.setProjectCollapsed(id, true)

        model.setHidden(id, true)
        model.setHidden(id, false)

        assertEquals(setOf(id), model.collapsedProjects.value)
    }

    // The service that a model starts publishes into the application's model, so the focus is asked of that model.
    // Two tabs: the tool window selects the first one when it gets its contents, so selecting the second proves the call.
    private fun listedProjectWithTwoRestoredTabs(): Pair<ToolWindow, TerminalEntry> {
        val toolWindow = registerTerminalToolWindowWithRestoredTab("First")
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Second", false))
        applicationModel.projectOpened(project)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        Disposer.register(testRootDisposable) { applicationModel.setTerminals(project, emptyList()) }
        val second =
            applicationModel.projects.value
                .single { it.id == AiAgentDashboardModel.idOf(project) }
                .terminals
                .single { it.title == "Second" }
        assertEquals("First", toolWindow.contentManager.selectedContent?.displayName)
        return toolWindow to second
    }

    fun testFocusTerminalFocusesTheTerminalOfTheProject() {
        val (toolWindow, second) = listedProjectWithTwoRestoredTabs()

        applicationModel.focusTerminal(AiAgentDashboardModel.idOf(project), second.id)
        // The selection is made by the event queue, in a later turn, see PlatformCall.
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals("Second", toolWindow.contentManager.selectedContent?.displayName)
    }

    // The window is raised before the tab is selected: the tab that is selected when the window is raised is still the first.
    fun testFocusTerminalRaisesTheWindowOfTheProjectAndThenSelectsTheTab() {
        val (toolWindow, second) = listedProjectWithTwoRestoredTabs()
        val steps = mutableListOf<String>()
        replaceRaiseWindow { raised ->
            steps += "raise ${AiAgentDashboardModel.idOf(raised)} with ${toolWindow.contentManager.selectedContent?.displayName}"
        }

        applicationModel.focusTerminal(AiAgentDashboardModel.idOf(project), second.id)
        // The selection is made by the event queue, in a later turn, see PlatformCall.
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        steps += "selected ${toolWindow.contentManager.selectedContent?.displayName}"

        assertEquals(listOf("raise ${AiAgentDashboardModel.idOf(project)} with First", "selected Second"), steps)
    }

    // The click on a row of another project: the window change that the raise causes flashes the terminal of the click, though the focus is
    // in another terminal of that window first.
    fun testFocusTerminalTellsTheFlashesWhichTerminalTheSwitchIsFor() {
        val (_, second) = listedProjectWithTwoRestoredTabs()
        val id = AiAgentDashboardModel.idOf(project)
        val first = tools.automatis.aiagentdashboard.TerminalTarget(id, "in the window first")
        val asked = tools.automatis.aiagentdashboard.TerminalTarget(id, second.id)
        val flashes = applicationModel.frameFlashes
        Disposer.register(testRootDisposable) { flashes.clear(id) }
        replaceRaiseWindow { }

        applicationModel.focusTerminal(id, second.id)
        flashes.switchedTo(id)
        flashes.update(id, listOf(first))
        flashes.update(id, listOf(asked))
        Thread.sleep(30)

        assertEquals(setOf(asked), flashes.levels().keys)
    }

    // The switch asks for the frame itself: the user's own request to go there is a request for the blue frame before the window is raised, also inside the
    // window that is active; any other way in only tells the click, which flashes nothing without a window change.
    fun testFocusTerminalWithTheFlashOfTheFrameAsksForItBeforeTheWindowIsRaisedAndWithoutItDoesNot() {
        val (_, second) = listedProjectWithTwoRestoredTabs()
        val id = AiAgentDashboardModel.idOf(project)
        val flashes = applicationModel.frameFlashes
        Disposer.register(testRootDisposable) { flashes.clear(id) }
        val askedWhenRaised = mutableListOf<Boolean>()
        replaceRaiseWindow { askedWhenRaised += flashes.isActive(id) }

        applicationModel.focusTerminal(id, second.id)
        assertEquals("a way in that is not a request asks for nothing", listOf(false), askedWhenRaised)
        assertFalse(flashes.isActive(id))

        applicationModel.focusTerminal(id, second.id, flashFrame = true)
        assertEquals("the request is made before the raise", listOf(false, true), askedWhenRaised)
        assertTrue(flashes.isActive(id))
    }

    fun testFocusTerminalWithTheFlashOfTheFrameAsksForNothingForATerminalThatTheProjectDoesNotHave() {
        listedProjectWithTwoRestoredTabs()
        val id = AiAgentDashboardModel.idOf(project)
        val flashes = applicationModel.frameFlashes
        Disposer.register(testRootDisposable) { flashes.clear(id) }
        replaceRaiseWindow { }

        applicationModel.focusTerminal(id, "gone", flashFrame = true)
        applicationModel.focusTerminal("/no/such/project", "any", flashFrame = true)

        assertFalse(flashes.isActive(id))
    }

    // The published list can still show a terminal that the tracker has dropped: the close has not reached the list yet.
    fun testFocusTerminalNeitherRaisesTheWindowNorSelectsAnythingForATerminalThatTheTrackerNoLongerHas() {
        val (toolWindow, _) = listedProjectWithTwoRestoredTabs()
        applicationModel.setTerminals(project, listOf(TerminalEntry("gone", "Gone", TerminalState.RUNNING)))
        val raised = mutableListOf<Project>()
        replaceRaiseWindow { raised += it }

        applicationModel.focusTerminal(AiAgentDashboardModel.idOf(project), "gone")

        assertEquals(emptyList<Project>(), raised)
        assertEquals("First", toolWindow.contentManager.selectedContent?.displayName)
    }

    private fun replaceRaiseWindow(raise: (Project) -> Unit) {
        val original = applicationModel.raiseWindow
        applicationModel.raiseWindow = raise
        Disposer.register(testRootDisposable) { applicationModel.raiseWindow = original }
    }

    fun testFocusProjectRaisesTheWindowOfTheListedProjectAndFocusesNoTerminal() {
        val (toolWindow, _) = listedProjectWithTwoRestoredTabs()
        val raised = mutableListOf<Project>()
        replaceRaiseWindow { raised += it }

        applicationModel.focusProject(AiAgentDashboardModel.idOf(project))

        assertEquals(listOf(project), raised)
        assertEquals("First", toolWindow.contentManager.selectedContent?.displayName)
    }

    // ---- the visit of a hidden project: it stays hidden, and the panels list it while the user is in it

    private fun hideTheTestProject(): String {
        val id = AiAgentDashboardModel.idOf(project)
        Disposer.register(testRootDisposable) {
            applicationModel.setHidden(id, false)
            applicationModel.projectWindowActivated("/nowhere")
        }
        applicationModel.setHidden(id, true)
        return id
    }

    // A switch that the plugin makes on the request of the user raises the window, and the activation of the window would play every flash that waits for the return of the
    // user: they are consumed first, whichever way the user asked (a row, the header of the Queue, a notification).
    fun testASwitchToATerminalConsumesTheFlashesThatWaitForTheReturnOfTheUserExceptTheOneOfThatTerminal() {
        val (_, second) = listedProjectWithTwoRestoredTabs()
        val id = AiAgentDashboardModel.idOf(project)
        val first =
            applicationModel.projects.value
                .single { it.id == id }
                .terminals
                .single { it.title == "First" }
        replaceRaiseWindow { }
        val savedFlashes = applicationModel.flashes
        Disposer.register(testRootDisposable) { applicationModel.flashes = savedFlashes }
        // A flash that waits for the return of the user is kept while the IDE is not the active application.
        var active = false
        val flashes = RowFlashes({ System.nanoTime() / 1_000_000 }, { active })
        applicationModel.flashes = flashes
        flashes.call(TerminalTarget(id, first.id), AgentState.YOUR_TURN)
        flashes.call(TerminalTarget(id, second.id), AgentState.FINISHED)
        flashes.call(TerminalTarget("/another/window", "x"), AgentState.FAILED)
        assertEquals("nothing plays yet: the flashes wait", emptyList<Any>(), flashes.levels())

        applicationModel.focusTerminal(id, second.id, flashFrame = true)
        active = true
        flashes.ideActivated()

        assertEquals(
            "only the terminal of the user",
            listOf(TerminalTarget(id, second.id)),
            flashes
                .levels()
                .filter {
                    !it.locating
                }.map { it.target },
        )
    }

    fun testVisitingAHiddenProjectRaisesItsWindowFocusesItsFirstTerminalAndListsItWhileItStaysHidden() {
        val (toolWindow, _) = listedProjectWithTwoRestoredTabs()
        val id = hideTheTestProject()
        val raised = mutableListOf<Project>()
        replaceRaiseWindow { raised += it }
        val hiddenIds = service<AiAgentDashboardHiddenProjects>().hiddenIds

        applicationModel.visitHiddenProject(id)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(listOf(project), raised)
        assertEquals("First", toolWindow.contentManager.selectedContent?.displayName)
        assertEquals(id, applicationModel.temporarilyShown.value)
        assertTrue(
            "it stays hidden, and in the list of the projects",
            applicationModel.projects.value
                .single { it.id == id }
                .hidden,
        )
        assertEquals("nothing is stored", hiddenIds, service<AiAgentDashboardHiddenProjects>().hiddenIds)
    }

    // The visit goes to the terminal that waits for the user the longest, the rule of the click on a project row, and to the first one while nobody waits.
    fun testVisitingAHiddenProjectGoesToTheTerminalThatWaitedLongestAndToTheFirstWhenNobodyWaits() {
        val (toolWindow, second) = listedProjectWithTwoRestoredTabs()
        val id = hideTheTestProject()
        replaceRaiseWindow { }
        val first =
            applicationModel.projects.value
                .single { it.id == id }
                .terminals
                .single { it.title == "First" }
        applicationModel.setTerminals(
            project,
            listOf(
                first.copy(agentState = AgentState.YOUR_TURN, waitingSince = 500),
                second.copy(agentState = AgentState.FINISHED, waitingSince = 100),
            ),
        )

        applicationModel.visitHiddenProject(id)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals("the one that waited longest", "Second", toolWindow.contentManager.selectedContent?.displayName)

        applicationModel.projectWindowActivated("/another/project")
        toolWindow.contentManager.setSelectedContent(toolWindow.contentManager.getContent(1)!!)
        applicationModel.setTerminals(project, listOf(first.copy(agentState = AgentState.NONE), second.copy(agentState = AgentState.NONE)))
        applicationModel.visitHiddenProject(id)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals("nobody waits: the first terminal", "First", toolWindow.contentManager.selectedContent?.displayName)
    }

    fun testVisitingAHiddenProjectWithoutTerminalsOnlyBringsItsWindowToTheFront() {
        applicationModel.projectOpened(project)
        applicationModel.setTerminals(project, emptyList())
        val id = hideTheTestProject()
        val raised = mutableListOf<Project>()
        replaceRaiseWindow { raised += it }

        applicationModel.visitHiddenProject(id)

        assertEquals(listOf(project), raised)
        assertEquals(id, applicationModel.temporarilyShown.value)
    }

    fun testVisitingAProjectThatIsNotListedDoesNothing() {
        val raised = mutableListOf<Project>()
        replaceRaiseWindow { raised += it }

        applicationModel.visitHiddenProject("/no/such/project")

        assertEquals(emptyList<Project>(), raised)
        assertNull(applicationModel.temporarilyShown.value)
    }

    fun testTheVisitEndsWhenTheWindowOfAnotherProjectBecomesActiveButNotForTheWindowOfTheProjectItselfOrAnotherApplication() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        replaceRaiseWindow { }
        applicationModel.visitHiddenProject(id)

        // The window of the visited project becomes active, which the visit itself causes: the visit stays. Another application is no event at all.
        applicationModel.projectWindowActivated(id)
        assertEquals(id, applicationModel.temporarilyShown.value)

        applicationModel.projectWindowActivated("/another/project")
        assertNull(applicationModel.temporarilyShown.value)
    }

    // The user comes to the window of a hidden project by himself (the window switcher of the OS, a click on the window): it is a visit as much as the one from the menu.
    fun testTheWindowOfAHiddenProjectThatBecomesActiveStartsTheVisitAndTheWindowOfAnotherProjectEndsIt() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        assertNull(applicationModel.temporarilyShown.value)

        applicationModel.projectWindowActivated(id)
        assertEquals(id, applicationModel.temporarilyShown.value)
        assertTrue(
            "it stays hidden, and in the list of the projects",
            applicationModel.projects.value
                .single { it.id == id }
                .hidden,
        )

        applicationModel.projectWindowActivated("/another/project")
        assertNull(applicationModel.temporarilyShown.value)
    }

    fun testTheSwitchOfTheWindowsFromAnotherProjectToAHiddenProjectStartsTheVisit() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        val switches = ProjectSwitches(first = "/another/project", onSwitch = applicationModel::projectWindowActivated)

        switches.windowActivated(id)
        assertEquals(id, applicationModel.temporarilyShown.value)
        switches.windowActivated(null)
        assertEquals("another application changes nothing", id, applicationModel.temporarilyShown.value)
        switches.windowActivated("/another/project")
        assertNull(applicationModel.temporarilyShown.value)
        switches.windowActivated(id)
        assertEquals("and again", id, applicationModel.temporarilyShown.value)
    }

    fun testTheWindowOfAProjectThatIsNotHiddenOrNotListedStartsNoVisit() {
        applicationModel.projectOpened(project)
        val id = AiAgentDashboardModel.idOf(project)
        assertFalse(
            applicationModel.projects.value
                .single { it.id == id }
                .hidden,
        )

        applicationModel.projectWindowActivated(id)
        assertNull("a project that is shown for good is no visit", applicationModel.temporarilyShown.value)

        applicationModel.projectWindowActivated("/no/such/project")
        assertNull("a project that is not listed is no visit", applicationModel.temporarilyShown.value)
    }

    fun testTheVisitThatStartedWithTheWindowEndsWhenTheProjectIsShownForGood() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        applicationModel.projectWindowActivated(id)

        applicationModel.setHidden(id, false)

        assertNull(applicationModel.temporarilyShown.value)
    }

    fun testTheVisitEndsThroughTheSwitchesOfTheWindowsAsTheWatcherMakesThem() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        replaceRaiseWindow { }
        val switches = ProjectSwitches(first = "/another/project", onSwitch = applicationModel::projectWindowActivated)
        applicationModel.visitHiddenProject(id)

        switches.windowActivated(id)
        assertEquals(id, applicationModel.temporarilyShown.value)
        switches.windowActivated(null)
        assertEquals("a window without a project changes nothing", id, applicationModel.temporarilyShown.value)
        switches.windowActivated(id)
        assertEquals("the same window again is no switch", id, applicationModel.temporarilyShown.value)
        switches.windowActivated("/another/project")
        assertNull(applicationModel.temporarilyShown.value)
    }

    // A new project is opened while a hidden project is visited. Its window can become active before the platform knows its project, and no other event comes then: the activity of
    // the project that has opened looks at the active window again, and the window of the new project ends the visit.
    fun testTheVisitEndsWhenAProjectIsOpenedWhoseWindowBecameActiveBeforeItHadItsProject() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        replaceRaiseWindow { }
        var active: String? = id
        val watcher =
            ProjectSwitchWatcher(
                { null },
                { active },
                applicationModel::projectWindowActivated,
            ).also { Disposer.register(testRootDisposable, it) }
        applicationModel.visitHiddenProject(id)
        watcher.recheck()
        assertEquals("the window of the visited project is active", id, applicationModel.temporarilyShown.value)

        // The window of the new project is active, and its project is not known yet: nothing is found.
        active = null
        watcher.recheck()
        assertEquals(id, applicationModel.temporarilyShown.value)

        // The project has opened: the active window has its project now.
        active = "/new/project"
        watcher.recheck()
        assertNull(applicationModel.temporarilyShown.value)
    }

    fun testTheVisitEndsWhenTheWindowOfANewProjectIsActiveAtTheFirstLookAndAnEventFindsItsProjectLater() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        replaceRaiseWindow { }
        val switches = ProjectSwitches(first = "/another/project", onSwitch = applicationModel::projectWindowActivated)
        applicationModel.visitHiddenProject(id)
        switches.windowActivated(id)

        // The window of the new project: no project at the activation, the project at the look that follows.
        switches.windowActivated(null)
        assertEquals(id, applicationModel.temporarilyShown.value)
        switches.windowActivated("/new/project")

        assertNull(applicationModel.temporarilyShown.value)
    }

    fun testTheVisitEndsWhenTheUserGoesToAnotherProjectThroughThePanel() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        replaceRaiseWindow { }
        applicationModel.visitHiddenProject(id)

        applicationModel.focusProject(id)
        assertEquals("going to the visited project itself keeps the visit", id, applicationModel.temporarilyShown.value)
        applicationModel.focusProject("/another/project")
        assertNull(applicationModel.temporarilyShown.value)

        applicationModel.visitHiddenProject(id)
        applicationModel.focusTerminal("/another/project", "t1")
        // A terminal of a project that is not open is not found, and the user did not go anywhere.
        assertEquals(id, applicationModel.temporarilyShown.value)
    }

    fun testShowingTheProjectForGoodEndsTheVisitAndHidingAnotherProjectDoesNot() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        replaceRaiseWindow { }
        applicationModel.visitHiddenProject(id)

        applicationModel.setHidden("/another/project", true)
        Disposer.register(testRootDisposable) { applicationModel.setHidden("/another/project", false) }
        assertEquals(id, applicationModel.temporarilyShown.value)

        applicationModel.setHidden(id, false)
        assertNull(applicationModel.temporarilyShown.value)
        assertFalse(
            applicationModel.projects.value
                .single { it.id == id }
                .hidden,
        )
    }

    fun testAHiddenProjectThatClosesIsNoLongerListedAndEndsTheVisit() {
        applicationModel.projectOpened(project)
        val id = hideTheTestProject()
        replaceRaiseWindow { }
        applicationModel.visitHiddenProject(id)
        assertTrue(applicationModel.projects.value.any { it.id == id && it.hidden })

        Disposer.register(testRootDisposable) { applicationModel.projectOpened(project) }
        applicationModel.projectClosed(project)

        assertFalse("only open projects are listed, hidden or not", applicationModel.projects.value.any { it.id == id })
        assertNull(applicationModel.temporarilyShown.value)
        assertTrue("the choice to hide it is kept for the day that it opens again", service<AiAgentDashboardHiddenProjects>().isHidden(id))
    }

    fun testFocusProjectDoesNothingForAnUnknownProjectAndForAProjectThatClosed() {
        listedProjectWithTwoRestoredTabs()
        val raised = mutableListOf<Project>()
        replaceRaiseWindow { raised += it }

        applicationModel.focusProject("/no/such/project")
        // The project is listed again for the tests that follow.
        Disposer.register(testRootDisposable) { applicationModel.projectOpened(project) }
        applicationModel.projectClosed(project)
        applicationModel.focusProject(AiAgentDashboardModel.idOf(project))

        assertEquals(emptyList<Project>(), raised)
    }

    fun testFocusTerminalDoesNothingForAnUnknownProject() {
        val (toolWindow, second) = listedProjectWithTwoRestoredTabs()

        applicationModel.focusTerminal("/no/such/project", second.id)

        assertEquals("First", toolWindow.contentManager.selectedContent?.displayName)
    }

    fun testFocusTerminalDoesNothingForAnUnknownTerminal() {
        val (toolWindow, _) = listedProjectWithTwoRestoredTabs()

        applicationModel.focusTerminal(AiAgentDashboardModel.idOf(project), "unknown")

        assertEquals("First", toolWindow.contentManager.selectedContent?.displayName)
    }

    fun testFocusTerminalDoesNothingForAProjectThatClosed() {
        val (toolWindow, second) = listedProjectWithTwoRestoredTabs()
        // The project is listed again for the tests that follow.
        Disposer.register(testRootDisposable) { applicationModel.projectOpened(project) }
        applicationModel.projectClosed(project)

        applicationModel.focusTerminal(AiAgentDashboardModel.idOf(project), second.id)

        assertEquals("First", toolWindow.contentManager.selectedContent?.displayName)
    }

    fun testEntryOfUsesBasePathAsIdAndLocation() {
        val entry = AiAgentDashboardModel.entryOf(project)

        assertEquals(project.basePath, entry.id)
        assertEquals(AiAgentDashboardModel.idOf(project), entry.id)
        assertEquals(project.basePath, entry.location)
        assertEquals(project.name, entry.name)
    }

    fun testModelIsOneApplicationService() {
        assertSame(service<AiAgentDashboardModel>(), service<AiAgentDashboardModel>())
    }

    // IdeaPluginDescriptorImpl and its extensions and appContainerDescriptor members are platform impl classes
    // (intellij.platform.core.impl), so a platform update may change them. They are used because the extension point
    // cannot be read directly: StartupActivity.POST_STARTUP_ACTIVITY is typed Any and holds startup activities of
    // every plugin, and reading its extension list instantiates the foreign ones, which fails in a headless test.
    fun testTrackingIsRegisteredInDescriptor() {
        val descriptor = PluginManagerCore.getPlugin(PluginId.getId("ai-agent-dashboard"))
        assertNotNull("the plugin descriptor must be loaded", descriptor)
        descriptor as IdeaPluginDescriptorImpl

        val activities = descriptor.extensions[StartupActivity.POST_STARTUP_ACTIVITY.name].orEmpty()
        assertTrue(
            "the project activity must be declared as a postStartupActivity",
            activities.any { it.implementation == AiAgentDashboardProjectActivity::class.java.name },
        )
        val listeners = descriptor.appContainerDescriptor.listeners
        assertTrue(
            "the close listener must be declared as an application listener",
            listeners.any {
                it.topicClassName == ProjectCloseListener::class.java.name &&
                    it.listenerClassName == AiAgentDashboardProjectCloseListener::class.java.name
            },
        )
    }

    fun testFocusModeIsOnUntilTheUserSwitchesItOff() {
        assertTrue(newTestModel(testRootDisposable).focusMode.value)
    }

    fun testAModelStartsWithTheStoredFocusModeAndSettingItPublishesItAndWritesThrough() {
        service<AiAgentDashboardExpansionState>().setFocusMode(false)
        val model = newTestModel(testRootDisposable)
        assertFalse(model.focusMode.value)

        model.setFocusMode(true)
        assertTrue(model.focusMode.value)
        assertTrue(service<AiAgentDashboardExpansionState>().focusMode)
        model.setFocusMode(false)
        assertFalse(service<AiAgentDashboardExpansionState>().focusMode)
    }

    fun testSettingTheCurrentFocusModeDoesNotTouchTheStoredState() {
        val model = newTestModel(testRootDisposable)
        val count = service<AiAgentDashboardExpansionState>().stateModificationCount

        model.setFocusMode(true)

        assertEquals(count, service<AiAgentDashboardExpansionState>().stateModificationCount)
    }

    fun testAModelThatIsCreatedAfterAnotherOneSeesTheFocusModeTheOtherChose() {
        newTestModel(testRootDisposable).setFocusMode(false)

        assertFalse(newTestModel(testRootDisposable).focusMode.value)
    }

    fun testTheOneTimeMessageIsOpenUntilTheUserClosesItAndEveryModelOfTheApplicationSeesItClosed() {
        val model = newTestModel(testRootDisposable)
        assertFalse(model.onboardingDismissed.value)

        model.dismissOnboarding()

        assertTrue(model.onboardingDismissed.value)
        assertTrue(service<AiAgentDashboardExpansionState>().onboardingDismissed)
        assertTrue(newTestModel(testRootDisposable).onboardingDismissed.value)
    }

    fun testClosingTheOneTimeMessageAgainChangesNothing() {
        val model = newTestModel(testRootDisposable)
        model.dismissOnboarding()
        val count = service<AiAgentDashboardExpansionState>().stateModificationCount

        model.dismissOnboarding()

        assertEquals(count, service<AiAgentDashboardExpansionState>().stateModificationCount)
        assertTrue(model.onboardingDismissed.value)
    }
}

/** The real project with a controllable open and disposed state, so a test can set the platform's close sequence. */
private class ProjectView(
    private val delegate: Project,
    @Volatile var open: Boolean,
    private val disposed: Boolean = false,
) : Project by delegate {
    override fun isOpen(): Boolean = open

    override fun isDisposed(): Boolean = disposed
}
