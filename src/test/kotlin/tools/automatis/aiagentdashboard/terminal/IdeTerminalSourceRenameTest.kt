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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.JLabel
import javax.swing.JPanel

/**
 * Renaming a terminal through the handle of [IdeTerminalSource]: it sets the user-defined title of the view, the one that the Rename
 * action of the terminal tab sets, in the three places where the source finds a terminal: a tab of the Terminal tool window, a tab that
 * a split pane or another content manager holds, and a terminal of the editor area. Every one of them is a handle of a view, and the title
 * is the one of the view, so the place does not matter; the tests show that with the real [TerminalTitle] and the real listener.
 * The subclasses give the place, and every test runs in each of them.
 */
internal abstract class IdeTerminalSourceRenameTestCase : BasePlatformTestCase() {
    protected class StandIn(
        val view: TerminalView,
        val title: TerminalTitle,
        val scope: CoroutineScope,
    )

    private fun standInView(): StandIn {
        val scope = CoroutineScope(SupervisorJob())
        val title = TerminalTitle().also { it.change { defaultTitle = "shell" } }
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
        Disposer.register(testRootDisposable) { scope.cancel() }
        return StandIn(view, title, scope)
    }

    // The tab of a view, as the terminal plugin keeps it in the user data of the content.
    private fun tabOf(view: TerminalView): Content {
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

    protected fun createSource(): IdeTerminalSource {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        return IdeTerminalSource(project, scope, testRootDisposable)
    }

    protected fun registerTerminalToolWindow(): ToolWindow {
        val manager = ToolWindowManager.getInstance(project)

        @Suppress("DEPRECATION")
        val toolWindow = manager.registerToolWindow("Terminal") {}

        @Suppress("DEPRECATION")
        Disposer.register(testRootDisposable) { manager.unregisterToolWindow("Terminal") }
        return toolWindow
    }

    protected fun inTheToolWindow(stand: StandIn): TerminalHandle {
        registerTerminalToolWindow().contentManager.addContent(tabOf(stand.view))
        return createSource().terminals().single()
    }

    protected fun inASplit(stand: StandIn): TerminalHandle {
        val source = createSource()
        project.messageBus
            .syncPublisher(
                TerminalTabsManagerListener.TOPIC,
            ).tabAdded(tabOf(stand.view).getUserData(TEST_TAB)!!)
        return source.terminals().single()
    }

    protected fun inTheEditorArea(stand: StandIn): TerminalHandle {
        val source = createSource()
        project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC).terminalViewCreated(stand.view)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        return source.terminals().single()
    }

    /** The terminal of the view, found by the source in the place that the subclass stands for. */
    protected abstract fun terminalOf(stand: StandIn): TerminalHandle

    private fun inThePlace(check: (StandIn, TerminalHandle) -> Unit) {
        val stand = standInView()
        check(stand, terminalOf(stand))
    }

    fun testRenameSetsTheUserDefinedTitleOfTheViewAndTheLabelOfTheTabFollowsThroughTheListener() {
        inThePlace { stand, handle ->
            assertEquals("shell", handle.title)
            // The state of the view is read from another thread when the terminal starts, which also reports a change.
            val labels = CopyOnWriteArrayList<String>()
            handle.onChanged { labels += handle.title }

            handle.rename("Build")

            assertEquals("Build", stand.title.userDefinedTitle)
            assertEquals("the label of the tab follows the title of the view", "Build", handle.title)
            assertTrue("the handle reported the new label: $labels", "Build" in labels)
        }
    }

    fun testRenameChangesNoTextThatTheHandleKeepsAndTheLabelIsOnlyWhatTheTitleOfTheViewSays() {
        inThePlace { stand, handle ->
            // A change of the title that does not come from the handle shows in the label, and so does a later rename: the handle
            // holds no name of its own that could win over the platform's title.
            handle.rename("Build")
            stand.title.change { userDefinedTitle = "Changed on the tab" }
            assertEquals("Changed on the tab", handle.title)

            handle.rename("Deploy")

            assertEquals("Deploy", handle.title)
            assertEquals("Deploy", stand.title.userDefinedTitle)
        }
    }

    fun testTheNameToEditIsWhatTheTabOffersWithoutItsTag() {
        inThePlace { stand, handle ->
            assertEquals("shell", handle.nameToEdit())
            stand.title.change { userDefinedTitle = "Build" }
            stand.title.change { tag = "(2)" }

            assertEquals("Build", handle.nameToEdit())
            assertTrue("the label has the tag, the name to edit has none: ${handle.title}", handle.title.contains("(2)"))
        }
    }

    fun testRenamingIsNotAChangeOfTheTitleThatTheProgramSet() {
        inThePlace { stand, handle ->
            stand.title.change { applicationTitle = "working" }
            var program = 0
            handle.onTitleChanged { program++ }

            handle.rename("Build")

            assertEquals("the user-defined name is not the application title: the agent state is not read again", 0, program)
            assertEquals("working", handle.applicationTitle)
        }
    }

    fun testATitleThatTheProgramSetsDoesNotChangeTheNameOfARenamedTab() {
        inThePlace { stand, handle ->
            handle.rename("Build")

            stand.title.change { applicationTitle = "something else" }

            assertEquals("a user-defined name wins by the rule of the platform", "Build", handle.title)
            assertEquals("Build", handle.nameToEdit())
        }
    }

    // The user typed the title that the program sets while the field was open. The name is written as the user-defined title, so that a
    // later title of the program does not replace it.
    fun testANameThatTheProgramSetAsItsOwnTitleIsStillWrittenAsTheUserDefinedNameAndKeptWhenTheProgramChangesIt() {
        inThePlace { stand, handle ->
            stand.title.change { applicationTitle = "Build" }
            assertNull(stand.title.userDefinedTitle)

            handle.rename("Build")
            stand.title.change { applicationTitle = "other" }

            assertEquals("Build", stand.title.userDefinedTitle)
            assertEquals("Build", handle.title)
        }
    }

    fun testAClosedTerminalHasNoNameToEditAndRenamingItChangesNothing() {
        inThePlace { stand, handle ->
            val closed = CompletableDeferred<Unit>()
            handle.onClosed { closed.complete(Unit) }
            stand.scope.cancel()
            // The end of the view ends the terminal, on whichever thread the platform completes its job.
            PlatformTestUtil.waitWithEventsDispatching("the terminal closes", { closed.isCompleted }, 10)

            handle.rename("Late")

            assertNull(handle.nameToEdit())
            assertNull(stand.title.userDefinedTitle)
        }
    }
}

/** A tab of the Terminal tool window. */
internal class IdeTerminalSourceRenameToolWindowTest : IdeTerminalSourceRenameTestCase() {
    override fun terminalOf(stand: StandIn) = inTheToolWindow(stand)

    fun testARestoredTabWithoutAViewHasNoNameToEditAndRenamingItChangesNothing() {
        val content = ContentFactory.getInstance().createContent(JLabel(), "Restored", false)
        registerTerminalToolWindow().contentManager.addContent(content)
        val handle = createSource().terminals().single()
        var changed = 0
        handle.onChanged { changed++ }

        handle.rename("Other")

        assertNull(handle.nameToEdit())
        assertEquals("Restored", handle.title)
        assertEquals("Restored", content.displayName)
        assertEquals(0, changed)
    }
}

/** A tab that another content manager holds, which a split pane does: the terminal plugin reports the tab itself. */
internal class IdeTerminalSourceRenameSplitTest : IdeTerminalSourceRenameTestCase() {
    override fun terminalOf(stand: StandIn) = inASplit(stand)
}

/** A terminal of the editor area, which is a view that the terminal plugin reports and that no tab of the tool window holds. */
internal class IdeTerminalSourceRenameEditorAreaTest : IdeTerminalSourceRenameTestCase() {
    override fun terminalOf(stand: StandIn) = inTheEditorArea(stand)
}
