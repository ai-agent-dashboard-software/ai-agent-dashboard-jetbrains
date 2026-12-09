package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters
import com.intellij.util.xmlb.XmlSerializer

class AiAgentDashboardExpansionStateTest : BasePlatformTestCase() {
    private fun load(
        expansionState: AiAgentDashboardExpansionState,
        xml: String,
    ) {
        expansionState.loadState(XmlSerializer.deserialize(JDOMUtil.load(xml), AiAgentDashboardExpansionState.State::class.java))
    }

    // The store of the platform writes a state with this filter, so a default value is not written.
    private fun serialised(expansionState: AiAgentDashboardExpansionState): String =
        JDOMUtil.write(
            XmlSerializer.serialize(
                expansionState.state,
                SkipDefaultValuesSerializationFilters(AiAgentDashboardExpansionState.State()),
            ),
        )

    fun testNothingIsCollapsedAndTheQueueIsOnTheLeftAtFirst() {
        val expansionState = AiAgentDashboardExpansionState()

        assertEquals(emptySet<String>(), expansionState.collapsedProjects)
        assertFalse(expansionState.queueOnRight)
    }

    fun testTheQueueIsOnTheLeftAtFirstAndTheSideIsWrittenOnlyWhenItIsTheRight() {
        val expansionState = AiAgentDashboardExpansionState()
        assertFalse(expansionState.queueOnRight)
        assertFalse(serialised(expansionState).contains("queueOnRight"))

        expansionState.setQueueOnRight(true)
        val count = expansionState.stateModificationCount
        expansionState.setQueueOnRight(true)
        assertEquals("the same side changes nothing", count, expansionState.stateModificationCount)

        val written = serialised(expansionState)
        assertTrue(written.contains("queueOnRight=\"true\""))
        val loaded = AiAgentDashboardExpansionState()
        load(loaded, written)
        assertTrue(loaded.queueOnRight)
        load(loaded, "<AiAgentDashboardExpansion />")
        assertFalse("a file without the attribute is the left side", loaded.queueOnRight)
    }

    fun testTheWidthOfTheQueueIsNotStoredUntilChosenAndRoundTrips() {
        val expansionState = AiAgentDashboardExpansionState()
        assertEquals(0, expansionState.queueWidth)
        assertFalse(serialised(expansionState).contains("queueWidth"))

        expansionState.setQueueWidth(340)
        val count = expansionState.stateModificationCount
        expansionState.setQueueWidth(340)
        assertEquals("the same width changes nothing", count, expansionState.stateModificationCount)

        val written = serialised(expansionState)
        assertTrue(written.contains("queueWidth=\"340\""))
        val loaded = AiAgentDashboardExpansionState()
        load(loaded, written)
        assertEquals(340, loaded.queueWidth)
        load(loaded, "<AiAgentDashboardExpansion />")
        assertEquals("a file without the attribute has no chosen width", 0, loaded.queueWidth)
        expansionState.setQueueWidth(-5)
        assertEquals(0, expansionState.queueWidth)
        expansionState.setQueueWidth(1_000_000)
        assertEquals(MAX_QUEUE_WIDTH, expansionState.queueWidth)
    }

    fun testTheSettersKeepTheValues() {
        val expansionState = AiAgentDashboardExpansionState()

        expansionState.setProjectCollapsed("/a", true)
        expansionState.setProjectCollapsed("/b", true)
        expansionState.setQueueOnRight(true)
        expansionState.setProjectCollapsed("/a", false)

        assertEquals(setOf("/b"), expansionState.collapsedProjects)
        assertTrue(expansionState.queueOnRight)
    }

    fun testASetterWithTheCurrentValueChangesNothing() {
        val expansionState = AiAgentDashboardExpansionState()
        expansionState.setProjectCollapsed("/a", true)
        expansionState.setQueueOnRight(true)
        val count = expansionState.stateModificationCount

        expansionState.setProjectCollapsed("/a", true)
        expansionState.setProjectCollapsed("/b", false)
        expansionState.setQueueOnRight(true)

        assertEquals(count, expansionState.stateModificationCount)
    }

    fun testTheSerialisedStateHasTheFlagAsAnAttributeAndOneEntryWithAPathForEachCollapsedProject() {
        val expansionState = AiAgentDashboardExpansionState()

        expansionState.setProjectCollapsed("/a", true)
        expansionState.setProjectCollapsed("/b", true)
        expansionState.setQueueOnRight(true)

        assertEquals(
            "<State queueOnRight=\"true\">\n  <collapsed path=\"/a\" />\n  <collapsed path=\"/b\" />\n</State>",
            serialised(expansionState),
        )
    }

    fun testTheDefaultStateWritesNoAttributeAndNoEntry() {
        assertEquals("<State />", serialised(AiAgentDashboardExpansionState()))
    }

    fun testLoadingKeepsTheStoredValues() {
        val expansionState = AiAgentDashboardExpansionState()

        load(expansionState, """<component queueOnRight="true"><collapsed path="/a" /><collapsed path="/b" /></component>""")

        assertEquals(setOf("/a", "/b"), expansionState.collapsedProjects)
        assertTrue(expansionState.queueOnRight)
    }

    fun testAFileWithoutTheFlagLoadsTheQueueOnTheLeft() {
        val expansionState = AiAgentDashboardExpansionState()

        load(expansionState, """<component><collapsed path="/a" /></component>""")

        assertEquals(setOf("/a"), expansionState.collapsedProjects)
        assertFalse(expansionState.queueOnRight)
    }

    fun testAttributesAndElementsOfALaterVersionAreIgnored() {
        val expansionState = AiAgentDashboardExpansionState()

        load(
            expansionState,
            """<component queueOnRight="true" sortOrder="byName"><collapsed path="/a" since="2027-01-02"><note>kept</note></collapsed><layout columns="2" /></component>""",
        )

        assertEquals(setOf("/a"), expansionState.collapsedProjects)
        assertTrue(expansionState.queueOnRight)
    }

    fun testAnEntryWithoutAPathIsDroppedAndTheValidEntriesAreKept() {
        val expansionState = AiAgentDashboardExpansionState()

        load(
            expansionState,
            """<component><collapsed path="/a" /><collapsed /><collapsed note="no path" /><collapsed path="/b" /></component>""",
        )

        assertEquals(setOf("/a", "/b"), expansionState.collapsedProjects)
    }

    // The switch between the tree and the columns was removed: the columns are the only layout. A file that a version with the switch
    // wrote has its attribute with either value; the serializer of the platform ignores an attribute that the state class does not have,
    // so the file loads without an error and exactly as the same file without the attribute, and the attribute is not written back.
    private val choicesOfAnEarlierVersion =
        """queueOnRight="true" focusMode="true"><collapsed path="/a" /><ordered path="/b" /><ordered path="/a" />""" +
            """<terminals path="/a"><terminal name="zsh" /><terminal name="build" /></terminals></component>"""

    private fun assertLoadsWithoutEffectOfTheColumnViewAttribute(value: String) {
        val without = AiAgentDashboardExpansionState()
        load(without, "<component $choicesOfAnEarlierVersion")
        val with = AiAgentDashboardExpansionState()

        load(with, """<component columnView="$value" $choicesOfAnEarlierVersion""")

        assertTrue(with.queueOnRight)
        assertTrue(with.focusMode)
        assertEquals(setOf("/a"), with.collapsedProjects)
        assertEquals(listOf("/b", "/a"), with.projectOrder)
        assertEquals(listOf("zsh", "build"), with.terminalOrder("/a"))
        assertEquals(serialised(without), serialised(with))
        assertFalse("the attribute is not written back", serialised(with).contains("columnView"))
    }

    fun testAFileWithTheRemovedColumnViewAttributeSetToTrueLoadsWithoutEffect() {
        assertLoadsWithoutEffectOfTheColumnViewAttribute("true")
    }

    fun testAFileWithTheRemovedColumnViewAttributeSetToFalseLoadsWithoutEffect() {
        assertLoadsWithoutEffectOfTheColumnViewAttribute("false")
    }

    fun testFocusModeIsOnAtFirstAndTheSetterKeepsTheValue() {
        val expansionState = AiAgentDashboardExpansionState()
        assertTrue(expansionState.focusMode)

        expansionState.setFocusMode(false)
        assertFalse(expansionState.focusMode)
        val count = expansionState.stateModificationCount
        expansionState.setFocusMode(false)
        assertEquals(count, expansionState.stateModificationCount)
        expansionState.setFocusMode(true)
        assertTrue(expansionState.focusMode)
    }

    // The platform writes only what differs from the default, so the default of the mode being on means that only a stored off is written.
    fun testFocusModeIsAnAttributeThatIsWrittenOnlyWhenOffAndSurvivesARoundTripBesideTheOtherChoices() {
        val stored = AiAgentDashboardExpansionState()
        stored.setFocusMode(false)
        stored.setQueueOnRight(true)

        assertEquals("<State focusMode=\"false\" queueOnRight=\"true\" />", serialised(stored))
        val loaded = AiAgentDashboardExpansionState()
        load(loaded, serialised(stored))
        assertFalse(loaded.focusMode)
        assertTrue(loaded.queueOnRight)
        stored.setFocusMode(true)
        assertEquals("<State queueOnRight=\"true\" />", serialised(stored))
    }

    // A file that has no attribute for the mode, which is the file of a user who never touched the button, has the mode on.
    fun testAFileWithoutTheFocusModeAttributeHasTheModeOnAndKeepsTheOtherChoices() {
        val expansionState = AiAgentDashboardExpansionState()

        load(expansionState, """<component queueOnRight="true"><collapsed path="/a" /></component>""")

        assertTrue(expansionState.focusMode)
        assertTrue(expansionState.queueOnRight)
        assertEquals(setOf("/a"), expansionState.collapsedProjects)
    }

    // A stored choice wins over the default: the user who switched the mode off finds it off after a restart. A stored on, which the
    // versions with the other default wrote, is on.
    fun testAStoredFocusModeWinsOverTheDefaultWhicheverValueItHas() {
        val off = AiAgentDashboardExpansionState()
        load(off, """<component focusMode="false" />""")
        val on = AiAgentDashboardExpansionState()
        load(on, """<component focusMode="true" />""")

        assertFalse(off.focusMode)
        assertTrue(on.focusMode)
    }

    fun testTheOneTimeMessageIsNotClosedAtFirstAndClosingItKeepsTheValueAndWritesNothingTwice() {
        val expansionState = AiAgentDashboardExpansionState()
        assertFalse(expansionState.onboardingDismissed)

        expansionState.dismissOnboarding()
        assertTrue(expansionState.onboardingDismissed)
        val count = expansionState.stateModificationCount
        expansionState.dismissOnboarding()

        assertEquals(count, expansionState.stateModificationCount)
        assertTrue(expansionState.onboardingDismissed)
    }

    fun testTheClosedMessageIsOneAttributeThatIsWrittenOnlyWhenClosedAndSurvivesARoundTripBesideTheOtherChoices() {
        val stored = AiAgentDashboardExpansionState()
        assertEquals("<State />", serialised(stored))
        stored.dismissOnboarding()
        stored.setFocusMode(false)

        assertEquals("<State focusMode=\"false\" onboardingDismissed=\"true\" />", serialised(stored))
        val loaded = AiAgentDashboardExpansionState()
        load(loaded, serialised(stored))
        assertTrue(loaded.onboardingDismissed)
        assertFalse(loaded.focusMode)
    }

    // A file of an earlier version, or of one that did not write the attribute, means that the message was not seen yet; an attribute
    // that a later version adds is ignored by this one.
    fun testAFileWithoutTheAttributeOfTheMessageMeansItWasNotSeenAndAnUnknownAttributeIsIgnored() {
        val expansionState = AiAgentDashboardExpansionState()

        load(expansionState, """<component queueOnRight="true" tipsSeen="3"><collapsed path="/a" /></component>""")

        assertFalse(expansionState.onboardingDismissed)
        assertTrue(expansionState.queueOnRight)
        assertEquals(setOf("/a"), expansionState.collapsedProjects)
    }

    // The Agents Only filter was removed. A file that a version with it wrote still has its attribute: the serializer of the
    // platform ignores an attribute that the state class does not have, so the file loads without an error and with every other
    // choice as it was, and the attribute is not written back.
    fun testAFileThatStillHasTheAttributeOfTheRemovedFilterLoadsWithEveryOtherChoiceIntact() {
        val expansionState = AiAgentDashboardExpansionState()

        load(
            expansionState,
            """<component agentsOnly="true" focusMode="true" queueOnRight="true">""" +
                """<collapsed path="/a" /><ordered path="/b" /><ordered path="/a" />""" +
                """<terminals path="/a"><terminal name="zsh" /><terminal name="build" /></terminals></component>""",
        )

        assertTrue(expansionState.focusMode)
        assertTrue(expansionState.queueOnRight)
        assertEquals(setOf("/a"), expansionState.collapsedProjects)
        assertEquals(listOf("/b", "/a"), expansionState.projectOrder)
        assertEquals(listOf("zsh", "build"), expansionState.terminalOrder("/a"))
        assertFalse("the attribute is not written back", serialised(expansionState).contains("agentsOnly"))
    }

    fun testThereIsNoStoredOrderAtFirst() {
        assertEquals(emptyList<String>(), AiAgentDashboardExpansionState().projectOrder)
    }

    fun testTheOrderSetterKeepsTheIdsInOrderAndWithTheCurrentOrderChangesNothing() {
        val expansionState = AiAgentDashboardExpansionState()

        expansionState.setProjectOrder(listOf("/b", "/a", "/c"))
        assertEquals(listOf("/b", "/a", "/c"), expansionState.projectOrder)
        val count = expansionState.stateModificationCount
        expansionState.setProjectOrder(listOf("/b", "/a", "/c"))

        assertEquals(count, expansionState.stateModificationCount)
    }

    fun testTheOrderIsOneEntryWithAPathForEachIdAndSitsBesideTheOtherChoices() {
        val expansionState = AiAgentDashboardExpansionState()
        expansionState.setProjectCollapsed("/a", true)
        expansionState.setProjectOrder(listOf("/b", "/a"))

        assertEquals(
            "<State>\n  <collapsed path=\"/a\" />\n  <ordered path=\"/b\" />\n  <ordered path=\"/a\" />\n</State>",
            serialised(expansionState),
        )
    }

    fun testTheOrderSurvivesAStateRoundTripBesideTheOtherChoices() {
        val stored = AiAgentDashboardExpansionState()
        stored.setProjectOrder(listOf("/c", "/a", "/b"))
        stored.setProjectCollapsed("/a", true)
        stored.setProjectCollapsed("/b", true)
        stored.setFocusMode(false)
        val loaded = AiAgentDashboardExpansionState()

        load(loaded, serialised(stored))

        assertEquals(listOf("/c", "/a", "/b"), loaded.projectOrder)
        assertEquals(setOf("/a", "/b"), loaded.collapsedProjects)
        assertFalse(loaded.focusMode)
    }

    // A file that an earlier version wrote has no element for the order.
    fun testAFileWithoutAnOrderLoadsWithoutAnOrder() {
        val expansionState = AiAgentDashboardExpansionState()

        load(expansionState, """<component queueOnRight="true"><collapsed path="/a" /></component>""")

        assertEquals(emptyList<String>(), expansionState.projectOrder)
        assertEquals(setOf("/a"), expansionState.collapsedProjects)
    }

    fun testAnOrderEntryWithoutAPathIsDroppedAndTheValidEntriesAreKeptInOrder() {
        val expansionState = AiAgentDashboardExpansionState()

        load(expansionState, """<component><ordered path="/b" /><ordered /><ordered note="no path" /><ordered path="/a" /></component>""")

        assertEquals(listOf("/b", "/a"), expansionState.projectOrder)
    }

    fun testThereIsNoStoredTerminalOrderAtFirst() {
        assertEquals(emptyList<String>(), AiAgentDashboardExpansionState().terminalOrder("/a"))
    }

    fun testTheTerminalOrderSetterKeepsTheNamesOfAProjectInOrderAndWithTheCurrentNamesChangesNothing() {
        val expansionState = AiAgentDashboardExpansionState()

        expansionState.setTerminalOrder("/a", listOf("zsh", "build", "zsh"))
        expansionState.setTerminalOrder("/b", listOf("one"))
        assertEquals(listOf("zsh", "build", "zsh"), expansionState.terminalOrder("/a"))
        assertEquals(listOf("one"), expansionState.terminalOrder("/b"))
        val count = expansionState.stateModificationCount
        expansionState.setTerminalOrder("/a", listOf("zsh", "build", "zsh"))
        expansionState.setTerminalOrder("/c", emptyList())

        assertEquals(count, expansionState.stateModificationCount)
    }

    fun testAListOfTerminalNamesThatIsLongerThanTheCapIsCutToItWhenItIsSetAndWhenItIsLoaded() {
        val names = (0 until MAX_STORED_TERMINAL_NAMES + 20).map { "n $it" }
        val expansionState = AiAgentDashboardExpansionState()

        expansionState.setTerminalOrder("/a", names)
        assertEquals(names.take(MAX_STORED_TERMINAL_NAMES), expansionState.terminalOrder("/a"))

        val loaded = AiAgentDashboardExpansionState()
        val elements = names.joinToString("") { "<terminal name=\"$it\" />" }
        load(loaded, "<component><terminals path=\"/b\">$elements</terminals></component>")
        assertEquals(names.take(MAX_STORED_TERMINAL_NAMES), loaded.terminalOrder("/b"))
    }

    fun testAStoredTerminalNameLongerThanTheBoundIsCutToItWhenItIsSetAndWhenItIsLoaded() {
        val long = "n".repeat(MAX_STORED_TERMINAL_NAME_LENGTH + 40)
        val expansionState = AiAgentDashboardExpansionState()

        expansionState.setTerminalOrder("/a", listOf(long, "short"))
        assertEquals(listOf(long.take(MAX_STORED_TERMINAL_NAME_LENGTH), "short"), expansionState.terminalOrder("/a"))

        val loaded = AiAgentDashboardExpansionState()
        load(loaded, "<component><terminals path=\"/b\"><terminal name=\"$long\" /></terminals></component>")
        assertEquals(listOf(long.take(MAX_STORED_TERMINAL_NAME_LENGTH)), loaded.terminalOrder("/b"))
    }

    fun testTheTerminalOrderOfAProjectWhoseIdHasACharacterThatXmlCannotHoldIsStoredUnderTheIdAndWrittenInTheEscapedForm() {
        val expansionState = AiAgentDashboardExpansionState()

        expansionState.setTerminalOrder("/a\u0001b", listOf("zsh"))
        expansionState.setTerminalOrder("/a\uFFFDb", listOf("sh"))
        expansionState.setTerminalOrder("/a\uD83D\uDE00b", listOf("fish"))

        assertEquals(listOf("zsh"), expansionState.terminalOrder("/a\u0001b"))
        assertEquals(listOf("sh"), expansionState.terminalOrder("/a\uFFFDb"))
        assertEquals(listOf("fish"), expansionState.terminalOrder("/a\uD83D\uDE00b"))
        val written = XmlSerializer.serialize(expansionState.state).getChildren("terminals")
        assertEquals(listOf(null, "/a\uFFFDb", "/a\uD83D\uDE00b"), written.map { it.getAttributeValue("path") })
        assertEquals(listOf("/a\\u0001b", null, null), written.map { it.getAttributeValue("escapedPath") })
    }

    fun testTheTerminalOrderIsOneEntryWithAPathAndOneElementForEachName() {
        val expansionState = AiAgentDashboardExpansionState()
        expansionState.setProjectOrder(listOf("/b"))
        expansionState.setTerminalOrder("/a", listOf("zsh", "build"))

        assertEquals(
            "<State>\n  <ordered path=\"/b\" />\n  <terminals path=\"/a\">\n    <terminal name=\"zsh\" />\n" +
                "    <terminal name=\"build\" />\n  </terminals>\n</State>",
            serialised(expansionState),
        )
    }

    fun testTheTerminalOrderSurvivesAStateRoundTripBesideTheOtherChoicesAlsoForEmptyAndRepeatedNames() {
        val stored = AiAgentDashboardExpansionState()
        stored.setTerminalOrder("/a", listOf("zsh", "", "zsh", "Local (2)"))
        stored.setTerminalOrder("/b", listOf("one"))
        stored.setProjectOrder(listOf("/b", "/a"))
        stored.setFocusMode(false)
        val loaded = AiAgentDashboardExpansionState()

        load(loaded, serialised(stored))

        assertEquals(listOf("zsh", "", "zsh", "Local (2)"), loaded.terminalOrder("/a"))
        assertEquals(listOf("one"), loaded.terminalOrder("/b"))
        assertEquals(listOf("/b", "/a"), loaded.projectOrder)
        assertFalse(loaded.focusMode)
    }

    // A file that an earlier version wrote has no element for the order of the terminals.
    fun testAFileWithoutATerminalOrderLoadsWithoutOne() {
        val expansionState = AiAgentDashboardExpansionState()

        load(expansionState, """<component><ordered path="/a" /><collapsed path="/a" /></component>""")

        assertEquals(emptyList<String>(), expansionState.terminalOrder("/a"))
        assertEquals(listOf("/a"), expansionState.projectOrder)
    }

    fun testATerminalOrderEntryWithoutAPathIsDroppedAndAnUnknownAttributeIsIgnored() {
        val expansionState = AiAgentDashboardExpansionState()

        load(
            expansionState,
            """<component><terminals><terminal name="x" /></terminals><terminals path="/a" since="2027"><terminal name="zsh" extra="1" /></terminals></component>""",
        )

        assertEquals(listOf("zsh"), expansionState.terminalOrder("/a"))
        assertEquals(emptyList<String>(), expansionState.terminalOrder(""))
    }

    private val codexId = "0a1b2c3d-4e5f-6a7b-8c9d-0e1f2a3b4c5d"

    // A file of an earlier version has the id of Claude Code only, and the records of the other harnesses have no id.
    fun testStoredStateWithoutAnIdStillLoads() {
        val expansionState = AiAgentDashboardExpansionState()

        load(
            expansionState,
            """<component><agents path="/a"><agent name="Local" ordinal="0" harness="claude-code" sessionId="$codexId" />""" +
                """<agent name="build" ordinal="0" harness="codex" /><agent name="k" ordinal="0" harness="kimi-code" /></agents></component>""",
        )

        assertEquals(
            listOf(
                AgentRecord("Local", 0, "claude-code", codexId),
                AgentRecord("build", 0, "codex", null),
                AgentRecord("k", 0, "kimi-code", null),
            ),
            expansionState.agentRecords("/a"),
        )
    }

    fun testAnAgentThatHadNoSessionOfItsOwnIsStoredAsFreshAndComesBackFresh() {
        val expansionState = AiAgentDashboardExpansionState()
        expansionState.setAgentRecords(
            "/a",
            listOf(AgentRecord("Local", 0, "codex", null, fresh = true), AgentRecord("build", 0, "codex", null)),
        )

        val xml = serialised(expansionState)
        val reopened = AiAgentDashboardExpansionState()
        load(reopened, xml)

        assertTrue(xml, xml.contains("""<agent fresh="true" harness="codex" name="Local" />"""))
        assertTrue("a record that has a session is written as it always was", xml.contains("""<agent harness="codex" name="build" />"""))
        assertEquals(
            listOf(AgentRecord("Local", 0, "codex", null, fresh = true), AgentRecord("build", 0, "codex", null)),
            reopened.agentRecords("/a"),
        )
    }

    fun testARecordWithAnIdIsNeverFreshWhateverTheFileSays() {
        val expansionState = AiAgentDashboardExpansionState()

        load(
            expansionState,
            """<component><agents path="/a"><agent name="c" ordinal="0" harness="codex" sessionId="$codexId" fresh="true" /></agents></component>""",
        )

        assertEquals(listOf(AgentRecord("c", 0, "codex", codexId)), expansionState.agentRecords("/a"))
    }

    fun testTheIdOfAnyHarnessIsKeptByTheShapeOfThatHarness() {
        val expansionState = AiAgentDashboardExpansionState()

        load(
            expansionState,
            """<component><agents path="/a">""" +
                """<agent name="c" ordinal="0" harness="codex" sessionId="$codexId" />""" +
                """<agent name="g" ordinal="0" harness="grok" sessionId="${codexId.uppercase()}" />""" +
                """<agent name="k" ordinal="0" harness="kimi-code" sessionId="session_$codexId" />""" +
                """<agent name="k2" ordinal="0" harness="kimi-code" sessionId="$codexId" />""" +
                """<agent name="a" ordinal="0" harness="antigravity-cli" sessionId="$codexId; rm -rf ~" />""" +
                """</agents></component>""",
        )

        assertEquals(
            listOf(
                AgentRecord("c", 0, "codex", codexId),
                AgentRecord("g", 0, "grok", codexId),
                AgentRecord("k", 0, "kimi-code", "session_$codexId"),
                AgentRecord("k2", 0, "kimi-code", null),
                AgentRecord("a", 0, "antigravity-cli", null),
            ),
            expansionState.agentRecords("/a"),
        )
    }

    fun testTheIdOfAnyHarnessSurvivesAStateRoundTrip() {
        val stored = AiAgentDashboardExpansionState()
        val records = listOf(AgentRecord("c", 0, "codex", codexId), AgentRecord("k", 0, "kimi-code", "session_$codexId"))
        stored.setAgentRecords("/a", records)
        val loaded = AiAgentDashboardExpansionState()

        load(loaded, serialised(stored))

        assertEquals(records, loaded.agentRecords("/a"))
    }

    // The Hidden group of the columns is gone: the attribute that an earlier version wrote for it is ignored, and is not written again.
    fun testTheAttributeOfTheHiddenGroupOfAnEarlierVersionIsIgnoredAndNotWrittenAgain() {
        val expansionState = AiAgentDashboardExpansionState()

        load(expansionState, """<component hiddenGroupExpanded="true"><collapsed path="/a" /></component>""")

        assertEquals(setOf("/a"), expansionState.collapsedProjects)
        assertFalse(serialised(expansionState).contains("hiddenGroupExpanded"))
    }
}
