package tools.automatis.aiagentdashboard

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.scale.JBUIScale
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import java.awt.image.BufferedImage
import javax.swing.JPanel

/** The icon of an agent on the tab of its terminal: which picture it is for each state, its one box, and the animation of work. */
internal class TabMarkIconTest : BasePlatformTestCase() {
    private val claude = Harness("claude-code", "Claude Code")
    private val kimi = Harness("kimi-code", "Kimi Code")
    private var userScale = 1f

    // The states whose icon is the mark of the harness: the row shows the robot, or nothing of an agent that was not looked at yet.
    private val marked = setOf(AgentState.IDLE, AgentState.NONE)

    override fun setUp() {
        super.setUp()
        userScale = JBUIScale.scale(1f)
    }

    override fun tearDown() {
        try {
            JBUIScale.setUserScaleFactorForTest(userScale)
        } finally {
            super.tearDown()
        }
    }

    private fun painted(paint: (java.awt.Graphics) -> Unit): List<Int> {
        val image = BufferedImage(80, 80, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            paint(g)
        } finally {
            g.dispose()
        }
        return image.getRGB(0, 0, 80, 80, null, 0, 80).toList()
    }

    fun testTheStatesOfTheRowShowTheirIconWhateverTheHarnessIsAndTheRobotIsReplacedByTheMark() {
        for (state in AgentState.entries) {
            val sameForBoth = TabMarkIcon(claude, state, 2f) == TabMarkIcon(kimi, state, 2f)

            assertEquals("$state", state !in marked, sameForBoth)
        }
        val shown = AgentState.entries.map { TabMarkIcon(claude, it, 2f) }.toSet()
        assertEquals("every state has an icon of its own, and the two of the mark have one", AgentState.entries.size - 1, shown.size)
    }

    fun testTheMarkOfTheHarnessIsPaintedForAnIdleAgentInTheMiddleOfTheBox() {
        for (scale in listOf(1f, 2f)) {
            val icon = TabMarkIcon(kimi, AgentState.IDLE, scale)
            val left = 3 + (icon.iconWidth - HarnessMarks.width(scale)) / 2

            val expected =
                painted {
                    val top = HarnessMarks.grid(scale).topInset(icon.iconHeight)
                    HarnessMarks.icon(kimi).paintWith(it as java.awt.Graphics2D, left, 5, scale, top = top)
                }

            assertTrue("something is painted", expected.any { it != 0 })
            assertEquals("at $scale", expected, painted { icon.paintIcon(null, it, 3, 5) })
        }
    }

    fun testTheIconOfAStateIsTheOneOfTheRowInTheMiddleOfTheBox() {
        for (state in AgentState.entries - marked - AgentState.WORKING) {
            val icon = TabMarkIcon(claude, state, 1f)
            val row = AiAgentDashboardIcons.terminal(state)

            val expected =
                painted { row.paintIcon(null, it, 3 + (icon.iconWidth - row.iconWidth) / 2, 5 + (icon.iconHeight - row.iconHeight) / 2) }

            assertEquals("$state", expected, painted { icon.paintIcon(null, it, 3, 5) })
        }
    }

    fun testTheBoxIsTheSameForEveryStateAndHarnessAtEachScaleAndHoldsBothPictures() {
        for (user in listOf(1f, 1.5f)) {
            JBUIScale.setUserScaleFactorForTest(user)
            for (scale in listOf(1f, 1.25f, 1.5f, 2f, 3f)) {
                val icons = AgentState.entries.flatMap { listOf(TabMarkIcon(claude, it, scale), TabMarkIcon(kimi, it, scale)) }

                val box = icons.map { it.iconWidth to it.iconHeight }.distinct().single()

                assertTrue("the mark at $user, $scale", box.first >= HarnessMarks.width(scale) && box.second >= HarnessMarks.height(scale))
                for (state in AgentState.entries - marked) {
                    val row = AiAgentDashboardIcons.terminal(state)
                    assertTrue("$state at $user, $scale", box.first >= row.iconWidth && box.second >= row.iconHeight)
                }
            }
        }
    }

    fun testTheIconOfAnotherScaleIsAnotherIcon() {
        assertEquals(TabMarkIcon(claude, AgentState.WORKING, 1f), TabMarkIcon(claude, AgentState.WORKING, 1f))
        assertEquals(TabMarkIcon(claude, AgentState.WORKING, 1f).hashCode(), TabMarkIcon(claude, AgentState.WORKING, 1f).hashCode())
        assertFalse(TabMarkIcon(claude, AgentState.WORKING, 1f) == TabMarkIcon(claude, AgentState.WORKING, 2f))
    }

    // The platform animates an icon by asking the component that paints it to paint again, so the icon has to pass the component on.
    fun testTheComponentThatPaintsTheIconOfWorkIsAskedToPaintTheNextPicture() {
        var asked = 0
        val label =
            object : JPanel() {
                override fun isShowing() = true

                override fun repaint(
                    tm: Long,
                    x: Int,
                    y: Int,
                    width: Int,
                    height: Int,
                ) {
                    asked++
                }
            }
        asked = 0

        repeat(2) { pass ->
            painted { TabMarkIcon(claude, AgentState.WORKING, 2f).paintIcon(label, it, 0, 0) }
            PlatformTestUtil.waitWithEventsDispatching("the next picture was not asked for", { asked > pass }, 10)
        }
    }
}
