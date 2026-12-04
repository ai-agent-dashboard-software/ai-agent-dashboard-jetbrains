package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters
import com.intellij.util.xmlb.XmlSerializer
import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.util.xmlb.annotations.Property
import com.intellij.util.xmlb.annotations.XCollection

/**
 * The records of the agents in the stored state: the form of the file, the bounds, a file of an earlier version that has no records, a
 * file with records that an earlier version loads, and the limit of the projects, which counts the records as a choice of the project.
 */
class AiAgentDashboardAgentStateTest : BasePlatformTestCase() {
    private val first = "5a5a5a5a-1234-4abc-8def-0123456789ab"
    private val second = "11111111-2222-3333-4444-555555555555"

    private fun load(
        expansionState: AiAgentDashboardExpansionState,
        xml: String,
    ) {
        expansionState.loadState(XmlSerializer.deserialize(JDOMUtil.load(xml), AiAgentDashboardExpansionState.State::class.java))
    }

    private fun serialised(expansionState: AiAgentDashboardExpansionState): String =
        JDOMUtil.write(
            XmlSerializer.serialize(
                expansionState.state,
                SkipDefaultValuesSerializationFilters(AiAgentDashboardExpansionState.State()),
            ),
        )

    // The shape of the state before the records were added. The earlier version had only these elements, and it loads a file that has more.
    @Suppress("unused")
    data class EarlierState(
        @get:Attribute
        var hiddenGroupExpanded: Boolean = false,
        @get:Attribute
        var columnView: Boolean = false,
        @get:Attribute
        var focusMode: Boolean = false,
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var collapsed: List<AiAgentDashboardExpansionState.CollapsedProject> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var order: List<AiAgentDashboardExpansionState.OrderedProject> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var terminalOrders: List<AiAgentDashboardExpansionState.OrderedTerminals> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var recent: List<AiAgentDashboardExpansionState.RecentProject> = emptyList(),
    )

    fun testThereAreNoRecordsAtFirst() {
        assertEquals(emptyList<AgentRecord>(), AiAgentDashboardExpansionState().agentRecords("/a"))
    }

    fun testTheRecordsOfAProjectAreKeptInOrderAndTheSameRecordsChangeNothing() {
        val expansionState = AiAgentDashboardExpansionState()
        val records = listOf(AgentRecord("Local", 0, "claude-code", first), AgentRecord("Local", 1, "codex", null))

        expansionState.setAgentRecords("/a", records)
        val count = expansionState.stateModificationCount
        expansionState.setAgentRecords("/a", records)

        assertEquals(records, expansionState.agentRecords("/a"))
        assertEquals(count, expansionState.stateModificationCount)
        assertEquals(emptyList<AgentRecord>(), expansionState.agentRecords("/b"))
    }

    fun testNoRecordsStoresNothingForTheProject() {
        val expansionState = AiAgentDashboardExpansionState()
        expansionState.setAgentRecords("/a", listOf(AgentRecord("Local", 0, "codex", null)))

        expansionState.setAgentRecords("/a", emptyList())

        assertEquals("<State />", serialised(expansionState))
    }

    fun testTheFileHasOneElementForEachProjectAndOneForEachRecord() {
        val expansionState = AiAgentDashboardExpansionState()
        expansionState.setAgentRecords("/a", listOf(AgentRecord("Local", 1, "claude-code", first), AgentRecord("build", 0, "codex", null)))

        assertEquals(
            "<State>\n  <agents path=\"/a\">\n    <agent harness=\"claude-code\" name=\"Local\" ordinal=\"1\" sessionId=\"$first\" />\n" +
                "    <agent harness=\"codex\" name=\"build\" />\n  </agents>\n</State>",
            serialised(expansionState),
        )
    }

    fun testTheRecordsSurviveAStateRoundTripBesideTheOtherChoices() {
        val stored = AiAgentDashboardExpansionState()
        stored.setAgentRecords("/a", listOf(AgentRecord("Local", 0, "claude-code", first)))
        stored.setAgentRecords("/a\u0001b", listOf(AgentRecord("x", 2, "codex", null)))
        stored.setTerminalOrder("/a", listOf("zsh"))
        stored.setFocusMode(true)
        val loaded = AiAgentDashboardExpansionState()

        load(loaded, serialised(stored))

        assertEquals(listOf(AgentRecord("Local", 0, "claude-code", first)), loaded.agentRecords("/a"))
        assertEquals(listOf(AgentRecord("x", 2, "codex", null)), loaded.agentRecords("/a\u0001b"))
        assertEquals(listOf("zsh"), loaded.terminalOrder("/a"))
        assertTrue(loaded.focusMode)
    }

    fun testANameWithACharacterThatXmlCannotHoldIsStoredInItsStoredFormAndTheFileLoads() {
        val expansionState = AiAgentDashboardExpansionState()
        val name = "a\u0001b".repeat(100)

        expansionState.setAgentRecords("/a", listOf(AgentRecord(storedNameOf(name), 0, "codex", null)))
        val loaded = AiAgentDashboardExpansionState()
        load(loaded, serialised(expansionState))

        assertEquals(storedNameOf(name), loaded.agentRecords("/a").single().name)
    }

    fun testAtMostOneHundredRecordsAreStoredAndLoadedForAProject() {
        val many = (0 until MAX_STORED_AGENTS + 20).map { AgentRecord("n$it", 0, "codex", null) }
        val expansionState = AiAgentDashboardExpansionState()

        expansionState.setAgentRecords("/a", many)
        assertEquals(many.take(MAX_STORED_AGENTS), expansionState.agentRecords("/a"))

        val xml =
            "<component><agents path=\"/b\">" +
                many.joinToString("") { "<agent name=\"${it.name}\" harness=\"codex\" />" } +
                "</agents></component>"
        val loaded = AiAgentDashboardExpansionState()
        load(loaded, xml)

        assertEquals(many.take(MAX_STORED_AGENTS), loaded.agentRecords("/b"))
        assertEquals(
            MAX_STORED_AGENTS,
            loaded.state.agents
                .single()
                .records.size,
        )
    }

    fun testALoadedRecordIsCleanedBecauseAFileCanBeEditedByHand() {
        val xml =
            """<component><agents path="/a">
            <agent name="one" harness="unknown-harness" />
            <agent name="two" ordinal="-4" harness="claude-code" sessionId="$first" />
            <agent name="three" harness="claude-code" sessionId="NOT-A-UUID; rm -rf ~" />
            <agent name="four" harness="codex" sessionId="$second" />
            <agent name="two" ordinal="0" harness="codex" />
            <agent harness="grok" />
            <agent name="six" harness="claude-code" sessionId="${first.uppercase()}" />
            <agent name="seven" harness="kimi-code" sessionId="$first" />
            </agents><agents><agent name="no-path" harness="codex" /></agents></component>"""

        val expansionState = AiAgentDashboardExpansionState()
        load(expansionState, xml)

        assertEquals(
            listOf(
                AgentRecord("two", 0, "claude-code", first),
                AgentRecord("three", 0, "claude-code", null),
                AgentRecord("four", 0, "codex", second),
                AgentRecord("", 0, "grok", null),
                AgentRecord("six", 0, "claude-code", first),
                AgentRecord("seven", 0, "kimi-code", null),
            ),
            expansionState.agentRecords("/a"),
        )
        assertEquals("a project without a path is dropped", emptyList<AgentRecord>(), expansionState.agentRecords(""))
    }

    // A file that an earlier version wrote has no element for the records.
    fun testAFileWithoutRecordsLoadsWithoutThem() {
        val expansionState = AiAgentDashboardExpansionState()

        load(
            expansionState,
            """<component focusMode="true"><ordered path="/a" /><terminals path="/a"><terminal name="zsh" /></terminals></component>""",
        )

        assertEquals(emptyList<AgentRecord>(), expansionState.agentRecords("/a"))
        assertEquals(listOf("zsh"), expansionState.terminalOrder("/a"))
        assertTrue(expansionState.focusMode)
    }

    // The file with records is read by an earlier version, which does not know the element and ignores it, with every other choice intact.
    fun testAFileWithRecordsLoadsInAnEarlierVersionWithoutAnErrorAndKeepsTheOtherChoices() {
        val stored = AiAgentDashboardExpansionState()
        stored.setAgentRecords("/a", listOf(AgentRecord("Local", 0, "claude-code", first)))
        stored.setProjectCollapsed("/a", true)
        stored.setProjectOrder(listOf("/b", "/a"))
        stored.setTerminalOrder("/a", listOf("Local"))
        stored.setFocusMode(false)

        val earlier = XmlSerializer.deserialize(JDOMUtil.load(serialised(stored)), EarlierState::class.java)

        assertEquals(listOf("/a"), earlier.collapsed.map { it.path })
        assertEquals(listOf("/b", "/a"), earlier.order.map { it.path })
        assertEquals(
            listOf("Local"),
            earlier.terminalOrders
                .single()
                .names
                .map { it.name },
        )
        assertFalse(earlier.focusMode)
    }

    // ---- the limit of the projects

    fun testTheRecordsOfAProjectAreOneChoiceOfItForTheLimitAndAForgottenProjectLosesThemToo() {
        val expansionState = AiAgentDashboardExpansionState()
        for (index in 0..MAX_STORED_PROJECTS) {
            expansionState.setAgentRecords("/p%03d".format(index), listOf(AgentRecord("Local", 0, "codex", null)))
        }

        val forgotten = expansionState.limitProjects(emptySet(), emptyList())

        assertEquals(setOf("/p000"), forgotten)
        assertEquals(emptyList<AgentRecord>(), expansionState.agentRecords("/p000"))
        assertEquals(1, expansionState.agentRecords("/p001").size)
        assertEquals(MAX_STORED_PROJECTS, expansionState.state.agents.size)
    }

    fun testAnOpenProjectKeepsItsRecordsEvenWhenItIsTheOldest() {
        val expansionState = AiAgentDashboardExpansionState()
        for (index in 0..MAX_STORED_PROJECTS) {
            expansionState.setAgentRecords("/p%03d".format(index), listOf(AgentRecord("Local", 0, "codex", null)))
        }

        val forgotten = expansionState.limitProjects(setOf("/p000"), emptyList())

        assertEquals(setOf("/p001"), forgotten)
        assertEquals(1, expansionState.agentRecords("/p000").size)
    }
}
