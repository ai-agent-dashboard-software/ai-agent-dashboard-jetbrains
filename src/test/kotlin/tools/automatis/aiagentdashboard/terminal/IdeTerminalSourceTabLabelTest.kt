package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.plugins.terminal.TerminalOptionsProvider
import org.jetbrains.plugins.terminal.session.TerminalStartupOptions
import org.jetbrains.plugins.terminal.settings.TerminalApplicationTitleShowingMode
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import org.jetbrains.plugins.terminal.util.TerminalTitleUtils.buildSettingsAwareTitle
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandBlock
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandExecutionListener
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandFinishedEvent
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalOutputStatus
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalShellIntegration
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardHiddenProjects
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import javax.swing.JLabel
import kotlin.coroutines.CoroutineContext

/**
 * The first label of a terminal that exists before the plugin attaches.
 *
 * The source makes it from the present title and from the start options and the shell integration that are available at
 * the attach. This is the label that the tab gets at its next update: [updateTabNameOnTitleChange] makes the label of a
 * [Content] the way the Terminal tool window does, from the title and the inputs that exist at its trigger. Until then the
 * tab can show an older label, because it throttles its updates (the platform's delay is 300 milliseconds) and does not
 * update when an input completes. A terminal that was open before the plugin was installed, updated or enabled has both
 * inputs already at the attach, and the tab does not read them again, so the source reads them at the attach. The tests
 * compare the label with the tab where the tab has made its label from the same inputs.
 */
class IdeTerminalSourceTabLabelTest : BasePlatformTestCase() {
    private val title = TerminalTitle()
    private val options = CompletableDeferred<TerminalStartupOptions>()
    private val integration = CompletableDeferred<TerminalShellIntegration>()
    private val outputStatus = MutableStateFlow<TerminalOutputStatus>(TerminalOutputStatus.TypingCommand)

    // A view that the test builds is announced to every listener of the project, which includes listeners of other plugins
    // that cannot read a stand-in. A failure of such a listener must not end the scope of the view and so the terminal.
    private val commandListeners = CopyOnWriteArrayList<TerminalCommandExecutionListener>()
    private val viewScope = CoroutineScope(SupervisorJob() + CoroutineExceptionHandler { _, _ -> })
    private lateinit var tab: Content

    // The scope of the plugin's service runs its coroutines on a pool, after the call that launched them returns. This
    // dispatcher holds them until the test runs them, so a test sees the terminal as it is when the source attaches.
    private val sourceDispatcher = QueuedDispatcher()
    private val settings get() = TerminalOptionsProvider.instance

    private var savedShow = false
    private lateinit var savedMode: TerminalApplicationTitleShowingMode

    override fun setUp() {
        super.setUp()
        tab = ContentFactory.getInstance().createContent(JLabel(), TAB_NAME_BEFORE_THE_FIRST_LABEL, false)
        savedShow = settings.showApplicationTitle
        savedMode = settings.applicationTitleShowingMode
        settings.showApplicationTitle = true
        settings.applicationTitleShowingMode = TerminalApplicationTitleShowingMode.WHEN_COMMAND_RUNNING
        Disposer.register(testRootDisposable) {
            viewScope.cancel()
            settings.showApplicationTitle = savedShow
            settings.applicationTitleShowingMode = savedMode
        }
    }

    private fun startupOptions(processType: TerminalProcessType): TerminalStartupOptions =
        Proxy.newProxyInstance(
            TerminalStartupOptions::class.java.classLoader,
            arrayOf(TerminalStartupOptions::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getProcessType" -> processType
                else -> null
            }
        } as TerminalStartupOptions

    private fun shellIntegration(): TerminalShellIntegration =
        Proxy.newProxyInstance(
            TerminalShellIntegration::class.java.classLoader,
            arrayOf(TerminalShellIntegration::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getOutputStatus" -> outputStatus
                "addCommandExecutionListener" -> commandListeners += args[1] as TerminalCommandExecutionListener
                else -> null
            }
        } as TerminalShellIntegration

    private fun finishedCommand(): TerminalCommandFinishedEvent =
        Proxy.newProxyInstance(
            TerminalCommandFinishedEvent::class.java.classLoader,
            arrayOf(TerminalCommandFinishedEvent::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getCommandBlock" -> {
                    Proxy.newProxyInstance(
                        TerminalCommandBlock::class.java.classLoader,
                        arrayOf(TerminalCommandBlock::class.java),
                    ) { _, _, _ -> null }
                }

                else -> {
                    null
                }
            }
        } as TerminalCommandFinishedEvent

    private fun view(): TerminalView =
        Proxy.newProxyInstance(TerminalView::class.java.classLoader, arrayOf(TerminalView::class.java)) { proxy, method, args ->
            when (method.name) {
                "getCoroutineScope" -> viewScope
                "getTitle" -> title
                "getSessionState" -> MutableStateFlow<TerminalViewSessionState>(TerminalViewSessionState.Running)
                "getStartupOptionsDeferred" -> options
                "getShellIntegrationDeferred" -> integration
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args[0]
                "toString" -> "view"
                else -> null
            }
        } as TerminalView

    /** The tab of the terminal exists, and has shown its label, before any source exists. */
    private fun tabThatShowsItsLabel(view: TerminalView) {
        // The function is internal to the terminal plugin, so a test reaches it by name. It is the oracle of this test and
        // not a part of the plugin: when the platform changes it, the test fails here and says so.
        Class
            .forName("com.intellij.terminal.frontend.toolwindow.impl.TerminalTitleUpdatingKt")
            .getMethod("updateTabNameOnTitleChange", TerminalView::class.java, Content::class.java, CoroutineScope::class.java)
            .invoke(null, view, tab, viewScope)
        PlatformTestUtil.waitWithEventsDispatching(
            "the tab did not show a label",
            { tab.displayName != TAB_NAME_BEFORE_THE_FIRST_LABEL },
            TIMEOUT_SECONDS,
        )
    }

    private fun attachedTerminal(view: TerminalView): TerminalHandle {
        val scope = CoroutineScope(SupervisorJob() + sourceDispatcher)
        Disposer.register(testRootDisposable) { scope.cancel() }
        val appeared = mutableListOf<TerminalHandle>()
        IdeTerminalSource(project, scope, testRootDisposable).onTerminalAppeared { appeared += it }
        project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC).terminalViewCreated(view)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        return appeared.single()
    }

    fun testTheFirstLabelOfAProgramThatIsNotAShellIsMadeFromItsStartOptionsWhenTheSourceAttachesLater() {
        title.change {
            defaultTitle = "Local"
            applicationTitle = "build 42%"
        }
        options.complete(startupOptions(TerminalProcessType.NON_SHELL))
        val view = view()
        tabThatShowsItsLabel(view)
        assertFalse(
            "the scenario must make the label depend on the inputs",
            title.buildSettingsAwareTitle(false) == tab.displayName,
        )

        val terminal = attachedTerminal(view)

        assertEquals("the first label of the terminal", tab.displayName, terminal.title)
        sourceDispatcher.runQueued()
        assertEquals("after the source has read the rest", tab.displayName, terminal.title)
    }

    fun testTheFirstLabelOfAShellWithARunningCommandIsMadeFromItsShellIntegrationWhenTheSourceAttachesLater() {
        title.change {
            defaultTitle = "Local"
            applicationTitle = "npm test"
        }
        options.complete(startupOptions(TerminalProcessType.SHELL))
        outputStatus.value = TerminalOutputStatus.ExecutingCommand
        integration.complete(shellIntegration())
        val view = view()
        tabThatShowsItsLabel(view)
        assertFalse(
            "the scenario must make the label depend on the inputs",
            title.buildSettingsAwareTitle(false) == tab.displayName,
        )

        val terminal = attachedTerminal(view)

        assertEquals("the first label of the terminal", tab.displayName, terminal.title)
        sourceDispatcher.runQueued()
        assertEquals("after the source has read the rest", tab.displayName, terminal.title)
    }

    fun testTheFirstLabelOfAShellThatWaitsForACommandHasNoApplicationTitleWhenTheSourceAttachesLater() {
        title.change {
            defaultTitle = "Local"
            applicationTitle = "last program"
        }
        options.complete(startupOptions(TerminalProcessType.SHELL))
        integration.complete(shellIntegration())
        val view = view()
        tabThatShowsItsLabel(view)

        val terminal = attachedTerminal(view)

        assertEquals("the first label of the terminal", tab.displayName, terminal.title)
        assertEquals("Local", terminal.title)
        sourceDispatcher.runQueued()
        assertEquals("after the source has read the rest", tab.displayName, terminal.title)
    }

    fun testTheFirstLabelOfATerminalThatIsStillStartingIsMadeWithoutInputs() {
        title.change {
            defaultTitle = "Local"
            applicationTitle = "build 42%"
        }
        val view = view()
        tabThatShowsItsLabel(view)

        val terminal = attachedTerminal(view)

        assertEquals("the first label of the terminal", tab.displayName, terminal.title)
        assertEquals("Local", terminal.title)
        sourceDispatcher.runQueued()
        assertEquals("after the source has read the rest", tab.displayName, terminal.title)
    }

    fun testTheLabelStillFollowsTheTitleAfterATitleChangeAndARename() {
        title.change {
            defaultTitle = "Local"
            applicationTitle = "build 42%"
        }
        options.complete(startupOptions(TerminalProcessType.NON_SHELL))
        val view = view()
        tabThatShowsItsLabel(view)
        val terminal = attachedTerminal(view)
        sourceDispatcher.runQueued()

        title.change { applicationTitle = "build 43%" }
        assertEquals("after the program set another title", "build 43%", terminal.title)

        title.change { userDefinedTitle = "Deploy" }
        assertEquals("after a rename of the tab", "Deploy", terminal.title)
    }

    fun testTheEndOfACommandUpdatesTheLabelOfATerminalThatExistedBeforeTheSourceAttached() {
        title.change {
            defaultTitle = "Local"
            applicationTitle = "npm test"
        }
        options.complete(startupOptions(TerminalProcessType.SHELL))
        outputStatus.value = TerminalOutputStatus.ExecutingCommand
        integration.complete(shellIntegration())
        val view = view()
        tabThatShowsItsLabel(view)
        val terminal = attachedTerminal(view)
        sourceDispatcher.runQueued()
        assertEquals("npm test", terminal.title)

        outputStatus.value = TerminalOutputStatus.TypingCommand
        // Other plugins listen to the same integration and cannot read a stand-in, and the failure of one must not stop the rest.
        commandListeners.forEach { runCatching { it.commandFinished(finishedCommand()) } }

        assertEquals("Local", terminal.title)
    }

    fun testACommandThatEndedInTheShellIsKnownAsRanAndTheChangeIsAnnounced() {
        options.complete(startupOptions(TerminalProcessType.SHELL))
        integration.complete(shellIntegration())
        val view = view()
        tabThatShowsItsLabel(view)
        val terminal = attachedTerminal(view)
        sourceDispatcher.runQueued()
        var announced = 0
        terminal.onChanged { announced++ }
        assertFalse("nothing ran in the shell yet", terminal.commandRan)

        commandListeners.forEach { runCatching { it.commandFinished(finishedCommand()) } }

        assertTrue(terminal.commandRan)
        assertTrue("the change reaches the tracker", announced > 0)
    }

    // The tab makes its label at a trigger (a title change, the end of a command) and does not make it again when the start
    // options complete. The first label of the terminal is made from the title and the inputs that are available at the attach,
    // so it can differ from the older label that the tab still shows. The tab gets the label at its next update.
    fun testTheOptionsThatCompletedAfterTheLastLabelOfTheTabAreInTheFirstLabelOfTheTerminal() {
        title.change {
            defaultTitle = "Local"
            applicationTitle = "build 42%"
        }
        val view = view()
        tabThatShowsItsLabel(view)
        assertEquals("Local", tab.displayName)
        options.complete(startupOptions(TerminalProcessType.NON_SHELL))
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals("the tab does not make its label again when the options complete", "Local", tab.displayName)

        val terminal = attachedTerminal(view)

        assertEquals("the label that the options give", "build 42%", terminal.title)
        sourceDispatcher.runQueued()
        assertEquals("build 42%", terminal.title)

        title.change { applicationTitle = "build 43%" }
        assertEquals("build 43%", terminal.title)
        PlatformTestUtil.waitWithEventsDispatching(
            "the tab did not catch up",
            { tab.displayName == "build 43%" },
            TIMEOUT_SECONDS,
        )
        assertEquals("the tab catches up at its next update", tab.displayName, terminal.title)
    }

    // The tab throttles its updates, so a title that changed shortly before the source attached can be not yet in the tab. The
    // first label of the terminal is made from the title that exists now, and the tab gets it at its next update.
    fun testATitleThatChangedBeforeTheTabUpdatedIsInTheFirstLabelOfTheTerminal() {
        title.change {
            defaultTitle = "Local"
            applicationTitle = "build 42%"
        }
        options.complete(startupOptions(TerminalProcessType.NON_SHELL))
        val view = view()
        tabThatShowsItsLabel(view)
        assertEquals("build 42%", tab.displayName)

        title.change { applicationTitle = "build 43%" }
        val terminal = attachedTerminal(view)

        assertEquals("build 43%", terminal.title)
        sourceDispatcher.runQueued()
        assertEquals("build 43%", terminal.title)
        PlatformTestUtil.waitWithEventsDispatching(
            "the tab did not catch up",
            { tab.displayName == "build 43%" },
            TIMEOUT_SECONDS,
        )
        assertEquals("the tab catches up at its next update", tab.displayName, terminal.title)
    }

    // The platform shortens the title that a program sets (in the middle, to 30 characters) in the label that it makes, and the
    // terminal has the label that the platform function makes, so the label is shortened and no other text is shown.
    fun testALongApplicationTitleIsShortenedInTheFirstLabelOfTheTerminal() {
        val longTitle = "a-program-title-that-is-much-longer-than-the-tab-label-can-hold"
        title.change {
            defaultTitle = "Local"
            applicationTitle = longTitle
        }
        options.complete(startupOptions(TerminalProcessType.NON_SHELL))
        val view = view()
        tabThatShowsItsLabel(view)
        assertTrue("the scenario must make the tab shorten the title", tab.displayName.length < longTitle.length)

        val terminal = attachedTerminal(view)

        assertEquals(tab.displayName, terminal.title)
        sourceDispatcher.runQueued()
        assertEquals(tab.displayName, terminal.title)
    }

    // The plugin never stores or logs the text of a title: the label is read from the view and kept in memory only.
    fun testReadingTheLabelStoresAndLogsNothingAboutTheTitle() {
        val secret = "secret-program-title-7731"
        val storedBefore = listOf(service<AiAgentDashboardExpansionState>().state, service<AiAgentDashboardHiddenProjects>().state)
        val logged = CopyOnWriteArrayList<String>()
        val handler =
            object : Handler() {
                override fun publish(record: LogRecord) {
                    logged += listOf(record.message, record.thrown?.stackTraceToString()).filterNotNull()
                }

                override fun flush() = Unit

                override fun close() = Unit
            }
        val root = Logger.getLogger("")
        root.addHandler(handler)
        try {
            title.change {
                defaultTitle = "Local"
                applicationTitle = secret
            }
            options.complete(startupOptions(TerminalProcessType.NON_SHELL))
            val view = view()
            tabThatShowsItsLabel(view)
            val terminal = attachedTerminal(view)
            sourceDispatcher.runQueued()
            title.change { applicationTitle = secret + "-2" }
            title.change { userDefinedTitle = secret + "-renamed" }
            assertTrue(terminal.title.contains(secret))
        } finally {
            root.removeHandler(handler)
        }

        assertEquals(
            storedBefore,
            listOf(service<AiAgentDashboardExpansionState>().state, service<AiAgentDashboardHiddenProjects>().state),
        )
        assertTrue("nothing is logged about the title: $logged", logged.none { it.contains(secret) })
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = ConcurrentLinkedQueue<Runnable>()

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            queue += block
        }

        fun runQueued() {
            while (true) queue.poll()?.run() ?: return
        }
    }

    private companion object {
        const val TAB_NAME_BEFORE_THE_FIRST_LABEL = "tab name before the first label"
        const val TIMEOUT_SECONDS = 10
    }
}
