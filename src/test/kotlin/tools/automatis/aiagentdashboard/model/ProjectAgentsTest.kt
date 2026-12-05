package tools.automatis.aiagentdashboard.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.Harness

/**
 * The records of the agents of one project and the offer that follows from them, as [ProjectAgents] settles them from the snapshots of the
 * terminals: what is remembered while the agents run, what is forgotten when they end, what survives a restart, when a record meets its tab
 * (once, when the tabs are listed), and when a bound record is dropped.
 */
class ProjectAgentsTest {
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val first = "11111111-1111-1111-1111-111111111111"
    private val second = "22222222-2222-2222-2222-222222222222"
    private val third = "33333333-3333-3333-3333-333333333333"

    private fun running(
        id: String,
        name: String = "Local",
        harness: Harness? = null,
        sessionId: String? = null,
        title: String = name,
        tabPosition: Int = 0,
        commandRan: Boolean = false,
        conversationStarted: Boolean = true,
        resuming: Pair<String, String>? = null,
        workedHere: Boolean = false,
        noSessionOfItsOwn: Boolean = false,
    ) = TerminalEntry(
        id,
        title,
        TerminalState.RUNNING,
        harness,
        if (harness == null) AgentState.NONE else AgentState.IDLE,
        name,
        sessionId,
        tabPosition,
        commandRan,
        conversationStarted,
        resuming,
        workedHere = workedHere,
        noSessionOfItsOwn = noSessionOfItsOwn,
    )

    private fun notStarted(
        id: String,
        name: String = "Local",
        tabPosition: Int = 0,
    ) = TerminalEntry(id, name, TerminalState.NOT_STARTED, tabName = name, tabPosition = tabPosition)

    private fun record(
        name: String = "Local",
        ordinal: Int = 0,
        harness: String = "claude-code",
        sessionId: String? = first,
    ) = AgentRecord(name, ordinal, harness, sessionId)

    // The agents as the run before stored them, in a new object for the run after the restart.
    private fun afterRestart(vararg stored: AgentRecord) = ProjectAgents(stored.toList())

    // ---- while the IDE runs

    @Test
    fun anAgentThatRunsIsRememberedByTheNameOfItsTabAndItsPlace() {
        val agents = ProjectAgents(emptyList())

        val changed = agents.update(listOf(running("t1", harness = claude, sessionId = first)))

        assertTrue(changed)
        assertEquals(listOf(record()), agents.records)
    }

    @Test
    fun aClaudeCodeSessionThatHadNoTurnHasNoRecordBecauseThereIsNothingToResume() {
        val agents = ProjectAgents(emptyList())

        val changed = agents.update(listOf(running("t1", harness = claude, sessionId = first, conversationStarted = false)))

        assertFalse(changed)
        assertEquals(emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun theRecordComesWhenTheSessionHasItsFirstTurnAndGoesWhenTheSessionIsReplacedByOneWithoutTurn() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = claude, sessionId = first, conversationStarted = false)))

        agents.update(listOf(running("t1", harness = claude, sessionId = first)))
        assertEquals(listOf(record()), agents.records)

        agents.update(listOf(running("t1", harness = claude, sessionId = second, conversationStarted = false)))
        assertEquals("a cleared session has nothing to resume", emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun aClaudeCodeWithoutAnIdKeepsItsRecordAsBefore() {
        val agents = ProjectAgents(emptyList())

        agents.update(listOf(running("t1", harness = claude, sessionId = null, conversationStarted = false)))

        assertEquals(listOf(record(sessionId = null)), agents.records)
    }

    @Test
    fun anAgentThatTheRestoreResumedKeepsItsRecordBeforeItsFirstTurn() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)
        agents.hold("t1")
        agents.update(listOf(running("t1")))

        // The id that was stored is a session that had a conversation: the agent that resumed it has one, whatever it did since.
        agents.update(listOf(running("t1", harness = claude, sessionId = first, conversationStarted = false)))

        assertEquals(listOf(record()), agents.records)
    }

    @Test
    fun aStoredIdDoesNotGiveAConversationToAnotherSession() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)

        agents.update(listOf(running("t1", harness = claude, sessionId = second, conversationStarted = false)))

        assertEquals(emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun theRecordIsPlacedByTheNameThatTheIdeStoresAndNotByTheLabelOfTheTab() {
        val agents = ProjectAgents(emptyList())

        agents.update(listOf(running("t1", name = "Local", title = "✳ Fix the build", harness = claude, sessionId = first)))

        assertEquals("Local", agents.records.single().name)
    }

    @Test
    fun theOrdinalCountsTheTabsOfTheSameNameInTheOrderOfTheIdeWhateverTheyRun() {
        val agents = ProjectAgents(emptyList())

        agents.update(
            listOf(
                running("t1", name = "Local"),
                running("t2", name = "build", harness = codex),
                running("t3", name = "Local", harness = codex),
                running("t4", name = "Local", harness = claude, sessionId = second),
            ),
        )

        assertEquals(
            listOf(record("build", 0, "codex", null), record("Local", 1, "codex", null), record("Local", 2, "claude-code", second)),
            agents.records,
        )
    }

    @Test
    fun aTerminalInTheEditorAreaIsNeitherCountedNorRecorded() {
        val agents = ProjectAgents(emptyList())

        agents.update(
            listOf(
                running("e1", name = "Local", harness = codex, tabPosition = -1),
                running("t1", name = "Local", harness = claude, sessionId = first),
            ),
        )

        assertEquals(
            "the tab of the tool window is the first tab of that name",
            listOf(record("Local", 0, "claude-code", first)),
            agents.records,
        )
    }

    // The list of the terminals is in the order in which they were found. A terminal that moved to the tool window from the editor area was found
    // before the tab that stands in front of it.
    @Test
    fun theOrdinalsFollowTheOrderOfTheTabsAndNotTheOrderInWhichTheTerminalsWereFound() {
        val agents = ProjectAgents(emptyList())

        agents.update(
            listOf(
                running("found-first", harness = claude, sessionId = first, tabPosition = 1),
                running("found-second", harness = claude, sessionId = second, tabPosition = 0),
            ),
        )

        assertEquals(listOf(record("Local", 0, "claude-code", second), record("Local", 1, "claude-code", first)), agents.records)
    }

    @Test
    fun theRecordsAreMatchedAndOfferedInTheOrderOfTheTabsAndFollowATabThatTheUserDraggedAway() {
        val agents = afterRestart(record("Local", 0, "claude-code", first), record("Local", 1, "claude-code", second))
        agents.update(listOf(notStarted("a", tabPosition = 0), notStarted("b", tabPosition = 1)))
        agents.tabsListed(null)
        assertEquals(
            listOf("a" to first, "b" to second),
            agents.steps.map {
                it.terminalId to
                    it.commandLine!!.removePrefix("claude --resume ")
            },
        )

        // The user drags the first tab behind the second one: the sessions stay with their tabs, and the records are written with the new places.
        agents.update(listOf(notStarted("a", tabPosition = 1), notStarted("b", tabPosition = 0)))

        assertEquals(
            listOf("b" to second, "a" to first),
            agents.steps.map {
                it.terminalId to
                    it.commandLine!!.removePrefix("claude --resume ")
            },
        )
        assertEquals(listOf(record("Local", 0, "claude-code", second), record("Local", 1, "claude-code", first)), agents.records)
    }

    @Test
    fun aTerminalThatWasFoundFirstAndMovedBehindAnotherTabDoesNotTakeThePlaceOfItsSession() {
        // The record of the tab that is first in the IDE is the first of that name, and the tab that moved in from the editor is the second.
        val agents = afterRestart(record("Local", 0, "claude-code", first), record("Local", 1, "claude-code", second))
        agents.update(listOf(notStarted("moved-in", tabPosition = 1), notStarted("first-tab", tabPosition = 0)))

        agents.tabsListed(null)

        assertEquals(
            listOf("first-tab" to first, "moved-in" to second),
            agents.steps.map { it.terminalId to it.commandLine!!.removePrefix("claude --resume ") },
        )
    }

    @Test
    fun testRecordKeepsSessionIdOfAnyHarness() {
        val agents = ProjectAgents(emptyList())
        val kimi = Harness("kimi-code", "Kimi Code")

        agents.update(
            listOf(
                running("t1", name = "one", harness = codex, sessionId = first),
                running("t2", name = "two", harness = kimi, sessionId = "session_$second"),
            ),
        )

        assertEquals(
            listOf(record("one", 0, "codex", first), record("two", 0, "kimi-code", "session_$second")),
            agents.records,
        )
    }

    @Test
    fun anIdThatIsNotOfTheShapeOfItsHarnessIsNotKept() {
        val agents = ProjectAgents(emptyList())
        val kimi = Harness("kimi-code", "Kimi Code")

        agents.update(
            listOf(
                running("t1", name = "one", harness = kimi, sessionId = first),
                running("t2", name = "two", harness = codex, sessionId = "$first; rm -rf ~"),
            ),
        )

        assertEquals(listOf(record("one", 0, "kimi-code", null), record("two", 0, "codex", null)), agents.records)
    }

    @Test
    fun aRestoreResumesTheSessionOfAnyHarnessByItsId() {
        val agents = afterRestart(record("one", 0, "codex", first), record("two", 0, "grok", second))

        agents.update(listOf(notStarted("a", "one", 0), notStarted("b", "two", 1)))
        agents.tabsListed(null)

        assertEquals(listOf("codex resume $first", "grok -r $second"), agents.steps.map { it.commandLine })
    }

    @Test
    fun theIdThatChangesInsideOneProcessIsTheLastOne() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = claude, sessionId = first)))

        agents.update(listOf(running("t1", harness = claude, sessionId = second)))

        assertEquals(listOf(record(sessionId = second)), agents.records)
    }

    @Test
    fun aRecordGoesWhenTheAgentEndsWhileTheIdeRuns() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = claude, sessionId = first), running("t2", name = "two", harness = codex)))

        agents.update(listOf(running("t1", harness = null), running("t2", name = "two", harness = codex)))

        assertEquals("the user quit the agent of the first tab", listOf(record("two", 0, "codex", null)), agents.records)
    }

    @Test
    fun aRecordGoesWhenTheTabCloses() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = claude, sessionId = first)))

        agents.update(emptyList())

        assertEquals(emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun aTerminalWhoseShellExitedHasNoAgent() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = claude, sessionId = first)))

        agents.update(listOf(TerminalEntry("t1", "Local", TerminalState.EXITED, null)))

        assertEquals(emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun aSnapshotThatChangesNothingChangesNothing() {
        val agents = ProjectAgents(emptyList())
        val terminals = listOf(running("t1", harness = claude, sessionId = first))
        agents.update(terminals)

        assertFalse(agents.update(terminals))
    }

    // ---- when the project or the IDE closes

    @Test
    fun theRecordsAreFrozenWhenTheClosingStartsAndTheEndOfTheProcessesChangesNothing() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = claude, sessionId = first), running("t2", name = "two", harness = codex)))
        val before = agents.records

        agents.freeze()
        // The processes end because the project closes: the harness is gone, the shell exits, and then the tabs close.
        agents.update(listOf(running("t1", harness = null), TerminalEntry("t2", "two", TerminalState.EXITED, null)))
        agents.update(emptyList())
        agents.tabsListed(null)

        assertEquals(before, agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun withoutTheFreezeTheSameEndOfTheProcessesRemovesTheRecords() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = claude, sessionId = first)))

        agents.update(listOf(running("t1", harness = null)))

        assertEquals(emptyList<AgentRecord>(), agents.records)
    }

    // ---- after a restart, before the tabs are listed

    @Test
    fun beforeTheTabsAreListedNothingIsOfferedAndNoRecordIsDroppedWhateverTheSnapshotsShow() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))

        agents.update(emptyList())
        agents.update(listOf(running("t1"), notStarted("t2", "two")))
        agents.update(listOf(running("t1"), running("t2", "two")))

        assertEquals(listOf(record(), record("two", 0, "codex", null)), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun theTabThatTheIdeStartedItselfSeenAsRunningInTheFirstSnapshotKeepsItsRecordUntilTheListingNamesIt() {
        val agents = afterRestart(record())
        // The tracker attached to a tool window that was shown already, so its first snapshot shows the tab that the IDE selected as running.
        agents.update(listOf(running("t1")))
        assertEquals(listOf(record()), agents.records)

        agents.tabsListed("t1")

        assertEquals(listOf("t1"), agents.steps.map { it.terminalId })
        assertEquals(listOf(true), agents.steps.map { it.ideStarted })
        assertEquals(listOf(record()), agents.records)
    }

    // ---- an agent that had no session of its own

    @Test
    fun anAgentThatTheStoresShowNoSessionOfItsOwnIsRememberedAsFresh() {
        val agents = ProjectAgents(emptyList())

        agents.update(listOf(running("t1", harness = codex, noSessionOfItsOwn = true)))

        assertEquals(listOf(AgentRecord("Local", 0, "codex", null, fresh = true)), agents.records)
    }

    @Test
    fun anAgentWhoseSessionTheStoresCannotTellIsRememberedAsOneThatContinuesTheLatestSession() {
        val agents = ProjectAgents(emptyList())

        agents.update(listOf(running("t1", harness = codex)))

        assertEquals(listOf(AgentRecord("Local", 0, "codex", null, fresh = false)), agents.records)
    }

    @Test
    fun anAgentThatWasSeenAtWorkIsNeverFreshWhateverTheStoresSay() {
        val agents = ProjectAgents(emptyList())

        agents.update(listOf(running("t1", harness = codex, noSessionOfItsOwn = true, workedHere = true)))

        assertEquals(listOf(AgentRecord("Local", 0, "codex", null, fresh = false)), agents.records)
    }

    @Test
    fun anAgentWithAnIdIsRememberedByItsIdWhetherOrNotItWorkedHere() {
        val agents = ProjectAgents(emptyList())

        agents.update(listOf(running("t1", harness = claude, sessionId = first)))

        assertEquals(listOf(record()), agents.records)
    }

    @Test
    fun aFreshAgentIsRestoredAsAFreshStartAndNeverAsTheLatestSessionOfTheFolder() {
        val agents = afterRestart(AgentRecord("Local", 0, "codex", null, fresh = true))
        agents.update(listOf(notStarted("t1")))

        agents.tabsListed(null)

        val step = agents.steps.single()
        assertEquals("codex", step.commandLine)
        assertTrue(step.freshStart)
        assertNull(step.sessionId)
        assertNull(step.skip)
    }

    @Test
    fun severalFreshAgentsOfOneHarnessAreAllRestoredBecauseNoneOfThemContinuesTheSameSession() {
        val agents = afterRestart(AgentRecord("one", 0, "codex", null, fresh = true), AgentRecord("two", 0, "codex", null, fresh = true))
        agents.update(listOf(notStarted("a", "one", 0), notStarted("b", "two", 1)))

        agents.tabsListed(null)

        assertEquals(listOf("codex", "codex"), agents.steps.map { it.commandLine })
        assertEquals(listOf(null, null), agents.steps.map { it.skip })
    }

    @Test
    fun anAgentThatWorkedAndHasNoIdStillContinuesTheLatestSessionOfTheFolder() {
        val agents = afterRestart(AgentRecord("Local", 0, "codex", null, fresh = false))
        agents.update(listOf(notStarted("t1")))

        agents.tabsListed(null)

        assertEquals("codex resume --last", agents.steps.single().commandLine)
        assertFalse(agents.steps.single().freshStart)
    }

    @Test
    fun aSessionThatTheRestoreContinuedStaysOneThatHasAConversationWhenTheAgentHasNotWorkedYet() {
        val agents = afterRestart(AgentRecord("Local", 0, "codex", null, fresh = false))
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)

        // The restore continued the latest session; the agent runs and nobody has typed in it yet.
        agents.update(listOf(running("t1", harness = codex, noSessionOfItsOwn = true)))

        assertEquals(listOf(AgentRecord("Local", 0, "codex", null, fresh = false)), agents.records)
    }

    @Test
    fun aFreshStartThatTheRestoreMadeStaysFreshUntilTheAgentWorks() {
        val agents = afterRestart(AgentRecord("Local", 0, "codex", null, fresh = true))
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)

        agents.update(listOf(running("t1", harness = codex, noSessionOfItsOwn = true)))
        assertEquals(listOf(AgentRecord("Local", 0, "codex", null, fresh = true)), agents.records)

        agents.update(listOf(running("t1", harness = codex, workedHere = true)))
        assertEquals(listOf(AgentRecord("Local", 0, "codex", null, fresh = false)), agents.records)
    }

    // ---- a session that an agent was resumed in is its session until another one shows

    @Test
    fun anIdThatAnAgentHadIsNotLostWhenTheTrackerCannotNameItAnymoreAndTheStoresShowNoSession() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = codex, sessionId = first)))

        // The plugin was updated or the tracker forgot the id: the agent runs, nobody has typed in it, and no session was active since it began.
        agents.update(listOf(running("t1", harness = codex, noSessionOfItsOwn = true)))

        assertEquals(listOf(AgentRecord("Local", 0, "codex", first)), agents.records)
    }

    @Test
    fun anotherIdThatTheAgentShowsReplacesTheOneItHad() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = codex, sessionId = first)))

        agents.update(listOf(running("t1", harness = codex, sessionId = second)))

        assertEquals(listOf(AgentRecord("Local", 0, "codex", second)), agents.records)
    }

    @Test
    fun anAgentThatEndsLeavesNoIdForTheNextAgentOfTheTerminal() {
        val agents = ProjectAgents(emptyList())
        agents.update(listOf(running("t1", harness = codex, sessionId = first)))
        agents.update(listOf(notStarted("t1")))
        assertEquals(emptyList<AgentRecord>(), agents.records)

        agents.update(listOf(running("t1", harness = codex, noSessionOfItsOwn = true)))

        assertEquals(listOf(AgentRecord("Local", 0, "codex", null, fresh = true)), agents.records)
    }

    @Test
    fun anAgentThatWasResumedByItsIdIsResumedByItAgainAfterTwoRestartsWithoutWorkInBetween() {
        val one = ProjectAgents(emptyList())
        one.update(listOf(running("t1", harness = codex, sessionId = first)))
        val storedBeforeFirstRestart = one.records

        // The first restart: the tab is restored, the plugin resumes the session by its id, and the agent runs; nothing is typed in it.
        val two = afterRestart(*storedBeforeFirstRestart.toTypedArray())
        two.update(listOf(notStarted("t1")))
        two.tabsListed(null)
        assertEquals("codex resume $first", two.steps.single().commandLine)
        two.update(listOf(running("t1", harness = codex, sessionId = first, noSessionOfItsOwn = true)))
        two.update(listOf(running("t1", harness = codex, noSessionOfItsOwn = true)))
        val storedBeforeSecondRestart = two.records

        // The second restart.
        val three = afterRestart(*storedBeforeSecondRestart.toTypedArray())
        three.update(listOf(notStarted("t1")))
        three.tabsListed(null)

        assertEquals("codex resume $first", three.steps.single().commandLine)
        assertEquals(listOf(AgentRecord("Local", 0, "codex", first)), storedBeforeSecondRestart)
    }

    // ---- tabs that the layout of the panes starts: it selects and moves tabs, and a selected tab starts its shell

    @Test
    fun aTabThatTheLayoutStartedKeepsItsRecordAndIsOfferedAsAnIdleShellOfTheIde() {
        val agents = afterRestart(record("one", 0, "claude-code", first), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("a", "one", 0), notStarted("b", "two", 1)))
        agents.tabsListed(null)

        agents.layoutBuilding(setOf("a", "b"))
        agents.update(listOf(running("a", "one", tabPosition = 0), notStarted("b", "two", 1)))
        agents.layoutDone(setOf("a"))

        assertEquals(listOf(record("one", 0, "claude-code", first), record("two", 0, "codex", null)), agents.records)
        assertEquals(listOf("a", "b"), agents.steps.map { it.terminalId })
        assertEquals(listOf(true, false), agents.steps.map { it.ideStarted })
    }

    @Test
    fun theRecordOfATabThatTheLayoutIsAboutToStartIsKeptAtEverySnapshotBetweenTheAnnouncementAndTheEnd() {
        val agents = afterRestart(record("one", 0, "claude-code", first))
        agents.update(listOf(notStarted("a", "one", 0), notStarted("b", "two", 1)))
        agents.tabsListed(null)

        agents.layoutBuilding(setOf("a", "b"))
        // The session of the tab can report that it runs before the layout is over, in a snapshot that the tracker publishes on its own thread.
        agents.update(listOf(running("a", "one", tabPosition = 0), notStarted("b", "two", 1)))

        assertEquals(listOf(record("one", 0, "claude-code", first)), agents.records)
        assertEquals(listOf("a"), agents.steps.map { it.terminalId })
    }

    @Test
    fun aTabThatTheLayoutDidNotStartAndTheUserDidIsTheTabOfTheUserAsBefore() {
        val agents = afterRestart(record("one", 0, "claude-code", first), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("a", "one", 0), notStarted("b", "two", 1)))
        agents.tabsListed(null)
        agents.layoutBuilding(setOf("a", "b"))
        agents.layoutDone(setOf("a"))

        // The user selects the tab b later: it was announced, but the layout did not start it.
        agents.update(listOf(running("a", "one", tabPosition = 0), running("b", "two", tabPosition = 1)))

        assertEquals(listOf(record("one", 0, "claude-code", first)), agents.records)
        assertEquals(listOf("a"), agents.steps.map { it.terminalId })
    }

    @Test
    fun aTabThatTheLayoutStartedLosesItsRecordWhenACommandRanInItAsTheTabOfTheIdeDoes() {
        val agents = afterRestart(record("one", 0, "claude-code", first))
        agents.update(listOf(notStarted("a", "one", 0), notStarted("b", "two", 1)))
        agents.tabsListed(null)
        agents.layoutBuilding(setOf("a"))
        agents.update(listOf(running("a", "one", tabPosition = 0), notStarted("b", "two", 1)))
        agents.layoutDone(setOf("a"))

        agents.update(listOf(running("a", "one", tabPosition = 0, commandRan = true), notStarted("b", "two", 1)))

        assertEquals(emptyList<AgentRecord>(), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun theLayoutAnnouncesNothingBeforeTheTabsAreListedAndTheAnnouncementIsIgnored() {
        val agents = afterRestart(record("one", 0, "claude-code", first))
        agents.update(listOf(notStarted("a", "one", 0)))

        val changed = agents.layoutBuilding(setOf("a"))

        assertFalse(changed)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun theTabThatTheIdeStartedItselfAndTheTabsThatTheLayoutStartedAreOfferedTogether() {
        val agents = afterRestart(record("one", 0, "claude-code", first), record("two", 0, "codex", null))
        agents.update(listOf(running("a", "one", tabPosition = 0), notStarted("b", "two", 1)))
        agents.tabsListed("a")

        agents.layoutBuilding(setOf("b"))
        agents.update(listOf(running("a", "one", tabPosition = 0), running("b", "two", tabPosition = 1)))
        agents.layoutDone(setOf("b"))

        assertEquals(listOf("a", "b"), agents.steps.map { it.terminalId })
        assertEquals(listOf(true, true), agents.steps.map { it.ideStarted })
    }

    // ---- tabs of a split pane that the IDE restores as separate tabs, in another order

    @Test
    fun eachAgentIsOfferedInTheTabThatHasItsNameWhateverOrderTheIdeRestoresTheTabsIn() {
        // Before the restart: "Local" in the upper pane ran Codex, "Local (3)" in the lower pane ran Claude Code.
        val agents = afterRestart(record("Local", 0, "codex", null), record("Local (3)", 0, "claude-code", first))
        // After it: two separate tabs, the lower pane first.
        agents.update(listOf(notStarted("a", "Local (3)", 0), notStarted("b", "Local", 1)))

        agents.tabsListed(null)

        assertEquals(
            listOf("a" to "claude --resume $first", "b" to "codex resume --last"),
            agents.steps.map { it.terminalId to it.commandLine },
        )
    }

    @Test
    fun theAgentsOfTabsWithTheSameNameAreToldApartByTheOrderInWhichTheIdeRestoresTheTabs() {
        // Both tabs are called "Local": the first in the order of the IDE has the number 0, before and after the restart.
        val before = ProjectAgents(emptyList())
        before.update(
            listOf(
                running("x", harness = codex, tabPosition = 0),
                running("y", harness = claude, sessionId = first, tabPosition = 1),
            ),
        )
        assertEquals(listOf(record("Local", 0, "codex", null), record("Local", 1, "claude-code", first)), before.records)

        val agents = afterRestart(*before.records.toTypedArray())
        agents.update(listOf(notStarted("a", "Local", 0), notStarted("b", "Local", 1)))
        agents.tabsListed(null)

        assertEquals(
            listOf("a" to "codex resume --last", "b" to "claude --resume $first"),
            agents.steps.map { it.terminalId to it.commandLine },
        )
    }

    // ---- a tab that the IDE restored without a name (the tab of a split pane in 2026.1)

    private fun nameless(
        id: String,
        tabPosition: Int,
    ) = TerminalEntry(id, "", TerminalState.NOT_STARTED, tabName = "", tabPosition = tabPosition)

    @Test
    fun aTabWithoutANameTakesTheRecordThatNoTabHasTheNameOf() {
        val agents = afterRestart(record("Local", 0, "codex", null), record("Local (2)", 0, "claude-code", first))
        agents.update(listOf(notStarted("a", "Local", 0), nameless("b", 1)))

        agents.tabsListed(null)

        assertEquals(
            listOf("a" to "codex resume --last", "b" to "claude --resume $first"),
            agents.steps.map { it.terminalId to it.commandLine },
        )
        assertEquals("the tab gets its name again", listOf(null, "Local (2)"), agents.steps.map { it.recordName })
        assertEquals(
            "the record keeps its name",
            listOf(record("Local", 0, "codex", null), record("Local (2)", 0, "claude-code", first)),
            agents.records,
        )
    }

    @Test
    fun aTabWithoutANameNeverTakesTheRecordOfAnotherTabThatIsThere() {
        val agents = afterRestart(record("Local (2)", 0, "claude-code", first))
        agents.update(listOf(nameless("a", 0), notStarted("b", "Local (2)", 1)))

        agents.tabsListed(null)

        assertEquals(listOf("b"), agents.steps.map { it.terminalId })
        assertEquals(listOf(null), agents.steps.map { it.recordName })
    }

    @Test
    fun aTabWithoutANameThatNoRecordIsLeftForIsATabOfTheUser() {
        val agents = afterRestart(record("Local", 0, "codex", null))
        agents.update(listOf(notStarted("a", "Local", 0), nameless("b", 1)))

        agents.tabsListed(null)

        assertEquals(listOf("a"), agents.steps.map { it.terminalId })
        assertEquals(listOf(record("Local", 0, "codex", null)), agents.records)
    }

    @Test
    fun tabsWithoutANameTakeTheRecordsInTheOrderOfTheTabs() {
        val agents = afterRestart(record("Local", 0, "codex", null), record("Local (2)", 0, "claude-code", first))
        agents.update(listOf(nameless("a", 0), nameless("b", 1)))

        agents.tabsListed(null)

        assertEquals(
            listOf("a" to "codex resume --last", "b" to "claude --resume $first"),
            agents.steps.map { it.terminalId to it.commandLine },
        )
    }

    @Test
    fun theRecordOfATabThatTheRestoreNamedAgainIsStoredUnderThatName() {
        val agents = afterRestart(record("Local (2)", 0, "claude-code", first))
        agents.update(listOf(nameless("a", 0)))
        agents.tabsListed(null)

        agents.update(listOf(notStarted("a", "Local (2)", 0)))

        assertEquals(listOf(record("Local (2)", 0, "claude-code", first)), agents.records)
        assertEquals(listOf("a"), agents.steps.map { it.terminalId })
    }

    // ---- the listing: the one time that a record meets its tab

    @Test
    fun aTabThatIsNotStartedAndMatchesARecordIsOfferedWhenTheTabsAreListed() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        assertEquals("nothing is offered before the tabs are listed", emptyList<RestoreStep>(), agents.steps)

        agents.tabsListed(null)

        assertEquals(listOf("claude --resume $first"), agents.steps.map { it.commandLine })
        assertEquals(listOf("t1"), agents.steps.map { it.terminalId })
        assertEquals(listOf(false), agents.steps.map { it.ideStarted })
        assertEquals(listOf(record()), agents.records)
    }

    @Test
    fun theTabsAreMatchedByNameAndOrdinalAndTheOfferIsInTheOrderOfTheIde() {
        val agents =
            afterRestart(
                record("Local", 1, "claude-code", second),
                record("build", 0, "codex", null),
                record("Local", 0, "claude-code", first),
            )
        agents.update(listOf(notStarted("a", "Local"), notStarted("b", "build"), notStarted("c", "Local"), notStarted("d", "other")))
        agents.tabsListed(null)

        assertEquals(listOf("a", "b", "c"), agents.steps.map { it.terminalId })
        assertEquals(
            listOf("claude --resume $first", "codex resume --last", "claude --resume $second"),
            agents.steps.map { it.commandLine },
        )
    }

    @Test
    fun aRecordWhoseTabIsNotAmongTheListedTabsIsDropped() {
        val agents = afterRestart(record("gone", 0, "codex", null), record())
        agents.update(listOf(notStarted("t1")))

        agents.tabsListed(null)

        assertEquals(listOf(record()), agents.records)
    }

    @Test
    fun aRecordWhoseOrdinalHasNoTabIsDropped() {
        val agents = afterRestart(record("Local", 1, "codex", null))
        agents.update(listOf(notStarted("t1", "Local")))

        agents.tabsListed(null)

        assertEquals(emptyList<AgentRecord>(), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun aTabThatTheUserStartedBeforeTheListingIsNotOffered() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))
        agents.update(listOf(running("t1"), notStarted("t2", "two")))

        agents.tabsListed(null)

        assertEquals(listOf(record("two", 0, "codex", null)), agents.records)
        assertEquals(listOf("t2"), agents.steps.map { it.terminalId })
    }

    @Test
    fun theTerminalsOfTheEditorAreaAreNotMatchedAndDoNotMoveThePlacesOfTheTabs() {
        // The editor terminal was recorded in an older file, ahead of the tab of the tool window that has the same name.
        val agents = afterRestart(record("Local", 0, "codex", null))
        agents.update(listOf(running("e1", name = "Local", tabPosition = -1), notStarted("t1", "Local")))

        agents.tabsListed(null)

        assertEquals("the tab of the tool window is the first tab of that name", listOf("t1"), agents.steps.map { it.terminalId })
    }

    // ---- after the listing: the records are bound to their terminals

    @Test
    fun aSnapshotAfterTheListingNeverMatchesAgainByNameOrOrdinal() {
        val agents = afterRestart(record("Local", 0, "claude-code", first), record("Local", 1, "claude-code", second))
        agents.update(listOf(notStarted("a"), notStarted("b")))
        agents.tabsListed(null)
        val offer = agents.steps

        agents.update(listOf(notStarted("a"), notStarted("b")))
        agents.update(listOf(notStarted("a"), notStarted("b")))

        assertEquals(offer, agents.steps)
        assertEquals(
            listOf("a" to "claude --resume $first", "b" to "claude --resume $second"),
            agents.steps.map {
                it.terminalId to
                    it.commandLine
            },
        )
    }

    @Test
    fun closingATabThatHasTheSameNameDoesNotMoveItsSessionToAnotherTab() {
        val agents =
            afterRestart(
                record("Local", 0, "claude-code", first),
                record("Local", 1, "claude-code", second),
                record("Local", 2, "claude-code", third),
            )
        agents.update(listOf(notStarted("a"), notStarted("b"), notStarted("c")))
        agents.tabsListed(null)

        // The first tab closes: the others are now the tabs 0 and 1 of that name.
        agents.update(listOf(notStarted("b"), notStarted("c")))

        assertEquals(
            listOf("b" to "claude --resume $second", "c" to "claude --resume $third"),
            agents.steps.map {
                it.terminalId to
                    it.commandLine
            },
        )
        assertEquals(
            "the records are written with the places that the tabs have now",
            listOf(record("Local", 0, "claude-code", second), record("Local", 1, "claude-code", third)),
            agents.records,
        )
    }

    @Test
    fun aBoundRecordGoesWhenItsTerminalCloses() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("t1"), notStarted("t2", "two")))
        agents.tabsListed(null)

        agents.update(listOf(notStarted("t2", "two")))

        assertEquals(listOf(record("two", 0, "codex", null)), agents.records)
    }

    @Test
    fun aTabThatTheUserStartsAfterTheListingIsNoLongerRestorable() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("t1"), notStarted("t2", "two")))
        agents.tabsListed(null)

        agents.update(listOf(running("t1"), notStarted("t2", "two")))

        assertEquals("the record of the started tab is dropped", listOf(record("two", 0, "codex", null)), agents.records)
        assertEquals(listOf("t2"), agents.steps.map { it.terminalId })
    }

    @Test
    fun theTabThatTheIdeStartedItselfIsStillOfferedAndItsRecordGivesWayToTheAgentThatRunsThere() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("t1"), notStarted("t2", "two")))
        agents.tabsListed("t1")

        agents.update(listOf(running("t1"), notStarted("t2", "two")))

        assertEquals(listOf("t1", "t2"), agents.steps.map { it.terminalId })
        assertEquals(2, agents.records.size)

        // The user ran an agent of their own in that tab: the record of the agent that runs takes the place of the bound one.
        agents.update(listOf(running("t1", harness = codex), notStarted("t2", "two")))

        assertEquals(listOf("t2"), agents.steps.map { it.terminalId })
        assertEquals(listOf(record("two", 0, "codex", null), record("Local", 0, "codex", null)), agents.records)
    }

    @Test
    fun theTabThatTheIdeStartedItselfLosesItsRecordWhenACommandRanThereAndTheShellIsIdleAgain() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("t1"), notStarted("t2", "two")))
        agents.tabsListed("t1")
        agents.update(listOf(running("t1"), notStarted("t2", "two")))
        assertEquals("while nothing ran there the record is still on offer", listOf("t1", "t2"), agents.steps.map { it.terminalId })

        // The user ran a command in that tab and it ended: the idle shell is no longer the tab that the record is for.
        agents.update(listOf(running("t1", commandRan = true), notStarted("t2", "two")))

        assertEquals(listOf("t2"), agents.steps.map { it.terminalId })
        assertEquals(listOf(record("two", 0, "codex", null)), agents.records)
        assertFalse(agents.isBound("t1"))
    }

    @Test
    fun aCommandThatRanInTheTabThatTheIdeStartedBeforeTheListingDoesNotBindTheRecordToIt() {
        val agents = afterRestart(record())
        agents.update(listOf(running("t1", commandRan = true)))

        agents.tabsListed("t1")

        assertEquals(emptyList<AgentRecord>(), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun aCommandThatRanInTheTabWhileTheRestoreHoldsItsRecordDoesNotDropItBeforeTheTurnIsOver() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed("t1")
        agents.update(listOf(running("t1")))
        agents.hold("t1")

        // The line that the restore sent ran and ended: the turn waits for the agent still.
        agents.update(listOf(running("t1", commandRan = true)))

        assertEquals(listOf(record()), agents.records)
        assertTrue(agents.isBound("t1"))
    }

    // ---- a restore that found no agent

    @Test
    fun aRecordThatTheRestoreForgetsIsDroppedAlsoOnTheTabThatTheIdeStartedItself() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("t1"), notStarted("t2", "two")))
        agents.tabsListed("t1")
        agents.update(listOf(running("t1"), notStarted("t2", "two")))
        agents.hold("t1")
        // The resume line ran, the agent did not come back, and the tab is an idle shell of the IDE again.
        agents.update(listOf(running("t1"), notStarted("t2", "two")))

        val changed = agents.forget("t1")

        assertTrue(changed)
        assertEquals(listOf(record("two", 0, "codex", null)), agents.records)
        assertEquals(listOf("t2"), agents.steps.map { it.terminalId })
        assertFalse(agents.isBound("t1"))
        assertEquals("a restart does not offer it again", emptyList<AgentRecord>(), afterRestart(*agents.records.toTypedArray()).steps)
    }

    @Test
    fun aRecordThatTheRestoreForgetsIsDroppedOnATabThatTheRestoreStarted() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)
        agents.hold("t1")
        agents.update(listOf(running("t1")))

        agents.forget("t1")

        assertEquals(emptyList<AgentRecord>(), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun aRecordThatTheRestoreForgetsIsNotOfferedAgainWhenTheTabIsStillANotStartedOne() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)

        agents.forget("t1")

        assertEquals(emptyList<AgentRecord>(), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun forgettingATerminalThatHasNoBoundRecordChangesNothing() {
        val agents = afterRestart(record("two", 0, "codex", null))
        agents.update(listOf(notStarted("t1", "two")))
        agents.tabsListed(null)

        assertFalse(agents.forget("unknown"))
        assertEquals(listOf(record("two", 0, "codex", null)), agents.records)
    }

    @Test
    fun forgettingARecordKeepsTheRecordOfTheAgentThatRunsInTheSameTerminalNow() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed("t1")
        agents.update(listOf(running("t1")))
        agents.hold("t1")
        // The agent was found after the wait ended, as the tracker is slow: its own record exists, and forgetting must not remove it.
        agents.update(listOf(running("t1", harness = claude, sessionId = second)))

        agents.forget("t1")

        assertEquals(listOf(record(sessionId = second)), agents.records)
    }

    // The tab that the IDE started is A. The user selected and started B before the plugin attached: A keeps the exception and B does not.
    @Test
    fun aSecondTabThatIsRunningWhenTheTabsAreListedIsUserStartedAndOnlyTheIdeStartedTabKeepsItsRecord() {
        val agents = afterRestart(record("Local", 0, "claude-code", first), record("build", 0, "claude-code", second))
        agents.update(listOf(running("a", "Local", tabPosition = 0), running("b", "build", tabPosition = 1)))

        agents.tabsListed("a")

        assertEquals(listOf("a"), agents.steps.map { it.terminalId })
        assertEquals(listOf(true), agents.steps.map { it.ideStarted })
        assertEquals(listOf(record("Local", 0, "claude-code", first)), agents.records)
        assertFalse(agents.isBound("b"))
    }

    @Test
    fun withoutAnIdeStartedTabEveryRunningShellIsUserStarted() {
        val agents = afterRestart(record("Local", 0, "claude-code", first))
        agents.update(listOf(running("a", "Local")))

        agents.tabsListed(null)

        assertEquals(emptyList<AgentRecord>(), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun theTabThatTheIdeStartedItselfLosesItsRecordWhenItsShellExits() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed("t1")

        agents.update(listOf(TerminalEntry("t1", "Local", TerminalState.EXITED, null)))

        assertEquals(emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun theRecordsOfTheTerminalsThatTheRestoreStartsStayUntilTheirAgentsAreFoundAndThenTheAgentsHaveTheirOwn() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("t1"), notStarted("t2", "two")))
        agents.tabsListed(null)
        agents.hold("t1")
        agents.hold("t2")

        agents.update(listOf(running("t1"), notStarted("t2", "two")))
        assertEquals("the terminal that the restore started is not offered again", listOf("t2"), agents.steps.map { it.terminalId })
        assertEquals(2, agents.records.size)

        // The shells run and the agents are not found yet, which is up to a few seconds: the records stay.
        agents.update(listOf(running("t1"), running("t2", name = "two")))
        assertEquals(2, agents.records.size)

        agents.update(listOf(running("t1", harness = claude, sessionId = second), running("t2", name = "two")))
        assertEquals(
            "the agent of the first terminal has its own record, and the second is still waited for",
            listOf(record("two", 0, "codex", null), record(sessionId = second)),
            agents.records,
        )

        agents.update(listOf(running("t1", harness = claude, sessionId = second), running("t2", name = "two", harness = codex)))
        assertEquals(listOf(record(sessionId = second), record("two", 0, "codex", null)), agents.records)
    }

    @Test
    fun aHeldTerminalIsLetGoWhenItsAgentEndsSoThatTheRecordGoesWithIt() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)
        agents.hold("t1")
        agents.update(listOf(running("t1", harness = claude, sessionId = first)))

        agents.update(listOf(running("t1")))

        assertEquals("the user quit the agent that the restore started", emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun aHeldTerminalWhoseShellExitsOrWhoseTabClosesLosesItsRecord() {
        val agents = afterRestart(record(), record("two", 0, "codex", null))
        agents.update(listOf(notStarted("t1"), notStarted("t2", "two")))
        agents.tabsListed(null)
        agents.hold("t1")
        agents.hold("t2")
        agents.update(listOf(running("t1"), running("t2", name = "two")))

        agents.update(listOf(TerminalEntry("t1", "Local", TerminalState.EXITED, null)))

        assertEquals(emptyList<AgentRecord>(), agents.records)
    }

    @Test
    fun aBoundRecordWhoseTabNowRunsAnotherAgentIsReplacedByTheRecordOfThatAgent() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)

        agents.update(listOf(running("t1", harness = codex)))

        assertEquals(listOf(record(harness = "codex", sessionId = null)), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    @Test
    fun theRecordsOfTwoRunsAreOnePlaceEach() {
        val agents = afterRestart(record(), record(harness = "codex", sessionId = null))

        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)

        assertEquals("a place has one record", 1, agents.records.size)
    }

    @Test
    fun aTabThatMovesToTheEditorAreaIsNoLongerBound() {
        val agents = afterRestart(record())
        agents.update(listOf(notStarted("t1")))
        agents.tabsListed(null)

        agents.update(listOf(TerminalEntry("t1", "Local", TerminalState.NOT_STARTED, tabPosition = -1)))

        assertEquals(emptyList<AgentRecord>(), agents.records)
        assertEquals(emptyList<RestoreStep>(), agents.steps)
    }

    // ---- the limits

    @Test
    fun atMostOneHundredRecordsAreKeptAndTheAgentsThatRunWinOverThePendingOnes() {
        val pending = (0 until 80).map { record("p$it", 0, "codex", null) }
        val agents = afterRestart(*pending.toTypedArray())
        val live = (0 until 60).map { running("l$it", name = "l$it", harness = codex) }

        agents.update(live)

        assertEquals(MAX_STORED_AGENTS, agents.records.size)
        assertEquals((0 until 60).map { "l$it" }, agents.records.takeLast(60).map { it.name })
        assertEquals((0 until 40).map { "p$it" }, agents.records.take(40).map { it.name })
    }

    @Test
    fun moreThanOneHundredAgentsThatRunKeepTheFirstHundredInTheOrderOfTheIde() {
        val agents = ProjectAgents(emptyList())

        agents.update((0 until 130).map { running("t$it", name = "n$it", harness = codex) })

        assertEquals((0 until 100).map { "n$it" }, agents.records.map { it.name })
    }

    // ---- the harnesses that the plugin no longer knows

    @Test
    fun aTabWithARecordOfAmpIsNotOfferedBecauseAmpIsNoLongerAHarness() {
        val agents = afterRestart(record(harness = "amp", sessionId = null))
        agents.update(listOf(notStarted("t1")))

        agents.tabsListed(null)

        assertEquals(emptyList<RestoreOutcome?>(), agents.steps.map { it.skip })
    }

    // ---- a session that runs in another terminal

    @Test
    fun aRecordWhoseSessionRunsInAnotherTerminalIsNotOfferedAndNotStored() {
        // The user opened the session from the history in a new tab: it runs there, and the tab of the old record must not resume it again.
        val agents = afterRestart(record("Local", 0, "claude-code", first), record("build", 0, "codex", second))
        agents.update(
            listOf(
                notStarted("a", "Local", 0),
                notStarted("b", "build", 1),
                running("c", name = "opened", harness = claude, sessionId = first, tabPosition = 2),
            ),
        )

        agents.tabsListed(null)

        assertEquals(listOf("b" to "codex resume $second"), agents.steps.map { it.terminalId to it.commandLine })
        assertEquals(
            "the session is stored once, with the terminal that runs it",
            listOf(record("build", 0, "codex", second), record("opened", 0, "claude-code", first)),
            agents.records,
        )
    }

    @Test
    fun theRecordIsOfferedAgainWhenTheOtherTerminalOfTheSessionIsGone() {
        val agents = afterRestart(record("Local", 0, "claude-code", first))
        val a = notStarted("a", "Local", 0)
        agents.update(listOf(a, running("c", name = "opened", harness = claude, sessionId = first, tabPosition = 1)))
        agents.tabsListed(null)
        assertEquals(emptyList<String>(), agents.steps.map { it.terminalId })

        agents.update(listOf(a))

        assertEquals(listOf("a"), agents.steps.map { it.terminalId })
    }

    @Test
    fun twoRecordsOfOneSessionAreOfferedOnce() {
        val agents = afterRestart(record("Local", 0, "codex", first), record("build", 0, "codex", first))
        agents.update(listOf(notStarted("a", "Local", 0), notStarted("b", "build", 1)))

        agents.tabsListed(null)

        assertEquals(listOf("a"), agents.steps.map { it.terminalId })
        assertEquals(listOf(record("Local", 0, "codex", first)), agents.records)
    }

    @Test
    fun aRecordIsNotLostBecauseItsOwnTerminalResumesItsSession() {
        // The restore resumed the session of the record in that very terminal: the record is its own, not another terminal's.
        val agents = afterRestart(record("Local", 0, "codex", first))
        val a = notStarted("a", "Local", 0)
        agents.update(listOf(a))
        agents.tabsListed(null)
        agents.hold("a")

        agents.update(listOf(running("a", name = "Local", resuming = "codex" to first)))

        assertEquals(listOf(record("Local", 0, "codex", first)), agents.records)
    }

    @Test
    fun aRecordWhoseSessionIsBeingResumedInAnotherTerminalIsNotOffered() {
        val agents = afterRestart(record("Local", 0, "codex", first))
        agents.update(listOf(notStarted("a", "Local", 0)))
        agents.tabsListed(null)

        agents.update(
            listOf(notStarted("a", "Local", 0), running("c", name = "opened", tabPosition = 1, resuming = "codex" to first)),
        )

        assertEquals(emptyList<String>(), agents.steps.map { it.terminalId })
    }
}
