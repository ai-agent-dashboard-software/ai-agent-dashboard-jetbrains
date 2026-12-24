package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import java.awt.KeyboardFocusManager

/** The terminal service starts the frame of the focused split, and the frame ends with the service, which is how a plugin unloads. */
class AiAgentDashboardTerminalFocusFrameTest : BasePlatformTestCase() {
    // Asked on the event dispatch thread, where the test runs: the manager of another thread is another one.
    private val focusManager get() = KeyboardFocusManager.getCurrentKeyboardFocusManager()

    // The listeners of the focus that the frames of the terminals own.
    private fun frameListeners(property: String = "permanentFocusOwner") =
        focusManager.getPropertyChangeListeners(property).count { "TerminalFocusFrame" in it.javaClass.name }

    fun testTheServiceListensToTheFocusFromItsStartAndNoMoreAfterItsDisposal() {
        val life = Disposer.newDisposable(testRootDisposable, "service")
        val service = TestTerminalService.install(project, life)
        // After the installation, which ends the service that the shared project may have started: that one listened too.
        val base = frameListeners()
        val windowBase = frameListeners("focusedWindow")
        // The model starts a service that it finds registered for a project that it lists, so the first start can come from there.
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        service.start()
        service.start()
        assertEquals("one listener of the focus for the service", base + 1, frameListeners())
        assertEquals("one listener of the focused window for the service", windowBase + 1, frameListeners("focusedWindow"))

        Disposer.dispose(life)

        assertEquals(base, frameListeners())
        assertEquals(windowBase, frameListeners("focusedWindow"))
    }

    fun testTheFlashesOfTheFramesAreListenedToFromTheStartOfTheServiceAndNoMoreAfterItsDisposal() {
        val flashes = service<AiAgentDashboardModel>().frameFlashes
        val life = Disposer.newDisposable(testRootDisposable, "service")
        val service = TestTerminalService.install(project, life)
        // After the installation, which ends the service that the shared project may have started: that one listened too.
        val base = flashes.listenerCount
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        service.start()
        assertEquals("one listener for the service", base + 1, flashes.listenerCount)

        Disposer.dispose(life)

        assertEquals(base, flashes.listenerCount)
    }
}
