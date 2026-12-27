package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Test
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import javax.swing.JLabel
import javax.swing.JPanel

/** Who is framed in which colour: the pure rule of the blue frame of the focus and the frames of the states, over plain components. */
class TerminalPanesFramesTest {
    private class Pane(
        val state: AgentState = AgentState.NONE,
    ) {
        val tabRow = JLabel("tabs")
        val view = JPanel()
        val box = JPanel().apply { add(tabRow) }.also { it.add(view) }
        val shown get() = ShownTerminal(view, state)
    }

    private val stateKinds =
        mapOf(
            AgentState.YOUR_TURN to FrameKind.YOUR_TURN,
            AgentState.FAILED to FrameKind.FAILED,
            AgentState.FINISHED to FrameKind.FINISHED,
        )

    private fun splitter(vararg children: java.awt.Component) = JPanel().also { splitter -> children.forEach(splitter::add) }

    private fun framesOf(
        panes: List<Pane>,
        focus: java.awt.Component?,
        toolWindow: java.awt.Component? = null,
        windowFocused: Boolean = true,
    ) = TerminalPanes.frames(panes.map { it.shown }, focus, toolWindow, windowFocused)

    @Test
    fun `a pane whose agent asks has the yellow frame, and a pane whose agent failed the red one`() {
        val asking = Pane(AgentState.YOUR_TURN)
        val failed = Pane(AgentState.FAILED)
        splitter(asking.box, failed.box)

        assertEquals(
            listOf(PaneFrame(asking.box, FrameKind.YOUR_TURN), PaneFrame(failed.box, FrameKind.FAILED)),
            framesOf(listOf(asking, failed), focus = null),
        )
    }

    @Test
    fun `a pane whose agent finished has the frame of Finished, in a split and alone`() {
        val finished = Pane(AgentState.FINISHED)
        val other = Pane()
        splitter(finished.box, other.box)
        val only = Pane(AgentState.FINISHED)
        val toolWindow = splitter(only.box)

        assertEquals(
            listOf(PaneFrame(finished.box, FrameKind.FINISHED), PaneFrame(other.box, FrameKind.FOCUS)),
            framesOf(listOf(finished, other), focus = other.view),
        )
        assertEquals(
            listOf(PaneFrame(toolWindow, FrameKind.FINISHED)),
            framesOf(listOf(only), focus = JPanel(), toolWindow = toolWindow),
        )
    }

    @Test
    fun `a pane whose agent works, is idle or has none has no frame`() {
        val panes =
            listOf(
                AgentState.WORKING,
                AgentState.IDLE,
                AgentState.EXTERNAL_WAIT,
                AgentState.NONE,
            ).map { Pane(it) }
        splitter(*panes.map { it.box }.toTypedArray())

        assertEquals(emptyList<PaneFrame>(), framesOf(panes, focus = null))
    }

    @Test
    fun `the pane with the focus has the blue frame, whatever its agent does`() {
        val left = Pane(AgentState.YOUR_TURN)
        val right = Pane(AgentState.FAILED)
        splitter(left.box, right.box)

        assertEquals(
            listOf(PaneFrame(left.box, FrameKind.FOCUS), PaneFrame(right.box, FrameKind.FAILED)),
            framesOf(listOf(left, right), focus = left.view),
        )
        assertEquals(
            listOf(PaneFrame(left.box, FrameKind.YOUR_TURN), PaneFrame(right.box, FrameKind.FOCUS)),
            framesOf(listOf(left, right), focus = right.tabRow),
        )
    }

    @Test
    fun `the frame of the state comes back when the focus leaves the pane`() {
        val left = Pane(AgentState.YOUR_TURN)
        val right = Pane()
        val window = splitter(left.box, right.box)
        val editor = JPanel().also { window.add(it) }

        assertEquals(listOf(PaneFrame(left.box, FrameKind.FOCUS)), framesOf(listOf(left, right), focus = left.view))
        assertEquals(
            listOf(PaneFrame(left.box, FrameKind.YOUR_TURN), PaneFrame(right.box, FrameKind.FOCUS)),
            framesOf(listOf(left, right), focus = right.view),
        )
        assertEquals(listOf(PaneFrame(left.box, FrameKind.YOUR_TURN)), framesOf(listOf(left, right), focus = editor))
    }

    @Test
    fun `while no window has the focus the pane that keeps the focus has the frame of its state, as the others`() {
        for ((state, kind) in stateKinds) {
            val left = Pane(state)
            val right = Pane(AgentState.FAILED)
            splitter(left.box, right.box)

            assertEquals(
                "$state",
                listOf(PaneFrame(left.box, kind), PaneFrame(right.box, FrameKind.FAILED)),
                framesOf(listOf(left, right), focus = left.view, windowFocused = false),
            )
            assertEquals(
                "$state, with the focus",
                listOf(PaneFrame(left.box, FrameKind.FOCUS), PaneFrame(right.box, FrameKind.FAILED)),
                framesOf(listOf(left, right), focus = left.view),
            )
        }
    }

    @Test
    fun `while no window has the focus a single terminal that keeps the focus has the frame of its state`() {
        for ((state, kind) in stateKinds) {
            val only = Pane(state)
            val toolWindow = splitter(only.box)

            assertEquals(
                "$state",
                listOf(PaneFrame(toolWindow, kind)),
                framesOf(listOf(only), focus = only.view, toolWindow = toolWindow, windowFocused = false),
            )
            assertEquals(
                "$state, with the focus",
                emptyList<PaneFrame>(),
                framesOf(listOf(only), focus = only.view, toolWindow = toolWindow),
            )
        }
    }

    @Test
    fun `while no window has the focus a pane whose agent does not wait has no frame, also the one that keeps the focus`() {
        for (state in listOf(AgentState.WORKING, AgentState.IDLE, AgentState.EXTERNAL_WAIT, AgentState.NONE)) {
            val left = Pane(state)
            val right = Pane(state)
            splitter(left.box, right.box)

            assertEquals("$state", emptyList<PaneFrame>(), framesOf(listOf(left, right), focus = left.view, windowFocused = false))
        }
    }

    @Test
    fun `a single terminal that has the focus has no frame at all, because the user is in it`() {
        val only = Pane(AgentState.YOUR_TURN)
        val toolWindow = splitter(only.box)

        assertEquals(emptyList<PaneFrame>(), framesOf(listOf(only), focus = only.view, toolWindow = toolWindow))
    }

    @Test
    fun `a single terminal whose agent asks has a frame when the user works elsewhere, around the tool window content`() {
        val only = Pane(AgentState.YOUR_TURN)
        val toolWindow = splitter(only.box)
        val editor = JPanel()

        assertEquals(
            listOf(PaneFrame(toolWindow, FrameKind.YOUR_TURN)),
            framesOf(listOf(only), focus = editor, toolWindow = toolWindow),
        )
        assertEquals(listOf(PaneFrame(toolWindow, FrameKind.YOUR_TURN)), framesOf(listOf(only), focus = null, toolWindow = toolWindow))
    }

    @Test
    fun `a single terminal without the content of the tool window is framed as the view itself`() {
        val only = Pane(AgentState.FAILED)
        splitter(only.box)

        assertEquals(listOf(PaneFrame(only.view, FrameKind.FAILED)), framesOf(listOf(only), focus = null))
    }

    @Test
    fun `a single terminal outside the tool window content is framed as the view itself`() {
        val only = Pane(AgentState.FAILED)
        splitter(only.box)

        assertEquals(listOf(PaneFrame(only.view, FrameKind.FAILED)), framesOf(listOf(only), focus = null, toolWindow = JPanel()))
    }

    @Test
    fun `the same view twice is one pane`() {
        val only = Pane(AgentState.YOUR_TURN)
        splitter(only.box)

        assertEquals(
            listOf(PaneFrame(only.view, FrameKind.YOUR_TURN)),
            TerminalPanes.frames(listOf(only.shown, only.shown), null, null, windowFocused = true),
        )
    }

    @Test
    fun `no terminal shown, no frame`() {
        assertEquals(emptyList<PaneFrame>(), TerminalPanes.frames(emptyList(), JPanel(), null, windowFocused = true))
    }

    @Test
    fun `three splits get three frames of their own`() {
        val first = Pane(AgentState.YOUR_TURN)
        val second = Pane(AgentState.FAILED)
        val third = Pane(AgentState.YOUR_TURN)
        splitter(first.box, splitter(second.box, third.box))

        assertEquals(
            listOf(
                PaneFrame(first.box, FrameKind.YOUR_TURN),
                PaneFrame(second.box, FrameKind.FOCUS),
                PaneFrame(third.box, FrameKind.YOUR_TURN),
            ),
            framesOf(listOf(first, second, third), focus = second.view),
        )
    }

    @Test
    fun `the terminals that have a state frame are those that ask, failed or finished, and none of a hidden project`() {
        fun terminal(
            id: String,
            state: AgentState,
        ) = TerminalEntry(id, id, TerminalState.RUNNING, agentState = state)
        val terminals =
            listOf(
                terminal("a", AgentState.YOUR_TURN),
                terminal("b", AgentState.FINISHED),
                terminal("c", AgentState.FAILED),
                terminal("d", AgentState.WORKING),
            )
        val project = ProjectEntry("p", "p", "p", terminals)

        assertEquals(
            listOf("a" to FrameKind.YOUR_TURN, "b" to FrameKind.FINISHED, "c" to FrameKind.FAILED),
            TerminalPanes.stateFramesOf(project),
        )
        assertEquals(emptyList<Pair<String, FrameKind>>(), TerminalPanes.stateFramesOf(project.copy(hidden = true)))
    }
}
