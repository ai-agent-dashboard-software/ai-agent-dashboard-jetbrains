package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.notification.FrameFlashStyle
import tools.automatis.aiagentdashboard.notification.FrameFlashes
import tools.automatis.aiagentdashboard.notification.RowFlashStyle
import java.awt.Component
import javax.swing.JPanel

/**
 * Two projects, each with the frame of its own terminals and one shared set of flashes, as in the IDE: every switch from one project to the other
 * gives the frame of the new terminal a full flash from its start, also when the user goes back and forth quickly, and the frame that was left has
 * no flash any more. The clock and the jobs are the test's.
 */
class TerminalFocusFrameSwitchTest {
    private class Surface : FrameSurface {
        var frames: List<PaneFrame> = emptyList()

        override fun show(frames: List<PaneFrame>) {
            this.frames = frames
        }

        val glow: Float? get() = frames.firstOrNull { it.kind == FrameKind.FOCUS }?.glow
    }

    private class Looks {
        var task: (() -> Boolean)? = null

        fun repeat(task: () -> Boolean): AutoCloseable {
            this.task = task
            return AutoCloseable { }
        }

        fun picture() {
            val current = task ?: return
            if (!current()) task = null
        }
    }

    // A project: two splits, so that the one with the focus has the blue frame, its source, surface and job.
    private inner class Project(
        val id: String,
    ) {
        val window = JPanel()
        val source = FakeTerminalSource()
        val surface = Surface()
        val looks = Looks()
        val left = split("left")
        val right = split("right")
        val frame: TerminalFocusFrame

        init {
            source.existing(left.terminal, right.terminal)
            frame =
                TerminalFocusFrame(
                    source,
                    surface,
                    parent,
                    { AutoCloseable { } },
                    { focus },
                    { true },
                    { it.run() },
                    { true },
                    { AgentState.NONE },
                    { null },
                    flashes,
                    id,
                    { handle -> if (handle === left.terminal) TerminalTarget(id, "left") else TerminalTarget(id, "right") },
                    { true },
                    looks::repeat,
                    windowFocused = { true },
                )
        }

        private fun split(name: String): Split =
            Split(name).also {
                window.add(it.pane)
            }

        fun start() = frame.start()
    }

    private class Split(
        name: String,
    ) {
        val view = JPanel()
        val pane = JPanel().also { it.add(view) }
        val terminal = FakeTerminal(name).also { it.view = view }
    }

    private var now = 10_000L
    private var focus: Component? = null
    private val flashes = FrameFlashes({ now }, { true }, { true })
    private val parent: Disposable = Disposer.newDisposable("TerminalFocusFrameSwitchTest")
    private val a = Project("A")
    private val b = Project("B")

    @After
    fun end() {
        Disposer.dispose(parent)
    }

    // The user comes to a project: the window change is told, and the focus lands in the terminal of its window.
    private fun comesTo(project: Project) {
        flashes.switchedTo(project.id)
        focus = project.left.view
        a.frame.refresh()
        b.frame.refresh()
    }

    private fun pictures() {
        a.looks.picture()
        b.looks.picture()
    }

    private fun Project.glowNow(): Float? = surface.glow

    @Test
    fun `a switch to the other project flashes its frame from its start while the flash of the old one fades, which ends at once`() {
        a.start()
        b.start()
        comesTo(a)
        now += 500
        pictures()
        assertEquals(RowFlashStyle.strength(500), a.glowNow()!!, 0.0001f)

        comesTo(b)
        now += RowFlashStyle.RISE_MILLIS
        pictures()

        assertEquals(1f, b.glowNow()!!, 0f)
        assertNull("the frame of A is no blue frame any more", a.glowNow())
        assertEquals(0f, flashes.levels()[TerminalTarget("A", "left")] ?: 0f, 0f)
    }

    @Test
    fun `going back and forth quickly gives every arrival a full flash`() {
        a.start()
        b.start()
        comesTo(a)
        now += 400
        pictures()
        comesTo(b)
        now += 400
        pictures()
        comesTo(a)
        now += 400
        pictures()

        comesTo(b)
        now += 20
        pictures()

        assertEquals("from its start, and not from the flash of 800 ms ago", RowFlashStyle.strength(20), b.glowNow()!!, 0.0001f)
        assertNull(a.glowNow())
        now += FrameFlashStyle.TOTAL_MILLIS
        pictures()
        assertEquals(0f, b.glowNow()!!, 0f)
    }
}
