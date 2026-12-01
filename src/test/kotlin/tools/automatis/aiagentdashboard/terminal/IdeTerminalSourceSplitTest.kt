package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.impl.ContentManagerImpl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.waitFor
import java.lang.reflect.Proxy
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * The tabs of a split pane. In IDE 2026.1 they are in no list of contents of the tool window (the content manager does not list them and
 * sends no event for them), so the source takes them from the tab manager of the terminal plugin, in the order in which the IDE created and
 * restores them. Without a place a terminal is no tab of the tool window, and the agent that runs in it is not recorded.
 */
class IdeTerminalSourceSplitTest : BasePlatformTestCase() {
    private fun createSource(): IdeTerminalSource {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        return IdeTerminalSource(project, scope, testRootDisposable) { true }
    }

    // A tab with a running terminal, registered in the tab manager and in no content manager.
    private fun tab(name: String): Content {
        val scope = CoroutineScope(SupervisorJob())
        Disposer.register(testRootDisposable) { scope.cancel() }
        val title = TerminalTitle().also { it.change { defaultTitle = name } }
        val view =
            Proxy.newProxyInstance(TerminalView::class.java.classLoader, arrayOf(TerminalView::class.java)) { proxy, method, args ->
                when (method.name) {
                    "getTitle" -> title
                    "getSessionState" -> MutableStateFlow(TerminalViewSessionState.Running)
                    "getStartupOptionsDeferred", "getShellIntegrationDeferred" -> CompletableDeferred<Nothing>()
                    "getCoroutineScope" -> scope
                    "getPreferredFocusableComponent", "getComponent" -> JPanel()
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args[0]
                    else -> throw UnsupportedOperationException(method.name)
                }
            } as TerminalView
        val content = ContentFactory.getInstance().createContent(JLabel(), name, false)
        val terminalTab =
            Proxy.newProxyInstance(
                TerminalToolWindowTab::class.java.classLoader,
                arrayOf(TerminalToolWindowTab::class.java),
            ) { proxy, method, args ->
                when (method.name) {
                    "getView" -> view
                    "getContent" -> content
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args[0]
                    else -> throw UnsupportedOperationException(method.name)
                }
            } as TerminalToolWindowTab
        FakeTerminalTabs.register(project, testRootDisposable, terminalTab)
        content.putUserData(TEST_TAB, terminalTab)
        content.putUserData(TEST_VIEW, view)
        return content
    }

    fun testTheTabsOfASplitPaneThatTheContentManagerDoesNotListAreTabsOfTheToolWindowInTheOrderOfTheTabManager() {
        if (!tabsOnlyInTabManager) return
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        // The tab "Local" is in a split pane now: the content manager lists neither it nor the tab that the split made.
        val upper = tab("Local")
        val lower = tab("Local (2)")
        terminal.contentManager
        val source = createSource()
        val publisher = project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC)
        publisher.terminalViewCreated(upper.getUserData(TEST_VIEW)!!)
        publisher.tabAdded(upper.getUserData(TEST_TAB)!!)
        publisher.terminalViewCreated(lower.getUserData(TEST_VIEW)!!)
        publisher.tabAdded(lower.getUserData(TEST_TAB)!!)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        waitFor("the places of the two tabs") { source.terminals().map { it.tabPosition } == listOf(0, 1) }

        assertEquals(listOf("Local", "Local (2)"), source.terminals().map { it.tabName })
        assertTrue(source.terminals().all { it.inToolWindow })
    }

    // A split pane has a content manager of its own, nested in the one of the tool window, and the IDE 2026.2 and later tell the listener
    // of the tool window about its contents. In 2026.1 the tab event of the terminal plugin is the one sign of the tab.
    fun testThePlaceOfATabInANestedContentManagerIsReadAfterItsTabEvent() {
        val top = ContentFactory.getInstance().createContentManager(false, project) as ContentManagerImpl
        Disposer.register(testRootDisposable, top)
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable, top)
        val nested = ContentFactory.getInstance().createContentManager(false, project) as ContentManagerImpl
        Disposer.register(testRootDisposable, nested)
        top.addNestedManager(nested)
        top.addContent(tab("upper"))
        terminal.contentManager
        val source = createSource()
        val content = tab("lower")
        project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC).terminalViewCreated(content.getUserData(TEST_VIEW)!!)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        nested.addContent(content)
        project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC).tabAdded(content.getUserData(TEST_TAB)!!)

        val lower = source.terminals().first { it.tabName == "lower" }
        waitFor("the place to be read after the tab event") { lower.tabPosition >= 0 }
        assertTrue("the terminal in the split pane is a tab of the tool window", lower.inToolWindow)
    }
}
