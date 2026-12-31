package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.JBColor
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.EmptyIcon
import tools.automatis.aiagentdashboard.StateColours
import tools.automatis.aiagentdashboard.TabMarkIcon
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.notification.RowFlashStyle
import tools.automatis.aiagentdashboard.notification.RowFlashes
import tools.automatis.aiagentdashboard.notification.waitsForUser
import java.awt.Color
import javax.swing.JPanel

/**
 * The marks of the tabs over tabs that count what is set in them: which icon a tab has, what it gets back and when, and the flash. The clock and
 * the job of the flash are the test's.
 */
class TabMarksTest : BasePlatformTestCase() {
    private val claude = Harness("claude-code", "Claude Code")
    private val logo = TabLook(EmptyIcon.ICON_16, shown = true, faded = null)
    private val nothing = TabLook(null, null, null)

    private var now = 10_000L
    private var ideActive = true
    private var highlight = true
    private val flashes = RowFlashes({ now }, { ideActive }, { highlight })
    private val source = FakeTerminalSource()
    private val agents = mutableMapOf<TerminalHandle, TabAgent>()
    private val tasks = mutableListOf<Runnable>()
    private var picture: (() -> Boolean)? = null
    private var jobs = 0
    private var row: JPanel? = JPanel()
    private lateinit var parent: Disposable
    private lateinit var marks: TabMarks

    override fun setUp() {
        super.setUp()
        parent = Disposer.newDisposable(testRootDisposable, "TabMarksTest")
        marks =
            TabMarks(
                source,
                parent,
                agentOf = { agents[it] },
                flashes = flashes,
                projectId = "p",
                targetOf = { target(it.title) },
                tabRow = { row },
                repeatWhile = { task ->
                    jobs++
                    picture = task
                    AutoCloseable { picture = null }
                },
                later = { tasks += it },
            )
    }

    private fun target(name: String) = TerminalTarget("p", name)

    private fun terminal(
        name: String,
        state: AgentState? = AgentState.IDLE,
        look: TabLook = nothing,
    ): FakeTerminal =
        FakeTerminal(name).also {
            it.ownTab = FakeTab(look)
            if (state != null) agents[it] = TabAgent(claude, state)
            source.existing(it)
        }

    private val FakeTerminal.fake get() = checkNotNull(ownTab)

    private fun markOf(state: AgentState) = TabLook(TabMarkIcon(claude, state, JBUIScale.sysScale(row)), shown = true, faded = false)

    private fun runTasks() {
        while (tasks.isNotEmpty()) tasks.removeAt(0).run()
    }

    // The time goes on by the time of a picture, and the job of the flash runs.
    private fun nextPicture(millis: Long = TabMarks.FLASH_FRAME_MILLIS) {
        now += millis
        val task = picture ?: return
        if (!task()) picture = null
    }

    private fun flashOf(
        state: AgentState,
        elapsed: Long,
    ): Color {
        val colour = StateColours.of(state)!!
        return Color(colour.red, colour.green, colour.blue, RowFlashStyle.alpha(RowFlashStyle.strength(elapsed), JBColor.isBright()))
    }

    fun testATabWithAnAgentHasTheIconOfEveryStateAtFullStrengthAlsoWhenItIsSelectedAndATabWithoutOneHasNone() {
        val agent = terminal("agent")
        val shell = terminal("shell", state = null)
        agent.fake.isSelected = true
        marks.start()

        for (state in AgentState.entries) {
            agents[agent] = TabAgent(claude, state)
            marks.refresh()

            assertEquals(markOf(state), agent.fake.look)
        }
        assertEquals(0, shell.fake.looksSet)
        assertEquals(nothing, shell.fake.look)
    }

    fun testAStateThatDidNotChangeSetsNothing() {
        val agent = terminal("agent", AgentState.WORKING)
        marks.start()

        repeat(3) { marks.refresh() }

        assertEquals(1, agent.fake.looksSet)
        assertEquals(emptyList<Color?>(), agent.fake.coloursSet)
    }

    fun testTheLogoOfTheIdeComesBackWhenTheAgentEnds() {
        val agent = terminal("agent", AgentState.WORKING, logo)
        val plain = terminal("plain", AgentState.WORKING)
        marks.start()
        assertEquals(markOf(AgentState.WORKING), agent.fake.look)

        agents.clear()
        marks.refresh()

        assertEquals(logo, agent.fake.look)
        assertEquals(nothing, plain.fake.look)
    }

    fun testAnIconThatSomethingElseSetMeanwhileIsTheOneThatComesBack() {
        val agent = terminal("agent")
        val last = terminal("last")
        marks.start()
        // The tab shows its icon already, so the one who sets another one cannot be seen to ask for that.
        agent.fake.look = agent.fake.look.copy(icon = EmptyIcon.ICON_16)
        marks.refresh()
        assertEquals("the mark takes its place again", markOf(AgentState.IDLE), agent.fake.look)
        // Set after the last look: it is there when the mark goes, and it stays.
        last.fake.look = last.fake.look.copy(icon = EmptyIcon.ICON_16)

        agents.clear()
        marks.refresh()

        assertEquals(TabLook(EmptyIcon.ICON_16, shown = true, faded = null), agent.fake.look)
        assertEquals(TabLook(EmptyIcon.ICON_16, shown = true, faded = null), last.fake.look)
    }

    fun testAnIconThatSomethingElseSetsIsNoticedAtOnceAndTheMarkTakesItsPlaceAgain() {
        val agent = terminal("agent", AgentState.WORKING)
        marks.start()
        runTasks()

        agent.fake.look = agent.fake.look.copy(icon = EmptyIcon.ICON_16)
        assertEquals("one look for the change", 1, tasks.size)
        runTasks()

        assertEquals(markOf(AgentState.WORKING), agent.fake.look)
        assertEquals("the mark, the other icon and the mark", 3, agent.fake.looksSet)
        agents.clear()
        marks.refresh()
        assertEquals(TabLook(EmptyIcon.ICON_16, shown = true, faded = null), agent.fake.look)
    }

    fun testTheIconsThatThePluginSetsAreNoChangeOfSomethingElse() {
        val agent = terminal("agent", look = logo)
        marks.start()
        for (state in AgentState.entries) {
            agents[agent] = TabAgent(claude, state)
            marks.refresh()
        }
        agents.clear()
        marks.refresh()

        assertEquals(logo, agent.fake.look)
        assertEquals("no look was asked for", emptyList<Runnable>(), tasks)
    }

    fun testNothingListensToATabWithoutAMark() {
        val ended = terminal("ended")
        val gone = terminal("gone")
        val moved = terminal("moved")
        val replaced = terminal("replaced")
        val shell = terminal("shell", state = null)
        marks.start()
        repeat(3) { marks.refresh() }
        val tabs = listOf(ended, gone, moved, replaced, shell).map { it.fake }
        assertEquals("one listener for each mark", listOf(1, 1, 1, 1, 0), tabs.map { it.openRegistrations })

        agents -= ended
        gone.fake.isGone = true
        moved.tabPosition = -1
        replaced.ownTab = FakeTab()
        marks.refresh()

        assertEquals(listOf(0, 0, 0, 0, 0), tabs.map { it.openRegistrations })
        assertEquals("the new tab has the mark", 1, replaced.fake.openRegistrations)
        ended.fake.look = logo
        assertEquals(emptyList<Runnable>(), tasks)
    }

    fun testTheDisposalLeavesNoListenerInATabThatIsGone() {
        val agent = terminal("agent")
        marks.start()
        assertEquals(1, agent.fake.openRegistrations)
        agent.fake.isGone = true

        Disposer.dispose(parent)

        assertEquals(0, agent.fake.openRegistrations)
    }

    fun testATabThatIsGoneIsNotTouched() {
        val agent = terminal("agent")
        marks.start()
        agent.fake.isGone = true

        agents[agent] = TabAgent(claude, AgentState.FAILED)
        marks.refresh()
        agents.clear()
        marks.refresh()

        assertEquals(1, agent.fake.looksSet)
    }

    fun testATerminalThatClosesLeavesItsTabAsItWasAndIsNotListenedTo() {
        val agent = terminal("agent", look = logo)
        marks.start()
        assertTrue(agent.openRegistrations > 0)

        agent.close()
        agents.clear()
        runTasks()

        assertEquals(logo, agent.fake.look)
        assertEquals(0, agent.openRegistrations)
    }

    fun testATabThatLeavesTheToolWindowGetsItsLookBackAtOnceAndTheMarkWhenItReturns() {
        val agent = terminal("agent", AgentState.YOUR_TURN, logo)
        marks.start()
        runTasks()

        agent.tabPosition = -1
        assertEquals("before any later turn", logo, agent.fake.look)

        agent.tabPosition = 2
        assertEquals(markOf(AgentState.YOUR_TURN), agent.fake.look)
        assertEquals(emptyList<Runnable>(), tasks)
    }

    fun testAnotherTabOfTheSameTerminalIsMarkedAndTheFirstOneGetsItsLookBack() {
        val agent = terminal("agent")
        marks.start()
        val first = agent.fake
        val second = FakeTab(logo)

        agent.ownTab = second
        marks.refresh()

        assertEquals(nothing, first.look)
        assertEquals(markOf(AgentState.IDLE), second.look)
    }

    fun testATerminalThatAppearsLaterIsMarked() {
        marks.start()
        val agent = FakeTerminal("late").also { it.ownTab = FakeTab() }
        agents[agent] = TabAgent(claude, AgentState.WORKING)

        source.appear(agent)
        runTasks()

        assertEquals(markOf(AgentState.WORKING), agent.fake.look)
    }

    fun testTheDisposalGivesEveryTabItsLookAndColourBackAndLeavesNoListener() {
        val agent = terminal("agent", AgentState.YOUR_TURN, logo)
        agent.fake.colour = Color.GREEN
        marks.start()
        flashes.call(target("agent"), AgentState.YOUR_TURN)
        runTasks()
        nextPicture()
        assertEquals(flashOf(AgentState.YOUR_TURN, 50), agent.fake.colour)
        val listeners = row!!.propertyChangeListeners.size

        Disposer.dispose(parent)

        assertEquals(logo, agent.fake.look)
        assertEquals(Color.GREEN, agent.fake.colour)
        assertEquals(0, source.openRegistrations)
        assertEquals("nothing listens to the tab", 0, agent.fake.openRegistrations)
        assertEquals("the job of the flash is closed", null, picture)
        assertEquals("the listener of the screen is gone", listeners - 1, row!!.propertyChangeListeners.size)
        flashes.call(target("agent"), AgentState.FAILED)
        marks.refreshLater()
        marks.refresh()
        assertEquals(emptyList<Runnable>(), tasks)
        assertEquals(logo, agent.fake.look)
    }

    fun testATabThatIsNotSelectedFlashesOnceInTheColourOfEachWaitingStateAndTheSelectedOneDoesNot() {
        val hidden = terminal("hidden")
        val selected = terminal("selected")
        selected.fake.isSelected = true
        marks.start()

        for (state in AgentState.entries.filter { it.waitsForUser() }) {
            hidden.fake.coloursSet.clear()
            flashes.call(target("hidden"), state)
            flashes.call(target("selected"), state)
            runTasks()
            assertNull("nothing can be seen at the start", hidden.fake.colour)

            nextPicture(150)
            assertEquals("the peak", flashOf(state, 150), hidden.fake.colour)
            nextPicture(750)
            assertEquals(flashOf(state, 900), hidden.fake.colour)
            nextPicture(RowFlashStyle.TOTAL_MILLIS)

            assertNull("$state is over", hidden.fake.colour)
            assertNull("the job ended", picture)
            assertEquals("one pulse", 3, hidden.fake.coloursSet.size)
        }
        assertEquals(emptyList<Color?>(), selected.fake.coloursSet)
        assertEquals("one job for each flash", AgentState.entries.count { it.waitsForUser() }, jobs)
    }

    fun testATabThatTheUserSelectsWhileItFlashesStopsFlashing() {
        val agent = terminal("agent", AgentState.YOUR_TURN)
        marks.start()
        flashes.call(target("agent"), AgentState.YOUR_TURN)
        runTasks()
        nextPicture()
        assertNotNull(agent.fake.colour)

        agent.fake.isSelected = true
        nextPicture()

        assertNull(agent.fake.colour)
    }

    fun testTheFlashWaitsForTheReturnToTheIde() {
        val agent = terminal("agent", AgentState.FINISHED)
        marks.start()
        ideActive = false
        flashes.call(target("agent"), AgentState.FINISHED)
        runTasks()
        assertEquals("nothing runs while the call waits", 0, jobs)

        ideActive = true
        flashes.ideActivated()
        runTasks()
        nextPicture()

        assertEquals(flashOf(AgentState.FINISHED, 50), agent.fake.colour)
    }

    fun testTurningTheHighlightOffEndsTheFlashAndKeepsTheIcon() {
        val agent = terminal("agent", AgentState.YOUR_TURN)
        agent.fake.colour = Color.GREEN
        marks.start()
        flashes.call(target("agent"), AgentState.YOUR_TURN)
        runTasks()
        nextPicture()

        highlight = false
        flashes.settingsChanged()
        runTasks()

        assertEquals(Color.GREEN, agent.fake.colour)
        assertEquals(markOf(AgentState.YOUR_TURN), agent.fake.look)
        nextPicture()
        assertNull("the job ended", picture)
    }

    fun testAColourThatSomethingElseSetWhileTheTabFlashesIsTheOneThatStays() {
        val agent = terminal("agent", AgentState.FAILED)
        marks.start()
        flashes.call(target("agent"), AgentState.FAILED)
        runTasks()
        nextPicture()

        agent.fake.colour = Color.CYAN
        nextPicture()
        assertEquals("the flash goes on", flashOf(AgentState.FAILED, 100), agent.fake.colour)
        nextPicture(RowFlashStyle.TOTAL_MILLIS)

        assertEquals(Color.CYAN, agent.fake.colour)
    }

    fun testTheFlashThatLocatesARowAndTheFlashOfAnotherProjectAreNotOfTheTabs() {
        val agent = terminal("agent")
        marks.start()

        flashes.locate(target("agent"))
        flashes.call(TerminalTarget("other", "agent"), AgentState.YOUR_TURN)
        runTasks()
        now += 150
        marks.refresh()

        assertEquals(0, jobs)
        assertEquals(emptyList<Color?>(), agent.fake.coloursSet)
    }

    fun testATerminalWithoutAMarkDoesNotFlash() {
        val silent = terminal("silent", state = null)
        marks.start()

        flashes.call(target("silent"), AgentState.YOUR_TURN)
        runTasks()
        nextPicture(150)

        assertEquals(emptyList<Color?>(), silent.fake.coloursSet)
    }

    fun testTheMarksLookAgainWhenTheTabRowMovesToAnotherScreenAndFollowANewTabRow() {
        val agent = terminal("agent")
        val before = row!!.propertyChangeListeners.size
        marks.start()
        assertEquals(before + 1, row!!.propertyChangeListeners.size)

        row!!.propertyChangeListeners.last().propertyChange(null)
        assertEquals(1, tasks.size)
        runTasks()
        assertEquals("the same scale, the same icon", 1, agent.fake.looksSet)

        val old = row!!
        row = null
        marks.refresh()
        assertEquals(before, old.propertyChangeListeners.size)
    }

    fun testOnlyTheAgentsOfAProjectThatIsNotHiddenAreMarked() {
        val entries =
            listOf(
                TerminalEntry("a", "a", TerminalState.RUNNING, claude, AgentState.WORKING, tabPosition = 1),
                TerminalEntry("b", "b", TerminalState.RUNNING),
            )
        val project = ProjectEntry("p", "p", null, entries)

        assertEquals(listOf(Triple("a", TabAgent(claude, AgentState.WORKING), 1)), TabMarks.marksOf(project))
        assertEquals(emptyList<Any>(), TabMarks.marksOf(project.copy(hidden = true)))
        val renamed = project.copy(terminals = entries.map { it.copy(title = "another", unread = true) })
        assertEquals("a title says nothing about a mark", TabMarks.marksOf(project), TabMarks.marksOf(renamed))
    }
}
