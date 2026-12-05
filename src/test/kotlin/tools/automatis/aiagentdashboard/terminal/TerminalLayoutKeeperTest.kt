package tools.automatis.aiagentdashboard.terminal

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.model.SavedNode
import tools.automatis.aiagentdashboard.model.SavedPane
import tools.automatis.aiagentdashboard.model.SavedSplit
import tools.automatis.aiagentdashboard.model.TabPlace
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import javax.swing.JPanel

/**
 * When the layout of the Terminal tool window is restored and when it is stored: once, after the tabs are listed, never over what the user made, and
 * never from the flat window that the IDE shows before that.
 */
class TerminalLayoutKeeperTest {
    private class Store(
        var saved: SavedNode? = null,
    ) : LayoutStore {
        var writes = 0

        override fun load() = saved

        override fun save(layout: SavedNode?) {
            if (layout == saved) return
            writes++
            saved = layout
        }
    }

    private class Marker(
        var set: Boolean = false,
    ) : LayoutRun {
        override fun started() = set

        override fun start() {
            set = true
        }

        override fun clear() {
            set = false
        }
    }

    private class Agents(
        val journal: MutableList<String>,
    ) : LayoutAgents {
        var building: List<TerminalHandle> = emptyList()
        var done: List<TerminalHandle>? = null

        override fun building(tabs: Collection<TerminalHandle>) {
            building = tabs.toList()
            journal += "agents building ${tabs.size}"
        }

        override fun done(built: Collection<TerminalHandle>) {
            done = built.toList()
            journal += "agents done ${built.size}"
        }
    }

    private class Focus(
        var owner: Component? = null,
    ) : LayoutFocus {
        var gaveBack: Component? = null
        var wasTerminal: ((Component) -> Boolean)? = null

        /** Set to hold the tasks that wait for the focus to settle, as the IDE does while a request of focus is queued. */
        var held = false
        val waiting = mutableListOf<() -> Unit>()

        override fun whenSettled(task: () -> Unit) {
            if (held) waiting += task else task()
        }

        fun settle() {
            held = false
            val tasks = waiting.toList()
            waiting.clear()
            tasks.forEach { it() }
        }

        override fun owner() = owner

        override fun giveBack(
            before: Component,
            isTerminal: (Component) -> Boolean,
        ) {
            gaveBack = before
            wasTerminal = isTerminal
        }
    }

    private class Timer : LayoutTimer {
        val tasks = mutableListOf<() -> Unit>()
        var cancelled = 0

        override fun after(
            millis: Long,
            task: () -> Unit,
        ): AutoCloseable {
            tasks += task
            return AutoCloseable { if (tasks.remove(task)) cancelled++ }
        }

        fun fire() {
            val next = tasks.toList()
            tasks.clear()
            next.forEach { it() }
        }
    }

    private class Log : LayoutLog {
        val debug = mutableListOf<String>()
        val info = mutableListOf<String>()
        val warn = mutableListOf<String>()

        override fun debug(message: String) {
            debug += message
        }

        override fun info(message: String) {
            info += message
        }

        override fun warn(
            message: String,
            error: Throwable?,
        ) {
            warn += message
        }
    }

    private val journal = mutableListOf<String>()
    private val store = Store()
    private val marker = Marker()
    private val agents = Agents(journal)
    private val focus = Focus()
    private val timer = Timer()
    private val log = Log()
    private val source = FakeTerminalSource()

    // The setting "restore the terminal layout": the keeper asks for it each time, so a test turns it off and on while the keeper runs.
    private var enabled = true

    // The decision runs where it is asked for, so that a test sees its result when the call returns.
    private val launcher = LayoutLauncher { block -> runBlocking { block() } }

    private fun tab(
        name: String,
        started: Boolean = false,
    ) = FakeTerminal(name, if (started) TerminalState.RUNNING else TerminalState.NOT_STARTED).also {
        if (started) it.view = JPanel()
        it.storedName = name
    }

    private fun place(
        name: String,
        ordinal: Int = 0,
    ) = TabPlace(name, ordinal)

    private fun twoPanes() =
        SavedSplit(
            false,
            0.4f,
            SavedPane(listOf(place("a"), place("b")), place("b")),
            SavedPane(listOf(place("c"), place("d")), place("c")),
        )

    private fun keeper(vararg tabs: FakeTerminal): Pair<TerminalLayoutKeeper, FakePanes> {
        val panes = FakePanes(*tabs)
        source.panes = panes
        tabs.forEach { source.existing(it) }
        return TerminalLayoutKeeper(source, store, marker, agents, focus, timer, log, launcher, { enabled }).also { it.start() } to panes
    }

    // ---- when the layout is restored

    @Test
    fun theStoredLayoutIsBuiltOnceWhenTheTabsAreListedAndTheAgentsAreToldBeforeAnyTabIsSelectedOrSplit() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        val journalOfPanes = panes.calls

        keeper.tabsListed()

        assertTrue(TerminalLayouts.tabsOf(panes.read()!!).size == 4)
        assertTrue(panes.read() is PaneSplit)
        // The records are told which tabs may start before the first call of the IDE, and which started after the last one.
        assertEquals(listOf("a", "b", "c", "d").drop(1), agents.building.map { it.title })
        assertEquals(listOf("b", "c"), agents.done!!.map { it.title })
        assertEquals("agents building 3", journal.first())
        assertEquals("agents done 2", journal.last())
        assertTrue(journalOfPanes.isNotEmpty())
        assertEquals(1, log.info.size)
        assertTrue(log.info.single(), log.info.single().startsWith("Terminal layout restored"))
    }

    @Test
    fun theLogOfTheRestoreHasCountsAndNoNamesOfTerminals() {
        store.saved =
            SavedSplit(
                false,
                0.5f,
                SavedPane(listOf(place("Alpha1"), place("Bravo2")), null),
                SavedPane(listOf(place("Charlie3"), place("Delta4")), null),
            )
        val (keeper, _) = keeper(tab("Alpha1", started = true), tab("Bravo2"), tab("Charlie3"), tab("Delta4"))

        keeper.tabsListed()

        val all = (log.debug + log.info + log.warn).joinToString("\n")
        listOf("Alpha1", "Bravo2", "Charlie3", "Delta4").forEach { assertFalse("the log names the tab $it: $all", all.contains(it)) }
        assertTrue(log.debug.size >= 4)
    }

    @Test
    fun theFocusThatWasInATerminalIsGivenBackOnlyWhenThereWasOne() {
        store.saved = twoPanes()
        val owner = JPanel()
        focus.owner = owner
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, _) = keeper(*tabs.toTypedArray())

        keeper.tabsListed()

        assertEquals(owner, focus.gaveBack)
        val inTab = JPanel().also { tabs[2].view = it }
        assertTrue(focus.wasTerminal!!(inTab))
        assertFalse(focus.wasTerminal!!(JPanel()))
    }

    @Test
    fun theTabThatHoldsTheFocusBecomesTheSelectedTabOfItsPaneAndKeepsTheFocus() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d", started = true))
        val inD = JPanel().also { tabs[3].view = it }
        focus.owner = inD
        val (keeper, panes) = keeper(*tabs.toTypedArray())

        keeper.tabsListed()

        assertSame(tabs[3], ((panes.read() as PaneSplit).second as PaneTabs).selected)
        assertEquals(inD, focus.gaveBack)
    }

    @Test
    fun aFreshTabThatIsSelectedWhenTheTabsAreListedStaysSelectedInItsPaneAndTheFocusIsNotPulledBackFromIt() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("fresh", started = true), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        panes.userSelects(tabs[2])
        // The tab of the user was opened while the tool window was hidden: the focus has not reached it yet, it is still where the user clicked.
        focus.owner = JPanel()

        keeper.tabsListed()

        val first = (panes.read() as PaneSplit).first as PaneTabs
        assertEquals(listOf("a", "b", "fresh"), first.tabs.map { it.title })
        assertSame(tabs[2], first.selected)
        assertNull("the user asked for that tab, the focus goes there", focus.gaveBack)
    }

    @Test
    fun theLayoutWaitsForTheFocusToSettleAndTakesTheFocusAsItIsThen() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        val editor = JPanel()
        focus.owner = editor
        focus.held = true

        keeper.tabsListed()
        keeper.tabsListed()
        assertEquals("nothing is done while a request of focus is queued", emptyList<String>(), panes.calls)
        assertEquals(1, focus.waiting.size)
        // The request of focus of an activation of the tool window arrives: the focus is in the terminal now.
        val inA = JPanel().also { tabs[0].view = it }
        focus.owner = inA
        focus.settle()

        assertTrue(panes.read() is PaneSplit)
        assertEquals("the focus that was found after the request settled", inA, focus.gaveBack)
    }

    @Test
    fun aLayoutThatWaitsForTheFocusIsNotBuiltWhenTheProjectStartedToCloseMeanwhile() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        focus.held = true
        keeper.tabsListed()

        keeper.freeze()
        focus.settle()

        assertEquals(emptyList<String>(), panes.calls)
        assertEquals(emptyList<String>(), journal)
    }

    @Test
    fun noFocusIsGivenBackWhenNothingHadTheFocus() {
        store.saved = twoPanes()
        val (keeper, _) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))

        keeper.tabsListed()

        assertNull(focus.gaveBack)
    }

    @Test
    fun nothingIsDoneWithoutAStoredLayoutAndTheKeeperGoesOnToStoreWhatTheUserDoes() {
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())

        keeper.tabsListed()
        assertEquals(emptyList<String>(), panes.calls)
        assertTrue(log.debug.any { it.contains("nothing stored") })

        panes.userSplits(tabs[2], vertical = false)
        assertNull("the change is stored after a delay, not at the event", store.saved)
        timer.fire()
        assertNotNull(store.saved)
    }

    @Test
    fun withTheSettingOffTheStoredLayoutIsNotBuiltAndOneInfoLineSaysWhy() {
        store.saved = twoPanes()
        enabled = false
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())

        keeper.tabsListed()

        assertEquals(emptyList<String>(), panes.calls)
        assertEquals(emptyList<String>(), journal)
        assertEquals(twoPanes(), store.saved)
        assertEquals(0, store.writes)
        assertTrue(keeper.isSettled)
        assertEquals(listOf("Terminal layout not restored: switched off by the setting"), log.info)
        assertTrue("the run counts as decided, so a plugin that is loaded again does not arrange the tabs", marker.set)
    }

    @Test
    fun withTheSettingOffNothingIsStoredAndTheStoredLayoutStaysUntilTheSettingIsOnAndThePanesChange() {
        store.saved = twoPanes()
        enabled = false
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()

        panes.userSplits(tabs[1], vertical = true)
        timer.fire()
        panes.userSplits(tabs[2], vertical = false)
        timer.fire()

        assertEquals("the stored layout is not changed", twoPanes(), store.saved)
        assertEquals(0, store.writes)
        assertEquals(
            "the restore told it once, and the store tells it once, however many changes come",
            listOf("Terminal layout not restored: switched off by the setting", "Terminal layout not stored: switched off by the setting"),
            log.info.filter { it.contains("switched off by the setting") },
        )

        enabled = true
        panes.userSplits(tabs[3], vertical = true)
        timer.fire()

        assertEquals(1, store.writes)
        assertTrue(log.info.last(), log.info.last().startsWith("Terminal layout stored"))
    }

    @Test
    fun aSplitThatExistsWhenTheLayoutIsDecidedIsNotStoredWithTheSettingOff() {
        enabled = false
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        panes.userSplits(tabs[1], vertical = true)

        keeper.tabsListed()

        assertNull(store.saved)
        assertEquals(0, store.writes)
    }

    @Test
    fun aChangeThatWaitsForItsDelayIsNotStoredWhenTheProjectClosesWithTheSettingOff() {
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()
        panes.userSplits(tabs[2], vertical = false)
        enabled = false

        keeper.freeze()

        assertNull(store.saved)
        assertEquals(0, store.writes)
    }

    @Test
    fun aToolWindowThatIsSplitAlreadyIsLeftAsTheUserMadeItAndItsLayoutIsTheOneToStore() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        panes.userSplits(tabs[1], vertical = true)
        panes.calls.clear()

        keeper.tabsListed()

        assertEquals(emptyList<String>(), panes.calls)
        assertEquals(emptyList<String>(), journal)
        assertTrue(log.debug.any { it.contains("already split") })
        // Whatever the user does from here on is the layout.
        panes.userDrags(tabs[0], tabs[1], 0.7f)
        timer.fire()
        val saved = store.saved as SavedSplit
        assertTrue(saved.vertical)
        assertEquals(0.7f, saved.proportion)
    }

    @Test
    fun aRestoreThatThisRunOfTheIdeMadeAlreadyIsNotMadeAgainByTheNextVersionOfThePlugin() {
        store.saved = twoPanes()
        marker.set = true
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))

        keeper.tabsListed()

        assertEquals(emptyList<String>(), panes.calls)
        assertTrue(panes.read() is PaneTabs)
        assertTrue(log.debug.any { it.contains("this run") })
        assertEquals(emptyList<String>(), journal)
    }

    @Test
    fun theRestoreMarksTheRunSoThatTheSecondListingDoesNothing() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        keeper.tabsListed()
        assertTrue(marker.set)
        val calls = panes.calls.size

        keeper.tabsListed()

        assertEquals(calls, panes.calls.size)
        assertEquals(1, log.info.size)
    }

    @Test
    fun aLayoutWhoseTabsAreMostlyGoneIsNotBuiltAndTheStoredOneStaysUntilTheUserChangesTheTabs() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"))

        keeper.tabsListed()

        assertEquals(emptyList<String>(), panes.calls)
        assertEquals(twoPanes(), store.saved)
        assertEquals(0, store.writes)
        assertTrue(log.debug.any { it.contains("fewer than two panes") })
    }

    @Test
    fun aPanelessSourceLeavesEverythingAsTheIdeMadeIt() {
        store.saved = twoPanes()
        val keeper = TerminalLayoutKeeper(FakeTerminalSource(), store, marker, agents, focus, timer, log, launcher).also { it.start() }

        keeper.tabsListed()
        keeper.changed()
        timer.fire()

        assertEquals(twoPanes(), store.saved)
        assertEquals(0, store.writes)
        assertFalse(marker.set)
        assertTrue(log.debug.any { it.contains("left as the IDE made it") })
        assertTrue(log.info.single { it.contains("gives no panes") }.contains("not restored"))
    }

    @Test
    fun anIdeThatCannotReadThePanesLeavesThemAsTheyAre() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        panes.unreadable = true

        keeper.tabsListed()

        assertEquals(emptyList<String>(), panes.calls)
        assertEquals(twoPanes(), store.saved)
    }

    // ---- what a failure leaves

    @Test
    fun anIdeThatRefusesTheSplitLeavesThePanesAndTheAgentsAreToldWhatStarted() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        panes.refuseSplit = true

        keeper.tabsListed()

        assertTrue(panes.read() is PaneTabs)
        assertEquals(listOf("agents building 3", "agents done 0"), journal)
        assertTrue(log.info.single().contains("split"))
        assertEquals("the stored layout is kept", twoPanes(), store.saved)
    }

    @Test
    fun aCallOfTheIdeThatThrowsEndsTheRestoreAndTheAgentsAreToldAnyway() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, _) = keeper(*tabs.toTypedArray())
        val panes =
            object : ToolWindowPanes by source.panes!! {
                override suspend fun splitOff(
                    tab: TerminalHandle,
                    vertical: Boolean,
                ): Boolean = throw IllegalStateException("boom")
            }
        source.panes = panes

        keeper.tabsListed()

        assertEquals(listOf("agents building 3", "agents done 0"), journal)
        assertEquals(1, log.warn.size)
        // The keeper is settled: a later change of the user is stored.
        assertEquals(twoPanes(), store.saved)
    }

    // ---- when the layout is stored

    @Test
    fun theFlatWindowThatTheIdeShowsBeforeTheListingIsNeverStoredOverTheStoredLayout() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())

        // The IDE adds the tabs one by one, selects the first, and so on: every such event reaches the keeper.
        panes.userOpens(tab("x"))
        panes.userSelects(tabs[0])
        keeper.changed()
        timer.fire()

        assertEquals(twoPanes(), store.saved)
        assertEquals(0, store.writes)
    }

    @Test
    fun aSplitThatTheUserMakesBeforeTheTabsAreEverListedIsStoredAnyway() {
        // A plugin that is installed or updated while the tool window is shown, or a tool window that the plugin did not see shown: the user splits it.
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"))
        val (_, panes) = keeper(*tabs.toTypedArray())

        panes.userSplits(tabs[2], vertical = false)
        timer.fire()

        val saved = store.saved as SavedSplit
        assertEquals(listOf(place("a"), place("b")), (saved.first as SavedPane).tabs)
        assertEquals(1, store.writes)
        assertEquals(1, log.info.count { it.startsWith("Terminal layout stored") })
    }

    @Test
    fun aSplitThatTheUserMakesBeforeTheTabsAreListedReplacesTheStoredLayoutAndIsNotRearrangedByTheListing() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        panes.userSplits(tabs[1], vertical = true)
        timer.fire()
        val stored = store.saved

        keeper.tabsListed()

        assertTrue((stored as SavedSplit).vertical)
        assertEquals(stored, store.saved)
        assertEquals(emptyList<String>(), journal)
    }

    @Test
    fun aSplitThatTheUserMakesWhileTheDecisionWaitsIsStoredWhenTheDecisionIsMade() {
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        focus.held = true
        keeper.tabsListed()

        panes.userSplits(tabs[2], vertical = false)
        assertEquals("a change during the decision is not stored at once", 0, timer.tasks.size)
        focus.settle()
        timer.fire()

        assertNotNull(store.saved)
    }

    @Test
    fun aWindowThatCannotBeReadWhenAChangeIsStoredIsToldInTheLogOnce() {
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"))
        keeper.tabsListed()
        panes.unreadable = true

        keeper.changed()
        timer.fire()
        keeper.changed()
        timer.fire()

        assertEquals(1, log.info.count { it.contains("cannot be read") })
        assertTrue(log.info.single { it.contains("cannot be read") }.contains("(because the fake says so)"))
    }

    @Test
    fun aSplitThatExistedBeforeThePluginLookedIsStoredWhenTheLayoutIsDecidedAndNoChangeNeedsToFollow() {
        // The plugin is updated while the tool window is shown and split, and the user changes nothing afterwards.
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        panes.userSplits(tabs[2], vertical = false)
        timer.tasks.clear()

        keeper.tabsListed()

        assertEquals(1, store.writes)
        assertTrue(log.info.any { it.startsWith("Terminal layout stored") })
    }

    @Test
    fun everyReasonThatKeepsAChangeFromBeingStoredLeavesOneInfoLineAndNotMore() {
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())

        // Before the layout is decided, on a window of one pane.
        panes.userSelects(tabs[1])
        timer.fire()
        panes.userSelects(tabs[0])
        timer.fire()
        val before = log.info.filter { it.contains("one pane") }
        assertEquals(before.toString(), 1, before.size)

        // While it is decided.
        focus.held = true
        keeper.tabsListed()
        panes.userSelects(tabs[1])
        panes.userSelects(tabs[2])
        focus.settle()
        assertEquals(1, log.info.count { it.contains("while the layout is decided") })

        // Settled, on a window of one pane that was never split in this run: the same reason, told already.
        panes.userSelects(tabs[0])
        timer.fire()
        panes.userSelects(tabs[1])
        timer.fire()
        assertEquals(1, log.info.count { it.contains("one pane") })

        // When the project closes.
        keeper.freeze()
        panes.userSelects(tabs[2])
        panes.userSelects(tabs[0])
        assertEquals(1, log.info.count { it.contains("the project is closing") })
    }

    @Test
    fun aLayoutThatIsTheStoredOneAlreadyIsToldOnceAndNotStoredAgain() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()

        panes.userSelects(tabs[1])
        timer.fire()
        panes.userSelects(tabs[1])
        timer.fire()

        assertEquals(0, store.writes)
        assertEquals(1, log.info.count { it.contains("unchanged") })
    }

    @Test
    fun theFirstChangeOfThePanesThatTheKeeperHearsIsToldOnceSoThatALogShowsThatTheEventsArrive() {
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()

        panes.userSplits(tabs[2], vertical = false)
        panes.userDrags(tabs[0], tabs[2], 0.7f)

        assertEquals(1, log.info.count { it.startsWith("Terminal layout: a change of the panes was heard") })
    }

    @Test
    fun theDecisionLeavesOneInfoLineWhateverItDecides() {
        val (keeper, _) = keeper(tab("a", started = true), tab("b"))

        keeper.tabsListed()

        assertEquals(1, log.info.size)
        assertTrue(log.info.single(), log.info.single().contains("nothing stored"))
    }

    @Test
    fun anIdeThatIsClosedBeforeTheToolWindowWasShownLeavesTheStoredLayoutAlone() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper()
        // No tab, no listing: the tool window was never shown. Events of the tool window that is created empty do not store anything.
        keeper.changed()
        panes.flatten()
        timer.fire()
        keeper.freeze()
        keeper.close()

        assertEquals(twoPanes(), store.saved)
        assertEquals(0, store.writes)
    }

    @Test
    fun theChangesThatTheRestoreMakesAreNotStoredAndTheLayoutThatItBuiltIsTheStoredOne() {
        store.saved = twoPanes()
        val (keeper, _) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))

        keeper.tabsListed()
        timer.fire()

        assertEquals(twoPanes(), store.saved)
        assertEquals(0, store.writes)
    }

    @Test
    fun aChangeOfTheUserIsStoredOnceAfterADelayHoweverManyEventsCameInIt() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()

        panes.userDrags(tabs[0], tabs[2], 0.5f)
        panes.userDrags(tabs[0], tabs[2], 0.55f)
        panes.userDrags(tabs[0], tabs[2], 0.6f)

        assertEquals(1, timer.tasks.size)
        assertEquals(2, timer.cancelled)
        assertEquals(0, store.writes)
        timer.fire()
        assertEquals(1, store.writes)
        assertEquals(0.6f, (store.saved as SavedSplit).proportion)
    }

    @Test
    fun aWindowThatIsOnePaneAgainClearsTheStoredLayout() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        keeper.tabsListed()

        panes.flatten()
        timer.fire()

        assertNull(store.saved)
    }

    @Test
    fun aFlatWindowIsNotTakenForTheUnsplittingOfALayoutThatThisRunNeverSawSplit() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()

        // Two of the four tabs are gone, and the window is flat: that is no sign that the user unsplit anything.
        panes.userSelects(tabs[1])
        timer.fire()

        assertEquals(twoPanes(), store.saved)
        assertEquals(0, store.writes)
    }

    @Test
    fun aLayoutThatDidNotChangeIsNotWritten() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()

        panes.userSelects(tabs[1])
        timer.fire()

        assertEquals(0, store.writes)
    }

    @Test
    fun theSelectionOfAPaneAndTheMoveOfATabAreStored() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()

        panes.userSelects(tabs[3])
        panes.userMoves(tabs[1], tabs[3], 0)
        timer.fire()

        val saved = store.saved as SavedSplit
        assertEquals(SavedPane(listOf(place("a")), null).tabs, (saved.first as SavedPane).tabs)
        assertEquals(listOf(place("b"), place("c"), place("d")), (saved.second as SavedPane).tabs)
        assertEquals(place("d"), (saved.second as SavedPane).selected)
    }

    @Test
    fun aChangeThatWasNotStoredYetWhenTheProjectStartsToCloseIsStoredThen() {
        store.saved = twoPanes()
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        keeper.tabsListed()
        panes.userDrags(tabs[0], tabs[2], 0.7f)
        assertEquals(1, timer.tasks.size)

        keeper.freeze()

        assertEquals(0.7f, (store.saved as SavedSplit).proportion)
        assertEquals(0, timer.tasks.size)
    }

    @Test
    fun aKeeperThatLeavesAWindowAsItIsReadsThePanesOnceSoThatItHearsTheDividers() {
        val tabs = listOf(tab("a", started = true), tab("b"), tab("c"))
        val (keeper, panes) = keeper(*tabs.toTypedArray())
        panes.userSplits(tabs[2], vertical = false)
        val before = panes.reads

        keeper.tabsListed()

        assertTrue("the panes were read after the layout was settled", panes.reads > before)
    }

    // ---- the end

    @Test
    fun afterTheProjectStartsToCloseNothingIsStoredAndTheRunIsForgotten() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        keeper.tabsListed()

        keeper.freeze()

        assertFalse("a project that opens again is a new start", marker.set)
        // The tabs end with their processes now: the panes that they leave are not the layout of the user.
        panes.flatten()
        keeper.changed()
        timer.fire()
        assertEquals(twoPanes(), store.saved)
    }

    @Test
    fun theKeeperLeavesNoRegistrationAndNoTimerAfterItIsClosedAndKeepsTheMarkerOfTheRun() {
        store.saved = twoPanes()
        val (keeper, panes) = keeper(tab("a", started = true), tab("b"), tab("c"), tab("d"))
        keeper.tabsListed()
        panes.flatten()
        assertEquals(1, panes.openListeners)

        keeper.close()

        assertEquals(0, panes.openListeners)
        assertEquals(0, timer.tasks.size)
        assertTrue("the next version of the plugin must not restore again", marker.set)
        timer.fire()
        assertEquals(twoPanes(), store.saved)
    }
}
