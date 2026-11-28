package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.GraphicsEnvironment

/** The Dock badge in front of the taskbar of the Java runtime. The real taskbar of the machine is never asked to change. */
class TaskbarDockBadgeTest : BasePlatformTestCase() {
    private class FakeTaskbar(
        var supported: Boolean,
        var fails: Boolean = false,
    ) : TaskbarFeature {
        val badges = mutableListOf<String?>()

        override fun supportsBadge(): Boolean {
            if (fails) throw UnsupportedOperationException("no taskbar")
            return supported
        }

        override fun setBadge(text: String?) {
            if (fails) throw UnsupportedOperationException("no taskbar")
            badges += text
        }
    }

    private fun badge(taskbar: TaskbarFeature) = TaskbarDockBadge(taskbar) { it() }

    fun testASupportedTaskbarGetsTheTextAndTheClear() {
        val taskbar = FakeTaskbar(supported = true)
        val badge = badge(taskbar)

        badge.set("3")
        badge.set(null)

        assertEquals(listOf("3", null), taskbar.badges)
    }

    fun testAnUnsupportedTaskbarGetsNoCall() {
        val taskbar = FakeTaskbar(supported = false)

        badge(taskbar).set("3")
        badge(taskbar).set(null)

        assertTrue(taskbar.badges.isEmpty())
    }

    fun testATaskbarThatFailsDoesNotThrow() {
        val taskbar = FakeTaskbar(supported = true, fails = true)

        badge(taskbar).set("3")
    }

    fun testTheBadgeIsSetOnTheEventDispatchThread() {
        val tasks = mutableListOf<() -> Unit>()
        val taskbar = FakeTaskbar(supported = true)

        TaskbarDockBadge(taskbar) { tasks += it }.set("2")

        assertTrue("nothing is set before the task runs", taskbar.badges.isEmpty())
        tasks.single()()
        assertEquals(listOf("2"), taskbar.badges)
    }

    fun testTheBadgeFromAnotherThreadIsSetWhileAModalDialogIsOpen() {
        val taskbar = FakeTaskbar(supported = true)
        val modal = Any()

        LaterInvocator.enterModal(modal)
        try {
            val thread = Thread { TaskbarDockBadge(taskbar).set("2") }
            thread.start()
            thread.join()

            val deadline = System.nanoTime() + 10_000_000_000L
            while (taskbar.badges.isEmpty() && System.nanoTime() < deadline) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(5)
            }
            assertEquals(listOf("2"), taskbar.badges)
        } finally {
            LaterInvocator.leaveModal(modal)
        }
    }

    // The test machine can have a Dock, so only a headless runtime may call the real taskbar object: it has no taskbar there, and the
    // call must neither throw nor change anything. Elsewhere the test does not touch the real taskbar, not even to ask it.
    fun testTheRealTaskbarObjectNeverThrowsAndHasNoBadgeWhenHeadless() {
        if (!GraphicsEnvironment.isHeadless()) return

        assertFalse(JdkTaskbar.supportsBadge())
        TaskbarDockBadge().set("3")
        TaskbarDockBadge().set(null)
    }
}
