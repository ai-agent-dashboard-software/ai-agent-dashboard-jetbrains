package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.components.service
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.UIUtil
import tools.automatis.aiagentdashboard.harness.ProgramCache
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import tools.automatis.aiagentdashboard.hooks.FakeInstaller
import tools.automatis.aiagentdashboard.hooks.HookAgent
import tools.automatis.aiagentdashboard.hooks.HookCommands
import tools.automatis.aiagentdashboard.hooks.HookStatus
import tools.automatis.aiagentdashboard.hooks.MemoryConsent
import tools.automatis.aiagentdashboard.hooks.RecordingAlerts
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel

class AiAgentDashboardConfigurableTest : BasePlatformTestCase() {
    private val settings get() = service<AiAgentDashboardSettings>()
    private val alerts = RecordingAlerts()
    private val consent = MemoryConsent()
    private val kimi = FakeInstaller(HookAgent.KIMI_CODE, HookStatus.NOT_INSTALLED)
    private val agy = FakeInstaller(HookAgent.ANTIGRAVITY, HookStatus.NOT_INSTALLED)
    private val overrides = AgentProgramSettings()
    private val automatic = mutableMapOf<String, Path>()
    private val programs = ProgramCache(configured = { overrides.path(it) }, search = { automatic[it] }, background = { it.run() })

    override fun setUp() {
        super.setUp()
        Disposer.register(testRootDisposable) {
            settings.highlight = true
            settings.panelInAllWindows = true
            settings.showQueue = true
            settings.restoreTerminalLayout = true
        }
        settings.highlight = true
        settings.panelInAllWindows = true
        settings.showQueue = true
        settings.restoreTerminalLayout = true
    }

    private fun page(): Pair<AiAgentDashboardConfigurable, JComponent> {
        val configurable = AiAgentDashboardConfigurable(listOf(kimi, agy), HookCommands(alerts, consent), overrides, programs) { it.run() }
        Disposer.register(testRootDisposable) { configurable.disposeUIResources() }
        val component = configurable.createComponent()!!
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        return configurable to component
    }

    private fun highlightBox(component: JComponent) =
        UIUtil.findComponentsOfType(component, JBCheckBox::class.java).single { it.text == "Highlight terminals that need you" }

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

    fun testTheHighlightCheckboxIsOnByDefaultAndTheSettingChangesOnlyOnApply() {
        val (configurable, component) = page()
        val box = highlightBox(component)
        assertTrue(box.isSelected)
        assertFalse(configurable.isModified)

        box.isSelected = false
        assertTrue(configurable.isModified)
        assertTrue(settings.highlight)

        configurable.apply()
        assertFalse(settings.highlight)
        assertFalse(configurable.isModified)

        box.isSelected = true
        configurable.apply()
        assertTrue(settings.highlight)
    }

    fun testThePageHasOneCheckboxForTheFramesAndTheFlashesAndItStandsFirstAndNoCheckboxForTheQueue() {
        val (_, component) = page()
        val boxes = UIUtil.findComponentsOfType(component, JBCheckBox::class.java).map { it.text }

        assertEquals(
            listOf(
                "Highlight terminals that need you",
                "Highlight the current project with its color",
                "Restore the terminal layout after a restart",
                "Open and close the panel in all project windows",
            ),
            boxes,
        )
    }

    fun testTheColourCheckboxStandsBesideTheHighlightIsOnByDefaultAndChangesTheSettingOnApply() {
        val (configurable, component) = page()
        val box =
            UIUtil.findComponentsOfType(component, JBCheckBox::class.java).single {
                it.text ==
                    "Highlight the current project with its color"
            }
        assertTrue(box.isSelected)

        box.isSelected = false
        assertTrue(settings.currentProjectColour)
        configurable.apply()

        assertFalse(settings.currentProjectColour)
        assertTrue("the highlight is untouched", settings.highlight)
        settings.currentProjectColour = true
    }

    fun testTheRestoreCheckboxIsOnByDefaultAndTheSettingChangesOnlyOnApply() {
        val (configurable, component) = page()
        val box =
            UIUtil.findComponentsOfType(component, JBCheckBox::class.java).single {
                it.text ==
                    "Restore the terminal layout after a restart"
            }
        assertTrue(box.isSelected)

        box.isSelected = false
        assertTrue(configurable.isModified)
        assertTrue(settings.restoreTerminalLayout)

        configurable.apply()
        assertFalse(settings.restoreTerminalLayout)
        assertTrue("the other options are untouched", settings.highlight && settings.showQueue)
        assertFalse(configurable.isModified)

        box.isSelected = true
        configurable.apply()
        assertTrue(settings.restoreTerminalLayout)
    }

    fun testAChangeFromTheQuickMenuWhileThePageIsOpenIsNotWrittenBackByApplyAndShowsInTheBox() {
        val (configurable, component) = page()
        val highlight = highlightBox(component)
        val panel = UIUtil.findComponentsOfType(component, JBCheckBox::class.java).single { it.text.startsWith("Open and close") }

        // The menu turns the highlight off while the page, which showed it on, is open; the user changes another box on the page.
        settings.highlight = false
        panel.isSelected = false
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertFalse("the box follows the menu", highlight.isSelected)
        assertTrue(configurable.isModified)

        configurable.apply()

        assertFalse("the value of the menu stays", settings.highlight)
        assertFalse(settings.panelInAllWindows)
        assertTrue(settings.showQueue)
        assertFalse(configurable.isModified)
    }

    fun testAChangeFromTheMenuDoesNotTakeAwayAChoiceOfTheUserOnTheSameBox() {
        val (configurable, component) = page()
        val highlight = highlightBox(component)

        highlight.isSelected = false
        settings.restoreTerminalLayout = false
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertFalse("the user's choice stays", highlight.isSelected)
        assertFalse(
            UIUtil
                .findComponentsOfType(
                    component,
                    JBCheckBox::class.java,
                ).single { it.text.startsWith("Restore the terminal layout") }
                .isSelected,
        )
        configurable.apply()
        assertFalse(settings.highlight)
        assertFalse(settings.restoreTerminalLayout)
    }

    fun testAnOldValueOfAnUntouchedBoxIsNeverWrittenOverTheMenu() {
        val (configurable, _) = page()
        settings.highlight = false

        configurable.apply()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertFalse(settings.highlight)
    }

    fun testThePageListensToTheSettingOnlyWhileItIsOpen() {
        val (configurable, _) = page()
        configurable.disposeUIResources()

        settings.highlight = false
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertFalse(settings.highlight)
    }

    fun testThePanelInAllWindowsCheckboxIsOnByDefaultAndTheSettingChangesOnlyOnApply() {
        val (configurable, component) = page()
        val box =
            UIUtil.findComponentsOfType(component, JBCheckBox::class.java).single {
                it.text ==
                    "Open and close the panel in all project windows"
            }
        assertTrue(box.isSelected)

        box.isSelected = false
        assertTrue(configurable.isModified)
        assertTrue(settings.panelInAllWindows)

        configurable.apply()
        assertFalse(settings.panelInAllWindows)
    }

    fun testResetTakesTheCheckboxBackToTheSetting() {
        val (configurable, component) = page()
        val box = highlightBox(component)
        box.isSelected = false

        configurable.reset()

        assertTrue(box.isSelected)
    }

    fun testThePageHasOneSectionWithOneRowForEachAgentAndAHookButtonOnlyForTheAgentsWithAHook() {
        val (_, component) = page()

        for (signature in harnessCatalogue) {
            assertTrue(
                signature.harness.productName,
                labels(component).contains(signature.harness.productName + ":"),
            )
        }
        assertEquals(6, programFields(component).size)
        val buttons = UIUtil.findComponentsOfType(component, JButton::class.java).filter { it.name?.startsWith("hook-button-") == true }
        assertEquals(2, buttons.size)
    }

    fun testTheAgentsSectionSaysWhatAHookIsFor() {
        val (_, component) = page()

        // The HTML of the pane breaks a long line, so the blanks are made one.
        val texts =
            UIUtil
                .findComponentsOfType(component, javax.swing.JEditorPane::class.java)
                .map { it.text.orEmpty().replace(Regex("\\s+"), " ") }
        assertTrue(
            texts.toString(),
            texts.any { it.contains("A hook lets AI Agent Dashboard show when an agent works, asks, finishes or fails.") },
        )
    }

    private fun programFields(component: JComponent) =
        UIUtil.findComponentsOfType(component, TextFieldWithBrowseButton::class.java).filter {
            it.name?.startsWith(AiAgentDashboardConfigurable.programFieldName("")) == true
        }

    private fun programField(
        component: JComponent,
        agentId: String,
    ) = programFields(component).single { it.name == AiAgentDashboardConfigurable.programFieldName(agentId) }

    private fun hint(field: TextFieldWithBrowseButton) = (field.textField as JBTextField).emptyText.text

    private fun executable(name: String): Path {
        val file = Files.createTempFile(name, "")
        file.toFile().setExecutable(true)
        file.toFile().deleteOnExit()
        return file
    }

    fun testEveryFieldIsEmptyWhichMeansAutomaticAndSaysWhatTheSearchFoundOrNotFound() {
        val codex = executable("codex")
        automatic["codex"] = codex

        val (_, component) = page()

        assertTrue(programFields(component).all { it.text.isEmpty() })
        assertEquals(codex.toString(), hint(programField(component, "codex")))
        assertEquals("Not found", hint(programField(component, "grok")))
    }

    fun testAFieldShowsTheProgramThatWasChosenBefore() {
        overrides.setPath("claude-code", "/opt/tools/claude")

        val (configurable, component) = page()

        assertEquals("/opt/tools/claude", programField(component, "claude-code").text)
        assertFalse(configurable.isModified)
    }

    fun testAPathChangesTheSettingsOnlyOnApplyAndAnEmptyFieldRemovesTheChoice() {
        val own = executable("my-grok")
        val (configurable, component) = page()
        val field = programField(component, "grok")

        field.text = " $own "
        assertTrue(configurable.isModified)
        assertNull(overrides.path("grok"))

        configurable.apply()
        assertEquals(own.toString(), overrides.path("grok"))
        assertFalse(configurable.isModified)

        field.text = ""
        configurable.apply()
        assertNull(overrides.path("grok"))
    }

    fun testApplyRenewsTheListOfInstalledAgents() {
        val own = executable("my-kimi")
        val (configurable, component) = page()
        assertEquals(emptyList<String>(), programs.installed().map { it.id })

        programField(component, "kimi-code").text = own.toString()
        configurable.apply()

        assertEquals(listOf("kimi-code"), programs.installed().map { it.id })
    }

    fun testAPathThatIsNotAnExecutableFileIsRefusedAndNothingIsStored() {
        val (configurable, component) = page()

        for (bad in listOf("claude", "~/bin/claude", "/definitely/not/here/claude", System.getProperty("java.io.tmpdir"))) {
            programField(component, "claude-code").text = bad
            try {
                configurable.apply()
                fail("<$bad> was accepted")
            } catch (_: ConfigurationException) {
            }
            assertNull(bad, overrides.path("claude-code"))
        }
    }

    fun testResetTakesAFieldBackToTheStoredChoice() {
        overrides.setPath("codex", "/opt/tools/codex")
        val (configurable, component) = page()
        val field = programField(component, "codex")
        field.text = "/something/else"

        configurable.reset()

        assertEquals("/opt/tools/codex", field.text)
    }

    fun testTheHintFollowsTheSearchWhenThePageIsReset() {
        val (configurable, component) = page()
        assertEquals("Not found", hint(programField(component, "gemini-cli")))
        automatic["gemini"] = executable("gemini")

        configurable.reset()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(automatic["gemini"].toString(), hint(programField(component, "gemini-cli")))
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
