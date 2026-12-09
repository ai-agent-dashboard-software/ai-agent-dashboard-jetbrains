package tools.automatis.aiagentdashboard

import junit.framework.TestCase
import java.awt.Color

/** The background of the Queue block: the editor's when it differs clearly from the panel's, else the panel's shifted a little. */
class QueueLookTest : TestCase() {
    private fun luminance(colour: Color) = 0.299 * colour.red + 0.587 * colour.green + 0.114 * colour.blue

    fun testADifferentEditorBackgroundIsKept() {
        val lightPanel = Color(0xF7F8FA)
        val darkPanel = Color(0x2B2D30)

        assertEquals(Color.WHITE, QueueLook.of(lightPanel, Color.WHITE))
        assertEquals(Color(0x1E1F22), QueueLook.of(darkPanel, Color(0x1E1F22)))
    }

    fun testEqualDarkBackgroundsGiveALighterBlockByAFewPercent() {
        val panel = Color(0x2B2D30)

        val block = QueueLook.of(panel, panel)

        assertTrue(luminance(block) > luminance(panel))
        assertEquals(Color(0x36383A), block)
        assertTrue("subtle", luminance(block) - luminance(panel) < 15)
    }

    fun testEqualLightBackgroundsGiveADarkerBlockByAFewPercent() {
        val block = QueueLook.of(Color.WHITE, Color.WHITE)

        assertEquals(Color(0xF2F2F2), block)
        assertTrue(luminance(block) < luminance(Color.WHITE))
    }

    fun testADifferenceBelowTheThresholdCountsAsEqual() {
        val panel = Color(0x2B2D30)
        val nearly = Color(panel.red + 2, panel.green + 2, panel.blue + 2)

        val clear = Color(panel.red + 10, panel.green + 10, panel.blue + 10)

        assertEquals(QueueLook.of(panel, panel), QueueLook.of(panel, nearly))
        assertEquals("a clear difference keeps the editor", clear, QueueLook.of(panel, clear))
    }
}
