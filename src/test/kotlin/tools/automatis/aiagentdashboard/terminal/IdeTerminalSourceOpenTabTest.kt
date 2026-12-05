package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabBuilder
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.plugins.terminal.session.TerminalStartupOptions
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalShellIntegration
import tools.automatis.aiagentdashboard.runPumped
import tools.automatis.aiagentdashboard.unload.StackRecorder
import java.lang.reflect.Proxy
import java.nio.file.Path
import javax.swing.JLabel

/**
 * What [IdeTerminalSource.openTab] asks of the tab builder of the terminal plugin, and that the new tab is a terminal of the source. The tab
 * manager is a stand-in whose builder records what it was given and makes a tab with a stand-in view.
 */
class IdeTerminalSourceOpenTabTest : BasePlatformTestCase() {
    private val viewScope = CoroutineScope(Job())
    private val calls = mutableListOf<String>()
    private val stacks = StackRecorder()
    private val tabs = mutableListOf<TerminalToolWindowTab>()

    private fun view(): TerminalView {
        val component = JLabel()
        return view(component)
    }

    private fun view(component: JLabel): TerminalView =
        Proxy.newProxyInstance(TerminalView::class.java.classLoader, arrayOf(TerminalView::class.java)) { proxy, method, args ->
            when (method.name) {
                "getCoroutineScope" -> viewScope
                "getComponent", "getPreferredFocusableComponent" -> component
                "getTitle" -> TerminalTitle()
                "getSessionState" -> MutableStateFlow<TerminalViewSessionState>(TerminalViewSessionState.Running)
                "getStartupOptionsDeferred" -> CompletableDeferred<TerminalStartupOptions>()
                "getShellIntegrationDeferred" -> CompletableDeferred<TerminalShellIntegration>()
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args[0]
                else -> null
            }
        } as TerminalView

    private fun newTab(toolWindow: ToolWindow): TerminalToolWindowTab {
        val content = ContentFactory.getInstance().createContent(JLabel(), "tab", false)
        val view = view()
        val tab =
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
        tabs += tab
        FakeTerminalTabs.register(project, testRootDisposable, tab)
        toolWindow.contentManager.addContent(content)
        return tab
    }

    // The tab manager of the terminal plugin as far as the source asks it: the builder keeps the calls, and its tab is added to the tool window.
    private fun installManager(toolWindow: ToolWindow) {
        val builder =
            Proxy.newProxyInstance(
                TerminalToolWindowTabBuilder::class.java.classLoader,
                arrayOf(TerminalToolWindowTabBuilder::class.java),
            ) { proxy, method, args ->
                when (method.name) {
                    "createTab" -> {
                        stacks.record()
                        calls += "createTab"
                        newTab(toolWindow)
                    }

                    "hashCode" -> {
                        System.identityHashCode(proxy)
                    }

                    "equals" -> {
                        proxy === args[0]
                    }

                    else -> {
                        calls += method.name + "=" + args.orEmpty().joinToString()
                        proxy
                    }
                }
            } as TerminalToolWindowTabBuilder
        val manager =
            Proxy.newProxyInstance(
                TerminalToolWindowTabsManager::class.java.classLoader,
                arrayOf(TerminalToolWindowTabsManager::class.java),
            ) { proxy, method, args ->
                when (method.name) {
                    "getTabs" -> tabs.toList()
                    "createTabBuilder" -> builder
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args[0]
                    else -> throw UnsupportedOperationException(method.name)
                }
            } as TerminalToolWindowTabsManager
        project.replaceService(TerminalToolWindowTabsManager::class.java, manager, testRootDisposable)
    }

    private fun source(parent: Disposable = testRootDisposable): IdeTerminalSource {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        Disposer.register(testRootDisposable) {
            scope.cancel()
            viewScope.cancel()
        }
        val manager = ToolWindowManager.getInstance(project)

        @Suppress("DEPRECATION")
        val toolWindow = manager.getToolWindow("Terminal") ?: manager.registerToolWindow("Terminal") {}

        // The light project is shared by the tests of the class: the tool window and its tabs end with the test.
        @Suppress("DEPRECATION")
        Disposer.register(testRootDisposable) { manager.unregisterToolWindow("Terminal") }
        installManager(toolWindow)
        return IdeTerminalSource(project, scope, parent)
    }

    fun testTheTabIsOpenedInTheDirectoryWithTheNameAndItsShellStartsAtOnce() {
        val source = source()

        runPumped { source.openTab(Path.of("/work/project"), "Fix the build") }

        assertEquals(
            listOf(
                "workingDirectory=/work/project",
                "tabName=Fix the build",
                "requestFocus=true",
                "deferSessionStartUntilUiShown=false",
                "createTab",
            ),
            calls,
        )
    }

    fun testTheNewTabIsATerminalOfTheSourceInTheToolWindow() {
        val source = source()
        val appeared = mutableListOf<TerminalHandle>()
        source.onTerminalAppeared { appeared += it }

        val terminal = runPumped { source.openTab(Path.of("/work/project"), "Fix the build") }

        assertNotNull(terminal)
        assertTrue(terminal!!.inToolWindow)
        assertSame(terminal, source.terminals().single())
        assertEquals("the tracker is told once", listOf(terminal), appeared)
    }

    // The platform builds the terminal in the call that creates the tab, see PlatformCall.
    fun testTheTabIsCreatedByTheEventQueueWithNoFrameOfThePlugin() {
        val source = source()

        runPumped { source.openTab(Path.of("/work/project"), "Fix the build") }

        assertEquals(1, stacks.stacks.size)
        assertEquals(emptyList<String>(), stacks.pluginFrames().single())
    }

    fun testNothingIsOpenedAfterTheSourceEnded() {
        val parent = Disposer.newDisposable(testRootDisposable, "source")
        val source = source(parent)
        Disposer.dispose(parent)

        assertNull(runPumped { source.openTab(Path.of("/work/project"), "x") })
        assertEquals(emptyList<String>(), calls)
    }
}
