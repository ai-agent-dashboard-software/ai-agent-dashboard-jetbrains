package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.IdeFrame
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.messages.MessageBusFactory
import com.intellij.util.messages.MessageBusOwner
import com.intellij.util.messages.impl.PluginListenerDescriptor
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

/**
 * What runs while a modal dialog is open and what waits for it to close. A modal state is entered with the platform's own
 * bookkeeping, as a dialog does, with no window.
 */
class EventDispatchTest : BasePlatformTestCase() {
    private val modalEntity = Any()

    private fun whileModal(body: () -> Unit) {
        LaterInvocator.enterModal(modalEntity)
        try {
            body()
        } finally {
            LaterInvocator.leaveModal(modalEntity)
        }
    }

    private fun fromAnotherThread(task: () -> Unit) {
        val thread = Thread(task)
        thread.start()
        thread.join()
    }

    private fun pump(times: Int = 5) = repeat(times) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

    private fun settle(done: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!done() && System.nanoTime() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(5)
        }
        assertTrue("the task did not run", done())
    }

    fun testATaskOfAnyModalityRunsWhileAModalDialogIsOpen() {
        val ran = AtomicInteger()

        whileModal {
            fromAnotherThread { runOnEventDispatchThread(ModalityState.any()) { ran.incrementAndGet() } }
            settle { ran.get() == 1 }
        }
    }

    fun testATaskOfNoModalityWaitsForTheModalDialogToClose() {
        val ran = AtomicInteger()

        whileModal {
            fromAnotherThread { runOnEventDispatchThread(ModalityState.nonModal()) { ran.incrementAndGet() } }
            pump()
            assertEquals("a modal dialog is open", 0, ran.get())
        }
        settle { ran.get() == 1 }
    }

    // The activation goes through a subscription to the topic of the platform. A bus of its own stands for the application bus, so that
    // the listeners of the platform for the same topic, which would clear the real Dock badge, are not called with a frame that is not real.
    fun testTheActivationOfTheIdeIsReportedThroughTheSubscriptionWhileAModalDialogIsOpen() {
        val activated = AtomicInteger()
        val bus =
            MessageBusFactory.newMessageBus(
                object : MessageBusOwner {
                    override fun createListener(descriptor: PluginListenerDescriptor): Any = throw UnsupportedOperationException()

                    override fun isDisposed(): Boolean = false
                },
            )
        Disposer.register(testRootDisposable, bus)
        ApplicationIdeActivity(bus).onActivated(testRootDisposable) { activated.incrementAndGet() }
        val frame = Proxy.newProxyInstance(IdeFrame::class.java.classLoader, arrayOf(IdeFrame::class.java)) { _, _, _ -> null } as IdeFrame

        whileModal {
            bus.syncPublisher(ApplicationActivationListener.TOPIC).applicationActivated(frame)
            settle { activated.get() == 1 }
        }
    }
}
