package tools.automatis.aiagentdashboard.window

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.AWTEvent
import java.awt.Toolkit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class IdeProjectWindowsTest : BasePlatformTestCase() {
    private fun windowStateListeners(): Int = Toolkit.getDefaultToolkit().getAWTEventListeners(AWTEvent.WINDOW_STATE_EVENT_MASK).size

    fun testAProjectWithoutAWindowIsNotMinimized() {
        val windows = IdeProjectWindows()
        Disposer.register(testRootDisposable, windows)

        assertFalse(windows.isMinimized(project))
    }

    // An AWT listener that stays registered after the plugin unloads would keep the classes of the plugin alive.
    fun testTheListenerIsRegisteredWithTheToolkitAndRemovedWhenTheServiceIsDisposed() {
        val before = windowStateListeners()
        val windows = IdeProjectWindows()
        Disposer.register(testRootDisposable, windows)

        windows.onChanged {}
        assertEquals(before + 1, windowStateListeners())

        Disposer.dispose(windows)
        assertEquals(before, windowStateListeners())
    }

    // The toolkit keeps a listener for the life of the IDE unless something removes it, so a service that cannot own the removal
    // adds no listener.
    fun testADisposedServiceAddsNoListenerToTheToolkit() {
        val before = windowStateListeners()
        val windows = IdeProjectWindows()
        Disposer.dispose(windows)

        assertThrows(IllegalStateException::class.java) { windows.onChanged {} }

        assertEquals(before, windowStateListeners())
    }

    // The disposal arrives while the toolkit is adding the listener, on another thread. Whichever way the two are ordered, no listener
    // is left. The test holds the installation inside the toolkit call and lets the disposal start meanwhile.
    fun testADisposalThatComesWhileTheListenerIsBeingAddedLeavesNoListener() {
        val before = windowStateListeners()
        val windows = IdeProjectWindows()
        val adding = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val add = windows.addToolkitListener
        windows.addToolkitListener = {
            add(it)
            adding.countDown()
            proceed.await(10, TimeUnit.SECONDS)
        }
        try {
            val installing = thread { windows.onChanged {} }
            assertTrue(adding.await(10, TimeUnit.SECONDS))
            val disposing = thread { windows.dispose() }
            // The disposal waits for the installation, or, without the exclusion, ends at once, before the listener is recorded.
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (disposing.state != Thread.State.BLOCKED && disposing.state != Thread.State.TERMINATED && System.nanoTime() < deadline) {
                Thread.sleep(5)
            }
            proceed.countDown()
            installing.join(10_000)
            disposing.join(10_000)

            assertEquals(before, windowStateListeners())
        } finally {
            proceed.countDown()
            windows.dispose()
        }
    }
}
