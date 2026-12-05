package tools.automatis.aiagentdashboard.window

import org.junit.Assert.assertEquals
import org.junit.Test

/** When the active window of the IDE is the window of another project than the last one that was active. */
class ProjectSwitchesTest {
    private val switched = mutableListOf<String>()
    private val switches = ProjectSwitches { switched += it }

    private fun activate(vararg windows: String?) = windows.forEach { switches.windowActivated(it) }

    @Test
    fun `the first window after the start is no switch`() {
        activate("a")

        assertEquals(emptyList<String>(), switched)
    }

    @Test
    fun `a window of another project is a switch, in both directions`() {
        activate("a", "b", "a", "b")

        assertEquals(listOf("b", "a", "b"), switched)
    }

    @Test
    fun `project A, another application, project A again is no switch`() {
        // The window of the application that is not the IDE, and the end of any active window, have no project.
        activate("a", null, "a")

        assertEquals(emptyList<String>(), switched)
    }

    @Test
    fun `project A, another application, project B is a switch`() {
        activate("a", null, "b")

        assertEquals(listOf("b"), switched)
    }

    @Test
    fun `a dialog or a floating tool window of the same project is no switch`() {
        // Such a window belongs to the project of its owner, so it reports the same project.
        activate("a", "a", "a", null, "a")

        assertEquals(emptyList<String>(), switched)
    }

    @Test
    fun `a window that belongs to no project changes nothing, and the last project stays`() {
        activate("a", null, null, "a", null, "b")

        assertEquals(listOf("b"), switched)
    }

    @Test
    fun `a watcher that starts while a window is active knows its project and does not flash for it`() {
        val seeded = ProjectSwitches(first = "a") { switched += it }

        seeded.windowActivated("a")
        seeded.windowActivated("b")

        assertEquals(listOf("b"), switched)
    }
}
