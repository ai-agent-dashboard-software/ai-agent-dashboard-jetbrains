package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters
import com.intellij.util.xmlb.XmlSerializer

/**
 * The layout of the Terminal tool window as the state file keeps it: the shape of the file, what a damaged or edited file gives back, what a
 * setter does when the layout is the stored one, and that a project that is forgotten loses its layout with the rest of its choices.
 */
class AiAgentDashboardLayoutStateTest : BasePlatformTestCase() {
    private fun serialised(state: AiAgentDashboardExpansionState): String =
        JDOMUtil.write(XmlSerializer.serialize(state.state, SkipDefaultValuesSerializationFilters(AiAgentDashboardExpansionState.State())))

    private fun load(
        state: AiAgentDashboardExpansionState,
        xml: String,
    ) {
        state.loadState(XmlSerializer.deserialize(JDOMUtil.load(xml), AiAgentDashboardExpansionState.State::class.java))
    }

    private fun place(
        name: String,
        ordinal: Int = 0,
    ) = TabPlace(name, ordinal)

    private val nested =
        SavedSplit(
            false,
            0.6f,
            SavedPane(listOf(place("Local"), place("Local", 1)), place("Local", 1)),
            SavedSplit(true, 0.25f, SavedPane(listOf(place("build")), null), SavedPane(listOf(place("logs"), place("x")), place("x"))),
        )

    fun testNothingIsStoredAtFirst() {
        assertNull(AiAgentDashboardExpansionState().terminalLayout("/a"))
    }

    fun testALayoutComesBackThroughTheFile() {
        val state = AiAgentDashboardExpansionState()
        state.setTerminalLayout("/a", nested)

        val reopened = AiAgentDashboardExpansionState()
        load(reopened, serialised(state))

        assertEquals(nested, reopened.terminalLayout("/a"))
        assertNull(reopened.terminalLayout("/b"))
    }

    fun testTheFileHasAnElementForTheProjectWithTheSplitsAndPanesInOrderAndTheTabsInThePanes() {
        val state = AiAgentDashboardExpansionState()
        state.setTerminalLayout("/a", nested)

        val xml = serialised(state)

        assertTrue(xml, xml.contains("""<layout path="/a">"""))
        val order = Regex("<(split|pane)\\b").findAll(xml).map { it.groupValues[1] }.toList()
        assertEquals(listOf("split", "pane", "split", "pane", "pane"), order)
        assertTrue(xml, xml.contains("""<tab name="Local" ordinal="1" />"""))
    }

    fun testALayoutThatIsStoredAlreadyChangesNothingWhenItIsStoredAgain() {
        val state = AiAgentDashboardExpansionState()
        state.setTerminalLayout("/a", nested)
        val count = state.stateModificationCount

        state.setTerminalLayout("/a", nested)
        state.setTerminalLayout("/b", null)

        assertEquals(count, state.stateModificationCount)
    }

    fun testANullLayoutRemovesTheStoredOneAndLeavesTheOthers() {
        val state = AiAgentDashboardExpansionState()
        state.setTerminalLayout("/a", nested)
        state.setTerminalLayout("/b", nested)

        state.setTerminalLayout("/a", null)

        assertNull(state.terminalLayout("/a"))
        assertEquals(nested, state.terminalLayout("/b"))
    }

    fun testALayoutOfOnePaneIsNotStored() {
        val state = AiAgentDashboardExpansionState()

        state.setTerminalLayout("/a", SavedPane(listOf(place("Local")), null))

        assertNull(state.terminalLayout("/a"))
        assertFalse(serialised(state).contains("layout"))
    }

    fun testAFileOfAnEarlierVersionHasNoLayoutAndLoads() {
        val state = AiAgentDashboardExpansionState()

        load(state, """<component hiddenGroupExpanded="true"><collapsed path="/a" /></component>""")

        assertNull(state.terminalLayout("/a"))
        assertTrue(state.hiddenGroupExpanded)
    }

    fun testALayoutThatIsCutOffOrHasExtraElementsOrNoTabsIsNotGivenBack() {
        val state = AiAgentDashboardExpansionState()

        load(
            state,
            """<component>
                 <layout path="/cut"><split vertical="false" share="500" /><pane selected="-1"><tab name="a" ordinal="0" /></pane></layout>
                 <layout path="/extra"><pane selected="-1"><tab name="a" ordinal="0" /></pane><pane selected="-1"><tab name="b" ordinal="0" /></pane></layout>
                 <layout path="/empty"><split vertical="false" share="500" /><pane selected="-1" /><pane selected="-1" /></layout>
                 <layout path="/none" />
               </component>""",
        )

        assertNull(state.terminalLayout("/cut"))
        assertNull(state.terminalLayout("/extra"))
        assertNull(state.terminalLayout("/empty"))
        assertNull(state.terminalLayout("/none"))
        assertEquals(emptyList<String>(), state.state.layouts.map { it.path })
    }

    fun testASelectionOutsideThePaneAndAShareOutsideTheLimitsAreCleaned() {
        val state = AiAgentDashboardExpansionState()

        load(
            state,
            """<component><layout path="/a"><split vertical="true" share="2000" />
                 <pane selected="5"><tab name="a" ordinal="0" /></pane>
                 <pane selected="0"><tab name="b" ordinal="-3" /></pane></layout></component>""",
        )

        assertEquals(
            SavedSplit(true, 0.95f, SavedPane(listOf(place("a")), null), SavedPane(listOf(place("b")), place("b"))),
            state.terminalLayout("/a"),
        )
    }

    fun testALayoutOfAPathThatXmlCannotHoldComesBack() {
        val state = AiAgentDashboardExpansionState()
        val path = "/p\u0001x"
        state.setTerminalLayout(path, nested)

        val reopened = AiAgentDashboardExpansionState()
        load(reopened, serialised(state))

        assertEquals(nested, reopened.terminalLayout(path))
    }

    fun testAProjectThatIsForgottenLosesItsLayoutAndAProjectThatHasOnlyALayoutCountsAsOneWithChoices() {
        val state = AiAgentDashboardExpansionState()
        val projects = (0 until MAX_STORED_PROJECTS + 3).map { "/limit/p%03d".format(it) }
        projects.forEach { state.setTerminalLayout(it, nested) }

        val forgotten = state.limitProjects(open = emptySet(), hidden = emptyList())

        assertEquals(3, forgotten.size)
        forgotten.forEach { assertNull(state.terminalLayout(it)) }
        assertEquals(MAX_STORED_PROJECTS, state.state.layouts.size)
    }
}
