package tools.automatis.aiagentdashboard

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.components.service
import com.intellij.openapi.options.advanced.AdvancedSettings
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowEP
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.impl.content.ToolWindowContentUi
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.toolWindow.getStripeTitleSupplier
import com.intellij.ui.content.Content
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.awt.Dimension
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

class AiAgentDashboardToolWindowFactoryTest : BasePlatformTestCase() {
    override fun setUp() {
        super.setUp()
        // The tests count the blocks of the projects: the Queue block is on by default and has its own tests.
        service<AiAgentDashboardSettings>().showQueue = false
    }

    override fun tearDown() {
        try {
            service<AiAgentDashboardSettings>().showQueue = true
        } finally {
            super.tearDown()
        }
    }

    fun testToolWindowIsRegisteredInPluginDescriptor() {
        val bean = registeredBean()

        assertEquals("AI Agent Dashboard", bean.id)
        assertEquals(AiAgentDashboardToolWindowFactory::class.java.name, bean.factoryClass)
        assertEquals("left", bean.anchor)
        assertTrue(bean.secondary)
    }

    // getStripeTitleSupplier is the function the platform uses to resolve the stripe title of a registered
    // tool window. It belongs to a platform impl module, so a platform update may move it. It is used because
    // no public API resolves the stripe title in a headless test: the headless tool window returns an empty one.
    fun testToolWindowTitleIsTheFullProductName() {
        val bean = registeredBean()

        val supplier = getStripeTitleSupplier(bean.id, project, bean.pluginDescriptor)

        assertNotNull("the plugin must provide a stripe title", supplier)
        assertEquals("AI Agent Dashboard", supplier!!.get())
    }

    fun testFactoryAddsOneProjectListContent() {
        val toolWindow = registerToolWindow("AI Agent Dashboard content test")

        AiAgentDashboardToolWindowFactory().createToolWindowContent(project, toolWindow)

        val contentManager = toolWindow.contentManager
        assertEquals(1, contentManager.contentCount)
        val content = contentManager.getContent(0)!!
        assertFalse(content.isCloseable)
        assertInstanceOf(content.component, AiAgentDashboardPanel::class.java)
    }

    fun testPanelListsTheProjectOfTheWindow() {
        val toolWindow = registerToolWindow("AI Agent Dashboard list test")
        // The registered terminal service is replaced first: listing the project makes the model start it.
        TestTerminalService.install(project, testRootDisposable)
        // The startup activity of a test project can run late, so the test lists the project itself.
        service<AiAgentDashboardModel>().projectOpened(project)

        AiAgentDashboardToolWindowFactory().createToolWindowContent(project, toolWindow)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        val panel = toolWindow.contentManager.getContent(0)!!.component as AiAgentDashboardPanel
        val projectRows = panel.columns.blocks.map { it.header.item }
        assertTrue(projectRows.contains(AiAgentDashboardModel.entryOf(project)))
        // The user sees one block for the project of the window, and no other block.
        assertEquals(service<AiAgentDashboardModel>().projects.value.size, panel.columns.blocks.size)
        assertEquals(1, projectRows.count { it == AiAgentDashboardModel.entryOf(project) })
        assertNotNull(panel.columns.blocks.firstOrNull())
    }

    // The switch sits in the title of the tool window, next to the gear, so that the panel keeps all its height.
    fun testFactoryPutsTheHiddenProjectsTheQueueFocusModeAndTheMuteAndThenTheQuickSettingsIntoTheTitleOfTheToolWindowAndNothingElse() {
        val toolWindow = RecordingToolWindow(registerToolWindow("AI Agent Dashboard title test"))

        AiAgentDashboardToolWindowFactory().createToolWindowContent(project, toolWindow)

        assertEquals(
            listOf(
                ActionManager.getInstance().getAction("AiAgentDashboard.HiddenProjects"),
                ActionManager.getInstance().getAction("AiAgentDashboard.ShowQueue"),
                ActionManager.getInstance().getAction("AiAgentDashboard.FocusMode"),
                ActionManager.getInstance().getAction("AiAgentDashboard.PlaySound"),
                ActionManager.getInstance().getAction("AiAgentDashboard.QuickSettings"),
            ),
            toolWindow.recordedTitleActions,
        )
    }

    // The icon of the stripe button stands before the name in the title. The platform draws the icon only in the label of a
    // content, so the content carries both, and the platform's own title text is hidden so that the name appears once.
    fun testFactoryPutsTheIconAndTheNameIntoTheLabelOfTheContent() {
        val toolWindow = RecordingToolWindow(registerToolWindow("AI Agent Dashboard label test"), "AI Agent Dashboard")

        AiAgentDashboardToolWindowFactory().createToolWindowContent(project, toolWindow)

        val content = toolWindow.contentManager.getContent(0)!!
        assertEquals(AiAgentDashboardBuildLabelTest.expectedHeader("AI Agent Dashboard"), content.displayName)
        assertSame(AiAgentDashboardIcons.ToolWindow, content.icon)
        assertEquals(true, content.getUserData(ToolWindow.SHOW_CONTENT_ICON))
        // Without it the platform paints the label of the single content as a selected tab.
        assertEquals(true, content.getUserData(Content.SIMPLIFIED_TAB_RENDERING_KEY))
        assertEquals("true", toolWindow.component.getClientProperty(ToolWindowContentUi.HIDE_ID_LABEL))
    }

    // The buttons of the title show the state of the toggles, so they stay visible. The platform reads this key of the component of
    // the tool window to leave the title toolbar visible when the pointer is not over the title; the global setting of the user,
    // which does it for every tool window, is not changed.
    fun testFactoryKeepsTheTitleButtonsVisibleForThisToolWindowOnly() {
        val setting = "ide.always.show.tool.window.header.icons"
        val before = AdvancedSettings.getBoolean(setting)
        val toolWindow = RecordingToolWindow(registerToolWindow("AI Agent Dashboard title buttons test"))

        AiAgentDashboardToolWindowFactory().createToolWindowContent(project, toolWindow)

        assertEquals(true, toolWindow.component.getClientProperty(ToolWindowContentUi.DONT_HIDE_TOOLBAR_IN_HEADER))
        assertEquals("the setting of the user is not changed", before, AdvancedSettings.getBoolean(setting))
    }

    // The platform needs a component that it can focus: the columns.
    fun testActivatingTheToolWindowFocusesTheColumns() {
        val toolWindow = registerToolWindow("AI Agent Dashboard focus test")

        AiAgentDashboardToolWindowFactory().createToolWindowContent(project, toolWindow)

        val content = toolWindow.contentManager.getContent(0)!!
        val panel = content.component as AiAgentDashboardPanel
        assertSame(panel.columns, content.preferredFocusableComponent)
        assertTrue(panel.columns.isFocusable)
    }

    fun testFactoryCreatesSeparatePanelsForSeparateToolWindows() {
        val first = registerToolWindow("AI Agent Dashboard first test")
        val second = registerToolWindow("AI Agent Dashboard second test")
        val factory = AiAgentDashboardToolWindowFactory()

        factory.createToolWindowContent(project, first)
        factory.createToolWindowContent(project, second)

        val firstPanel = first.contentManager.getContent(0)!!.component
        val secondPanel = second.contentManager.getContent(0)!!.component
        assertInstanceOf(firstPanel, AiAgentDashboardPanel::class.java)
        assertInstanceOf(secondPanel, AiAgentDashboardPanel::class.java)
        assertNotSame(firstPanel, secondPanel)
    }

    // The panel of the factory navigates through the application's model, which selects the tab of the terminal.
    fun testClickOnATerminalInTheToolWindowSwitchesToIt() {
        // The tabs of the test are terminals without an agent, which Focus Mode, on at the start, does not list.
        service<AiAgentDashboardModel>().setFocusMode(false)
        val tabs = NavigationTestSupport.listProjectWithTwoRestoredTabs(project, testRootDisposable)
        val toolWindow = registerToolWindow("AI Agent Dashboard click test")
        AiAgentDashboardToolWindowFactory().createToolWindowContent(project, toolWindow)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        val panel = toolWindow.contentManager.getContent(0)!!.component as AiAgentDashboardPanel
        val columns = panel.columns
        columns.size = Dimension(300, 400)

        fun layOutAll(container: java.awt.Container) {
            container.doLayout()
            container.components.filterIsInstance<java.awt.Container>().forEach(::layOutAll)
        }
        layOutAll(columns)
        val row = columns.blocks.flatMap { it.rows }.single { it.item == tabs.second }
        val point = SwingUtilities.convertPoint(row, row.width / 2, row.height / 2, columns)
        assertEquals(
            "First",
            tabs.toolWindow.contentManager.selectedContent
                ?.displayName,
        )

        columns.pointer.pressAndRelease(
            MouseEvent(columns, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(), 0, point.x, point.y, 1, false, MouseEvent.BUTTON1),
            1,
        )
        // The selection is made by the event queue, in a later turn, see PlatformCall.
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(
            "Second",
            tabs.toolWindow.contentManager.selectedContent
                ?.displayName,
        )
    }

    private fun registeredBean(): ToolWindowEP = ToolWindowEP.EP_NAME.extensionList.single { it.id == AI_AGENT_DASHBOARD_TOOL_WINDOW_ID }

    // The headless test tool window ignores remove(), so only unregisterToolWindow() really takes the
    // tool window out of the manager, which the light test project shares between the tests.
    // There is no replacement for tests: the headless manager does not read plugin descriptors.
    @Suppress("DEPRECATION")
    private fun registerToolWindow(id: String): ToolWindow {
        val manager = ToolWindowManager.getInstance(project)
        val toolWindow = manager.registerToolWindow(id) {}
        Disposer.register(testRootDisposable) { manager.unregisterToolWindow(id) }
        return toolWindow
    }
}

/** A tool window that remembers the actions that were put into its title, has the stripe title [title] and keeps its component. */
private class RecordingToolWindow(
    private val delegate: ToolWindow,
    private val title: String = "",
) : ToolWindow by delegate {
    var recordedTitleActions: List<AnAction> = emptyList()

    private val component = JPanel()

    // The headless tool window has no stripe title, and it returns a new component on every call.
    override fun getStripeTitle(): String = title

    override fun getComponent(): JComponent = component

    override fun setTitleActions(actions: List<AnAction>) {
        recordedTitleActions = actions
    }
}
