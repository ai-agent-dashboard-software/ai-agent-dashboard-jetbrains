package tools.automatis.aiagentdashboard

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.JBColor
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.terminal.FrameKind
import java.awt.Color

/** The colours of the states are those of the marks in the panel: the test reads them from the icon files. */
class StateColoursTest : BasePlatformTestCase() {
    private val files =
        mapOf(
            AgentState.YOUR_TURN to "your-turn-attention",
            AgentState.FAILED to "failed",
            AgentState.FINISHED to "unread",
        )

    private fun fillOf(
        name: String,
        variant: String,
    ): Int {
        val path = "${AiAgentDashboardIcons.STATE_ICON_DIRECTORY}$name$variant.svg"
        val text = AiAgentDashboardIcons::class.java.getResourceAsStream(path)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        return Regex("""fill="#([0-9A-Fa-f]{6})"""")
            .findAll(text)
            .last()
            .groupValues[1]
            .toInt(16)
    }

    private fun whileDark(
        dark: Boolean,
        block: () -> Unit,
    ) {
        val bright = JBColor.isBright()
        try {
            JBColor.setDark(dark)
            block()
        } finally {
            JBColor.setDark(!bright)
        }
    }

    fun testTheColourOfAStateIsTheFillOfItsMarkInBothThemes() {
        for ((state, name) in files) {
            whileDark(false) { assertEquals("$state light", fillOf(name, ""), StateColours.of(state)!!.rgb and 0xFFFFFF) }
            whileDark(true) { assertEquals("$state dark", fillOf(name, "_dark"), StateColours.of(state)!!.rgb and 0xFFFFFF) }
        }
    }

    fun testTheFrameOfAStateHasTheColourOfItsMarkInBothThemes() {
        val kinds = FrameKind.entries.filter { it != FrameKind.FOCUS }
        assertEquals("every state that waits has a frame", files.keys, kinds.map { it.state }.toSet())
        for (kind in kinds) {
            val name = files.getValue(kind.state!!)
            whileDark(false) { assertEquals("$kind light", fillOf(name, ""), kind.colour().rgb and 0xFFFFFF) }
            whileDark(true) { assertEquals("$kind dark", fillOf(name, "_dark"), kind.colour().rgb and 0xFFFFFF) }
        }
    }

    fun testTheColoursAreOpaque() {
        for (state in files.keys) assertEquals(255, StateColours.of(state)!!.alpha)
    }

    fun testAStateWithoutAWaitHasNoColour() {
        for (state in listOf(AgentState.NONE, AgentState.IDLE, AgentState.WORKING, AgentState.EXTERNAL_WAIT)) {
            assertNull("$state", StateColours.of(state))
        }
    }

    fun testTheColourIsAColour() {
        assertTrue(StateColours.of(AgentState.YOUR_TURN) is Color)
    }
}
