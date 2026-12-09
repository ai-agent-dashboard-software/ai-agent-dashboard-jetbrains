package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.terminal.TestTerminalService

/** The button of the hidden projects in the title of the tool window, and the list that it opens: no painting and no real popup. */
class HiddenProjectsActionTest : BasePlatformTestCase() {
    private val alpha = ProjectEntry("/work/alpha", "alpha", "/work/alpha")
    private val beta = ProjectEntry("/work/beta", "beta", "/work/beta", hidden = true)
    private val gamma = ProjectEntry("/work/gamma_x", "gamma_x", "/work/gamma_x", hidden = true)
    private val action get() = ActionManager.getInstance().getAction("AiAgentDashboard.HiddenProjects") as HiddenProjectsAction

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
    }

    private fun updated(): com.intellij.openapi.actionSystem.Presentation {
        val event = TestActionEvent.createTestEvent(action)
        action.update(event)
        return event.presentation
    }

    fun testTheActionIsRegisteredAndUpdatesInTheBackground() {
        assertInstanceOf(action, HiddenProjectsAction::class.java)
        assertEquals(ActionUpdateThread.BGT, action.actionUpdateThread)
    }

    fun testItIsInvisibleWhileNoProjectIsHidden() {
        val presentation = updated()

        assertFalse(presentation.isVisible)
        assertFalse(presentation.isEnabled)
    }

    fun testItShowsTheWordHiddenAndNoNumberOfTheHiddenProjects() {
        val model = service<AiAgentDashboardModel>()
        model.projectOpened(project)
        val id = AiAgentDashboardModel.idOf(project)
        Disposer.register(testRootDisposable) { model.setHidden(id, false) }
        model.setHidden(id, true)

        val presentation = updated()

        assertTrue(presentation.isVisible)
        assertTrue(presentation.isEnabled)
        assertEquals("Hidden projects", presentation.description)
        assertEquals("the word only: the number of the hidden projects is not shown", "Hidden", presentation.text)
        assertEquals("nobody waits: no pill", 0, presentation.getClientProperty(HiddenProjectsAction.WAITING))
        assertSame("the plain eye of the platform, without a slash", com.intellij.icons.AllIcons.General.InspectionsEye, presentation.icon)
        model.setHidden(id, false)
        assertFalse("it goes with the last hidden project", updated().isVisible)
    }

    private fun waitingTerminal(
        id: String,
        state: AgentState,
        since: Long = 1,
    ) = TerminalEntry(id, id, TerminalState.RUNNING, Harness("claude-code", "Claude Code"), state, waitingSince = since)

    fun testTheButtonCountsOnlyTheTerminalsThatWaitInTheHiddenProjects() {
        val model = service<AiAgentDashboardModel>()
        model.projectOpened(project)
        val id = AiAgentDashboardModel.idOf(project)
        Disposer.register(testRootDisposable) {
            model.setHidden(id, false)
            model.setTerminals(project, emptyList())
        }
        model.setTerminals(
            project,
            listOf(
                waitingTerminal("turn", AgentState.YOUR_TURN),
                waitingTerminal("done", AgentState.FINISHED),
                waitingTerminal("failed", AgentState.FAILED),
                waitingTerminal("working", AgentState.WORKING),
                waitingTerminal("idle", AgentState.IDLE),
            ),
        )

        assertEquals("the project is not hidden: nothing is counted and the button is gone", false, updated().isVisible)
        model.setHidden(id, true)
        assertEquals("only the states that wait for the user", 3, updated().getClientProperty(HiddenProjectsAction.WAITING))
        model.setTerminals(project, listOf(waitingTerminal("working", AgentState.WORKING), waitingTerminal("idle", AgentState.IDLE)))
        assertEquals(0, updated().getClientProperty(HiddenProjectsAction.WAITING))
    }

    fun testTheButtonHasThePillOnlyWhileSomethingWaitsAndItGrowsByThePill() {
        val presentation = action.templatePresentation.clone()
        val button =
            HiddenProjectsButton(action, presentation, "test", com.intellij.openapi.actionSystem.ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE)
        val without = button.preferredSize

        button.waiting = 3
        val with = button.preferredSize
        button.setSize(with)

        assertTrue("the room of the pill is added", with.width > without.width)
        assertEquals("the height is the one of the other buttons", without.height, with.height)
        assertTrue("the pill of the colour of links is painted", paintedPill(button))
        button.waiting = 0
        assertEquals(without, button.preferredSize)
        button.setSize(without)
        assertFalse("no pill while nobody waits", paintedPill(button))
    }

    private fun paintedPill(button: HiddenProjectsButton): Boolean {
        val image =
            java.awt.image.BufferedImage(
                button.width.coerceAtLeast(1),
                button.height.coerceAtLeast(1),
                java.awt.image.BufferedImage.TYPE_INT_ARGB,
            )
        val g = image.createGraphics()
        try {
            button.paint(g)
        } finally {
            g.dispose()
        }
        val link = com.intellij.util.ui.JBUI.CurrentTheme.Link.Foreground.ENABLED.rgb
        return (0 until image.width).any { x -> (0 until image.height).any { y -> image.getRGB(x, y) == link } }
    }

    // The button follows the model while it is on the screen: a wait that starts or ends changes the pill without any action.
    fun testTheButtonFollowsTheModelWhileItIsOnTheScreen() {
        val count = kotlinx.coroutines.flow.MutableStateFlow(0)
        val presentation = action.templatePresentation.clone()
        val button =
            HiddenProjectsButton(
                // A button outside a toolbar updates its action on the event dispatch thread when it comes to the screen.
                object : AnAction() {
                    override fun getActionUpdateThread() = ActionUpdateThread.EDT

                    override fun actionPerformed(e: AnActionEvent) = Unit
                },
                presentation,
                "test",
                com.intellij.openapi.actionSystem.ActionToolbar.DEFAULT_MINIMUM_BUTTON_SIZE,
                waitingOf = { count.value },
                changes = { count },
            )
        javax.swing.JPanel().add(button)
        button.addNotify()
        Disposer.register(testRootDisposable) { button.removeNotify() }
        com.intellij.testFramework.PlatformTestUtil
            .dispatchAllEventsInIdeEventQueue()
        assertEquals(0, button.waiting)

        count.value = 2
        com.intellij.testFramework.PlatformTestUtil
            .dispatchAllEventsInIdeEventQueue()
        assertEquals("a wait started", 2, button.waiting)

        count.value = 0
        com.intellij.testFramework.PlatformTestUtil
            .dispatchAllEventsInIdeEventQueue()
        assertEquals("the waits ended", 0, button.waiting)

        button.removeNotify()
        count.value = 5
        com.intellij.testFramework.PlatformTestUtil
            .dispatchAllEventsInIdeEventQueue()
        assertEquals("a button that left the screen follows nothing", 0, button.waiting)
    }

    fun testTheRowsOfThePopupShowThePillOnlyForAProjectWhoseTerminalsWait() {
        val waiting = beta.copy(terminals = listOf(waitingTerminal("a", AgentState.YOUR_TURN), waitingTerminal("b", AgentState.FAILED)))
        val quiet = gamma.copy(terminals = listOf(waitingTerminal("w", AgentState.WORKING)))
        val items = HiddenProjectsPopup.group(listOf(waiting, quiet), open = {}, showAll = {}).getChildren(null).toList()

        fun pill(item: AnAction): Any? {
            val event = TestActionEvent.createTestEvent(item)
            item.update(event)
            return event.presentation.getClientProperty(com.intellij.openapi.actionSystem.ex.ActionUtil.SECONDARY_ICON)
        }

        val icon = pill(items[1]) as WaitingPillIcon
        assertEquals("the number of the waiting terminals of the project", 2, icon.count())
        assertTrue(icon.iconWidth >= icon.iconHeight)
        assertNull("nobody waits there: no pill", pill(items[2]))
        assertNull("the unhide row has none", pill(items[4]))
    }

    fun testThePopupHasTheCaptionTheProjectsInTheirOrderASeparatorAndShowAll() {
        val group = HiddenProjectsPopup.group(listOf(beta, gamma), open = {}, showAll = {})
        val items = group.getChildren(null).toList()

        assertEquals(5, items.size)
        assertTrue(items[0] is Separator)
        assertEquals("Hidden projects · click to open", (items[0] as Separator).text)
        assertEquals(listOf("beta", "gamma_x"), items.subList(1, 3).map { textOf(it) })
        assertTrue(items[3] is Separator)
        assertEquals("Unhide All", textOf(items[4]))
        assertTrue("a project has its icon", items.subList(1, 3).all { it.templatePresentation.icon != null })
        assertTrue("a name with an underscore is no mnemonic", items[2].templatePresentation.text == "gamma_x")
    }

    fun testAClickOnAProjectOpensExactlyThatProjectAndShowAllShowsEveryProject() {
        val shown = mutableListOf<String>()
        var all = 0
        val group = HiddenProjectsPopup.group(listOf(beta, gamma), open = { shown += it }, showAll = { all++ })
        val items = group.getChildren(null).toList()

        perform(items[2])
        assertEquals(listOf(gamma.id), shown)
        perform(items[1])
        assertEquals(listOf(gamma.id, beta.id), shown)
        assertEquals(0, all)
        perform(items[4])
        assertEquals(1, all)
        assertEquals(listOf(gamma.id, beta.id), shown)
    }

    fun testTheActionOpensThePopupOfTheHiddenProjectsAndDoesNothingWithoutAny() {
        val opened = mutableListOf<DefaultActionGroup>()
        val saved = HiddenProjectsAction.openPopup
        HiddenProjectsAction.openPopup = { group, _ -> opened += group }
        Disposer.register(testRootDisposable) { HiddenProjectsAction.openPopup = saved }

        action.actionPerformed(TestActionEvent.createTestEvent(action))

        assertEquals("no project is hidden: no popup", 0, opened.size)
    }

    private fun textOf(action: AnAction): String {
        val event: AnActionEvent = TestActionEvent.createTestEvent(action)
        action.update(event)
        return event.presentation.text
    }

    private fun perform(action: AnAction) = action.actionPerformed(TestActionEvent.createTestEvent(action))
}
