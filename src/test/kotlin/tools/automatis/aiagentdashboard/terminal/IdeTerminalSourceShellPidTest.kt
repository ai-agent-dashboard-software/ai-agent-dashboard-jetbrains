package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.plugins.terminal.session.TerminalStartupOptions
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import tools.automatis.aiagentdashboard.model.TerminalState
import java.lang.reflect.Proxy

/**
 * The process id of the shell that [IdeTerminalSource] reports. A view is a stand-in that has what the source reads:
 * its start options come when the test completes them, and its session state is set by the test.
 */
class IdeTerminalSourceShellPidTest : BasePlatformTestCase() {
    private val options = CompletableDeferred<TerminalStartupOptions>()
    private val sessionState = MutableStateFlow<TerminalViewSessionState>(TerminalViewSessionState.NotStarted)
    private val viewScope = CoroutineScope(Job())

    private fun startupOptions(pid: Long?): TerminalStartupOptions {
        val interfaces = arrayOf(TerminalStartupOptions::class.java)
        return Proxy.newProxyInstance(TerminalStartupOptions::class.java.classLoader, interfaces) { _, method, _ ->
            when (method.name) {
                "getPid" -> pid
                "getProcessType" -> TerminalProcessType.SHELL
                else -> null
            }
        } as TerminalStartupOptions
    }

    private val title = TerminalTitle()

    private fun view(): TerminalView =
        Proxy.newProxyInstance(TerminalView::class.java.classLoader, arrayOf(TerminalView::class.java)) { proxy, method, args ->
            when (method.name) {
                "getCoroutineScope" -> viewScope
                "getTitle" -> title
                "getSessionState" -> sessionState
                "getStartupOptionsDeferred" -> options
                "getShellIntegrationDeferred" -> CompletableDeferred<Nothing>()
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args[0]
                "toString" -> "view"
                else -> null
            }
        } as TerminalView

    private fun terminalOfAView(): TerminalHandle {
        // Unconfined runs the source's coroutines in the thread that resumes them, so every change that the test makes
        // is seen by the source before the call returns, and a test can check what a change did not do.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        Disposer.register(testRootDisposable) {
            scope.cancel()
            viewScope.cancel()
        }
        val appeared = mutableListOf<TerminalHandle>()
        IdeTerminalSource(project, scope, testRootDisposable).onTerminalAppeared { appeared += it }
        project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC).terminalViewCreated(view())
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        return appeared.single()
    }

    fun testATerminalThatIsNotStartedHasNoShell() {
        val terminal = terminalOfAView()

        assertNull(terminal.shellPid)
    }

    fun testTheShellOfARunningTerminalIsReportedWhenTheStartOptionsComeAndTheStateIsRunning() {
        val terminal = terminalOfAView()

        sessionState.value = TerminalViewSessionState.Running
        options.complete(startupOptions(4321))

        assertEquals(4321L, terminal.shellPid)
    }

    fun testTheShellIsNotReportedBeforeTheTerminalRuns() {
        val terminal = terminalOfAView()

        options.complete(startupOptions(4321))
        assertNull(terminal.shellPid)
        sessionState.value = TerminalViewSessionState.Running

        assertEquals(4321L, terminal.shellPid)
    }

    fun testAnExitedTerminalHasNoShellAndTheChangeIsReported() {
        val terminal = terminalOfAView()
        sessionState.value = TerminalViewSessionState.Running
        options.complete(startupOptions(4321))
        var reported = 0
        terminal.onChanged { reported++ }

        sessionState.value = TerminalViewSessionState.Terminated

        assertNull(terminal.shellPid)
        assertTrue(reported > 0)
    }

    fun testTheStartOptionsOfATerminalThatRunsAreReportedAsAChange() {
        val terminal = terminalOfAView()
        sessionState.value = TerminalViewSessionState.Running
        var reported = 0
        terminal.onChanged { reported++ }

        options.complete(startupOptions(4321))

        assertEquals(1, reported)
        assertEquals(4321L, terminal.shellPid)
    }

    fun testARemoteTerminalHasNoShell() {
        val terminal = terminalOfAView()
        sessionState.value = TerminalViewSessionState.Running

        options.complete(startupOptions(null))

        assertEquals(TerminalState.RUNNING, terminal.state)
        assertNull(terminal.shellPid)
    }

    // The title listeners hear of a change of what the program set, and of nothing else of the title.
    fun testAChangeOfTheTitleThatTheProgramSetIsReportedToTheTitleListenersBeforeTheGeneralOnes() {
        val terminal = terminalOfAView()
        val order = mutableListOf<String>()
        terminal.onTitleChanged { order += "title" }
        terminal.onChanged { order += "changed" }

        title.change { applicationTitle = "[ ! ] Action Required | x" }

        assertEquals(listOf("title", "changed"), order.take(2))
        assertEquals(1, order.count { it == "title" })
    }

    fun testARenameOfTheTabIsNotAChangeOfTheTitleThatTheProgramSet() {
        val terminal = terminalOfAView()
        title.change { applicationTitle = "[ ! ] Action Required | x" }
        var reported = 0
        var general = 0
        terminal.onTitleChanged { reported++ }
        terminal.onChanged { general++ }

        title.change { userDefinedTitle = "renamed by the user" }
        title.change { tag = "a tag" }
        title.change { defaultTitle = "another default" }

        assertEquals(0, reported)
        assertTrue("the tab label still changes and is announced as before", general > 0)
    }

    fun testAnyChangeOfTheApplicationTitleIsReportedAndAnUnchangedOneIsNot() {
        val terminal = terminalOfAView()
        val old = "[ ! ] Action Required | " + "a".repeat(80)
        title.change { applicationTitle = old }
        var reported = 0
        terminal.onTitleChanged { reported++ }

        title.change { applicationTitle = old }
        assertEquals("the same title", 0, reported)

        title.change { applicationTitle = old.dropLast(1) + "b" }
        assertEquals("a change at the end", 1, reported)

        title.change { applicationTitle = "[ . ] Action Required | " + "a".repeat(80) }
        assertEquals(2, reported)
    }
}
