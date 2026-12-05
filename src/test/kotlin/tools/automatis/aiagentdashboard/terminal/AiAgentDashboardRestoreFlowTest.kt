package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.impl.LaterInvocator
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentRecord
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import tools.automatis.aiagentdashboard.model.RestoreReport
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.waitFor
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The restore of the agents from the stored records to the commands that reach the shells: the model of the application, the terminal service
 * of the project with the real tracker, and a source that the test drives. A restart is the same stored state with tabs that are not started.
 * The agents are Grok and Codex, whose terminals read no session file. A fake detection finds an agent under a shell once a line was typed
 * into it, as the real detection finds the process that the shell started.
 */
class AiAgentDashboardRestoreFlowTest : BasePlatformTestCase() {
    private val model get() = service<AiAgentDashboardModel>()
    private val expansion get() = service<AiAgentDashboardExpansionState>()
    private val projectId get() = AiAgentDashboardModel.idOf(project)
    private val source = FakeTerminalSource()
    private val journal = mutableListOf<String>()
    private val reports = mutableListOf<RestoreReport>()
    private val grok = Harness("grok", "Grok")
    private val codex = Harness("codex", "Codex")
    private val claude = Harness("claude-code", "Claude Code")
    private val first = "5a5a5a5a-1234-4abc-8def-0123456789ab"

    // The terminals by the process id of their shells, and whether the detection finds the agent that the line started.
    private val shells = mutableMapOf<Long, Pair<FakeTerminal, Harness>>()
    private var detectionFindsAgents = true

    override fun setUp() {
        super.setUp()
        val sourceBefore = TerminalServiceParts.source
        val timingsBefore = TerminalServiceParts.timings
        val harnessesBefore = TerminalServiceParts.harnessesOf
        val periodBefore = TerminalServiceParts.detectionPeriod
        // They are put back after the service ends, which is registered after this and so ends first.
        Disposer.register(testRootDisposable) {
            TerminalServiceParts.source = sourceBefore
            TerminalServiceParts.timings = timingsBefore
            TerminalServiceParts.harnessesOf = harnessesBefore
            TerminalServiceParts.detectionPeriod = periodBefore
            expansion.loadState(AiAgentDashboardExpansionState.State())
        }
        TerminalServiceParts.source = { _, _, _ -> source }
        TerminalServiceParts.timings = RestoreTimings(sessionStart = 5.seconds, shellIntegration = 2.seconds, harnessFound = 10.seconds)
        TerminalServiceParts.detectionPeriod = 20.milliseconds
        TerminalServiceParts.harnessesOf = { pids ->
            pids.associateWith { pid ->
                val terminal = shells[pid]
                HarnessReading(
                    terminal
                        ?.takeIf { detectionFindsAgents && it.first.sent.isNotEmpty() }
                        ?.let { HarnessMatch(it.second, ProcessId(pid + 1, Instant.ofEpochSecond(pid + 1))) },
                )
            }
        }
        val job: Job = CoroutineScope(Dispatchers.Unconfined).launch { model.restoreReports.collect { reports += it } }
        Disposer.register(testRootDisposable, Disposable { job.cancel() })
    }

    private var nextPid = 100L

    // A tab that the IDE restored and has not started. Its shell gets a process id when the restore starts it.
    private fun tab(
        name: String,
        harness: Harness = codex,
    ) = FakeTerminal(name, TerminalState.NOT_STARTED).also {
        it.journal = journal
        it.shellPidWhenStarted = nextPid++
        shells[it.shellPidWhenStarted!!] = it to harness
    }

    // The project as it is after a restart: the stored records, the tabs that the IDE restored and has not started, and the service that
    // follows them. The source lists the tabs when the tool window is first shown, which the test says.
    private fun restartedWith(vararg tabs: FakeTerminal): AiAgentDashboardTerminalService {
        source.existing(*tabs)
        val service = TestTerminalService.install(project, testRootDisposable)
        model.projectClosed(project)
        model.projectOpened(project)
        waitFor("the terminals of the project in the model") {
            model.projects.value
                .firstOrNull { it.id == projectId }
                ?.terminals
                ?.size == tabs.size
        }
        return service
    }

    private fun remember(vararg records: AgentRecord) = expansion.setAgentRecords(projectId, records.toList())

    private fun offeredCommands() =
        model.restorable.value[projectId]
            .orEmpty()
            .map { it.commandLine }

    fun testTheAgentsAreRestoredOneAfterAnotherWithTheirOwnCommandsAndNothingElseIsTouched() {
        remember(AgentRecord("Local", 0, "grok", null), AgentRecord("build", 0, "codex", null))
        val local = tab("Local", grok)
        val build = tab("build", codex)
        val plain = tab("plain")
        restartedWith(local, build, plain)
        assertEquals("nothing is offered before the tabs are listed", emptyMap<String, Any>(), model.restorable.value)
        source.listTabs()

        assertEquals(listOf("grok -c", "codex resume --last"), offeredCommands())
        assertEquals("the plugin restores nothing by itself", emptyList<String>(), journal)

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf("start Local", "send Local", "start build", "send build"), journal)
        assertEquals(listOf("grok -c"), local.sent)
        assertEquals(listOf("codex resume --last"), build.sent)
        assertEquals(emptyList<String>(), plain.sent)
        assertEquals(TerminalState.NOT_STARTED, plain.state)
        assertEquals(
            "the agents were found running",
            listOf(
                RestoreOutcome.RESTORED,
                RestoreOutcome.RESTORED,
            ),
            reports.single().results.map {
                it.outcome
            },
        )
        assertEquals("the tool window was shown and the selection was kept, once", listOf("shown", "selection kept"), source.restoreEvents)
        assertEquals(emptyMap<String, Any>(), model.restorable.value)
        waitFor("the records of the agents that run") { expansion.agentRecords(projectId).size == 2 }
        assertEquals(setOf("grok", "codex"), expansion.agentRecords(projectId).map { it.harnessId }.toSet())
    }

    // The agents had no session of their own when the IDE ended: a restore must not open the old sessions of the folder for them.
    fun testAgentsThatHadNoSessionOfTheirOwnAreRestoredAsFreshStartsAndNotAsTheLatestSessionOfTheFolder() {
        val agy = Harness("antigravity-cli", "Antigravity")
        val kimi = Harness("kimi-code", "Kimi Code")
        remember(
            AgentRecord("one", 0, "antigravity-cli", null, fresh = true),
            AgentRecord("two", 0, "codex", null, fresh = true),
            AgentRecord("three", 0, "kimi-code", null, fresh = true),
        )
        val one = tab("one", agy)
        val two = tab("two", codex)
        val three = tab("three", kimi)
        restartedWith(one, two, three)
        source.listTabs()

        assertEquals(listOf("agy", "codex", "kimi"), offeredCommands())

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf("agy"), one.sent)
        assertEquals(listOf("codex"), two.sent)
        assertEquals(listOf("kimi"), three.sent)
        assertEquals(List(3) { RestoreOutcome.RESTORED }, reports.single().results.map { it.outcome })
    }

    // A restore by an id is a resume that the plugin made, as the history menu's is: the tracker must know which session runs there, so that the
    // history does not show it as unknown (a click would open a second copy) and the stored record keeps its id.
    fun testARestoreByTheIdOfASessionTellsTheTrackerWhichSessionRunsThere() {
        remember(AgentRecord("build", 0, "codex", first))
        val build = tab("build", codex)
        val service = restartedWith(build)
        source.listTabs()

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf("codex resume $first"), build.sent)
        assertEquals(listOf(RestoreOutcome.RESTORED), reports.single().results.map { it.outcome })
        val terminalId =
            model.projects.value
                .single { it.id == projectId }
                .terminals
                .single()
                .id
        assertEquals("codex" to first, service.sessionOfTerminal(terminalId))
        assertEquals(first, service.historyTerminals().single().sessionId)
        waitFor("the record to keep its id") { expansion.agentRecords(projectId) == listOf(AgentRecord("build", 0, "codex", first)) }
    }

    // The same session chosen twice in the history menu while the first tab still waits for its prompt: one tab, one command.
    fun testASessionChosenTwiceWhileTheFirstTabWaitsOpensOneTab() {
        val service = TestTerminalService.install(project, testRootDisposable)
        service.start()
        val gate = CompletableDeferred<Unit>()
        source.tabToOpen = { _, name ->
            FakeTerminal(name).also {
                it.journal = journal
                it.startGate = gate
            }
        }
        val directory =
            java.nio.file.Path
                .of("/work/project")

        runBlocking {
            val firstOpening = async(Dispatchers.Default) { service.openSession("codex", first, directory, "Fix") }
            waitFor("the first tab") { source.openedTabs.size == 1 }

            assertFalse("the session is being opened", service.openSession("codex", first, directory, "Fix"))
            assertEquals(setOf("codex" to first), service.claimedSessions())
            gate.complete(Unit)

            assertTrue(firstOpening.await())
        }

        assertEquals(1, source.openedTabs.size)
        assertEquals(emptySet<Pair<String, String>>(), service.claimedSessions())
        assertEquals(listOf("codex resume $first"), (source.terminals().single() as FakeTerminal).sent)
        assertFalse(
            "it runs in that tab now, and a third click does not open another one",
            runBlocking {
                service.openSession("codex", first, directory, "Fix")
            },
        )
    }

    // A new session of an agent from the menu: the service opens the tab and types the name of the agent, and the model does it for a
    // project that it lists, in the folder of that project.
    fun testANewSessionOpensATabAndTypesTheNameOfTheAgentInTheFolder() {
        val service = TestTerminalService.install(project, testRootDisposable)
        service.start()
        val directory =
            java.nio.file.Path
                .of("/work/project")
        source.tabToOpen = { _, name -> FakeTerminal(name).also { it.journal = journal } }

        assertTrue(runBlocking { service.openNewSession("claude-code", directory, "Claude Code") })
        assertTrue("a second new session is a second tab", runBlocking { service.openNewSession("claude-code", directory, "Claude Code") })

        assertEquals(listOf(directory to "Claude Code", directory to "Claude Code"), source.openedTabs)
        assertEquals(listOf(listOf("claude"), listOf("claude")), source.terminals().map { (it as FakeTerminal).sent })
    }

    fun testTheModelOpensANewSessionInTheFolderOfTheProjectThatItLists() {
        val service = TestTerminalService.install(project, testRootDisposable)
        model.projectClosed(project)
        model.projectOpened(project)
        service.start()
        waitFor("the project in the model") { model.projects.value.any { it.id == projectId } }
        source.tabToOpen = { _, name -> FakeTerminal(name).also { it.journal = journal } }

        assertTrue(runBlocking { model.openNewSession(projectId, "codex") })

        assertEquals(
            listOf(
                java.nio.file.Path
                    .of(project.basePath!!) to "Codex",
            ),
            source.openedTabs,
        )
        assertEquals(listOf("codex"), (source.terminals().single() as FakeTerminal).sent)
        assertFalse("a project that is not listed opens nothing", runBlocking { model.openNewSession("/not/listed", "codex") })
        assertFalse("an agent that has no command opens nothing", runBlocking { model.openNewSession(projectId, "amp") })
        assertEquals(1, source.openedTabs.size)
    }

    // A record without a session id continues "the latest session" of the folder, which can be the session that an agent runs now.
    fun testTheLatestSessionIsNotContinuedWhileAnAgentOfTheSameHarnessRunsInTheProject() {
        remember(AgentRecord("Local", 0, "codex", null))
        val local = tab("Local", codex)
        val other =
            FakeTerminal("other", TerminalState.RUNNING, shellPid = 300L).also {
                it.sent += "codex"
                shells[300L] = it to codex
            }
        restartedWith(local, other)
        source.listTabs()
        waitFor("the agent that runs in the other terminal") {
            model.projects.value
                .single { it.id == projectId }
                .terminals
                .any { it.harness?.id == "codex" }
        }
        val step =
            model.restorable.value
                .getValue(projectId)
                .single()

        model.restoreAgent(TerminalTarget(projectId, step.terminalId))
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf(RestoreOutcome.AGENT_RUNNING), reports.single().results.map { it.outcome })
        assertEquals(TerminalState.NOT_STARTED, local.state)
        assertEquals(emptyList<String>(), local.sent)
        assertEquals(
            "the record is kept, to be offered again",
            listOf(AgentRecord("Local", 0, "codex", null)),
            expansion.agentRecords(projectId).filter {
                it.name ==
                    "Local"
            },
        )
    }

    fun testTheLatestSessionIsNotContinuedWhileANewSessionOfThatAgentIsBeingOpened() {
        remember(AgentRecord("Local", 0, "codex", null))
        val local = tab("Local", codex)
        val service = restartedWith(local)
        source.listTabs()
        val gate = CompletableDeferred<Unit>()
        source.tabToOpen = { _, name ->
            FakeTerminal(name).also {
                it.journal = journal
                it.startGate = gate
            }
        }
        val step =
            model.restorable.value
                .getValue(projectId)
                .single()
        val directory =
            java.nio.file.Path
                .of("/work/project")

        runBlocking {
            val opening = async(Dispatchers.Default) { service.openNewSession("codex", directory, "Codex") }
            waitFor("the tab of the new session") { source.openedTabs.size == 1 }

            model.restoreAgent(TerminalTarget(projectId, step.terminalId))
            waitFor("the report of the restore") { reports.isNotEmpty() }
            gate.complete(Unit)
            assertTrue(opening.await())
        }

        assertEquals(listOf(RestoreOutcome.AGENT_RUNNING), reports.single().results.map { it.outcome })
        assertEquals(emptyList<String>(), local.sent)
    }

    // A restore that is asked for while another one runs is not dropped: it runs after it.
    fun testARestoreAskedForWhileOneRunsIsQueuedAndRunsAfterIt() {
        remember(AgentRecord("Local", 0, "grok", null), AgentRecord("build", 0, "codex", null))
        val local = tab("Local", grok)
        val build = tab("build", codex)
        restartedWith(local, build)
        source.listTabs()
        val gate = CompletableDeferred<Unit>()
        local.startGate = gate
        val steps = model.restorable.value.getValue(projectId)
        val localStep = steps.single { it.title == "Local" }
        val buildStep = steps.single { it.title == "build" }

        model.restoreAgent(TerminalTarget(projectId, localStep.terminalId))
        waitFor("the first restore to wait for its tab") { journal.contains("start Local") }
        model.restoreAgent(TerminalTarget(projectId, buildStep.terminalId))
        gate.complete(Unit)
        waitFor("both reports") { reports.size == 2 }

        assertEquals(listOf("grok -c"), local.sent)
        assertEquals(listOf("codex resume --last"), build.sent)
        assertEquals(listOf(RestoreOutcome.RESTORED), reports[1].results.map { it.outcome })
    }

    // The line reached the shell, and nothing was seen to start: the result says what is known and no more.
    fun testAnAgentThatIsNotFoundRunningAfterTheLineWasSentIsNotReportedAsRestored() {
        remember(AgentRecord("Local", 0, "grok", null))
        val local = tab("Local", grok)
        restartedWith(local)
        source.listTabs()
        detectionFindsAgents = false
        TerminalServiceParts.timings = TerminalServiceParts.timings.copy(harnessFound = 300.milliseconds)

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf("grok -c"), local.sent)
        assertEquals(listOf(RestoreOutcome.SENT_NOT_FOUND), reports.single().results.map { it.outcome })
        // The wait is over and nothing runs in the shell: the record is not kept for the restore any longer.
        waitFor("the record to be let go") { expansion.agentRecords(projectId).isEmpty() }
    }

    // The tab that the IDE started itself keeps its record while it is an idle shell, so a resume that found nothing must drop it: the
    // shell is idle again after the failed command, and the record would be offered at every start.
    fun testARecordWhoseResumeFoundNoAgentIsDroppedAlsoOnTheTabThatTheIdeStartedItself() {
        remember(AgentRecord("Local", 0, "claude-code", first), AgentRecord("build", 0, "codex", null))
        val local = tab("Local", claude).also { it.start("Local") }
        val build = tab("build", codex)
        restartedWith(local, build)
        source.listTabs(local)
        assertEquals(listOf("claude --resume $first", "codex resume --last"), offeredCommands())
        detectionFindsAgents = false
        TerminalServiceParts.timings = TerminalServiceParts.timings.copy(harnessFound = 300.milliseconds)

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf(RestoreOutcome.SENT_NOT_FOUND, RestoreOutcome.SENT_NOT_FOUND), reports.single().results.map { it.outcome })
        waitFor("the records to be dropped") { expansion.agentRecords(projectId).isEmpty() }
        assertEquals("nothing is offered again", emptyMap<String, Any>(), model.restorable.value)
        assertEquals("the stored records are empty", emptyList<AgentRecord>(), expansion.agentRecords(projectId))
    }

    // A command that ran in the tab that the IDE started, and the shell is idle again: the record is no longer for that tab.
    fun testTheTabThatTheIdeStartedItselfLosesItsRecordWhenACommandRanThere() {
        remember(AgentRecord("Local", 0, "claude-code", first), AgentRecord("build", 0, "codex", null))
        val local = tab("Local", claude).also { it.start("Local") }
        val build = tab("build", codex)
        restartedWith(local, build)
        source.listTabs(local)
        assertEquals(listOf("claude --resume $first", "codex resume --last"), offeredCommands())

        local.commandRan = true

        waitFor("the record of the tab to leave the offer") { offeredCommands() == listOf("codex resume --last") }
        assertEquals(listOf(AgentRecord("build", 0, "codex", null)), expansion.agentRecords(projectId))
    }

    fun testAShellThatReportsNoPromptIsLeftAloneAndTheResultHasTheCommandForTheUser() {
        remember(AgentRecord("Local", 0, "claude-code", first))
        val local = tab("Local", claude).also { it.promptReady = false }
        restartedWith(local)
        source.listTabs()

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(emptyList<String>(), local.sent)
        val result = reports.single().results.single()
        assertEquals(RestoreOutcome.PROMPT_NOT_VERIFIED, result.outcome)
        assertEquals("claude --resume $first", result.step.commandLine)
    }

    fun testATerminalThatIsBusyIsSkippedAndTheResultSaysSo() {
        remember(AgentRecord("Local", 0, "grok", null), AgentRecord("build", 0, "codex", null))
        val local = tab("Local", grok).also { it.busy = true }
        val build = tab("build", codex)
        restartedWith(local, build)
        source.listTabs()

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf(RestoreOutcome.BUSY, RestoreOutcome.RESTORED), reports.single().results.map { it.outcome })
        assertEquals(emptyList<String>(), local.sent)
        assertEquals(listOf("codex resume --last"), build.sent)
    }

    // The offer was looked at when the user asked, and the first tab takes time: the user starts the second tab meanwhile.
    fun testATabThatTheUserStartsWhileTheRestoreIsBusyWithAnotherTabIsNotGivenALine() {
        remember(AgentRecord("Local", 0, "grok", null), AgentRecord("build", 0, "codex", null))
        val local = tab("Local", grok).also { it.startGate = CompletableDeferred() }
        val build = tab("build", codex)
        restartedWith(local, build)
        source.listTabs()
        model.restoreAgents(projectId)
        waitFor("the restore to wait for the first tab") { journal == listOf("start Local") }

        build.start("build")
        waitFor("the started tab to leave the offer") { offeredCommands().isEmpty() || offeredCommands() == listOf("grok -c") }
        local.startGate?.complete(Unit)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(listOf(RestoreOutcome.RESTORED, RestoreOutcome.USED_MEANWHILE), reports.single().results.map { it.outcome })
        assertEquals(emptyList<String>(), build.sent)
        assertEquals(listOf("grok -c"), local.sent)
        // The record of the tab that the user started is not held for a turn that never started it.
        waitFor("the record of the started tab to go") { expansion.agentRecords(projectId).none { it.name == "build" } }
    }

    // The tab is moved to the editor area while the restore waits for its prompt: nothing is typed, whichever side notices first.
    fun testATabThatMovesToTheEditorAreaWhileThePromptIsWaitedForGetsNoLine() {
        remember(AgentRecord("Local", 0, "grok", null))
        val local = tab("Local", grok).also { it.whileWaitingForPrompt = { it.tabPosition = -1 } }
        restartedWith(local)
        source.listTabs()

        model.restoreAgents(projectId)
        waitFor("the report of the restore") { reports.isNotEmpty() }

        assertEquals(emptyList<String>(), local.sent)
        assertNotSame(
            RestoreOutcome.RESTORED,
            reports
                .single()
                .results
                .single()
                .outcome,
        )
    }

    // A record of Amp, which the plugin no longer knows, is not offered, and nothing is started for it.
    fun testARecordOfAmpOffersNothingAndStartsNothing() {
        remember(AgentRecord("Local", 0, "amp", null))
        val local = tab("Local")
        restartedWith(local)
        source.listTabs()

        assertEquals(emptyMap<String, Any>(), model.restorable.value)
        assertEquals(emptyList<String>(), journal)
        assertEquals(emptyList<String>(), source.restoreEvents)
    }

    fun testNothingIsRestoredWithoutTheActionHoweverLongTheOfferStands() {
        remember(AgentRecord("Local", 0, "codex", null))
        val local = tab("Local")
        restartedWith(local)
        source.listTabs()
        waitFor("the offer") { model.restorable.value.isNotEmpty() }

        // A restore that was started by the offer itself would run on the event dispatch thread within these turns of the queue.
        repeat(10) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

        assertEquals(emptyList<String>(), journal)
        assertEquals(emptyList<String>(), source.restoreEvents)
        assertEquals(emptyList<RestoreReport>(), reports)
        assertEquals(TerminalState.NOT_STARTED, local.state)
    }

    fun testARestoreThatIsCancelledByTheEndOfTheProjectKeepsTheSelectionAndSendsNothingAndReportsNothing() {
        remember(AgentRecord("Local", 0, "grok", null), AgentRecord("build", 0, "codex", null))
        val local = tab("Local", grok).also { it.startGate = CompletableDeferred() }
        val build = tab("build", codex)
        val service = restartedWith(local, build)
        source.listTabs()
        model.restoreAgents(projectId)
        waitFor("the restore to wait for the first tab") { journal == listOf("start Local") }

        Disposer.dispose(service)
        waitFor("the restore to end") { source.restoreEvents == listOf("shown", "selection kept") }

        assertEquals(emptyList<String>(), local.sent + build.sent)
        assertEquals(listOf("start Local"), journal)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals("a restore that was cancelled reports nothing", emptyList<RestoreReport>(), reports)
    }

    fun testTheRestoreDoesNotRunInTheContextOfAModalDialogAndRunsWhenItCloses() {
        remember(AgentRecord("Local", 0, "codex", null))
        val local = tab("Local")
        restartedWith(local)
        source.listTabs()
        val modalEntity = Any()

        LaterInvocator.enterModal(modalEntity)
        try {
            model.restoreAgents(projectId)
            repeat(5) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }
            assertEquals("nothing runs while the dialog is open", emptyList<String>(), journal)
        } finally {
            LaterInvocator.leaveModal(modalEntity)
        }

        waitFor("the report of the restore") { reports.isNotEmpty() }
        assertEquals(listOf("codex resume --last"), local.sent)
    }

    fun testASecondRestoreWhileOneRunsDoesNothing() {
        remember(AgentRecord("Local", 0, "codex", null))
        val local = tab("Local").also { it.startGate = CompletableDeferred() }
        restartedWith(local)
        source.listTabs()
        model.restoreAgents(projectId)
        waitFor("the restore to wait for the tab") { journal == listOf("start Local") }

        model.restoreAgents(projectId)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(listOf("start Local"), journal)
        local.startGate?.complete(Unit)
        waitFor("the report of the restore") { reports.isNotEmpty() }
        assertEquals(1, reports.size)
        assertEquals(listOf("codex resume --last"), local.sent)
    }

    fun testATabThatTheUserStartedBeforeTheRestoreIsNotRestored() {
        remember(AgentRecord("Local", 0, "grok", null), AgentRecord("build", 0, "codex", null))
        val local = tab("Local", grok)
        val build = tab("build", codex)
        restartedWith(local, build)
        source.listTabs()
        local.start("Local")
        // The tracker publishes the started tab a moment later, as it publishes every change of a terminal.
        waitFor("the started tab to leave the offer") { offeredCommands() == listOf("codex resume --last") }

        assertEquals(listOf(AgentRecord("build", 0, "codex", null)), expansion.agentRecords(projectId))
    }
}
