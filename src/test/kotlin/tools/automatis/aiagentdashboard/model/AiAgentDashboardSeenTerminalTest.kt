package tools.automatis.aiagentdashboard.model

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import javax.swing.JPanel
import kotlin.time.Duration.Companion.milliseconds

/**
 * Which terminal the model takes for seen: the one that the keyboard focus rests on. The focus can pass through other terminals on its way to
 * the one that the user goes to (the switch from a notification, a click on a row, the activation of the window), and a terminal that it
 * only passes through is not seen. The mark of the focused terminal is not delayed.
 */
class AiAgentDashboardSeenTerminalTest : BasePlatformTestCase() {
    private lateinit var model: AiAgentDashboardModel
    private val first = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val second = TerminalEntry("t2", "zsh", TerminalState.RUNNING)
    private val firstView = JPanel()
    private val secondView = JPanel()
    private val editor = JPanel()

    private val projectId get() = AiAgentDashboardModel.idOf(project)
    private val firstTarget get() = TerminalTarget(projectId, first.id)
    private val secondTarget get() = TerminalTarget(projectId, second.id)

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
        model = newTestModel(testRootDisposable)
        model.setTerminals(project, listOf(first, second))
        model.terminalHeldBy = {
            if (it === firstView) {
                firstTarget
            } else if (it === secondView) {
                secondTarget
            } else {
                null
            }
        }
        model.seenSettle = SETTLE
    }

    private fun waitUntilSeen(
        expected: TerminalTarget?,
        what: String,
    ) = PlatformTestUtil.waitWithEventsDispatching("$what: the seen terminal is ${model.seenTerminal.value}", {
        model.seenTerminal.value ==
            expected
    }, 10)

    // The seen terminals that a look every few milliseconds finds while [milliseconds] pass.
    private fun seenWhileWaiting(milliseconds: Long): Set<TerminalTarget?> {
        val seen = mutableSetOf<TerminalTarget?>()
        val end = System.currentTimeMillis() + milliseconds
        while (System.currentTimeMillis() < end) {
            seen += model.seenTerminal.value
            Thread.sleep(5)
        }
        return seen
    }

    fun testATerminalThatTheFocusRestsOnIsSeenAfterTheSettleTimeAndHasTheMarkAtOnce() {
        model.focusOwnerChanged(firstView)

        assertEquals("the mark is not delayed", firstTarget, model.focusedTerminal.value)
        assertNull("the terminal is not seen at once", model.seenTerminal.value)
        waitUntilSeen(firstTarget, "the focus rests")
    }

    fun testATerminalThatTheFocusOnlyPassesThroughIsNeverSeen() {
        model.focusOwnerChanged(secondView)
        assertEquals("the mark follows the pass", secondTarget, model.focusedTerminal.value)

        assertEquals(
            "the pass is shorter than the settle time",
            setOf<TerminalTarget?>(null),
            seenWhileWaiting(SETTLE.inWholeMilliseconds / 3),
        )
        model.focusOwnerChanged(firstView)

        // Long enough for the pass to be seen, if it counted.
        val seen = seenWhileWaiting(SETTLE.inWholeMilliseconds * 2)
        assertFalse("the terminal that the focus passed through was seen", secondTarget in seen)
        assertEquals(firstTarget, model.seenTerminal.value)
    }

    fun testThePassOfTheFocusThroughNothingBetweenTwoTerminalsIsNotSeenEither() {
        model.focusOwnerChanged(secondView)
        model.focusOwnerChanged(null)
        model.focusOwnerChanged(firstView)
        assertNull("the terminal is not seen at once", model.seenTerminal.value)

        val seen = seenWhileWaiting(SETTLE.inWholeMilliseconds * 2)

        assertFalse(secondTarget in seen)
        assertEquals(firstTarget, model.seenTerminal.value)
    }

    fun testTheTerminalIsNotSeenAnyMoreAtOnceWhenTheFocusLeavesIt() {
        model.focusOwnerChanged(firstView)
        waitUntilSeen(firstTarget, "the focus rests")

        model.focusOwnerChanged(editor)

        waitUntilSeen(null, "the focus left")
        assertNull(model.focusedTerminal.value)
    }

    fun testTheSeenTerminalGoesWhenTheTerminalCloses() {
        model.focusOwnerChanged(firstView)
        waitUntilSeen(firstTarget, "the focus rests")

        model.setTerminals(project, listOf(second))

        waitUntilSeen(null, "the terminal closed")
    }

    private companion object {
        val SETTLE = 600.milliseconds
    }
}
