package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.toolWindow.ToolWindowHeadlessManagerImpl
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManager
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import javax.swing.JLabel

class AiAgentDashboardTerminalServiceTest : BasePlatformTestCase() {
    private val model get() = service<AiAgentDashboardModel>()

    private fun terminalsInModel() =
        model.projects.value
            .single { it.id == AiAgentDashboardModel.idOf(project) }
            .terminals

    private lateinit var terminalService: AiAgentDashboardTerminalService

    private fun registerTerminalToolWindow(): ToolWindow {
        val manager = ToolWindowManager.getInstance(project)

        @Suppress("DEPRECATION")
        val toolWindow = manager.registerToolWindow("Terminal") {}

        @Suppress("DEPRECATION")
        Disposer.register(testRootDisposable) { manager.unregisterToolWindow("Terminal") }
        return toolWindow
    }

    override fun setUp() {
        super.setUp()
        // The test lists the project itself, because the startup activity of a test project can run late. Listing
        // makes the model queue the start of the project's service. That start runs on a service that is discarded
        // here, so the service under test is not started by the set-up: only the test body starts it.
        val discarded = Disposer.newDisposable(testRootDisposable)
        TestTerminalService.install(project, discarded)
        model.projectOpened(project)
        Disposer.dispose(discarded)
        terminalService = TestTerminalService.install(project, testRootDisposable)
        Disposer.register(testRootDisposable) { model.setTerminals(project, emptyList()) }
    }

    fun testStartPublishesAnEmptyListAndDoesNotCreateTheContentManagerOfTheTerminalToolWindow() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        model.setTerminals(project, listOf(TerminalEntry("old", "old", TerminalState.RUNNING)))

        terminalService.start()

        assertTrue(terminalsInModel().isEmpty())
        assertNull(terminal.toolWindow.contentManagerIfCreated)
        assertFalse("the service asked the tool window for its content manager", terminal.contentManagerCreated)

        terminal.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Restored", false))
        assertTrue("the service is not attached before the tool window is shown", terminalsInModel().isEmpty())
        terminal.show()

        assertEquals(listOf("Restored"), terminalsInModel().map { it.title })
    }

    // The frame around the focused terminal looks at the content of the tool window. `ToolWindow.getComponent` creates the content manager, the decorator and the header of a tool
    // window that is not initialised, with the plugin on the stack: the header keeps a Throwable of that stack for good, which keeps the class loader of the plugin in memory, and the
    // plugin cannot be unloaded. The frame reads `contentManagerIfCreated`.
    fun testTheFocusFrameDoesNotInitialiseTheTerminalToolWindowAndStillLooksAtItWhenItAppears() {
        val inner = ToolWindowHeadlessManagerImpl.MockToolWindow(project)
        Disposer.register(testRootDisposable) { Disposer.dispose(inner.disposable) }
        var componentReads = 0
        val counting =
            Proxy.newProxyInstance(ContentManager::class.java.classLoader, arrayOf(ContentManager::class.java)) { _, method, args ->
                if (method.name == "getComponent") componentReads++
                try {
                    method.invoke(inner.contentManager, *(args ?: emptyArray()))
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            } as ContentManager
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable, counting)

        terminalService.start()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertFalse("the focus frame initialised the Terminal tool window", terminal.contentManagerCreated)
        assertEquals(0, componentReads)

        terminal.show()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertTrue("the frame looks at the component once the tool window has it", componentReads > 0)
    }

    fun testStartPublishesTheTerminalsOfTheProjectAndFollowsLaterOnes() {
        val toolWindow = registerTerminalToolWindow()
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Restored", false))

        terminalService.start()
        assertEquals(listOf("Restored"), terminalsInModel().map { it.title })
        assertEquals(listOf(TerminalState.NOT_STARTED), terminalsInModel().map { it.state })

        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Second", false))

        assertEquals(listOf("Restored", "Second"), terminalsInModel().map { it.title })
    }

    fun testFocusSelectsTheTabOfTheTerminalWithThatId() {
        val toolWindow = registerTerminalToolWindow()
        val first = ContentFactory.getInstance().createContent(JLabel(), "First", false)
        val second = ContentFactory.getInstance().createContent(JLabel(), "Second", false)
        toolWindow.contentManager.addContent(first)
        toolWindow.contentManager.addContent(second)
        terminalService.start()
        assertSame(first, toolWindow.contentManager.selectedContent)

        terminalService.terminal(terminalsInModel().single { it.title == "Second" }.id)?.focus()
        // The selection is made by the event queue, in a later turn, see PlatformCall.
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertSame(second, toolWindow.contentManager.selectedContent)
    }

    fun testFocusWithAnUnknownIdChangesNothing() {
        val toolWindow = registerTerminalToolWindow()
        val first = ContentFactory.getInstance().createContent(JLabel(), "First", false)
        toolWindow.contentManager.addContent(first)
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Second", false))
        terminalService.start()

        terminalService.terminal("unknown")?.focus()

        assertSame(first, toolWindow.contentManager.selectedContent)
    }

    fun testAStartAfterTheServiceIsDisposedDoesNothing() {
        val toolWindow = registerTerminalToolWindow()
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Restored", false))

        Disposer.dispose(terminalService)
        terminalService.start()
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Second", false))

        assertTrue(terminalsInModel().isEmpty())
    }

    fun testTheStateThatTheFramesUseIsTheOneThatTheModelPublishesForTheTerminal() {
        val toolWindow = registerTerminalToolWindow()
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Restored", false))
        terminalService.start()
        val entry = terminalsInModel().single()
        val handle = terminalService.terminal(entry.id)!!
        assertEquals(AgentState.NONE, terminalService.agentStateOf(handle))

        model.setTerminals(project, listOf(entry.copy(agentState = AgentState.YOUR_TURN)))
        assertEquals(AgentState.YOUR_TURN, terminalService.agentStateOf(handle))

        model.setTerminals(project, listOf(entry.copy(agentState = AgentState.FAILED)))
        assertEquals(AgentState.FAILED, terminalService.agentStateOf(handle))
    }

    fun testATerminalOfAHiddenProjectHasNoStateForTheFrames() {
        val toolWindow = registerTerminalToolWindow()
        toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "Restored", false))
        terminalService.start()
        val entry = terminalsInModel().single()
        val handle = terminalService.terminal(entry.id)!!
        model.setTerminals(project, listOf(entry.copy(agentState = AgentState.YOUR_TURN)))
        Disposer.register(testRootDisposable) { model.setHidden(AiAgentDashboardModel.idOf(project), false) }

        model.setHidden(AiAgentDashboardModel.idOf(project), true)

        assertEquals(AgentState.NONE, terminalService.agentStateOf(handle))
    }
}
