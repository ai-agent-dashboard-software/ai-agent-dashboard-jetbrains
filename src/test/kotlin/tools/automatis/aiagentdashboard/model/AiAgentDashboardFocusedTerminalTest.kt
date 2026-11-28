package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.awt.Component
import java.awt.DefaultKeyboardFocusManager
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeEvent
import java.beans.PropertyChangeListener
import javax.swing.JPanel

/** Which terminal the model marks as the one that has the keyboard focus. */
class AiAgentDashboardFocusedTerminalTest : BasePlatformTestCase() {
    private lateinit var model: AiAgentDashboardModel
    private val first = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val second = TerminalEntry("t2", "zsh", TerminalState.RUNNING)
    private val firstView = JPanel()
    private val secondView = JPanel()
    private val editor = JPanel()
    private val otherProject = TerminalTarget("/work/other", "t9")
    private val otherProjectView = JPanel()

    private val projectId get() = AiAgentDashboardModel.idOf(project)

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
        model = newTestModel(testRootDisposable)
        model.setTerminals(project, listOf(first, second))
        // The terminals hold their views, and the editor is no terminal.
        val held =
            mapOf(
                firstView to TerminalTarget(projectId, first.id),
                secondView to TerminalTarget(projectId, second.id),
                otherProjectView to otherProject,
            )
        model.terminalHeldBy = { held[it] }
    }

    fun testNoTerminalIsFocusedBeforeAnyTerminalGetsTheFocus() {
        assertNull(model.focusedTerminal.value)

        model.focusOwnerChanged(editor)

        assertNull(model.focusedTerminal.value)
    }

    fun testTheMarkMovesWhenAnotherTerminalGetsTheFocus() {
        model.focusOwnerChanged(firstView)
        assertEquals(TerminalTarget(projectId, first.id), model.focusedTerminal.value)

        model.focusOwnerChanged(secondView)
        assertEquals(TerminalTarget(projectId, second.id), model.focusedTerminal.value)

        model.focusOwnerChanged(otherProjectView)
        assertEquals(otherProject, model.focusedTerminal.value)
    }

    fun testTheMarkGoesWhenTheFocusLeavesForSomethingThatIsNoTerminal() {
        model.focusOwnerChanged(secondView)
        model.focusOwnerChanged(editor)
        assertNull(model.focusedTerminal.value)

        model.focusOwnerChanged(secondView)
        model.focusOwnerChanged(JPanel())
        assertNull(model.focusedTerminal.value)
    }

    fun testTheMarkGoesWhenNoComponentHasTheFocusAndComesBackWithTheFocus() {
        model.focusOwnerChanged(firstView)

        model.focusOwnerChanged(null)
        assertNull(model.focusedTerminal.value)

        model.focusOwnerChanged(firstView)
        assertEquals(TerminalTarget(projectId, first.id), model.focusedTerminal.value)
    }

    fun testATerminalThatHoldsTheFocusBeforeAnyFocusChangeIsMarkedWhenItIsListed() {
        val fresh = newTestModel(testRootDisposable)
        fresh.terminalHeldBy = { if (it === firstView) TerminalTarget(projectId, first.id) else null }
        fresh.currentFocusOwner = { firstView }
        assertNull(fresh.focusedTerminal.value)

        fresh.setTerminals(project, listOf(first, second))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(TerminalTarget(projectId, first.id), fresh.focusedTerminal.value)
    }

    fun testTheInitialEvaluationDoesNotReplaceAMark() {
        model.focusOwnerChanged(secondView)
        model.currentFocusOwner = { firstView }

        model.setTerminals(project, listOf(first, second))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(TerminalTarget(projectId, second.id), model.focusedTerminal.value)
    }

    fun testTheInitialEvaluationMarksNothingWhenTheFocusIsNotInATerminal() {
        val fresh = newTestModel(testRootDisposable)
        fresh.terminalHeldBy = { null }

        fresh.currentFocusOwner = { editor }
        fresh.setTerminals(project, listOf(first))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertNull(fresh.focusedTerminal.value)

        fresh.currentFocusOwner = { null }
        fresh.setTerminals(project, listOf(first, second))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertNull(fresh.focusedTerminal.value)
    }

    fun testTheMarkGoesWhenTheFocusedTerminalCloses() {
        model.focusOwnerChanged(firstView)

        model.setTerminals(project, listOf(first.copy(title = "renamed"), second))
        assertEquals(TerminalTarget(projectId, first.id), model.focusedTerminal.value)

        model.setTerminals(project, listOf(second))
        assertNull(model.focusedTerminal.value)
    }

    fun testTheMarkStaysWhenAnotherTerminalCloses() {
        model.focusOwnerChanged(firstView)

        model.setTerminals(project, listOf(first))

        assertEquals(TerminalTarget(projectId, first.id), model.focusedTerminal.value)
    }

    fun testTheMarkGoesWhenTheProjectOfTheTerminalCloses() {
        model.focusOwnerChanged(firstView)

        model.projectClosed(project)

        assertNull(model.focusedTerminal.value)
    }

    fun testAnotherProjectChangingOrClosingKeepsTheMark() {
        model.focusOwnerChanged(otherProjectView)

        model.setTerminals(project, emptyList())
        model.projectClosed(project)

        assertEquals(otherProject, model.focusedTerminal.value)
    }

    fun testWithTheTerminalServicesOfTheIdeNoTerminalHoldsAPlainComponent() {
        val plain = newTestModel(testRootDisposable)

        plain.focusOwnerChanged(JPanel())

        assertNull(plain.focusedTerminal.value)
    }

    fun testTheModelListensToTheFocusOwnerUntilItIsDisposed() {
        val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val before = manager.getPropertyChangeListeners("focusOwner").toSet()
        val disposable = Disposer.newDisposable(testRootDisposable, "model")
        val listening = newTestModel(disposable)
        val listener = (manager.getPropertyChangeListeners("focusOwner").toSet() - before).single()
        listening.terminalHeldBy = { TerminalTarget(projectId, first.id) }

        listener.focusOwnerChanged(manager, null)
        assertNull("a focus that goes nowhere marks nothing", listening.focusedTerminal.value)
        listener.focusOwnerChanged(manager, JPanel())
        assertEquals(TerminalTarget(projectId, first.id), listening.focusedTerminal.value)
        listener.focusOwnerChanged(manager, null)
        assertNull("a focus that goes nowhere takes the mark away", listening.focusedTerminal.value)

        Disposer.dispose(disposable)
        assertEquals(before, manager.getPropertyChangeListeners("focusOwner").toSet())
    }

    fun testAFocusChangeThatArrivesWhileTheModelIsBeingCreatedFindsItsCallbacksReady() {
        val original = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        // The focus manager reports a focus owner to the listener at once, as a focus change on the event dispatch thread can
        // do between the registration of the listener and the end of the constructor.
        val reporting =
            object : DefaultKeyboardFocusManager() {
                override fun addPropertyChangeListener(
                    propertyName: String,
                    listener: PropertyChangeListener,
                ) {
                    super.addPropertyChangeListener(propertyName, listener)
                    listener.propertyChange(PropertyChangeEvent(this, propertyName, null, JPanel()))
                }
            }
        val disposable = Disposer.newDisposable(testRootDisposable, "created model")
        KeyboardFocusManager.setCurrentKeyboardFocusManager(reporting)
        val created =
            try {
                newTestModel(disposable)
            } finally {
                KeyboardFocusManager.setCurrentKeyboardFocusManager(original)
            }

        assertNull(created.focusedTerminal.value)
        assertEquals(1, reporting.getPropertyChangeListeners("focusOwner").size)

        Disposer.dispose(disposable)
        assertEquals(
            "the model leaves the manager that it was added to, also when another manager is current",
            0,
            reporting.getPropertyChangeListeners("focusOwner").size,
        )
    }

    private fun PropertyChangeListener.focusOwnerChanged(
        manager: KeyboardFocusManager,
        owner: Component?,
    ) = propertyChange(PropertyChangeEvent(manager, "focusOwner", null, owner))
}
