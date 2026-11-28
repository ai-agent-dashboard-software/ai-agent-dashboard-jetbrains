package tools.automatis.aiagentdashboard.model

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.RowPresentation
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import javax.swing.JPanel

/**
 * The terminal that Focus Mode lists for the focus, [AiAgentDashboardModel.listedForFocus]: what a null focus owner, the refresh of
 * the terminals and a terminal that closes do to it. The views are tested with the real panels in the tests of the Focus Mode.
 */
class AiAgentDashboardListedForFocusTest : BasePlatformTestCase() {
    private lateinit var model: AiAgentDashboardModel
    private val claude = Harness("claude-code", "Claude Code")
    private val working = TerminalEntry("w", "build", TerminalState.RUNNING, claude, AgentState.WORKING)
    private val idle = TerminalEntry("i", "bash", TerminalState.RUNNING, claude, AgentState.IDLE)
    private val workingView = JPanel()
    private val editor = JPanel()
    private val projectId get() = AiAgentDashboardModel.idOf(project)
    private val workingTarget get() = TerminalTarget(projectId, working.id)

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
        model = newTestModel(testRootDisposable)
        model.setTerminals(project, listOf(idle, working))
        model.terminalHeldBy = { component -> workingTarget.takeIf { component === workingView } }
        model.currentFocusOwner = { null }
    }

    // The tracker publishes the terminals again whenever a state or a title changes, also while the IDE is not the active application.
    fun testARefreshOfTheTerminalsWhileNobodyHasTheFocusDoesNotRemoveTheListedTerminal() {
        model.focusOwnerChanged(workingView)
        model.focusOwnerChanged(null)
        assertNull(model.focusedTerminal.value)
        assertEquals(workingTarget, model.listedForFocus.value)

        model.setTerminals(project, listOf(idle, working.copy(title = "build 2")))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(workingTarget, model.listedForFocus.value)
    }

    // Whatever owner the refresh finds, it clears nothing: it runs when nobody moved the focus, and only an owner that moved it decides.
    fun testARefreshThatFindsAnotherOwnerClearsNothing() {
        model.focusOwnerChanged(workingView)
        model.focusOwnerChanged(JPanel().also { it.putClientProperty(AiAgentDashboardModel.PANEL_MARK, true) })
        assertEquals(workingTarget, model.listedForFocus.value)
        model.currentFocusOwner = { editor }

        model.setTerminals(project, listOf(idle, working.copy(title = "build 2")))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(workingTarget, model.listedForFocus.value)
    }

    fun testARefreshTakesATerminalThatHoldsTheFocusAndNothingElse() {
        model.currentFocusOwner = { workingView }

        model.setTerminals(project, listOf(idle, working.copy(title = "build 2")))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(workingTarget, model.focusedTerminal.value)
        assertEquals(workingTarget, model.listedForFocus.value)
    }

    fun testATerminalThatClosesIsRemovedAndSoIsTheListOfAProjectThatCloses() {
        model.focusOwnerChanged(workingView)
        model.focusOwnerChanged(JPanel().also { it.putClientProperty(AiAgentDashboardModel.PANEL_MARK, true) })
        assertEquals(workingTarget, model.listedForFocus.value)

        model.setTerminals(project, listOf(idle))

        assertNull(model.listedForFocus.value)
        assertNull(model.focusedTerminal.value)
    }

    fun testAProjectThatClosesTakesItsTerminalAway() {
        model.focusOwnerChanged(workingView)
        model.focusOwnerChanged(null)

        model.projectClosed(project)

        assertNull(model.listedForFocus.value)
    }

    // The focus owner is looked at, and the terminal that holds it is found, before the write. A terminal that closes between the two is
    // written after the clean-up of its closing. Its id is random and never used again, so no row has it: it lists nothing, and the next
    // owner replaces it.
    fun testATerminalThatClosedBeforeTheWriteListsNoRowAndTheNextOwnerReplacesIt() {
        model.setTerminals(project, listOf(idle))

        model.focusOwnerChanged(workingView)

        val entry = AiAgentDashboardModel.entryOf(project).copy(terminals = listOf(idle))
        assertEquals(listOf(idle), RowPresentation.shownTerminals(entry, focusMode = true, focused = model.listedForFocus.value))
        model.focusOwnerChanged(editor)
        assertNull(model.listedForFocus.value)
    }
}
