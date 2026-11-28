package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.ui.AnimatedIcon
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.image.BufferedImage
import javax.swing.JComponent

/**
 * The animation of the icon of work in the columns of the panel. The platform animates an [AnimatedIcon] by asking the component that
 * paints it to paint it again after each picture, and only while that component is shown. The rows of the columns are ordinary
 * components, so the animation needs nothing of the panel: not a flag, not a delegate, and no other view. The tests show the panel
 * (a component tree without a window counts as shown once it has its peers), paint it, wait for the next picture and read which
 * components were asked to paint.
 */
internal class AiAgentDashboardWorkingIconTest : ColumnsTestCase() {
    private fun terminal(
        id: String,
        state: AgentState,
    ) = TerminalEntry(id, "tab $id", TerminalState.RUNNING, claude, state)

    private fun projectOf(
        name: String,
        vararg terminals: TerminalEntry,
    ) = ProjectEntry("/work/$name", name, "/work/$name", terminals = terminals.toList())

    private fun shownPanelOn(vararg entries: ProjectEntry): AiAgentDashboardPanel {
        val parent = Disposer.newDisposable(testRootDisposable, "panel parent")
        val panel = AiAgentDashboardPanel(model, alpha.id, parent, MutableStateFlow(entries.toList()))
        // A headless test has no pointer, and asking Swing for it throws. The view asks when its window moves or is resized.
        panel.columns.pointerLocation = { null }
        settle()
        panel.addNotify()
        Disposer.register(testRootDisposable) { panel.removeNotify() }
        layOutPanel(panel)
        assertTrue("the panel counts as shown", panel.columns.isShowing)
        return panel
    }

    private fun paint(panel: AiAgentDashboardPanel) {
        val image = BufferedImage(panel.width, panel.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            panel.columns.paint(graphics)
        } finally {
            graphics.dispose()
        }
    }

    // The next picture comes after the delay of a picture, on the event dispatch thread.
    private fun waitForTheNextPicture(requests: RecordingRepaintManager) {
        PlatformTestUtil.waitWithEventsDispatching("no component was asked to paint the next picture", { requests.dirty.isNotEmpty() }, 10)
    }

    private fun theTimeOfSeveralPictures(): Long = AiAgentDashboardIcons.WORKING_FRAME_DELAY * 4L

    fun testARowThatShowsTheIconOfWorkIsAskedToPaintForTheNextPictureAndNothingElseIs() {
        val panel = shownPanelOn(projectOf("one", terminal("a1", AgentState.WORKING), terminal("a2", AgentState.IDLE)))
        val working = rowOf(panel.columns, 0, 1)
        val requests = recordRepaintRequests()
        quiet(requests)

        paint(panel)
        waitForTheNextPicture(requests)

        assertEquals(setOf<JComponent>(working), requests.dirty.toSet())
    }

    fun testTheHeaderOfACollapsedProjectThatWorksIsAskedToPaintForTheNextPicture() {
        val project = projectOf("one", terminal("a1", AgentState.IDLE), terminal("a2", AgentState.WORKING))
        model.setProjectCollapsed(project.id, true)
        val panel = shownPanelOn(project)
        assertEquals(AgentState.WORKING, rowOf(panel.columns, 0, 0).summary)
        val requests = recordRepaintRequests()
        quiet(requests)

        paint(panel)
        waitForTheNextPicture(requests)

        assertEquals(setOf<JComponent>(rowOf(panel.columns, 0, 0)), requests.dirty.toSet())
    }

    fun testTheHeaderOfAnExpandedProjectIsNotAskedToPaintAndItsTerminalIs() {
        val panel = shownPanelOn(projectOf("one", terminal("a1", AgentState.IDLE), terminal("a2", AgentState.WORKING)))
        val requests = recordRepaintRequests()
        quiet(requests)

        paint(panel)
        waitForTheNextPicture(requests)

        assertEquals(setOf<JComponent>(rowOf(panel.columns, 0, 2)), requests.dirty.toSet())
    }

    fun testEveryRowThatWorksIsAskedToPaintForTheNextPicture() {
        val panel =
            shownPanelOn(
                projectOf("one", terminal("a1", AgentState.WORKING)),
                projectOf("two", terminal("b1", AgentState.WORKING), terminal("b2", AgentState.FINISHED)),
            )
        val requests = recordRepaintRequests()
        quiet(requests)

        paint(panel)
        PlatformTestUtil.waitWithEventsDispatching(
            "not every row that works was asked to paint",
            { requests.dirty.toSet().size >= 2 },
            10,
        )

        assertEquals(setOf<JComponent>(rowOf(panel.columns, 0, 1), rowOf(panel.columns, 1, 1)), requests.dirty.toSet())
    }

    fun testNothingIsAskedToPaintWhileNoRowWorks() {
        val panel =
            shownPanelOn(
                projectOf("one", terminal("a1", AgentState.IDLE), terminal("a2", AgentState.FINISHED)),
                projectOf("two", terminal("b1", AgentState.YOUR_TURN), terminal("b2", AgentState.EXTERNAL_WAIT)),
            )
        val requests = recordRepaintRequests()
        quiet(requests)

        paint(panel)
        val end = System.currentTimeMillis() + theTimeOfSeveralPictures()
        while (System.currentTimeMillis() < end) {
            settle()
            Thread.sleep(10)
        }

        assertEquals(emptyList<JComponent>(), requests.dirty)
    }

    fun testTheAnimationKeepsGoingAfterEveryPicture() {
        val panel = shownPanelOn(projectOf("one", terminal("a1", AgentState.WORKING)))
        val working = rowOf(panel.columns, 0, 1)
        val requests = recordRepaintRequests()
        quiet(requests)

        repeat(3) {
            requests.dirty.clear()
            paint(panel)
            waitForTheNextPicture(requests)

            assertEquals(setOf<JComponent>(working), requests.dirty.toSet())
        }
    }

    fun testThePanelNeedsNoSettingOfItsOwnForTheAnimation() {
        val panel = shownPanelOn(projectOf("one", terminal("a1", AgentState.WORKING)))

        assertNull(panel.columns.getClientProperty(AnimatedIcon.REFRESH_DELEGATE))
        assertNull(panel.columns.getClientProperty(AnimatedIcon.ANIMATION_IN_RENDERER_ALLOWED))
        assertTrue(AiAgentDashboardIcons.terminal(AgentState.WORKING) is AnimatedIcon)
    }
}
