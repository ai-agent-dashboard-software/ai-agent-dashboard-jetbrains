package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.runBlocking
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.history.AgentSession
import tools.automatis.aiagentdashboard.history.Running
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.waitFor
import java.nio.file.Path
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Starting an agent from the menu of a terminal that waits at its prompt: the model of the application, the terminal service of the project with
 * the real tracker, and a source that the test drives. The choice goes into that terminal when it is at an empty prompt and, for a past session,
 * in the folder of the session; in every other case at the moment of the click it opens a new tab, and nothing is typed into a running program.
 */
class AiAgentDashboardTerminalMenuFlowTest : BasePlatformTestCase() {
    private val model get() = service<AiAgentDashboardModel>()
    private val projectId get() = AiAgentDashboardModel.idOf(project)
    private val source = FakeTerminalSource()
    private val codex = Harness("codex", "Codex")
    private val folder = Path.of("/work/project")
    private val sessionId = "5a5a5a5a-1234-4abc-8def-0123456789ab"

    // The terminals by the process id of their shells: the detection finds the agent under a shell that was sent a line.
    private val shells = mutableMapOf<Long, FakeTerminal>()

    override fun setUp() {
        super.setUp()
        val sourceBefore = TerminalServiceParts.source
        val timingsBefore = TerminalServiceParts.timings
        val harnessesBefore = TerminalServiceParts.harnessesOf
        val periodBefore = TerminalServiceParts.detectionPeriod
        Disposer.register(testRootDisposable) {
            TerminalServiceParts.source = sourceBefore
            TerminalServiceParts.timings = timingsBefore
            TerminalServiceParts.harnessesOf = harnessesBefore
            TerminalServiceParts.detectionPeriod = periodBefore
        }
        TerminalServiceParts.source = { _, _, _ -> source }
        TerminalServiceParts.timings = RestoreTimings(sessionStart = 5.seconds, shellIntegration = 2.seconds, harnessFound = 10.seconds)
        TerminalServiceParts.detectionPeriod = 20.milliseconds
        TerminalServiceParts.harnessesOf = { pids ->
            pids.associateWith { pid ->
                HarnessReading(
                    shells[pid]
                        ?.takeIf { it.sent.isNotEmpty() }
                        ?.let { HarnessMatch(codex, ProcessId(pid + 1, Instant.ofEpochSecond(pid + 1))) },
                )
            }
        }
        source.tabToOpen = { _, name -> FakeTerminal(name) }
    }

    private var nextPid = 100L

    // A terminal that runs a shell, which waits at its prompt in the folder of the project.
    private fun shell(name: String = "Local"): FakeTerminal {
        val terminal = FakeTerminal(name, TerminalState.RUNNING, shellPid = nextPid++)
        terminal.currentDirectory = folder.toString()
        shells[terminal.shellPid!!] = terminal
        return terminal
    }

    private fun listed(vararg terminals: FakeTerminal): TerminalTarget {
        source.existing(*terminals)
        val service = TestTerminalService.install(project, testRootDisposable)
        model.projectClosed(project)
        model.projectOpened(project)
        service.start()
        waitFor("the terminals of the project in the model") {
            model.projects.value
                .firstOrNull { it.id == projectId }
                ?.terminals
                ?.size == terminals.size
        }
        return TerminalTarget(
            projectId,
            model.projects.value
                .first { it.id == projectId }
                .terminals
                .first()
                .id,
        )
    }

    private fun session(
        directory: Path = folder,
        id: String = sessionId,
    ) = AgentSession("codex", id, "Fix the build", directory, Instant.now(), Running.NO, null)

    fun testTheMenuOfATerminalAtItsPromptOffersTheSessions() {
        val target = listed(shell())

        assertTrue(model.terminalOffersSessions(target))
    }

    fun testTheMenuOfATerminalThatRunsAnAgentOrWaitsForNothingOffersNothing() {
        val busy = shell("busy").also { it.busy = true }
        val noPrompt = shell("noPrompt").also { it.promptReady = false }
        val running = shell("running").also { it.sent += "codex" }
        val exited = shell("exited").also { it.exit() }
        val pending = FakeTerminal("pending", TerminalState.NOT_STARTED)
        listed(busy, noPrompt, running, exited, pending)
        waitFor("the agent in the terminal that runs it") {
            model.projects.value
                .first { it.id == projectId }
                .terminals
                .any { it.harness != null }
        }

        val offers =
            model.projects.value
                .first { it.id == projectId }
                .terminals
                .associate { it.title to model.terminalOffersSessions(TerminalTarget(projectId, it.id)) }

        assertEquals(
            mapOf("busy" to false, "noPrompt" to false, "running" to false, "exited" to false, "pending" to false),
            offers,
        )
        assertFalse("a terminal that is not listed", model.terminalOffersSessions(TerminalTarget(projectId, "none")))
        assertFalse("a project that is not listed", model.terminalOffersSessions(TerminalTarget("/not/listed", "none")))
    }

    fun testANewSessionIsStartedInTheTerminalAndTheTerminalTakesTheFocus() {
        val terminal = shell()
        val target = listed(terminal)

        assertTrue(runBlocking { model.openNewSessionIn(target, "codex") })

        assertEquals(listOf("codex"), terminal.sent)
        assertEquals(1, terminal.focusCount)
        assertEquals("no new tab", emptyList<Pair<Path, String>>(), source.openedTabs)
    }

    fun testASessionIsResumedInTheTerminalWhoseShellIsInItsFolder() {
        val terminal = shell()
        val target = listed(terminal)

        assertTrue(runBlocking { model.openSessionIn(target, session()) })

        assertEquals(listOf("codex resume $sessionId"), terminal.sent)
        assertEquals(1, terminal.focusCount)
        assertEquals(emptyList<Pair<Path, String>>(), source.openedTabs)
    }

    fun testASessionOfAnotherFolderIsOpenedInANewTabAndTheTerminalIsLeftAlone() {
        val terminal = shell()
        val target = listed(terminal)

        assertTrue(runBlocking { model.openSessionIn(target, session(Path.of("/work/other"))) })

        assertEquals(emptyList<String>(), terminal.sent)
        assertEquals(listOf(Path.of("/work/other") to "Fix the build"), source.openedTabs)
    }

    fun testASessionIsOpenedInANewTabWhenTheDirectoryOfTheShellIsNotKnownOrNotOfThisMachine() {
        val unknown = shell("unknown").also { it.currentDirectory = null }
        val remote = shell("remote").also { it.currentDirectory = "~/project" }
        val target = listed(unknown, remote)
        val ids =
            model.projects.value
                .first { it.id == projectId }
                .terminals
                .map { it.id }

        // Two sessions: the first one runs in the tab that was opened for it, and a session is never opened twice.
        val sessions = listOf(sessionId, "6b6b6b6b-1234-4abc-8def-0123456789ab")
        for ((id, session) in ids.zip(sessions)) {
            assertTrue(runBlocking { model.openSessionIn(TerminalTarget(target.projectId, id), session(id = session)) })
        }

        assertEquals(emptyList<String>(), unknown.sent)
        assertEquals(emptyList<String>(), remote.sent)
        assertEquals(2, source.openedTabs.size)
    }

    // A new session needs no folder: it starts where the shell is.
    fun testANewSessionNeedsNoKnownDirectory() {
        val terminal = shell().also { it.currentDirectory = null }
        val target = listed(terminal)

        assertTrue(runBlocking { model.openNewSessionIn(target, "codex") })

        assertEquals(listOf("codex"), terminal.sent)
        assertEquals(emptyList<Pair<Path, String>>(), source.openedTabs)
    }

    // The user typed at the prompt after the menu was opened: the text is neither run nor lost, and the choice goes to a new tab.
    fun testTextTypedAtThePromptSendsTheChoiceToANewTabAndTheTerminalKeepsItsText() {
        val terminal = shell()
        val target = listed(terminal)
        terminal.typedAtPrompt = true

        assertTrue(runBlocking { model.openNewSessionIn(target, "codex") })
        assertTrue(runBlocking { model.openSessionIn(target, session()) })

        assertEquals(emptyList<String>(), terminal.sent)
        assertEquals(2, source.openedTabs.size)
    }

    // The terminal runs something at the moment of the click, although the menu was made when it waited: a program is never typed into.
    fun testAProgramThatRunsAtTheMomentOfTheClickIsNeverTypedInto() {
        val terminal = shell()
        val target = listed(terminal)
        terminal.busy = true

        assertTrue(runBlocking { model.openNewSessionIn(target, "codex") })
        assertTrue(runBlocking { model.openSessionIn(target, session()) })

        assertEquals(emptyList<String>(), terminal.sent)
        assertEquals(2, source.openedTabs.size)
    }

    fun testATerminalThatIsGoneBeforeTheClickGetsANewTab() {
        val terminal = shell()
        val target = listed(terminal)
        terminal.close()
        waitFor("the terminal is gone from the service") {
            project.service<AiAgentDashboardTerminalService>().terminal(target.terminalId) == null
        }

        assertTrue(runBlocking { model.openNewSessionIn(target, "codex") })

        assertEquals(emptyList<String>(), terminal.sent)
        assertEquals(1, source.openedTabs.size)
    }

    fun testNothingIsOpenedForAProjectThatIsNotListedOrAnAgentWithoutACommand() {
        val terminal = shell()
        val target = listed(terminal)

        assertFalse(runBlocking { model.openNewSessionIn(TerminalTarget("/not/listed", target.terminalId), "codex") })
        assertFalse(runBlocking { model.openNewSessionIn(target, "amp") })
        assertFalse(runBlocking { model.openSessionIn(TerminalTarget("/not/listed", target.terminalId), session()) })

        assertEquals(emptyList<String>(), terminal.sent)
        assertEquals(emptyList<Pair<Path, String>>(), source.openedTabs)
    }

    fun testTheClaimOfTheSessionIsGivenBackWhenTheLineWasSent() {
        val terminal = shell()
        val target = listed(terminal)

        assertTrue(runBlocking { model.openSessionIn(target, session()) })

        assertEquals(emptySet<Pair<String, String>>(), project.service<AiAgentDashboardTerminalService>().claimedSessions())
    }
}
