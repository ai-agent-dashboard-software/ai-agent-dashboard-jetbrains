package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.jetbrains.plugins.terminal.session.TerminalStartupOptions
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import org.jetbrains.plugins.terminal.view.TerminalOffset
import org.jetbrains.plugins.terminal.view.TerminalOutputModel
import org.jetbrains.plugins.terminal.view.TerminalOutputModelsSet
import org.jetbrains.plugins.terminal.view.TerminalSendTextBuilder
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalBlocksModel
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandBlock
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalOutputStatus
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalShellIntegration
import tools.automatis.aiagentdashboard.model.TerminalState
import java.lang.reflect.Proxy
import javax.swing.JLabel
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What [IdeTerminalSource] does before it types a line into a terminal and when it waits for the prompt: the terminal is a stand-in view that has
 * what the source reads, and the test sets each of those, so a line is sent only to a running plain shell in which nothing runs.
 */
class IdeTerminalSourceSendTest : BasePlatformTestCase() {
    private val viewScope = CoroutineScope(Job())
    private val sessionState = MutableStateFlow<TerminalViewSessionState>(TerminalViewSessionState.Running)
    private val title = TerminalTitle()
    private val options = CompletableDeferred<TerminalStartupOptions>()
    private val integration = CompletableDeferred<TerminalShellIntegration>()
    private val outputStatus = MutableStateFlow<TerminalOutputStatus>(TerminalOutputStatus.TypingCommand)
    private var hasChildren = false

    // What happens while the shell is asked whether something runs in it, as a change that the user makes meanwhile.
    private var duringChildQuery: () -> Unit = {}
    private val typed = mutableListOf<String>()

    // What the screen of the terminal shows at the prompt, from where the command begins: what the user typed, and what the shell shows after it.
    private var screenAfterPrompt: String = ""

    // Where the command of the active block begins, or null for a block whose command has not begun.
    private var commandStart: TerminalOffset? = offset(10)
    private var activeBlockIsCommand = true
    private var fullScreenProgram = false
    private var screenFails = false
    private var reportedDirectory: String = "/work/project"
    private val executed = mutableListOf<Boolean>()

    private fun startupOptions(processType: TerminalProcessType): TerminalStartupOptions =
        Proxy.newProxyInstance(
            TerminalStartupOptions::class.java.classLoader,
            arrayOf(TerminalStartupOptions::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getPid" -> 1L
                "getProcessType" -> processType
                else -> null
            }
        } as TerminalStartupOptions

    // The offset type is sealed, so the platform's own offsets are used.
    private fun offset(at: Long): TerminalOffset = TerminalOffset.of(at)

    private fun outputModel(): TerminalOutputModel =
        Proxy.newProxyInstance(
            TerminalOutputModel::class.java.classLoader,
            arrayOf(TerminalOutputModel::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "getEndOffset" -> {
                    offset(10L + screenAfterPrompt.length)
                }

                "getText" -> {
                    if (screenFails) throw IllegalStateException("the screen is not readable")
                    screenAfterPrompt
                }

                "hashCode" -> {
                    System.identityHashCode(proxy)
                }

                "equals" -> {
                    proxy === args[0]
                }

                else -> {
                    null
                }
            }
        } as TerminalOutputModel

    private val regularScreen = outputModel()
    private val alternativeScreen = outputModel()

    private fun outputModels(): TerminalOutputModelsSet =
        Proxy.newProxyInstance(
            TerminalOutputModelsSet::class.java.classLoader,
            arrayOf(TerminalOutputModelsSet::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getRegular" -> regularScreen
                "getAlternative" -> alternativeScreen
                "getActive" -> MutableStateFlow(if (fullScreenProgram) alternativeScreen else regularScreen)
                else -> null
            }
        } as TerminalOutputModelsSet

    private fun blocksModel(): TerminalBlocksModel =
        Proxy.newProxyInstance(TerminalBlocksModel::class.java.classLoader, arrayOf(TerminalBlocksModel::class.java)) { _, method, _ ->
            when (method.name) {
                "getActiveBlock" -> {
                    if (activeBlockIsCommand) {
                        Proxy.newProxyInstance(
                            TerminalCommandBlock::class.java.classLoader,
                            arrayOf(TerminalCommandBlock::class.java),
                        ) { _, blockMethod, _ -> if (blockMethod.name == "getCommandStartOffset") commandStart else null }
                    } else {
                        null
                    }
                }

                else -> {
                    null
                }
            }
        } as TerminalBlocksModel

    private fun shellIntegration(): TerminalShellIntegration =
        Proxy.newProxyInstance(
            TerminalShellIntegration::class.java.classLoader,
            arrayOf(TerminalShellIntegration::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getOutputStatus" -> outputStatus
                "getBlocksModel" -> blocksModel()
                "addCommandExecutionListener" -> Unit
                else -> null
            }
        } as TerminalShellIntegration

    private val builder: TerminalSendTextBuilder =
        Proxy.newProxyInstance(
            TerminalSendTextBuilder::class.java.classLoader,
            arrayOf(TerminalSendTextBuilder::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "shouldExecute" -> {
                    executed += true
                    proxy
                }

                "send" -> {
                    typed += args[0] as String
                    Unit
                }

                else -> {
                    null
                }
            }
        } as TerminalSendTextBuilder

    private fun view(): TerminalView =
        Proxy.newProxyInstance(TerminalView::class.java.classLoader, arrayOf(TerminalView::class.java)) { proxy, method, args ->
            when (method.name) {
                "getCoroutineScope" -> {
                    viewScope
                }

                "getTitle" -> {
                    title
                }

                "getSessionState" -> {
                    sessionState
                }

                "getStartupOptionsDeferred" -> {
                    options
                }

                "getShellIntegrationDeferred" -> {
                    integration
                }

                "hasChildProcesses" -> {
                    duringChildQuery()
                    hasChildren
                }

                "createSendTextBuilder" -> {
                    builder
                }

                "getOutputModels" -> {
                    outputModels()
                }

                "getCurrentDirectory" -> {
                    reportedDirectory
                }

                "hashCode" -> {
                    System.identityHashCode(proxy)
                }

                "equals" -> {
                    proxy === args[0]
                }

                "toString" -> {
                    "view"
                }

                else -> {
                    null
                }
            }
        } as TerminalView

    private fun scopeOfTheTest(): CoroutineScope {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        Disposer.register(testRootDisposable) {
            scope.cancel()
            viewScope.cancel()
        }
        return scope
    }

    // The tab of a view, as the terminal plugin keeps it in the user data of the content.
    private fun tabContentOf(view: TerminalView): Content {
        val content = ContentFactory.getInstance().createContent(JLabel(), "tab", false)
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
        FakeTerminalTabs.register(project, testRootDisposable, tab)
        content.putUserData(TEST_TAB, tab)
        return content
    }

    // The terminal of a view that is a tab of the Terminal tool window, runs a plain shell with the shell integration of the IDE, and
    // nothing runs in it.
    private fun terminal(
        processType: TerminalProcessType = TerminalProcessType.SHELL,
        withIntegration: Boolean = true,
        inToolWindow: Boolean = true,
    ): TerminalHandle {
        val scope = scopeOfTheTest()
        val appeared = mutableListOf<TerminalHandle>()
        if (inToolWindow) {
            val toolWindow = ToolWindowManager.getInstance(project).getToolWindow("Terminal") ?: registerTerminalToolWindow()
            toolWindow.contentManager.addContent(tabContentOf(view()))
            appeared += IdeTerminalSource(project, scope, testRootDisposable).terminals()
        } else {
            IdeTerminalSource(project, scope, testRootDisposable).onTerminalAppeared { appeared += it }
            project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC).terminalViewCreated(view())
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        }
        options.complete(startupOptions(processType))
        if (withIntegration) integration.complete(shellIntegration())
        return appeared.single()
    }

    private fun registerTerminalToolWindow(): ToolWindow {
        val manager = ToolWindowManager.getInstance(project)

        @Suppress("DEPRECATION")
        val toolWindow = manager.registerToolWindow("Terminal") {}

        @Suppress("DEPRECATION")
        Disposer.register(testRootDisposable) { manager.unregisterToolWindow("Terminal") }
        return toolWindow
    }

    fun testNothingIsTypedInATerminalThatIsNoTabOfTheToolWindowAlthoughItsShellIsIdle() {
        val terminal = terminal(inToolWindow = false)

        assertFalse(terminal.inToolWindow)
        assertFalse(runBlocking { terminal.send("claude --continue") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testALineIsTypedAndRunInAShellThatWaitsForACommandAndInWhichNothingRuns() {
        val terminal = terminal()

        assertTrue(runBlocking { terminal.send("claude --continue") { true } })

        assertEquals(listOf("claude --continue"), typed)
        assertEquals("the line is run, and not only typed", listOf(true), executed)
    }

    // The tab leaves the tool window and returns before the question about the child processes is answered. The record is bound no more,
    // the location and the prompt look as before, and the line must not be typed.
    fun testNothingIsTypedWhenTheCallerWithdrawsItsConsentWhileTheShellIsAskedAboutChildProcesses() {
        val terminal = terminal()
        var bound = true
        duringChildQuery = { bound = false }

        assertFalse(runBlocking { terminal.send("claude --continue") { bound } })

        assertTrue("the tab is in the tool window and its prompt is ready, as before", terminal.inToolWindow)
        assertEquals(emptyList<String>(), typed)
    }

    fun testTheConsentOfTheCallerIsAskedBeforeTheQuestionAndAgainAfterItAndAtNoOtherPlace() {
        val terminal = terminal()
        var asked = 0
        duringChildQuery = { assertEquals("once before the question", 1, asked) }

        assertTrue(runBlocking { terminal.send("claude --continue") { asked++ >= 0 } })

        assertEquals("once before and once after the question", 2, asked)
        assertEquals(listOf("claude --continue"), typed)
    }

    fun testNothingIsTypedWhenSomethingRunsInTheShell() {
        val terminal = terminal()
        hasChildren = true

        assertFalse(runBlocking { terminal.send("claude --continue") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testNothingIsTypedWhenTheShellIntegrationSaysThatACommandRuns() {
        val terminal = terminal()
        outputStatus.value = TerminalOutputStatus.ExecutingCommand

        assertFalse(runBlocking { terminal.send("claude --continue") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testNothingIsTypedWhenTheTerminalIsAProgramAndNotAShell() {
        val terminal = terminal(TerminalProcessType.NON_SHELL)

        assertFalse(runBlocking { terminal.send("claude --continue") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testNothingIsTypedWhenTheSessionDoesNotRun() {
        val terminal = terminal()

        for (state in listOf(TerminalViewSessionState.NotStarted, TerminalViewSessionState.Terminated)) {
            sessionState.value = state

            assertFalse("$state", runBlocking { terminal.send("claude --continue") { true } })
        }
        assertEquals(emptyList<String>(), typed)
    }

    // Without the report of the shell integration there is no sign of a prompt: a shell can wait for input in a startup script, which has
    // no child process.
    fun testWithoutShellIntegrationNothingIsTypedWhateverRunsInTheShell() {
        val terminal = terminal(withIntegration = false)

        assertFalse(runBlocking { terminal.send("grok -c") { true } })
        hasChildren = true
        assertFalse(runBlocking { terminal.send("grok -c") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testNothingIsTypedWhenThePromptIsNotReadyYetAfterAnEarlierReport() {
        val terminal = terminal()
        outputStatus.value = TerminalOutputStatus.WaitingForPrompt

        assertFalse(runBlocking { terminal.send("grok -c") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testTheShellThatAsksForACommandAnswersTheWaitForThePromptAtOnce() {
        val terminal = terminal()

        assertTrue(runBlocking { terminal.awaitPrompt(10.seconds) })
    }

    fun testTheWaitForThePromptEndsWhenTheShellStartsToAskAndNotBefore() {
        val terminal = terminal()
        outputStatus.value = TerminalOutputStatus.ExecutingCommand

        val answer =
            runBlocking {
                val waiting = async { terminal.awaitPrompt(30.seconds) }
                yield()
                outputStatus.value = TerminalOutputStatus.TypingCommand
                waiting.await()
            }

        assertTrue(answer)
    }

    fun testTheWaitForThePromptEndsAtTheLimitWithNoAnswerWhenTheShellNeverAsks() {
        val terminal = terminal()
        outputStatus.value = TerminalOutputStatus.ExecutingCommand

        assertFalse(runBlocking { terminal.awaitPrompt(30.milliseconds) })
    }

    fun testTheWaitForThePromptEndsAtTheLimitWithNoAnswerWhenThereIsNoShellIntegration() {
        val terminal = terminal(withIntegration = false)

        assertFalse(runBlocking { terminal.awaitPrompt(30.milliseconds) })
    }

    fun testAShellThatRunsAnswersTheStartAtOnceAndOneThatStartsLaterAnswersWhenItRuns() {
        sessionState.value = TerminalViewSessionState.NotStarted
        val terminal = terminal()
        assertEquals(TerminalState.NOT_STARTED, terminal.state)

        val started =
            runBlocking {
                val waiting = async { terminal.start(30.seconds) }
                yield()
                sessionState.value = TerminalViewSessionState.Running
                waiting.await()
            }

        assertEquals("the restore started it", StartResult.STARTED, started)
        assertEquals(
            "it runs already, and the restore did not start it",
            StartResult.WAS_RUNNING,
            runBlocking { terminal.start(30.seconds) },
        )
    }

    fun testAShellThatDoesNotStartInTimeAnswersNoAndOneThatExitedAnswersNo() {
        sessionState.value = TerminalViewSessionState.NotStarted
        val terminal = terminal()

        assertEquals(StartResult.FAILED, runBlocking { terminal.start(30.milliseconds) })

        sessionState.value = TerminalViewSessionState.Terminated
        assertEquals(StartResult.FAILED, runBlocking { terminal.start(30.seconds) })
    }

    fun testATerminalAtItsPromptSaysSoAndNoOtherTerminalDoes() {
        val terminal = terminal()
        assertTrue(terminal.atPrompt)

        outputStatus.value = TerminalOutputStatus.ExecutingCommand
        assertFalse("a command runs", terminal.atPrompt)
        outputStatus.value = TerminalOutputStatus.WaitingForPrompt
        assertFalse("the prompt is not ready", terminal.atPrompt)
        outputStatus.value = TerminalOutputStatus.TypingCommand
        sessionState.value = TerminalViewSessionState.Terminated
        assertFalse("the shell exited", terminal.atPrompt)
    }

    fun testAProgramInPlaceOfAShellAndATerminalWithoutShellIntegrationAreNotAtAPrompt() {
        assertFalse(terminal(TerminalProcessType.NON_SHELL).atPrompt)
    }

    fun testATerminalWithoutShellIntegrationIsNotAtAPrompt() {
        assertFalse(terminal(withIntegration = false).atPrompt)
    }

    fun testATerminalOfTheEditorAreaIsNotAtAPrompt() {
        assertFalse(terminal(inToolWindow = false).atPrompt)
    }

    fun testTheDirectoryOfTheShellIsWhatTheShellIntegrationReportedAndNullBeforeTheFirstReport() {
        val terminal = terminal()

        assertEquals("/work/project", terminal.currentDirectory)
        reportedDirectory = ""
        assertNull(terminal.currentDirectory)
    }

    fun testALineIsTypedAtAnEmptyPromptAndRunWithItsOwnCall() {
        val terminal = terminal()

        assertTrue(runBlocking { terminal.sendToEmptyPrompt("claude") { true } })

        assertEquals(listOf("claude"), typed)
        assertEquals(listOf(true), executed)
    }

    // What the user typed must be neither run nor lost: the line would be added to it and run with it.
    fun testNothingIsTypedAtAPromptThatHoldsTypedText() {
        val terminal = terminal()
        screenAfterPrompt = "git sta"

        assertFalse(runBlocking { terminal.sendToEmptyPrompt("claude") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testSpacesAfterThePromptAreNoTypedText() {
        val terminal = terminal()
        screenAfterPrompt = "   \n  "

        assertTrue(runBlocking { terminal.sendToEmptyPrompt("claude") { true } })

        assertEquals(listOf("claude"), typed)
    }

    // The user types while the shell is asked about its child processes, which is the one place where the call suspends.
    fun testTextThatIsTypedWhileTheShellIsAskedAboutChildProcessesIsStillSeen() {
        val terminal = terminal()
        duringChildQuery = { screenAfterPrompt = "ls" }

        assertFalse(runBlocking { terminal.sendToEmptyPrompt("claude") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testNothingIsTypedWhenWhatIsTypedCannotBeTold() {
        val terminal = terminal()

        commandStart = null
        assertFalse("the command has not begun", runBlocking { terminal.sendToEmptyPrompt("claude") { true } })
        commandStart = offset(10)
        activeBlockIsCommand = false
        assertFalse("there is no command block", runBlocking { terminal.sendToEmptyPrompt("claude") { true } })
        activeBlockIsCommand = true
        fullScreenProgram = true
        assertFalse("a full-screen program", runBlocking { terminal.sendToEmptyPrompt("claude") { true } })
        fullScreenProgram = false
        screenFails = true
        assertFalse("the screen cannot be read", runBlocking { terminal.sendToEmptyPrompt("claude") { true } })
        screenFails = false
        commandStart = offset(500)
        assertFalse("the command starts after the end of the screen", runBlocking { terminal.sendToEmptyPrompt("claude") { true } })

        assertEquals(emptyList<String>(), typed)
    }

    fun testTheSameGuardsOfTheRestoreHoldForALineToAnEmptyPrompt() {
        val terminal = terminal()

        outputStatus.value = TerminalOutputStatus.ExecutingCommand
        assertFalse(runBlocking { terminal.sendToEmptyPrompt("claude") { true } })
        outputStatus.value = TerminalOutputStatus.TypingCommand
        hasChildren = true
        assertFalse(runBlocking { terminal.sendToEmptyPrompt("claude") { true } })
        hasChildren = false
        assertFalse(runBlocking { terminal.sendToEmptyPrompt("claude") { false } })

        assertEquals(emptyList<String>(), typed)
    }
}
