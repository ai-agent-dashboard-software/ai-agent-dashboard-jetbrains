package tools.automatis.aiagentdashboard

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardHiddenProjects
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.model.newTestModel
import javax.swing.SwingUtilities

/** Every project window has its own panel; the panels agree on what is collapsed because the model keeps it. */
internal class AiAgentDashboardSharedExpansionTest : ColumnsTestCase() {
    private val bash = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val claudeTab = TerminalEntry("t2", "claude", TerminalState.RUNNING)
    private val one = ProjectEntry("/work/one", "one", "/work/one", terminals = listOf(bash))
    private val two = ProjectEntry("/work/two", "two", "/work/two", terminals = listOf(claudeTab))
    private val hiddenGamma = ProjectEntry("/work/gamma", "gamma", "/work/gamma", hidden = true)

    fun testCollapsingAProjectInOnePanelCollapsesItInTheOtherAndExpandingExpandsItAgain() {
        val flow = MutableStateFlow(listOf(one, two))
        val first = panelOn(flow)
        val second = panelOn(flow)
        assertEquals(listOf("one", "bash", "two", "claude"), rowsOf(second))

        clickArrow(first, 0)
        assertEquals(listOf("one 1", "two", "claude"), rowsOf(first))
        assertEquals(listOf("one 1", "two", "claude"), rowsOf(second))
        assertEquals(setOf(one.id), model.collapsedProjects.value)

        clickArrow(second, 0)
        assertEquals(listOf("one", "bash", "two", "claude"), rowsOf(first))
        assertEquals(listOf("one", "bash", "two", "claude"), rowsOf(second))
        assertEquals(emptySet<String>(), model.collapsedProjects.value)
    }

    fun testTheHiddenGroupIsCollapsedUntilTheUserExpandsItAndThenItIsExpandedInEveryPanel() {
        val flow = MutableStateFlow(listOf(two, hiddenGamma))
        val first = panelOn(flow)
        val second = panelOn(flow)
        assertEquals(listOf("two", "claude", "Hidden  1"), rowsOf(first))
        assertEquals(listOf("two", "claude", "Hidden  1"), rowsOf(second))
        assertFalse(model.hiddenGroupExpanded.value)

        clickArrow(first, 1)
        assertEquals(listOf("two", "claude", "Hidden  1", "gamma"), rowsOf(first))
        assertEquals(listOf("two", "claude", "Hidden  1", "gamma"), rowsOf(second))
        assertTrue(model.hiddenGroupExpanded.value)

        clickArrow(second, 1)
        assertEquals(listOf("two", "claude", "Hidden  1"), rowsOf(first))
        assertEquals(listOf("two", "claude", "Hidden  1"), rowsOf(second))
        assertFalse(model.hiddenGroupExpanded.value)
    }

    fun testOneUserActionIsOneEmissionOfTheModelAndTheOtherPanelsAddNone() {
        val flow = MutableStateFlow(listOf(one, hiddenGamma))
        val first = panelOn(flow)
        panelOn(flow)
        val collapsed = mutableListOf<Set<String>>()
        val hiddenGroup = mutableListOf<Boolean>()
        // An unconfined collector sees every value that is set, in the order in which it is set.
        val scope = CoroutineScope(Dispatchers.Unconfined)
        Disposer.register(testRootDisposable) { scope.cancel() }
        scope.launch { model.collapsedProjects.collect { collapsed.add(it) } }
        scope.launch { model.hiddenGroupExpanded.collect { hiddenGroup.add(it) } }

        clickArrow(first, 0)
        clickArrow(first, 0)
        clickArrow(first, 1)

        assertEquals(listOf(emptySet(), setOf(one.id), emptySet()), collapsed)
        assertEquals(listOf(false, true), hiddenGroup)
    }

    fun testStateAndProjectsThatChangeTogetherAreAppliedTogether() {
        val flow = MutableStateFlow(listOf(one, two))
        val panel = panelOn(flow)

        model.setProjectCollapsed(one.id, true)
        model.setHiddenGroupExpanded(true)
        // The projects change in the same event dispatch as the state: the panel reorders and applies both.
        flow.value = listOf(two, one, hiddenGamma)
        settle()

        assertEquals(setOf(one.id), model.collapsedProjects.value)
        assertTrue(model.hiddenGroupExpanded.value)
        assertEquals(listOf("two", "claude", "one 1", "Hidden  1", "gamma"), rowsOf(panel))
    }

    fun testAProjectThatIsAddedWhileItsIdIsCollapsedAppearsCollapsed() {
        model.setProjectCollapsed(two.id, true)
        val flow = MutableStateFlow(listOf(one))
        val panel = panelOn(flow)

        flow.value = listOf(one, two)
        settle()

        assertEquals(listOf("one", "bash", "two 1"), rowsOf(panel))
        assertEquals(setOf(two.id), model.collapsedProjects.value)
    }

    fun testAPanelThatIsCreatedLaterShowsTheStateThatTheOtherWindowsAgreed() {
        val flow = MutableStateFlow(listOf(one, two, hiddenGamma))
        val first = panelOn(flow)
        clickArrow(first, 0)
        clickArrow(first, 2)

        val later = panelOn(flow)

        assertEquals(listOf("one 1", "two", "claude", "Hidden  1", "gamma"), rowsOf(later))
    }

    fun testAProjectThatIsHiddenAndShownAgainStaysCollapsed() {
        val flow = MutableStateFlow(listOf(one, two))
        val panel = panelOn(flow)
        clickArrow(panel, 0)

        flow.value = listOf(one.copy(hidden = true), two)
        settle()
        assertEquals(listOf("two", "claude", "Hidden  1"), rowsOf(panel))
        assertEquals(setOf(one.id), model.collapsedProjects.value)

        flow.value = listOf(one, two)
        settle()
        assertEquals(listOf("one 1", "two", "claude"), rowsOf(panel))
    }

    fun testTheHiddenGroupStaysExpandedWhileNoProjectIsHidden() {
        val flow = MutableStateFlow(listOf(one, hiddenGamma))
        val panel = panelOn(flow)
        clickArrow(panel, 1)

        flow.value = listOf(one)
        settle()
        flow.value = listOf(one, hiddenGamma)
        settle()

        assertEquals(listOf("one", "bash", "Hidden  1", "gamma"), rowsOf(panel))
        assertTrue(model.hiddenGroupExpanded.value)
    }

    // An IDE restart closes every project and opens it again, and the user finds the panel as it was.
    fun testACollapsedProjectStaysCollapsedWhenItClosesAndOpensAgain() {
        val id = AiAgentDashboardModel.idOf(project)
        model.setTerminals(project, listOf(shell))
        val panel = AiAgentDashboardPanel(model, id, Disposer.newDisposable(testRootDisposable, "panel parent"))
        settle()
        assertEquals(listOf(project.name, "bash"), rowsOf(panel))
        clickArrow(panel, 0)

        model.projectClosed(project)
        settle()
        assertEquals(setOf(id), model.collapsedProjects.value)
        assertEquals(emptyList<String>(), rowsOf(panel))

        model.projectOpened(project)
        model.setTerminals(project, listOf(shell))
        settle()
        assertEquals(listOf("${project.name} 1"), rowsOf(panel))
        assertEquals(setOf(id), model.collapsedProjects.value)
    }

    fun testTwoPanelsOnAModelThatStartedWithAStoredStateShowIt() {
        service<AiAgentDashboardExpansionState>().loadState(
            AiAgentDashboardExpansionState.State(
                hiddenGroupExpanded = true,
                focusMode = false,
                collapsed = listOf(AiAgentDashboardExpansionState.CollapsedProject(one.id)),
            ),
        )
        model = newTestModel(testRootDisposable)
        val flow = MutableStateFlow(listOf(one, two, hiddenGamma))

        val first = panelOn(flow)
        val second = panelOn(flow)

        val expected = listOf("one 1", "two", "claude", "Hidden  1", "gamma")
        assertEquals(expected, rowsOf(first))
        assertEquals(expected, rowsOf(second))
    }

    fun testWhatTheUserDoesInAPanelIsWrittenToTheStoredState() {
        val panel = panelOn(MutableStateFlow(listOf(one, hiddenGamma)))
        val expansionState = service<AiAgentDashboardExpansionState>()

        clickArrow(panel, 0)
        clickArrow(panel, 1)

        assertEquals(setOf(one.id), expansionState.collapsedProjects)
        assertTrue(expansionState.hiddenGroupExpanded)
    }

    fun testAProjectThatTheModelHidesAndShowsKeepsItsCollapsedState() {
        val id = AiAgentDashboardModel.idOf(project)
        Disposer.register(testRootDisposable) { service<AiAgentDashboardHiddenProjects>().setHidden(id, false) }
        model.setTerminals(project, listOf(shell))
        val panel = AiAgentDashboardPanel(model, id, Disposer.newDisposable(testRootDisposable, "panel parent"))
        settle()
        clickArrow(panel, 0)

        model.setHidden(id, true)
        settle()
        assertEquals(listOf("Hidden  1"), rowsOf(panel))
        model.setHidden(id, false)
        settle()

        assertEquals(listOf("${project.name} 1"), rowsOf(panel))
        assertEquals(setOf(id), model.collapsedProjects.value)
    }

    private fun panelOn(flow: MutableStateFlow<List<ProjectEntry>>): AiAgentDashboardPanel {
        val panel = AiAgentDashboardPanel(model, one.id, Disposer.newDisposable(testRootDisposable, "panel parent"), flow)
        settle()
        return panel
    }

    private fun rowsOf(panel: AiAgentDashboardPanel): List<String> = panel.columns.blocks.flatMap { block -> block.rows.map(::textOf) }

    // The click of the user on the arrow of the header of a block, which collapses or expands the project, or the Hidden group.
    private fun clickArrow(
        panel: AiAgentDashboardPanel,
        block: Int,
    ) {
        val columns = panel.columns
        // A headless test has no pointer, and asking Swing for it throws. The view asks when it is resized.
        columns.pointerLocation = { null }
        layOutPanel(panel)
        val header = columns.blocks[block].header
        val point = SwingUtilities.convertPoint(header, header.arrowArea().first + arrowPlaceWidth() / 2, header.height / 2, columns)
        columns.pointer.pressAndRelease(released(columns, point), 1)
        settle()
    }
}
