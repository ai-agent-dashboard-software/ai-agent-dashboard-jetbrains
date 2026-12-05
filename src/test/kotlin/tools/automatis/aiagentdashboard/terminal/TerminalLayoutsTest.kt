package tools.automatis.aiagentdashboard.terminal

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.model.SavedPane
import tools.automatis.aiagentdashboard.model.SavedSplit
import tools.automatis.aiagentdashboard.model.TabPlace
import tools.automatis.aiagentdashboard.model.TerminalState

/**
 * The layout of the Terminal tool window as a function of its tabs: what is read into the stored form, how the stored form finds the tabs
 * that exist after a restart, and how the panes are built from the one pane that the IDE restores, on panes that behave as the platform's do.
 */
class TerminalLayoutsTest {
    private fun tab(
        name: String,
        started: Boolean = false,
    ) = FakeTerminal(name, if (started) TerminalState.RUNNING else TerminalState.NOT_STARTED).also {
        if (started) {
            it.view =
                javax.swing.JPanel()
        }
    }

    private fun place(
        name: String,
        ordinal: Int = 0,
    ) = TabPlace(name, ordinal)

    // ---- reading

    @Test
    fun aToolWindowOfOnePaneHasNoLayoutToStore() {
        val panes = FakePanes(tab("a"), tab("b"))

        assertNull(TerminalLayouts.capture(panes.read()))
    }

    @Test
    fun twoPanesAreReadAsASplitWithThePlacesOfTheirTabsInTheOrderOfTheToolWindow() {
        val a = tab("a")
        val b = tab("b")
        val c = tab("c")
        val panes = FakePanes(a, b, c)
        panes.userSplits(c, vertical = false)
        panes.userDrags(a, c, 0.3f)
        panes.userSelects(b)

        val saved = TerminalLayouts.capture(panes.read())

        assertEquals(
            SavedSplit(false, 0.3f, SavedPane(listOf(place("a"), place("b")), place("b")), SavedPane(listOf(place("c")), place("c"))),
            saved,
        )
    }

    @Test
    fun theNumberOfATabAmongTheTabsOfItsNameCountsThroughAllPanesInTheOrderOfTheToolWindow() {
        val first = tab("Local")
        val second = tab("Local")
        val third = tab("Local")
        val panes = FakePanes(first, second, third)
        panes.userSplits(third, vertical = true)

        val saved = TerminalLayouts.capture(panes.read())

        assertEquals(
            SavedSplit(
                true,
                0.5f,
                SavedPane(listOf(place("Local", 0), place("Local", 1)), place("Local", 0)),
                SavedPane(listOf(place("Local", 2)), place("Local", 2)),
            ),
            saved,
        )
    }

    @Test
    fun aToolWindowThatCannotBeReadHasNoLayout() {
        assertNull(TerminalLayouts.capture(null))
    }

    @Test
    fun theNumberOfATabAmongTheTabsOfItsNameFollowsTheOrderOfTheToolWindowAndNotTheOrderOfThePanes() {
        // The tool window orders its tabs by their place (as the records of the agents do), whatever the order of the panes that are read.
        val third = tab("Local").also { it.tabPosition = 2 }
        val first = tab("Local").also { it.tabPosition = 0 }
        val second = tab("Local").also { it.tabPosition = 1 }

        assertEquals(
            listOf(place("Local", 2), place("Local", 0), place("Local", 1)),
            TerminalLayouts.placesOf(listOf(third, first, second)),
        )
    }

    // ---- finding the tabs

    private fun twoPanes() =
        SavedSplit(
            false,
            0.4f,
            SavedPane(listOf(place("a"), place("b")), place("b")),
            SavedPane(listOf(place("c"), place("d")), place("c")),
        )

    @Test
    fun everyPlaceFindsItsTabAndTheTargetHasTheSamePanes() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))

        val resolution = TerminalLayouts.resolve(twoPanes(), flat)

        val target = resolution.target as TargetSplit
        assertEquals(4, resolution.matched)
        assertEquals(0, resolution.adopted)
        assertEquals(0, resolution.missing)
        assertEquals(0.4f, target.proportion)
        assertEquals(listOf(flat[0], flat[1]), (target.first as TargetPane).tabs)
        assertSame(flat[1], (target.first as TargetPane).selected)
        assertEquals(listOf(flat[2], flat[3]), (target.second as TargetPane).tabs)
        assertSame(flat[2], (target.second as TargetPane).selected)
    }

    @Test
    fun aTabThatHasNoPlaceGoesRightAfterTheTabBeforeItAndAFirstTabGoesToTheFirstPane() {
        val flat = listOf(tab("new"), tab("a"), tab("b"), tab("fresh"), tab("c"), tab("d"), tab("last"))

        val resolution = TerminalLayouts.resolve(twoPanes(), flat)

        val target = resolution.target as TargetSplit
        assertEquals(3, resolution.adopted)
        assertEquals(listOf("new", "a", "b", "fresh"), (target.first as TargetPane).tabs.map { it.title })
        assertEquals(listOf("c", "d", "last"), (target.second as TargetPane).tabs.map { it.title })
    }

    @Test
    fun aPlaceWithoutATabIsLeftOutAndSoIsItsSelectionAndAPaneThatHasNoTabLeft() {
        val flat = listOf(tab("a"), tab("b"))

        val resolution = TerminalLayouts.resolve(twoPanes(), flat)

        // The second pane lost both tabs, so one pane is left: that is no layout.
        assertNull(resolution.target)
        assertEquals(2, resolution.missing)
        assertEquals(2, resolution.matched)
    }

    @Test
    fun aSelectedTabThatIsGoneLeavesThePaneWithoutASelectionOfItsOwn() {
        val flat = listOf(tab("a"), tab("b"), tab("d"), tab("x"))

        val resolution = TerminalLayouts.resolve(twoPanes(), flat)

        val target = resolution.target as TargetSplit
        assertEquals(listOf("d", "x"), (target.second as TargetPane).tabs.map { it.title })
        assertNull((target.second as TargetPane).selected)
    }

    @Test
    fun tabsWithTheSameNameAreToldApartByTheirNumber() {
        val flat = listOf(tab("Local"), tab("Local"), tab("Local"))
        val saved =
            SavedSplit(
                true,
                0.5f,
                SavedPane(listOf(place("Local", 0), place("Local", 2)), null),
                SavedPane(listOf(place("Local", 1)), null),
            )

        val target = TerminalLayouts.resolve(saved, flat).target as TargetSplit

        assertEquals(listOf(flat[0], flat[2]), (target.first as TargetPane).tabs)
        assertEquals(listOf(flat[1]), (target.second as TargetPane).tabs)
    }

    @Test
    fun theTabThatHoldsTheFocusIsTheSelectedTabOfItsPaneWhateverTheLayoutSelected() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))

        val target = TerminalLayouts.resolve(twoPanes(), flat, focused = flat[3]).target as TargetSplit

        assertSame("saved selection of the first pane", flat[1], (target.first as TargetPane).selected)
        assertSame(flat[3], (target.second as TargetPane).selected)
    }

    @Test
    fun aSelectedTabThatHasNoPlaceIsAFreshTabOfTheUserAndStaysSelectedInItsPane() {
        val flat = listOf(tab("a"), tab("b"), tab("fresh"), tab("c"), tab("d"))

        val resolution = TerminalLayouts.resolve(twoPanes(), flat, selected = flat[2])

        val target = resolution.target as TargetSplit
        assertSame(flat[2], (target.first as TargetPane).selected)
        assertSame(flat[2], resolution.kept)
    }

    @Test
    fun aSelectedTabThatHasItsPlaceIsTheTabThatTheIdeSelectedAndTheStoredSelectionWins() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))

        val resolution = TerminalLayouts.resolve(twoPanes(), flat, selected = flat[0])

        assertSame(flat[1], ((resolution.target as TargetSplit).first as TargetPane).selected)
        assertNull(resolution.kept)
    }

    // ---- building

    private fun build(
        saved: SavedSplit,
        flat: List<FakeTerminal>,
        panes: FakePanes = FakePanes(*flat.toTypedArray()),
    ): Triple<LayoutApplication, FakePanes, LayoutTarget> {
        val target = checkNotNull(TerminalLayouts.resolve(saved, flat).target)
        val application = runBlocking { TerminalLayouts.apply(target, panes) }
        return Triple(application, panes, target)
    }

    @Test
    fun twoPanesAreBuiltFromOnePaneWithTheTabsInTheirOrderTheShareAndTheSelection() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))

        val (application, panes, target) = build(twoPanes(), flat)

        assertNull(application.failure)
        assertTrue(TerminalLayouts.matches(panes.read(), target))
        val read = panes.read() as PaneSplit
        assertEquals(0.4f, read.proportion)
        assertSame(flat[1], (read.first as PaneTabs).selected)
        assertSame(flat[2], (read.second as PaneTabs).selected)
        assertEquals(1, application.splits)
        assertEquals(1, application.moves)
        assertEquals(2, application.selections)
    }

    @Test
    fun onlyTheSelectedTabOfEachPaneIsStartedByTheBuildingAndATabThatIsMovedIsNot() {
        val flat = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"))

        build(twoPanes(), flat)

        // The tab c is split off and selected in the new pane, the tab b is the selected one of the first pane; d is moved and never selected.
        assertEquals(listOf("a", "b", "c"), flat.filter { it.viewComponent != null }.map { it.title })
    }

    @Test
    fun threePanesAreBuiltWithASplitInsideASplitInTheDirectionsThatWereStored() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"), tab("e"))
        val saved =
            SavedSplit(
                false,
                0.6f,
                SavedPane(listOf(place("a"), place("b")), place("a")),
                SavedSplit(true, 0.25f, SavedPane(listOf(place("c")), place("c")), SavedPane(listOf(place("d"), place("e")), place("e"))),
            )

        val (application, panes, target) = build(saved, flat)

        assertNull(application.failure)
        assertTrue(TerminalLayouts.matches(panes.read(), target))
        val read = panes.read() as PaneSplit
        assertEquals(0.6f, read.proportion)
        assertEquals(0.25f, (read.second as PaneSplit).proportion)
        assertEquals(2, application.splits)
        assertEquals(listOf("d", "e"), ((read.second as PaneSplit).second as PaneTabs).tabs.map { it.title })
    }

    @Test
    fun thePanesAreBuiltWithTheSecondSideFirstInAnOrderThatIsNotTheOrderOfTheTabs() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))
        val saved =
            SavedSplit(
                false,
                0.5f,
                SavedPane(listOf(place("a")), null),
                SavedPane(listOf(place("b"), place("c"), place("d")), place("c")),
            )

        val (application, panes, target) = build(saved, flat)

        assertNull(application.failure)
        assertTrue(TerminalLayouts.matches(panes.read(), target))
        assertEquals(listOf("b", "c", "d"), ((panes.read() as PaneSplit).second as PaneTabs).tabs.map { it.title })
    }

    @Test
    fun nothingIsClosedRenamedOrStartedByTheBuildingExceptTheTabsThatTheSplitsSelect() {
        val flat = listOf(tab("a", started = true), tab("b"), tab("c"), tab("d"), tab("e"))
        val saved =
            SavedSplit(
                false,
                0.5f,
                SavedPane(listOf(place("a"), place("b")), place("a")),
                SavedPane(listOf(place("c"), place("d"), place("e")), place("d")),
            )

        build(saved, flat)

        assertEquals(listOf("a", "b", "c", "d", "e"), flat.map { it.title })
        assertTrue(flat.all { it.renamedTo.isEmpty() })
        // Started now: the tab of the IDE, the tab that was split off, and nothing else: b, c and e were never selected.
        assertEquals(listOf("a", "d"), flat.filter { it.viewComponent != null }.map { it.title })
    }

    @Test
    fun theBuildingStopsAtTheFirstCallThatTheIdeRefusesAndSaysWhy() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))
        val panes = FakePanes(*flat.toTypedArray()).also { it.refuseSplit = true }

        val (application, _, _) = build(twoPanes(), flat, panes)

        assertEquals("split", application.failure)
        assertEquals(0, application.splits)
        assertEquals(4, (panes.read() as PaneTabs).tabs.size)
    }

    @Test
    fun theReadPanesDoNotMatchATargetOfOtherPanes() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))
        val panes = FakePanes(*flat.toTypedArray())
        val target = TerminalLayouts.resolve(twoPanes(), flat).target!!

        assertEquals(false, TerminalLayouts.matches(panes.read(), target))
    }
}
