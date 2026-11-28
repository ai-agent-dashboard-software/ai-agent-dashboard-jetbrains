package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.serviceContainer.ComponentManagerImpl
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.toolWindow.ToolWindowHeadlessManagerImpl
import com.intellij.ui.content.ContentManager
import com.intellij.ui.content.ContentManagerListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The source of the terminals ends while it attaches itself to the Terminal tool window. */
class IdeTerminalSourceDisposalTest : BasePlatformTestCase() {
    // The disposal arrives, on another thread, when the source has registered the removal of its listener and is about to add the
    // listener. The listener of a content manager of the platform outlives the plugin, so whichever way the two are ordered, none may
    // be left. The test holds the adding inside the content manager and lets the disposal start meanwhile.
    fun testADisposalThatComesWhileTheSourceAddsItsListenerLeavesNoListener() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val manager = HoldingContentManager(terminal.contentManager)
        val toolWindow =
            object : ToolWindow by terminal.toolWindow {
                override fun getContentManagerIfCreated(): ContentManager = manager
            }
        // ComponentManagerImpl is a platform impl class (it can change): no public API replaces a project service in a test.
        (project as ComponentManagerImpl).replaceServiceInstance(
            ToolWindowManager::class.java,
            object : ToolWindowHeadlessManagerImpl(project) {
                override fun getToolWindow(id: String?): ToolWindow? = if (id == "Terminal") toolWindow else super.getToolWindow(id)
            },
            testRootDisposable,
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        val parent = Disposer.newDisposable(testRootDisposable, "source parent")
        val source = IdeTerminalSource(project, scope, parent)
        try {
            val attaching = thread { source.terminals() }
            assertTrue(manager.adding.await(10, TimeUnit.SECONDS))
            val disposing = thread { Disposer.dispose(parent) }
            // The disposal waits for the adding, or, without the exclusion, ends at once, before the listener is there.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (disposing.state != Thread.State.BLOCKED && disposing.state != Thread.State.TERMINATED && System.nanoTime() < deadline) {
                Thread.sleep(5)
            }
            manager.proceed.countDown()
            attaching.join(10_000)
            disposing.join(10_000)

            assertEquals(emptyList<ContentManagerListener>(), manager.listeners.toList())
        } finally {
            manager.proceed.countDown()
        }
    }

    /** A content manager that holds the adding of a listener until the test lets it go, and lists the listeners that it has. */
    private class HoldingContentManager(
        private val delegate: ContentManager,
    ) : ContentManager by delegate {
        val adding = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val listeners = CopyOnWriteArrayList<ContentManagerListener>()

        override fun addRecursiveContentManagerListener(listener: ContentManagerListener) {
            adding.countDown()
            proceed.await(10, TimeUnit.SECONDS)
            listeners += listener
        }

        override fun removeRecursiveContentManagerListener(listener: ContentManagerListener) {
            listeners -= listener
        }
    }
}
