package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManager
import com.intellij.ui.content.impl.ContentImpl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import tools.automatis.aiagentdashboard.runPumped
import tools.automatis.aiagentdashboard.unload.PluginFrames
import tools.automatis.aiagentdashboard.unload.StackRecorder
import tools.automatis.aiagentdashboard.waitFor
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import javax.swing.JLabel
import kotlin.time.Duration.Companion.milliseconds

/**
 * The stack at the moment when the platform selects a tab or shows the Terminal tool window for the plugin. The platform builds the terminal of a
 * tab on the stack of that call, and `cancelOnDispose` keeps that stack for as long as the tab lives, so no class of the plugin may be on it, see
 * [PlatformCall]. The platform is a double that records its stack; the code under test is the real [IdeTerminalSource].
 */
class PlatformCallStackTest : BasePlatformTestCase() {
    private val recorder = StackRecorder()

    private fun createSource(): IdeTerminalSource {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        return IdeTerminalSource(project, scope, testRootDisposable)
    }

    private fun restoredTab(title: String): Content = ContentFactory.getInstance().createContent(JLabel(), title, false)

    // A content manager that records the stack of each selection and does the selection in the manager that it stands for.
    private fun recording(real: ContentManager): ContentManager =
        Proxy.newProxyInstance(ContentManager::class.java.classLoader, arrayOf(ContentManager::class.java)) { _, method, args ->
            if (method.name == "setSelectedContent") recorder.record()
            try {
                method.invoke(real, *(args ?: emptyArray()))
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        } as ContentManager

    private fun assertNoPluginFrame(expectedCalls: Int) {
        assertEquals("the calls of the platform", expectedCalls, recorder.stacks.size)
        recorder.stacks.forEach { stack ->
            assertEquals("frames of the plugin on the stack of the platform call", emptyList<String>(), pluginFramesOf(stack))
            assertTrue(
                "the call comes from the event queue through the call of the plugin",
                stack.any { it.className.contains("AsyncSupply") },
            )
            assertTrue("hidden frames are not in a stack trace", stack.none { it.className.contains("LambdaForm") })
        }
    }

    private fun pluginFramesOf(stack: Array<StackTraceElement>) = PluginFrames.of(stack)

    fun testTheCheckSeesTheFramesOfThePluginWhenThePluginCallsDirectly() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        terminal.contentManager.addContent(restoredTab("First"))
        val source = createSource()
        source.onTabsListed { recorder.record() }

        terminal.show()
        waitFor("the tabs to be listed") { recorder.stacks.isNotEmpty() }

        assertTrue(recorder.pluginFrames().single().any { it.startsWith("tools.automatis.aiagentdashboard.terminal.IdeTerminalSource") })
    }

    fun testTheSelectionThatStartsARestoredTabIsMadeWithNoFrameOfThePlugin() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("First")
        terminal.contentManager.addContent(tab)
        val source = createSource()
        terminal.show()
        val handle = source.terminals().single()
        (tab as ContentImpl).setManager(recording(terminal.contentManager))

        runPumped { handle.start(50.milliseconds) }

        assertNoPluginFrame(1)
    }

    fun testTheSelectionOfFocusOnAnActiveToolWindowIsMadeWithNoFrameOfThePlugin() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("First")
        terminal.contentManager.addContent(tab)
        terminal.show()
        val handle = createSource().terminals().single()
        (tab as ContentImpl).setManager(recording(terminal.contentManager))
        terminal.active = true

        handle.focus()
        waitFor("the selection") { recorder.stacks.isNotEmpty() }

        assertNoPluginFrame(1)
    }

    // The tool window keeps the runnable of the activation and runs it when it is shown, on its own stack.
    fun testTheSelectionThatTheToolWindowRunsAfterTheActivationIsMadeWithNoFrameOfThePlugin() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("First")
        terminal.contentManager.addContent(tab)
        terminal.show()
        val handle = createSource().terminals().single()
        (tab as ContentImpl).setManager(recording(terminal.contentManager))

        handle.focus()
        waitFor("the activation") { terminal.activations == 1 }
        // The activation runs from the event queue, as the platform runs it, and not from the stack of the test.
        ApplicationManager.getApplication().invokeLater { terminal.runActivations() }
        waitFor("the selection") { recorder.stacks.isNotEmpty() }

        assertEquals(1, recorder.stacks.size)
        assertEquals(emptyList<String>(), pluginFramesOf(recorder.stacks.single()))
    }

    fun testTheShowOfTheToolWindowAndTheSelectionAfterTheRestoreAreMadeWithNoFrameOfThePlugin() {
        val real = ContentFactory.getInstance().createContentManager(false, project)
        Disposer.register(testRootDisposable, real)
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable, recording(real))
        terminal.onShow = { recorder.record() }
        val first = restoredTab("First")
        val second = restoredTab("Second")
        real.addContent(first)
        real.addContent(second)
        real.setSelectedContent(first, false)
        terminal.contentManager
        val source = createSource()

        runPumped { source.restoring { real.setSelectedContent(second, false) } }

        assertNoPluginFrame(2)
        assertSame(first, real.selectedContent)
    }
}
