package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.ui.InplaceButton
import com.intellij.util.ui.JBUI
import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters
import com.intellij.util.xmlb.XmlSerializer
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.newTestModel
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Container
import java.awt.ContainerOrderFocusTraversalPolicy
import java.awt.Dimension
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import javax.swing.JEditorPane
import javax.swing.JPanel
import javax.swing.KeyStroke
import javax.swing.SwingUtilities

/**
 * The one-time message at the top of the panel: it is there with Focus Mode on from the start, in every window, until the user closes it
 * in any window, and then it is gone from all of them and does not come back; its text follows Focus Mode; it fits the width
 * and the height of the panel at every scale; it takes no focus and can be reached and read without the mouse.
 */
internal class AiAgentDashboardOnboardingTest : ColumnsTestCase() {
    // The product starts with Focus Mode on and the message open, which is the state of these tests.
    override val focusModeAtStart: Boolean = true
    override val onboardingClosedAtStart: Boolean = false

    private val projects = MutableStateFlow(listOf(alpha, beta))

    private fun panelOn(
        parent: Disposable = Disposer.newDisposable(testRootDisposable, "panel parent"),
        flow: MutableStateFlow<List<ProjectEntry>> = projects,
    ): AiAgentDashboardPanel {
        val panel = AiAgentDashboardPanel(model, alpha.id, parent, flow)
        panel.columns.pointerLocation = { null }
        settle()
        return panel
    }

    private fun layOutAt(
        panel: AiAgentDashboardPanel,
        width: Int,
        height: Int,
    ) {
        panel.size = Dimension(width, height)

        fun layOutTree(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layOutTree)
        }
        layOutTree(panel)
        layOutTree(panel)
    }

    private fun descendants(container: Container): List<Component> =
        container.components.flatMap { listOf(it) + ((it as? Container)?.let(::descendants).orEmpty()) }

    // What the pane of the banner shows: the text of its document.
    private val AiAgentDashboardOnboarding.readText: String
        get() =
            descendants(banner)
                .filterIsInstance<JEditorPane>()
                .single()
                .let { it.document.getText(0, it.document.length) }
                .trim()

    // The control of the banner that closes it, which is the one button that the banner has here.
    private val AiAgentDashboardOnboarding.closeButton: InplaceButton get() = descendants(banner).filterIsInstance<InplaceButton>().single()

    private fun press(button: InplaceButton) {
        val event = MouseEvent(button, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(), 0, 5, 5, 1, false, MouseEvent.BUTTON1)
        button.doClick(event)
    }

    private val textFocusOn = "Only agents that wait for you are shown. Turn Focus Mode off to see all terminals."
    private val textFocusOff = "All terminals are shown. Turn Focus Mode on to see only agents that wait for you."

    // ---- the start

    fun testTheMessageIsShownFromTheStartWithTheTextOfFocusModeOn() {
        val panel = panelOn()

        assertTrue(panel.onboarding.isVisible)
        assertEquals(textFocusOn, panel.onboarding.readText)
    }

    fun testTheMessageStandsAboveTheColumnsOutsideTheScrollPaneInTheFullWidthOfThePanel() {
        val panel = panelOn()
        layOutAt(panel, 300, 400)

        assertSame(panel, panel.onboarding.parent)
        assertEquals(0, panel.onboarding.x)
        assertEquals(300, panel.onboarding.width)
        assertTrue(panel.onboarding.height > 0)
        val scrollPane = panel.components.single { it !== panel.onboarding }
        assertTrue("the list starts below the message", scrollPane.y >= panel.onboarding.y + panel.onboarding.height)
        assertFalse(SwingUtilities.isDescendingFrom(panel.onboarding, scrollPane))
    }

    fun testAFreshModelWithNoStoredChoiceHasFocusModeOnInEveryWindow() {
        val first = panelOn()
        val second = panelOn()

        assertTrue(model.focusMode.value)
        assertEquals(first.onboarding.readText, second.onboarding.readText)
        assertEquals(textFocusOn, first.onboarding.readText)
    }

    // ---- the text follows Focus Mode

    fun testTheTextSwitchesToTheTextOfTheNewStateWhenFocusModeIsToggledWhileTheMessageIsVisible() {
        val panel = panelOn()
        assertEquals(textFocusOn, panel.onboarding.readText)

        model.setFocusMode(false)
        settle()
        assertEquals(textFocusOff, panel.onboarding.readText)
        assertTrue(panel.onboarding.isVisible)

        model.setFocusMode(true)
        settle()
        assertEquals(textFocusOn, panel.onboarding.readText)
        assertTrue(panel.onboarding.isVisible)
    }

    fun testASwitchOfFocusModeChangesTheTextInEveryWindowAndKeepsTheMessageOpen() {
        val first = panelOn()
        val second = panelOn()

        model.setFocusMode(false)
        settle()

        assertEquals(textFocusOff, first.onboarding.readText)
        assertEquals(textFocusOff, second.onboarding.readText)
        assertTrue(first.onboarding.isVisible && second.onboarding.isVisible)
        assertFalse(model.onboardingDismissed.value)
    }

    fun testAFocusModeThatTheUserStoredAsOffShowsTheTextOfTheOffStateFromTheStart() {
        service<AiAgentDashboardExpansionState>().setFocusMode(false)
        model = newTestModel(testRootDisposable)

        assertEquals(textFocusOff, panelOn().onboarding.readText)
    }

    fun testASizeQueryLeavesTheBannerAndItsChildrenAsTheLayoutGaveThem() {
        val panel = panelOn()
        layOutAt(panel, 300, 400)
        val banner = panel.onboarding.banner
        val bounds = banner.bounds
        val laidOut = descendants(banner).map { it.bounds }

        panel.onboarding.preferredSize
        panel.preferredSize

        assertEquals("the banner keeps its bounds", bounds, banner.bounds)
        assertEquals("its children keep theirs", laidOut, descendants(banner).map { it.bounds })
        assertTrue(banner.height < 400)
    }

    fun testAClosedMessageKeepsItsTextWhenFocusModeIsSwitched() {
        val panel = panelOn()
        press(panel.onboarding.closeButton)
        settle()

        model.setFocusMode(false)
        settle()

        assertFalse(panel.onboarding.isVisible)
        assertEquals("the closed banner is not rebuilt", textFocusOn, panel.onboarding.readText)
    }

    // The bundle holds the two whole texts, one for each state of Focus Mode.
    fun testTheBundleHoldsTheTwoWholeTexts() {
        assertEquals(textFocusOn, AiAgentDashboardOnboarding.bundledMessage(true))
        assertEquals(textFocusOff, AiAgentDashboardOnboarding.bundledMessage(false))
    }

    // The rules of the platform for a banner (two sentences at most, sentence case, a full stop after each of several sentences, no
    // exclamation mark, no word for a physical action) and the budget of 18 words of the message, for the text of each state.
    fun testTheTextsAreShortAndFollowThePunctuationAndCapitalizationRulesOfThePlatform() {
        for (text in listOf(AiAgentDashboardOnboarding.bundledMessage(false), AiAgentDashboardOnboarding.bundledMessage(true))) {
            assertTrue("$text has at most 18 words", Regex("\\S+").findAll(text).count() <= 18)
            assertEquals("two sentences: $text", 2, text.split(". ").size)
            assertTrue("a full stop after each of two sentences: $text", text.endsWith("."))
            assertFalse("no exclamation mark", text.contains("!"))
            assertFalse("no click, no press: $text", text.contains(Regex("\\b(click|press)", RegexOption.IGNORE_CASE)))
            for (sentence in text.split(". ")) {
                assertTrue("sentence case, starting with a capital: $sentence", sentence.first().isUpperCase())
                assertEquals(
                    "sentence case, no capital after the first word but the terms of the product: $sentence",
                    emptyList<String>(),
                    titleCased(sentence),
                )
            }
        }
    }

    // The words of a sentence after the first that begin with a capital and are not the name Focus Mode, which stands at any place.
    private fun titleCased(sentence: String): List<String> =
        sentence
            .removeSuffix(".")
            .split(" ")
            .drop(1)
            .filter { it.first().isUpperCase() && it != "Focus" && it != "Mode" }

    // ---- the close control closes it for good, in every window

    fun testClosingTheMessageInOneWindowClosesItInEveryWindowAndStoresIt() {
        val first = panelOn()
        val second = panelOn()
        layOutAt(first, 300, 400)

        press(first.onboarding.closeButton)
        settle()

        assertFalse(first.onboarding.isVisible)
        assertFalse(second.onboarding.isVisible)
        assertEquals(Dimension(0, 0), first.onboarding.preferredSize)
        assertTrue(model.onboardingDismissed.value)
        assertTrue(service<AiAgentDashboardExpansionState>().onboardingDismissed)
    }

    fun testAPanelThatIsOpenedAfterTheMessageWasClosedDoesNotShowIt() {
        press(panelOn().onboarding.closeButton)
        settle()

        assertFalse(panelOn().onboarding.isVisible)
    }

    fun testASwitchOfFocusModeDoesNotBringTheClosedMessageBack() {
        val panel = panelOn()
        press(panel.onboarding.closeButton)
        settle()

        model.setFocusMode(false)
        model.setFocusMode(true)
        settle()

        assertFalse(panel.onboarding.isVisible)
    }

    // The state is written to the file and read back, as the platform does at the end and at the start of an IDE session, and a model that
    // starts on the loaded state is the model of the next session.
    fun testTheClosedMessageIsNotShownAfterTheStateIsReloadedFromXmlAndAnOpenOneIsShownAgain() {
        val expansionState = service<AiAgentDashboardExpansionState>()
        val skipDefaults = SkipDefaultValuesSerializationFilters(AiAgentDashboardExpansionState.State())
        val open = XmlSerializer.serialize(expansionState.state, skipDefaults)
        assertEquals("a fresh state writes nothing for the message", null, open.getAttributeValue("onboardingDismissed"))
        val reopened = AiAgentDashboardExpansionState()
        reopened.loadState(XmlSerializer.deserialize(open, AiAgentDashboardExpansionState.State::class.java))
        assertFalse(reopened.onboardingDismissed)

        press(panelOn().onboarding.closeButton)
        settle()
        val closed = XmlSerializer.serialize(expansionState.state, skipDefaults)
        assertEquals("true", closed.getAttributeValue("onboardingDismissed"))
        expansionState.loadState(AiAgentDashboardExpansionState.State())
        expansionState.loadState(XmlSerializer.deserialize(closed, AiAgentDashboardExpansionState.State::class.java))
        model = newTestModel(testRootDisposable)

        assertFalse(panelOn().onboarding.isVisible)
    }

    // ---- the size

    private fun assertPartsFit(
        onboarding: AiAgentDashboardOnboarding,
        what: String,
    ) {
        val bounds = Rectangle(0, 0, onboarding.width, onboarding.height)
        val banner = onboarding.banner.bounds
        val text =
            SwingUtilities.convertRectangle(
                onboarding.banner,
                descendants(
                    onboarding.banner,
                ).filterIsInstance<JEditorPane>().single().let {
                    it.bounds
                },
                onboarding,
            )
        assertTrue("$what: the banner $banner is inside $bounds", bounds.contains(banner))
        assertTrue("$what: the banner is as wide as the panel less its margins", banner.width >= onboarding.width - 2 * JBUI.scale(6) - 1)
        assertTrue("$what: the text $text is inside the banner $banner", banner.contains(text))
        val close = onboarding.closeButton.let { SwingUtilities.convertRectangle(it.parent, it.bounds, onboarding) }
        assertTrue("$what: the close control $close is inside the banner $banner", banner.contains(close))
    }

    fun testTheMessageWrapsInANarrowPanelAndFitsAtEveryScale() {
        for (scale in listOf(1f, 1.5f, 2f, 3f)) {
            withScales(user = scale) {
                val panel = panelOn()
                layOutAt(panel, (300 * scale).toInt(), 2000)

                assertPartsFit(panel.onboarding, "narrow at $scale")
                assertTrue("narrow at $scale: the message has a height", panel.onboarding.height > 0)
            }
        }
    }

    fun testTheMessageIsLowerInAWidePanelAtEveryScale() {
        for (scale in listOf(1f, 1.5f, 2f, 3f)) {
            withScales(user = scale) {
                val narrow = panelOn()
                layOutAt(narrow, (300 * scale).toInt(), 2000)
                val wide = panelOn()
                layOutAt(wide, (1200 * scale).toInt(), 2000)

                assertPartsFit(wide.onboarding, "wide at $scale")
                assertTrue("wide at $scale: not higher than the narrow one", wide.onboarding.height <= narrow.onboarding.height)
                if (scale == 1f) assertTrue("wide at $scale: lower than the narrow one", wide.onboarding.height < narrow.onboarding.height)
            }
        }
    }

    // ---- the height: at most the share of the panel, and nothing of it when the text needs more

    fun testTheMessageTakesAtMostTheShareOfTheHeightOfThePanelThatItMayTake() {
        for (scale in listOf(1f, 2f, 3f)) {
            withScales(user = scale) {
                val panel = panelOn()
                val height = (600 * scale).toInt()
                layOutAt(panel, (300 * scale).toInt(), height)

                assertTrue("at $scale the message is shown", panel.onboarding.height > 0)
                assertTrue(
                    "at $scale the message ${panel.onboarding.height} is at most the share of $height",
                    panel.onboarding.height <= height * AiAgentDashboardOnboarding.MAX_SHARE_OF_PANEL,
                )
            }
        }
    }

    fun testAShortPanelHidesTheMessageSoThatTheListHasAllTheRoomAndTheTallerPanelShowsItAgainUnclosed() {
        val panel = panelOn()
        layOutAt(panel, 300, 120)

        assertEquals("the message takes no height", 0, panel.onboarding.height)
        assertFalse("its close control is out of the focus order", panel.onboarding.banner.isVisible)
        val scrollPane = panel.components.single { it !== panel.onboarding }
        assertTrue("the list has the room under the line of the panel", scrollPane.height >= 119)
        assertFalse("it is not closed by that", model.onboardingDismissed.value)

        layOutAt(panel, 300, 700)

        assertTrue(panel.onboarding.height > 0)
        assertTrue(panel.onboarding.banner.isVisible)
        assertTrue(panel.onboarding.banner.height > 0)
        assertTrue(panel.onboarding.height <= 700 * AiAgentDashboardOnboarding.MAX_SHARE_OF_PANEL)
    }

    // The banner of the platform does not get narrower than its least width, so a panel narrower than that has no room for it either.
    fun testAPanelNarrowerThanTheBannerCanBeHidesTheMessageAndAWiderOneShowsItAgainUnclosed() {
        val panel = panelOn()
        layOutAt(panel, 200, 2000)

        assertEquals(0, panel.onboarding.height)
        assertFalse(panel.onboarding.banner.isVisible)
        assertFalse(model.onboardingDismissed.value)

        layOutAt(panel, 300, 2000)

        assertTrue(panel.onboarding.banner.isVisible)
        assertTrue(panel.onboarding.height > 0)
    }

    fun testAMessageThatTheFitHidesIsNotClosedAndStillFollowsFocusMode() {
        val panel = panelOn()
        layOutAt(panel, 200, 2000)
        assertFalse(panel.onboarding.banner.isVisible)

        model.setFocusMode(false)
        settle()
        layOutAt(panel, 300, 2000)

        assertTrue(panel.onboarding.isVisible)
        assertTrue(panel.onboarding.banner.isVisible)
        assertEquals(textFocusOff, panel.onboarding.readText)
    }

    fun testAWidePanelShowsTheMessageInAShortHeightWhereANarrowOneHidesIt() {
        val wide = panelOn()
        layOutAt(wide, 1200, 200)
        val narrow = panelOn()
        layOutAt(narrow, 300, 200)

        assertTrue(wide.onboarding.banner.isVisible)
        assertTrue(wide.onboarding.height > 0)
        assertFalse(narrow.onboarding.banner.isVisible)
        assertEquals(0, narrow.onboarding.height)
    }

    // ---- no focus, a way by the keyboard, the screen reader

    fun testTheMessageTakesNoFocusWhenItIsCreatedChangedOrClosed() {
        val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val before = manager.focusOwner
        val panel = panelOn()
        layOutAt(panel, 300, 400)

        model.setFocusMode(false)
        settle()
        assertSame(before, manager.focusOwner)
        assertTrue(descendants(panel.onboarding).none { it.hasFocus() })
        press(panel.onboarding.closeButton)
        settle()

        assertSame(before, manager.focusOwner)
    }

    fun testTheCloseControlIsReachedWithTheTabKeyAndNothingElseOfTheMessageIs() {
        val panel = panelOn()
        // The policy of a window asks the components in turn; the window here has the peers that a policy needs.
        val window = JPanel(BorderLayout())
        window.add(panel, BorderLayout.CENTER)
        window.isFocusCycleRoot = true
        val policy = ContainerOrderFocusTraversalPolicy()
        window.focusTraversalPolicy = policy
        window.addNotify()
        Disposer.register(testRootDisposable) { window.removeNotify() }
        layOutAt(panel, 300, 400)
        val stops = mutableListOf<Component>()
        var next: Component? = policy.getFirstComponent(window)
        while (next != null && next !in stops) {
            stops += next
            next = policy.getComponentAfter(window, next)
        }

        assertEquals(
            "the only stop in the message is its close control",
            listOf<Component>(panel.onboarding.closeButton),
            stops.filter { SwingUtilities.isDescendingFrom(it, panel.onboarding) },
        )
    }

    fun testTheEnterKeyAndTheSpaceKeyPressTheCloseControl() {
        for (key in listOf(KeyEvent.VK_ENTER, KeyEvent.VK_SPACE)) {
            // Each key has its own state that the message has not seen: the dismissal of the one before is stored in the application state.
            service<AiAgentDashboardExpansionState>().loadState(AiAgentDashboardExpansionState.State())
            val fresh = newTestModel(testRootDisposable).also { it.setFocusMode(true) }
            assertFalse("the message of the key $key is open at the start", fresh.onboardingDismissed.value)
            val panel = AiAgentDashboardPanel(fresh, alpha.id, Disposer.newDisposable(testRootDisposable, "panel"), projects)
            panel.columns.pointerLocation = { null }
            settle()
            layOutAt(panel, 300, 400)
            val button = panel.onboarding.closeButton
            assertTrue("the message is visible before the key $key", panel.onboarding.isVisible && panel.onboarding.banner.isVisible)

            // The key is registered for the control while it has the focus; the registered listener is what the key calls.
            val listener = button.getActionForKeyStroke(KeyStroke.getKeyStroke(key, 0))
            assertNotNull("the key $key is bound", listener)
            listener.actionPerformed(ActionEvent(button, ActionEvent.ACTION_PERFORMED, ""))
            settle()

            assertTrue("the key $key closes the message", fresh.onboardingDismissed.value)
            assertFalse(panel.onboarding.isVisible)
        }
    }

    fun testTheMessageHasANameAndADescriptionThatTheScreenReaderReadsAndTheCloseControlHasItsOwn() {
        val panel = panelOn()

        val context = panel.onboarding.accessibleContext
        assertEquals("AI Agent Dashboard: what this list shows", context.accessibleName)
        assertEquals(textFocusOn, context.accessibleDescription)
        assertEquals("Close", panel.onboarding.closeButton.accessibleContext.accessibleName)

        model.setFocusMode(false)
        settle()

        assertEquals(textFocusOff, context.accessibleDescription)
    }

    // ---- the platform and the colours

    fun testTheMessageIsPaintedByTheBannerOfThePlatformInItsColour() {
        val panel = panelOn()
        layOutAt(panel, 300, 400)
        val image = BufferedImage(300, 400, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            panel.onboarding.paint(graphics)
        } finally {
            graphics.dispose()
        }

        val banner = panel.onboarding.banner.bounds
        val inside = image.getRGB(banner.x + banner.width / 2, banner.y + banner.height - 6)
        assertEquals(JBUI.CurrentTheme.Banner.INFO_BACKGROUND.rgb, inside)
    }

    // ---- what stays behind

    fun testNothingOfTheMessageFollowsTheModelAfterItsParentIsDisposed() {
        val parent = Disposer.newDisposable(testRootDisposable, "panel parent")
        val panel = panelOn(parent)
        val shown = panel.onboarding.readText

        Disposer.dispose(parent)
        model.setFocusMode(false)
        model.dismissOnboarding()
        settle()

        assertEquals("the text is not changed after the disposal", shown, panel.onboarding.readText)
    }
}
