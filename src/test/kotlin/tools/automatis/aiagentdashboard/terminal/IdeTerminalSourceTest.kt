package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.terminal.ui.TerminalWidget
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManager
import com.intellij.ui.content.impl.ContentImpl
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import tools.automatis.aiagentdashboard.model.TerminalState
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.JLabel
import kotlin.concurrent.thread

/**
 * The tab handling of [IdeTerminalSource] that needs no terminal shell: a restored tab has a tool window content and
 * no view. The headless tool window manager stands in for the Terminal tool window, except in the tests that need a
 * tool window with a content manager that does not exist yet ([LazyTerminalToolWindow]).
 */
class IdeTerminalSourceTest : BasePlatformTestCase() {
    private val appeared = mutableListOf<TerminalHandle>()

    private fun createSource(): IdeTerminalSource {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        val source = IdeTerminalSource(project, scope, testRootDisposable)
        source.onTerminalAppeared { appeared += it }
        return source
    }

    private fun registerTerminalToolWindow(): ToolWindow {
        val manager = ToolWindowManager.getInstance(project)

        @Suppress("DEPRECATION")
        val toolWindow = manager.registerToolWindow("Terminal") {}

        @Suppress("DEPRECATION")
        Disposer.register(testRootDisposable) { manager.unregisterToolWindow("Terminal") }
        return toolWindow
    }

    private fun restoredTab(title: String): Content = ContentFactory.getInstance().createContent(JLabel(), title, false)

    /** A content as the Classic terminal engine creates it: a content that maps to a classic terminal widget. */
    private fun classicTab(title: String): Content {
        val key =
            TerminalToolWindowManager::class.java
                .getDeclaredField("TERMINAL_WIDGET_KEY")
                .apply { isAccessible = true }
                .get(null)

        @Suppress("UNCHECKED_CAST")
        key as Key<TerminalWidget>
        val widget =
            Proxy.newProxyInstance(TerminalWidget::class.java.classLoader, arrayOf(TerminalWidget::class.java)) { proxy, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args[0]
                    "toString" -> "classic widget"
                    else -> null
                }
            } as TerminalWidget
        return restoredTab(title).also { it.putUserData(key, widget) }
    }

    fun testAProjectWithoutTheTerminalToolWindowHasNoTerminals() {
        assertTrue(createSource().terminals().isEmpty())
    }

    fun testTheSourceDoesNotCreateTheContentManagerOfTheTerminalToolWindowAndAttachesWhenItIsShown() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val source = createSource()

        assertTrue(source.terminals().isEmpty())
        assertNull(terminal.toolWindow.contentManagerIfCreated)
        assertFalse("the source asked the tool window for its content manager", terminal.contentManagerCreated)

        terminal.contentManager.addContent(restoredTab("Restored"))
        assertTrue("the source is not attached before the tool window is shown", appeared.isEmpty())
        terminal.show()

        assertEquals(listOf("Restored"), appeared.map { it.title })
        terminal.contentManager.addContent(restoredTab("Later"))
        assertEquals(listOf("Restored", "Later"), appeared.map { it.title })
        assertEquals(appeared, source.terminals())
    }

    fun testATabOfTheClassicEngineIsNotListed() {
        val toolWindow = registerTerminalToolWindow()
        toolWindow.contentManager.addContent(classicTab("Classic"))
        toolWindow.contentManager.addContent(restoredTab("Restored"))
        val source = createSource()
        assertEquals(listOf("Restored"), source.terminals().map { it.title })

        toolWindow.contentManager.addContent(classicTab("Classic later"))
        toolWindow.contentManager.addContent(restoredTab("Restored later"))

        assertEquals(listOf("Restored", "Restored later"), source.terminals().map { it.title })
        assertEquals(listOf("Restored", "Restored later"), appeared.map { it.title })
    }

    fun testARestoredTabFollowsItsRenaming() {
        val toolWindow = registerTerminalToolWindow()
        val tab = restoredTab("Build")
        toolWindow.contentManager.addContent(tab)
        val terminal = createSource().terminals().single()
        var changed = 0
        terminal.onChanged { changed++ }

        tab.displayName = "Deploy"

        assertEquals("Deploy", terminal.title)
        assertEquals(1, changed)
        assertEquals(TerminalState.NOT_STARTED, terminal.state)
    }

    fun testAClosedRestoredTabStopsFollowingItsContent() {
        val toolWindow = registerTerminalToolWindow()
        val tab = restoredTab("Build")
        toolWindow.contentManager.addContent(tab)
        val terminal = createSource().terminals().single()
        var changed = 0
        terminal.onChanged { changed++ }

        toolWindow.contentManager.removeContent(tab, true)
        tab.displayName = "Deploy"

        assertEquals(0, changed)
        assertEquals("Build", terminal.title)
    }

    fun testARestoredTabThatIsDisposedWithoutBeingRemovedIsClosed() {
        val toolWindow = registerTerminalToolWindow()
        val tab = restoredTab("Build")
        toolWindow.contentManager.addContent(tab)
        val source = createSource()
        val terminal = source.terminals().single()
        var closed = 0
        terminal.onClosed { closed++ }

        // The tab moves to the editor area, which is a temporary removal, and is closed there before it was shown.
        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        toolWindow.contentManager.removeContent(tab, false)
        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, null)
        assertEquals(0, closed)
        Disposer.dispose(tab)

        assertEquals(1, closed)
        assertTrue(source.terminals().isEmpty())
    }

    // Disposer.disposeChildren is platform internal. With a predicate that never accepts, it only lists the direct
    // children of the content. A child of the plugin stays registered in the content, and keeps the plugin's class
    // loader alive after an unload, unless the source removes it.
    fun testDisposingTheSourceLeavesNothingOfTheSourceInTheDisposerTreeOfARestoredTab() {
        val toolWindow = registerTerminalToolWindow()
        val tab = restoredTab("Build")
        toolWindow.contentManager.addContent(tab)
        val parent = Disposer.newDisposable(testRootDisposable)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        val source = IdeTerminalSource(project, scope, parent)
        val terminal = source.terminals().single()
        var changed = 0
        var closed = 0
        terminal.onChanged { changed++ }
        terminal.onClosed { closed++ }
        assertEquals("a following source registers one child in the content", 1, childrenOfTheSource(tab).size)

        Disposer.dispose(parent)
        tab.displayName = "Deploy"

        assertEquals("the source leaves a child in the content", emptyList<String>(), childrenOfTheSource(tab))
        Disposer.dispose(tab)
        assertEquals("the renaming is not followed", 0, changed)
        assertEquals("the disposal of the content is not followed", 0, closed)
    }

    private fun childrenOfTheSource(content: Content): List<String> {
        val children = mutableListOf<String>()
        Disposer.disposeChildren(content) { child ->
            if (child.javaClass.name.startsWith(SOURCE_CLASS_PREFIX)) children += child.javaClass.name
            false
        }
        return children
    }

    // A view is reported from a thread of the terminal plugin, and its adoption waits in the event queue. The source
    // can end before that: a project that closes disposes its services at once.
    fun testAViewThatIsReportedBeforeTheSourceEndsIsNotAdoptedAfterwards() {
        val failures = CopyOnWriteArrayList<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, failure -> failures += failure })
        Disposer.register(testRootDisposable) { scope.cancel() }
        val parent = Disposer.newDisposable(testRootDisposable)
        val source = IdeTerminalSource(project, scope, parent)
        source.onTerminalAppeared { appeared += it }

        thread { project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC).terminalViewCreated(endedView()) }.join()
        Disposer.dispose(parent)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(emptyList<Throwable>(), failures.toList())
        assertTrue(appeared.isEmpty())
    }

    /**
     * A view whose coroutine scope has ended. Every listener of the project's message bus gets the view, the ones of
     * other plugins and the registered terminal service too, so it has what they read and nothing runs on it.
     */
    private fun endedView(): TerminalView {
        val ended = CoroutineScope(Job().apply { cancel() })
        val title = TerminalTitle()
        val sessionState = MutableStateFlow<TerminalViewSessionState>(TerminalViewSessionState.NotStarted)
        return Proxy.newProxyInstance(TerminalView::class.java.classLoader, arrayOf(TerminalView::class.java)) { proxy, method, args ->
            when (method.name) {
                "getCoroutineScope" -> ended
                "getTitle" -> title
                "getSessionState" -> sessionState
                "getStartupOptionsDeferred", "getShellIntegrationDeferred" -> CompletableDeferred<Nothing>()
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args[0]
                "toString" -> "ended view"
                else -> null
            }
        } as TerminalView
    }

    fun testALaterTitleUpdateIsNotOverwrittenByAnEarlierOneThatReadItsInputBeforeTheChange() {
        val toolWindow = registerTerminalToolWindow()
        val reading = AtomicBoolean(false)
        val read = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        // ContentImpl is a platform impl class (it can change): the Content interface cannot pause the read of a name.
        val tab =
            object : ContentImpl(JLabel(), "Start", false) {
                override fun getDisplayName(): String {
                    val value = super.getDisplayName()
                    if (reading.compareAndSet(true, false)) {
                        read.countDown()
                        proceed.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    }
                    return value
                }
            }
        toolWindow.contentManager.addContent(tab)
        val terminal = createSource().terminals().single()

        // The first update reads "First" and stops before it writes. The second one is a later change.
        reading.set(true)
        val first = thread { tab.displayName = "First" }
        assertTrue(read.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
        val second = thread { tab.displayName = "Second" }
        // Without the serialisation the second update finishes at once; with it, it waits for the first one.
        while (second.isAlive && second.state != Thread.State.BLOCKED) Thread.onSpinWait()
        proceed.countDown()
        first.join()
        second.join()

        assertEquals("Second", terminal.title)
    }

    fun testARestoredTabIsListedAsNotStartedWithItsLabel() {
        val toolWindow = registerTerminalToolWindow()
        toolWindow.contentManager.addContent(restoredTab("Build"))
        toolWindow.contentManager.addContent(restoredTab("Agent"))

        val terminals = createSource().terminals()

        assertEquals(listOf("Build", "Agent"), terminals.map { it.title })
        assertTrue(terminals.all { it.state == TerminalState.NOT_STARTED })
    }

    fun testARestoredTabThatAppearsLaterIsReported() {
        val toolWindow = registerTerminalToolWindow()
        val source = createSource()
        assertTrue(source.terminals().isEmpty())

        toolWindow.contentManager.addContent(restoredTab("Late"))

        assertEquals(listOf("Late"), appeared.map { it.title })
        assertEquals(appeared, source.terminals())
    }

    fun testRemovingARestoredTabClosesItsTerminal() {
        val toolWindow = registerTerminalToolWindow()
        val tab = restoredTab("Build")
        toolWindow.contentManager.addContent(tab)
        val source = createSource()
        val terminal = source.terminals().single()
        var closed = 0
        terminal.onClosed { closed++ }

        toolWindow.contentManager.removeContent(tab, true)

        assertEquals(1, closed)
        assertTrue(source.terminals().isEmpty())
    }

    fun testATemporaryRemovalIsAMoveAndNotAClose() {
        val toolWindow = registerTerminalToolWindow()
        val tab = restoredTab("Build")
        toolWindow.contentManager.addContent(tab)
        val source = createSource()
        val terminal = source.terminals().single()
        var closed = 0
        terminal.onClosed { closed++ }

        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        toolWindow.contentManager.removeContent(tab, false)
        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, null)
        assertEquals(0, closed)
        assertEquals(listOf(terminal), source.terminals())

        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        toolWindow.contentManager.addContent(tab)
        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, null)

        assertEquals("the returning tab keeps its handle", listOf(terminal), source.terminals())
        assertEquals(0, closed)
    }

    fun testTheTerminalOfAClosedTabIsClosedOnceAndAlreadyClosedHandlesReportAtOnce() {
        val toolWindow = registerTerminalToolWindow()
        val tab = restoredTab("Build")
        toolWindow.contentManager.addContent(tab)
        val terminal = createSource().terminals().single()

        toolWindow.contentManager.removeContent(tab, true)
        var late = 0
        terminal.onClosed { late++ }

        assertEquals(1, late)
    }

    fun testDisposingTheSourceStopsTheEventsOfTheToolWindow() {
        val toolWindow = registerTerminalToolWindow()
        val parent = Disposer.newDisposable(testRootDisposable)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        val source = IdeTerminalSource(project, scope, parent)
        source.onTerminalAppeared { appeared += it }
        assertTrue(source.terminals().isEmpty())

        Disposer.dispose(parent)
        toolWindow.contentManager.addContent(restoredTab("After"))

        assertTrue(appeared.isEmpty())
    }

    // A view is reported from a thread of the terminal plugin, and its source attaches on that thread. The source can
    // end meanwhile: a late attach must not register in the disposed source.
    fun testAnAttachAfterTheSourceEndsRegistersNothingAndFailsNothing() {
        val toolWindow = registerTerminalToolWindow()
        val parent = Disposer.newDisposable(testRootDisposable)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        val source = IdeTerminalSource(project, scope, parent)
        source.onTerminalAppeared { appeared += it }
        Disposer.dispose(parent)

        assertTrue(source.terminals().isEmpty())
        toolWindow.contentManager.addContent(restoredTab("After"))

        assertTrue(appeared.isEmpty())
    }

    fun testFocusSelectsTheRestoredTabAndNoOtherTab() {
        val toolWindow = registerTerminalToolWindow()
        val first = restoredTab("First")
        val second = restoredTab("Second")
        toolWindow.contentManager.addContent(first)
        toolWindow.contentManager.addContent(second)
        val terminals = createSource().terminals()
        assertSame(first, toolWindow.contentManager.selectedContent)

        focusNow(terminals.single { it.title == "Second" })

        assertSame(second, toolWindow.contentManager.selectedContent)
    }

    // A split pane has its own content manager, and the manager of the tool window does not hold the content. The
    // test looks at the arguments of the selection, not at the keyboard focus that the platform moves later.
    fun testFocusSelectsTheTabInTheManagerThatHoldsItAndPassesTheFocusFlag() {
        val toolWindow = registerTerminalToolWindow()
        val pane = restoredTab("Pane")
        toolWindow.contentManager.addContent(restoredTab("Tab"))
        toolWindow.contentManager.addContent(pane)
        val terminal = createSource().terminals().single { it.title == "Pane" }
        val holder = SelectionRecorder()
        (pane as ContentImpl).setManager(holder.manager)

        focusNow(terminal)

        assertEquals(listOf(listOf(pane, true)), holder.selections)
        assertEquals("Tab", toolWindow.contentManager.selectedContent?.displayName)
    }

    // The tool window runs the runnable of an activation later, when it is shown.
    fun testFocusSelectsTheTabOnlyWhenTheActivationRuns() {
        val terminalToolWindow = LazyTerminalToolWindow.install(project, testRootDisposable)
        val first = restoredTab("First")
        val second = restoredTab("Second")
        terminalToolWindow.contentManager.addContent(first)
        terminalToolWindow.contentManager.addContent(second)
        terminalToolWindow.show()
        val terminal = createSource().terminals().single { it.title == "Second" }

        focusNow(terminal)

        assertEquals(1, terminalToolWindow.activations)
        assertSame("nothing is selected before the activation runs", first, terminalToolWindow.contentManager.selectedContent)

        terminalToolWindow.runActivations()

        assertSame(second, terminalToolWindow.contentManager.selectedContent)
    }

    fun testFocusDoesNotActivateAnActiveToolWindowAndSelectsAtOnce() {
        val terminalToolWindow = LazyTerminalToolWindow.install(project, testRootDisposable)
        val first = restoredTab("First")
        val second = restoredTab("Second")
        terminalToolWindow.contentManager.addContent(first)
        terminalToolWindow.contentManager.addContent(second)
        terminalToolWindow.show()
        val terminals = createSource().terminals()
        terminalToolWindow.contentManager.setSelectedContent(second)
        terminalToolWindow.active = true

        focusNow(terminals.single { it.title == "First" })

        assertEquals("an active tool window is not activated", 0, terminalToolWindow.activations)
        assertSame(first, terminalToolWindow.contentManager.selectedContent)
    }

    // A pending activation can run after the terminal closed: the tab is gone, and so is the manager that held it.
    fun testTheActivationDoesNothingWhenTheTerminalClosedBeforeItRuns() {
        val terminalToolWindow = LazyTerminalToolWindow.install(project, testRootDisposable)
        val closing = restoredTab("Closing")
        terminalToolWindow.contentManager.addContent(restoredTab("Staying"))
        terminalToolWindow.contentManager.addContent(closing)
        terminalToolWindow.show()
        val terminal = createSource().terminals().single { it.title == "Closing" }
        val holder = SelectionRecorder()
        (closing as ContentImpl).setManager(holder.manager)
        focusNow(terminal)
        assertEquals(1, terminalToolWindow.activations)

        terminalToolWindow.contentManager.removeContent(closing, true)
        // Still in the manager that it was in, so that only the end of the terminal stops the selection.
        closing.setManager(holder.manager)
        terminalToolWindow.runActivations()

        assertEquals(emptyList<List<Any?>>(), holder.selections)
        assertEquals("Staying", terminalToolWindow.contentManager.selectedContent?.displayName)
    }

    // The content leaves its manager without the end of the terminal when the tab moves, for example to the editor area.
    fun testTheActivationDoesNothingWhenTheContentLeftItsManagerBeforeItRuns() {
        val terminalToolWindow = LazyTerminalToolWindow.install(project, testRootDisposable)
        val moving = restoredTab("Moving")
        terminalToolWindow.contentManager.addContent(restoredTab("Staying"))
        terminalToolWindow.contentManager.addContent(moving)
        terminalToolWindow.show()
        val terminal = createSource().terminals().single { it.title == "Moving" }
        val holder = SelectionRecorder()
        (moving as ContentImpl).setManager(holder.manager)
        focusNow(terminal)

        moving.setManager(null)
        terminalToolWindow.runActivations()

        assertEquals(emptyList<List<Any?>>(), holder.selections)
        assertEquals("Staying", terminalToolWindow.contentManager.selectedContent?.displayName)
    }

    // The activation is a call of the platform too, and it is made in a later turn of the event queue: a terminal that ended, a tab that moved or a
    // source that ended by then is not activated.
    fun testTheToolWindowIsNotActivatedWhenTheTerminalClosedBeforeTheTurnOfTheCall() {
        val terminalToolWindow = LazyTerminalToolWindow.install(project, testRootDisposable)
        val closing = restoredTab("Closing")
        terminalToolWindow.contentManager.addContent(restoredTab("Staying"))
        terminalToolWindow.contentManager.addContent(closing)
        terminalToolWindow.show()
        val terminal = createSource().terminals().single { it.title == "Closing" }

        terminal.focus()
        terminalToolWindow.contentManager.removeContent(closing, true)
        repeat(3) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

        assertEquals(0, terminalToolWindow.activations)
    }

    fun testTheToolWindowIsNotActivatedWhenTheTabLeftItsManagerBeforeTheTurnOfTheCall() {
        val terminalToolWindow = LazyTerminalToolWindow.install(project, testRootDisposable)
        val moving = restoredTab("Moving")
        terminalToolWindow.contentManager.addContent(restoredTab("Staying"))
        terminalToolWindow.contentManager.addContent(moving)
        terminalToolWindow.show()
        val terminal = createSource().terminals().single { it.title == "Moving" }
        val holder = SelectionRecorder()
        (moving as ContentImpl).setManager(holder.manager)

        terminal.focus()
        moving.setManager(null)
        repeat(3) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

        assertEquals(0, terminalToolWindow.activations)
        assertEquals(emptyList<List<Any?>>(), holder.selections)
    }

    fun testTheToolWindowIsNotActivatedWhenTheSourceEndedBeforeTheTurnOfTheCall() {
        val terminalToolWindow = LazyTerminalToolWindow.install(project, testRootDisposable)
        terminalToolWindow.contentManager.addContent(restoredTab("First"))
        terminalToolWindow.contentManager.addContent(restoredTab("Second"))
        terminalToolWindow.show()
        val parent = Disposer.newDisposable(testRootDisposable, "source")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        val terminal = IdeTerminalSource(project, scope, parent).terminals().single { it.title == "Second" }

        terminal.focus()
        Disposer.dispose(parent)
        repeat(3) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

        assertEquals(0, terminalToolWindow.activations)
    }

    fun testFocusOfAClosedTerminalDoesNothing() {
        val toolWindow = registerTerminalToolWindow()
        val closing = restoredTab("Closing")
        val staying = restoredTab("Staying")
        toolWindow.contentManager.addContent(staying)
        toolWindow.contentManager.addContent(closing)
        val terminal = createSource().terminals().single { it.title == "Closing" }
        toolWindow.contentManager.removeContent(closing, true)
        assertSame(staying, toolWindow.contentManager.selectedContent)

        focusNow(terminal)

        assertSame(staying, toolWindow.contentManager.selectedContent)
    }

    // The selection is made by the event queue, in a later turn, see PlatformCall.
    private fun focusNow(terminal: TerminalHandle) {
        terminal.focus()
        repeat(3) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }
    }

    private companion object {
        const val TIMEOUT_SECONDS = 10L
        const val SOURCE_CLASS_PREFIX = "tools.automatis.aiagentdashboard.terminal.IdeTerminalSource$"
    }
}

/** The content manager of a split pane: it records the selections that it receives, with their arguments. */
private class SelectionRecorder {
    val selections = mutableListOf<List<Any?>>()

    val manager: ContentManager =
        Proxy.newProxyInstance(ContentManager::class.java.classLoader, arrayOf(ContentManager::class.java)) { proxy, method, args ->
            when (method.name) {
                "setSelectedContent" -> selections.add(args.toList())
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args[0]
                else -> null
            }
        } as ContentManager
}
