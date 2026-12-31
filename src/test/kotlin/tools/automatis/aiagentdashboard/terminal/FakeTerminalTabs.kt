package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.testFramework.replaceService
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * A stand-in for the tab manager of the terminal plugin. The source finds the tab of a content through `TerminalToolWindowTabsManager.tabs`,
 * the one lookup that every supported IDE has, so a test registers its fake tabs here.
 */
internal val TEST_VIEW = Key<TerminalView>("test.terminal.view")

internal val TEST_TAB = Key<TerminalToolWindowTab>("test.terminal.tab")

internal object FakeTerminalTabs {
    private val tabsByProject = java.util.WeakHashMap<Project, CopyOnWriteArrayList<TerminalToolWindowTab>>()

    /** The content of a tab with a running terminal, registered in the tab manager and in no content manager. A [content] that exists gets its view. */
    fun running(
        project: Project,
        parent: Disposable,
        name: String,
        content: Content = ContentFactory.getInstance().createContent(JLabel(), name, false),
    ): Content {
        val scope = CoroutineScope(SupervisorJob())
        Disposer.register(parent) { scope.cancel() }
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
        register(project, parent, terminalTab)
        content.putUserData(TEST_TAB, terminalTab)
        content.putUserData(TEST_VIEW, view)
        return content
    }

    fun register(
        project: Project,
        parent: Disposable,
        tab: TerminalToolWindowTab,
    ) {
        val tabs =
            synchronized(tabsByProject) {
                tabsByProject.getOrPut(project) {
                    val list = CopyOnWriteArrayList<TerminalToolWindowTab>()
                    val manager =
                        Proxy.newProxyInstance(
                            TerminalToolWindowTabsManager::class.java.classLoader,
                            arrayOf(TerminalToolWindowTabsManager::class.java),
                        ) { proxy, method, args ->
                            when (method.name) {
                                "getTabs" -> list.toList()
                                "hashCode" -> System.identityHashCode(proxy)
                                "equals" -> proxy === args[0]
                                else -> throw UnsupportedOperationException(method.name)
                            }
                        } as TerminalToolWindowTabsManager
                    project.replaceService(TerminalToolWindowTabsManager::class.java, manager, parent)
                    // The light project of a test class is shared by its tests, and the replacement ends with the test.
                    Disposer.register(parent) { synchronized(tabsByProject) { tabsByProject.remove(project) } }
                    list
                }
            }
        tabs += tab
        // 2026.2 and later find the tab in the user data of the content; 2026.1 has no such key and finds it in the manager above.
        runCatching {
            val companion = TerminalToolWindowTab::class.java.getField("Companion").get(null)

            @Suppress("UNCHECKED_CAST")
            val key = companion.javaClass.getMethod("getKEY").invoke(companion) as Key<TerminalToolWindowTab>
            tab.content.putUserData(key, tab)
        }
    }
}
