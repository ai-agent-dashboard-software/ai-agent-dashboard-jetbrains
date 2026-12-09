package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings

/** The setting of the flashes reaches the flashes of the model at once: the model listens to it, and turning it off stops what plays. */
class FlashSettingTest : BasePlatformTestCase() {
    private val settings get() = service<AiAgentDashboardSettings>()
    private val target = TerminalTarget("/work/alpha", "t1")

    override fun tearDown() {
        try {
            settings.highlight = true
        } finally {
            super.tearDown()
        }
    }

    fun testTurningTheFlashesOffStopsTheRowsAndTheFramesAtOnceAndTellsTheirViews() {
        val model = newTestModel(testRootDisposable)
        var rowsTold = 0
        var framesTold = 0
        model.flashes.onChanged(testRootDisposable) { rowsTold++ }
        model.frameFlashes.onChanged(testRootDisposable) { framesTold++ }
        model.callFlashers.call(target, AgentState.YOUR_TURN)
        assertTrue(model.flashes.isPlaying())
        val rows = rowsTold
        val frames = framesTold

        settings.highlight = false

        assertFalse(model.flashes.isPlaying())
        assertEquals(rows + 1, rowsTold)
        assertEquals(frames + 1, framesTold)
        model.callFlashers.call(target, AgentState.FAILED)
        assertFalse("nothing starts while it is off", model.flashes.isPlaying())

        settings.highlight = true
        model.callFlashers.call(target, AgentState.FAILED)
        assertTrue(model.flashes.isPlaying())
    }
}
