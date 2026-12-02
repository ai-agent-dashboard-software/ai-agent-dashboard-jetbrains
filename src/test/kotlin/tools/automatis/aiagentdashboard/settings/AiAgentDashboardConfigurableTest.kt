package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBCheckBox
import com.intellij.util.ui.UIUtil
import tools.automatis.aiagentdashboard.hooks.FakeInstaller
import tools.automatis.aiagentdashboard.hooks.HookAgent
import tools.automatis.aiagentdashboard.hooks.HookCommands
import tools.automatis.aiagentdashboard.hooks.HookStatus
import tools.automatis.aiagentdashboard.hooks.MemoryConsent
import tools.automatis.aiagentdashboard.hooks.RecordingAlerts
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel

class AiAgentDashboardConfigurableTest : BasePlatformTestCase() {
    private val settings get() = service<AiAgentDashboardSettings>()
    private val alerts = RecordingAlerts()
    private val consent = MemoryConsent()
    private val kimi = FakeInstaller(HookAgent.KIMI_CODE, HookStatus.NOT_INSTALLED)
    private val agy = FakeInstaller(HookAgent.ANTIGRAVITY, HookStatus.NOT_INSTALLED)

    override fun setUp() {
        super.setUp()
        Disposer.register(testRootDisposable) { settings.frameFocusedTerminal = true }
        settings.frameFocusedTerminal = true
    }

    private fun page(): Pair<AiAgentDashboardConfigurable, JComponent> {
        val configurable = AiAgentDashboardConfigurable(listOf(kimi, agy), HookCommands(alerts, consent)) { it.run() }
        Disposer.register(testRootDisposable) { configurable.disposeUIResources() }
        val component = configurable.createComponent()!!
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        return configurable to component
    }

    private fun frameBox(component: JComponent) =
        UIUtil.findComponentsOfType(component, JBCheckBox::class.java).single { it.text.startsWith("Frame the terminal") }

    private fun labels(component: JComponent) = UIUtil.findComponentsOfType(component, JLabel::class.java).map { it.text.orEmpty() }

    private fun buttonOf(
        component: JComponent,
        agent: HookAgent,
    ) = UIUtil.findComponentsOfType(component, JButton::class.java).single { it.name == AiAgentDashboardConfigurable.buttonName(agent.id) }

    private fun statusOf(
        component: JComponent,
        agent: HookAgent,
    ) = UIUtil
        .findComponentsOfType(
            component,
            JLabel::class.java,
        ).single { it.name == AiAgentDashboardConfigurable.statusName(agent.id) }
        .text

    fun testTheFrameCheckboxIsOnByDefaultAndTheSettingChangesOnlyOnApply() {
        val (configurable, component) = page()
        val box = frameBox(component)
        assertTrue(box.isSelected)
        assertFalse(configurable.isModified)

        box.isSelected = false
        assertTrue(configurable.isModified)
        assertTrue(settings.frameFocusedTerminal)

        configurable.apply()
        assertFalse(settings.frameFocusedTerminal)
        assertFalse(configurable.isModified)

        box.isSelected = true
        configurable.apply()
        assertTrue(settings.frameFocusedTerminal)
    }

    fun testResetTakesTheCheckboxBackToTheSetting() {
        val (configurable, component) = page()
        val box = frameBox(component)
        box.isSelected = false

        configurable.reset()

        assertTrue(box.isSelected)
    }

    fun testThePageHasOneSectionWithOneRowForEachAgent() {
        val (_, component) = page()

        assertTrue(labels(component).contains("Kimi Code:"))
        assertTrue(labels(component).contains("Antigravity:"))
        assertEquals(2, UIUtil.findComponentsOfType(component, JButton::class.java).size)
    }

    fun testAnAgentThatIsNotInstalledSaysSoAndHasNoButton() {
        val (_, component) = page()

        assertEquals("Not installed", statusOf(component, HookAgent.KIMI_CODE))
        assertFalse(buttonOf(component, HookAgent.KIMI_CODE).isVisible)
        assertEquals("Not installed", statusOf(component, HookAgent.ANTIGRAVITY))
        assertFalse(buttonOf(component, HookAgent.ANTIGRAVITY).isVisible)
    }

    fun testWhenTheHookIsNotAddedTheRowSaysSoAndTheButtonAddsIt() {
        agy.status = HookStatus.NOT_ADDED
        val (_, component) = page()
        assertEquals("Not added", statusOf(component, HookAgent.ANTIGRAVITY))
        val button = buttonOf(component, HookAgent.ANTIGRAVITY)
        assertEquals("Add", button.text)

        button.doClick()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(1, agy.adds)
        assertEquals(0, kimi.adds)
        assertEquals(listOf("added:antigravity-cli"), alerts.events)
        assertEquals("Added", statusOf(component, HookAgent.ANTIGRAVITY))
        assertEquals("Remove", button.text)
    }

    fun testWhenTheHookIsAddedTheButtonRemovesItAndItStaysRemoved() {
        kimi.status = HookStatus.ADDED
        val (_, component) = page()
        val button = buttonOf(component, HookAgent.KIMI_CODE)
        assertEquals("Added", statusOf(component, HookAgent.KIMI_CODE))
        assertEquals("Remove", button.text)

        button.doClick()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(1, kimi.removes)
        assertEquals(listOf("removed:kimi-code"), alerts.events)
        assertEquals("Add", button.text)
        assertTrue(consent.isRemovedByUser("kimi-code"))
    }

    fun testAddingAgainOnThePageTakesBackTheRemoval() {
        kimi.status = HookStatus.NOT_ADDED
        consent.removed += "kimi-code"
        val (_, component) = page()

        buttonOf(component, HookAgent.KIMI_CODE).doClick()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertFalse(consent.isRemovedByUser("kimi-code"))
    }
}
