package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.registry.Registry
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.EmptyIcon
import tools.automatis.aiagentdashboard.TabMarkIcon
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.waitFor
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

/** The terminal service marks the tabs from what the model publishes, and the marks end with the service, which is how a plugin unloads. */
class AiAgentDashboardTabMarksTest : BasePlatformTestCase() {
    private val model get() = service<AiAgentDashboardModel>()
    private val projectId get() = AiAgentDashboardModel.idOf(project)
    private val source = FakeTerminalSource()
    private val logo = TabLook(EmptyIcon.ICON_16, shown = true, faded = null)
    private val agent = FakeTerminal("agent", TerminalState.RUNNING, shellPid = 100).also { it.ownTab = FakeTab(logo) }
    private val shell = FakeTerminal("shell", TerminalState.RUNNING, shellPid = 200).also { it.ownTab = FakeTab() }

    @Volatile private var running = true

    override fun setUp() {
        super.setUp()
        val sourceBefore = TerminalServiceParts.source
        val harnessesBefore = TerminalServiceParts.harnessesOf
        val periodBefore = TerminalServiceParts.detectionPeriod
        Disposer.register(testRootDisposable) {
            TerminalServiceParts.source = sourceBefore
            TerminalServiceParts.harnessesOf = harnessesBefore
            TerminalServiceParts.detectionPeriod = periodBefore
        }
        TerminalServiceParts.source = { _, _, _ -> source }
        TerminalServiceParts.detectionPeriod = 20.milliseconds
        TerminalServiceParts.harnessesOf = { pids ->
            pids.associateWith { pid ->
                HarnessReading(
                    HarnessMatch(Harness("codex", "Codex"), ProcessId(pid + 1, Instant.ofEpochSecond(1))).takeIf { running && pid == 100L },
                )
            }
        }
        source.existing(agent, shell)
        model.projectClosed(project)
    }

    private fun start(): Disposable {
        val life = Disposer.newDisposable(testRootDisposable, "service")
        val service = TestTerminalService.install(project, life)
        model.projectOpened(project)
        service.start()
        waitFor("the mark of the agent") { agent.ownTab!!.look.icon is TabMarkIcon }
        return life
    }

    private fun entry() =
        model.projects.value
            .first { it.id == projectId }
            .terminals
            .first { it.title == "agent" }

    fun testTheTabOfTheAgentHasTheMarkWhileTheAgentRunsAndItsLogoAfterwards() {
        start()
        assertEquals(TabMarkIcon(Harness("codex", "Codex"), AgentState.IDLE, JBUIScale.sysScale()), agent.ownTab!!.look.icon)
        assertEquals(0, shell.ownTab!!.looksSet)

        running = false

        waitFor("the logo of the IDE") { agent.ownTab!!.look == logo }
    }

    fun testAProjectThatTheUserHidesHasNoMarks() {
        start()

        model.setHidden(projectId, true)
        Disposer.register(testRootDisposable) { model.setHidden(projectId, false) }
        waitFor("the logo of the IDE") { agent.ownTab!!.look == logo }

        model.setHidden(projectId, false)
        waitFor("the mark of the agent") { agent.ownTab!!.look.icon is TabMarkIcon }
    }

    // The source gives no tab while the IDE can copy its icon into an editor tab, and the user can open one as soon as the key is on.
    fun testAChangeOfTheKeyOfTheEditorTabsLooksAtTheTabsAtOnce() {
        start()
        // The looks that the start asked for.
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        val tab = agent.ownTab!!
        agent.ownTab = null

        setOpenInEditor(!Registry.`is`("toolwindow.open.tab.in.editor", false), testRootDisposable)

        // Without another event. A later IDE copies no icon, and the key is nothing to look at there.
        val copies = ApplicationInfo.getInstance().build.baselineVersion < 263
        if (copies) assertEquals(logo, tab.look) else assertTrue(tab.look.icon is TabMarkIcon)
    }

    fun testACallOfTheAgentFlashesItsTabOnceWithTheTimeOfTheIde() {
        start()
        val target = TerminalTarget(projectId, entry().id)

        model.flashes.call(target, AgentState.YOUR_TURN)
        // A headless application may not count as active, and the call then waits for the return of the user.
        model.flashes.ideActivated()
        waitFor("the colour of the flash") { agent.ownTab!!.coloursSet.any { it != null } }
        waitFor("the end of the flash") { agent.ownTab!!.colour == null }

        assertEquals("the look stayed", true, agent.ownTab!!.look.icon is TabMarkIcon)
        assertEquals(emptyList<Any>(), shell.ownTab!!.coloursSet)
    }

    fun testTheEndOfTheServiceGivesTheTabItsLookBackAndLeavesNoRegistration() {
        val life = start()

        Disposer.dispose(life)

        assertEquals(logo, agent.ownTab!!.look)
        assertEquals(0, source.openRegistrations)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals(logo, agent.ownTab!!.look)
    }
}
