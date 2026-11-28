package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.util.Disposer
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.ColumnsTestCase
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import java.awt.Container
import javax.swing.JPanel
import javax.swing.JTextField

/**
 * Renaming a terminal in the panel and the notifications of the waiting terminals, with the real model, the real panel and the
 * notifier on the outputs of a test. The notification keeps the identity of the terminal and not its name, so a rename is not a new
 * waiting terminal, and the field of the rename is not a terminal that has the keyboard focus.
 */
internal class WaitingTerminalRenameTest : ColumnsTestCase() {
    private val id get() = AiAgentDashboardModel.idOf(project)

    private lateinit var fixture: NotifierFixture
    private val waitingView = JPanel()
    private val otherView = JPanel()
    private val waitingTarget get() = TerminalTarget(id, "w")
    private val otherTarget get() = TerminalTarget(id, "u")
    private var titles = mutableMapOf("w" to "build", "u" to "shell")
    private var states = mutableMapOf("w" to AgentState.IDLE, "u" to AgentState.IDLE)
    private val focusRequests = mutableListOf<Component>()
    private var focusOwnerNow: Component? = null

    override fun setUp() {
        super.setUp()
        fixture = NotifierFixture()
        Disposer.register(testRootDisposable, fixture.notifier)
        model.terminalHeldBy = { component ->
            when (component) {
                waitingView -> waitingTarget
                otherView -> otherTarget
                else -> null
            }
        }
        publish()
    }

    // What the tracker publishes, and what the notifier evaluates after it, with the focus of the model.
    private fun publish() {
        model.setTerminals(
            project,
            listOf("w", "u").map { TerminalEntry(it, titles.getValue(it), TerminalState.RUNNING, claude, states.getValue(it)) },
        )
        settle()
        evaluate()
    }

    private fun evaluate() = fixture.notifier.evaluate(model.projects.value, model.focusedTerminal.value)

    private fun focus(view: Component) {
        model.focusOwnerChanged(view)
        settle()
        evaluate()
    }

    private fun panel(): AiAgentDashboardPanel {
        val panel =
            AiAgentDashboardPanel(
                model,
                id,
                Disposer.newDisposable(testRootDisposable, "panel parent"),
                model.projects,
                { _, _ -> },
                { _ -> },
                { titles[it.terminalId] },
                { target, name ->
                    titles[target.terminalId] = name
                    publish()
                },
            )
        panel.renaming.focusOwner = { focusOwnerNow }
        panel.renaming.requestFocus = { focusRequests += it }
        // A headless test has no pointer, and asking Swing for it throws. The view asks when it is resized.
        panel.columns.pointerLocation = { null }
        settle()
        layOutPanel(panel)
        return panel
    }

    // The one text field in the columns, which is only there during an edit. The text of the one-time message has fields of its own.
    private fun fieldOf(panel: AiAgentDashboardPanel): JTextField? {
        fun fieldsIn(container: Container): List<JTextField> =
            container.components.flatMap { if (it is JTextField) listOf(it) else (it as? Container)?.let(::fieldsIn).orEmpty() }
        return fieldsIn(panel.columns).singleOrNull()
    }

    // Starts the rename of the terminal w, as the context menu does, and lays the panel out, as the event queue does after the field is added.
    private fun startRename(panel: AiAgentDashboardPanel): JTextField {
        assertTrue(panel.renaming.start(waitingTarget))
        layOutPanel(panel)
        return fieldOf(panel)!!
    }

    // The agent of the terminal w asks, while the user is in the terminal u.
    private fun waitingTerminalWithANotification() {
        focus(otherView)
        states["w"] = AgentState.WORKING
        publish()
        states["w"] = AgentState.YOUR_TURN
        publish()
        assertEquals(1, fixture.alerts.live.size)
        assertEquals(listOf("1"), fixture.badge.calls)
    }

    private fun renameWaitingTerminalTo(
        panel: AiAgentDashboardPanel,
        name: String,
    ) {
        focusOwnerNow = otherView
        val field = startRename(panel)
        focusOwnerNow = field
        // The field has the keyboard focus: it is no terminal, so no terminal has it.
        focus(field)
        field.text = name
        field.postActionEvent()
        settle()
        evaluate()
    }

    fun testARenameOfAWaitingTerminalNotifiesNothingNewKeepsTheNotificationAndTheCountAndItsActionStillSwitchesToTheTerminal() {
        waitingTerminalWithANotification()
        val panel = panel()

        renameWaitingTerminalTo(panel, "Deploy")
        // The edit ended: the focus returns to the component that had it, the terminal u.
        focus(otherView)

        assertEquals(
            "Deploy",
            model.projects.value
                .first { it.id == id }
                .terminals
                .first { it.id == "w" }
                .title,
        )
        assertEquals("no second notification", 1, fixture.alerts.balloons.size)
        assertEquals(1, fixture.alerts.systemShown.size)
        assertEquals("the shown notification is not expired", 1, fixture.alerts.live.size)
        assertEquals(
            "a shown balloon keeps the old name, it cannot be updated",
            "build",
            fixture.alerts.balloons
                .single()
                .alert.terminalTitle,
        )
        assertEquals("the count does not change", listOf("1"), fixture.badge.calls)

        fixture.alerts.live
            .single()
            .onSwitch()
        assertEquals("the action holds the identity of the terminal and not its name", listOf(waitingTarget), fixture.switched)
    }

    fun testTheFieldOfARenameIsNotATerminalSoItExpiresNoNotificationAndStartsNone() {
        waitingTerminalWithANotification()
        val panel = panel()
        focusOwnerNow = otherView
        val field = startRename(panel)

        focus(field)

        assertNull(model.focusedTerminal.value)
        assertEquals(1, fixture.alerts.live.size)
        assertEquals(1, fixture.alerts.balloons.size)
        assertEquals(listOf("1"), fixture.badge.calls)
    }

    fun testAfterTheEditTheFocusRulesOfTheNotifierAreTheNormalOnesAgain() {
        waitingTerminalWithANotification()
        val panel = panel()
        renameWaitingTerminalTo(panel, "Deploy")
        focus(otherView)
        assertEquals("the focus went back to the other terminal: the notification stays", 1, fixture.alerts.live.size)

        focus(waitingView)

        assertEquals("the user is in the terminal that waits now: its notification goes", 0, fixture.alerts.live.size)
        assertEquals("it still counts, as every waiting terminal does until it works again", listOf("1"), fixture.badge.calls)
    }

    fun testAWaitingTerminalThatHadTheFocusKeepsNoNotificationWhenTheFocusReturnsToItAfterTheRename() {
        focus(waitingView)
        states["w"] = AgentState.WORKING
        publish()
        states["w"] = AgentState.YOUR_TURN
        publish()
        assertEquals("the user looks at it: no notification, but it counts", 0, fixture.alerts.balloons.size)
        assertEquals(listOf("1"), fixture.badge.calls)
        val panel = panel()
        focusOwnerNow = waitingView
        val field = startRename(panel)
        focusOwnerNow = field
        focus(field)

        field.text = "Deploy"
        field.postActionEvent()
        focus(waitingView)

        assertEquals(0, fixture.alerts.balloons.size)
        assertEquals(listOf("1"), fixture.badge.calls)
        assertEquals(listOf<Component>(field, waitingView), focusRequests)
    }

    fun testFocusModeKeepsTheRowOfTheRenamedWaitingTerminalAndTheCountAndTheNotificationDoNotChange() {
        model.setFocusMode(true)
        waitingTerminalWithANotification()
        val panel = panel()

        fun listedIds() = panel.columns.blocks.flatMap { block -> block.rows.mapNotNull { (it.item as? TerminalEntry)?.id } }

        assertEquals(listOf("w", "u"), listedIds())
        focusOwnerNow = otherView
        val field = startRename(panel)
        focusOwnerNow = field
        // The field has the keyboard focus: it is no terminal, so no terminal has it.
        focus(field)
        settle()
        layOutPanel(panel)

        assertEquals("the row is listed while the field is open", listOf("w", "u"), listedIds())
        assertEquals("no second notification during the edit", 1, fixture.alerts.balloons.size)
        assertEquals("the notification is not expired during the edit", 1, fixture.alerts.live.size)
        assertEquals("the count does not change during the edit", listOf("1"), fixture.badge.calls)

        field.text = "Deploy"
        field.postActionEvent()
        settle()
        evaluate()
        layOutPanel(panel)

        assertEquals("the row is listed after the edit", listOf("w", "u"), listedIds())
        assertEquals(1, fixture.alerts.balloons.size)
        assertEquals(1, fixture.alerts.live.size)
        assertEquals(listOf("1"), fixture.badge.calls)
    }
}
