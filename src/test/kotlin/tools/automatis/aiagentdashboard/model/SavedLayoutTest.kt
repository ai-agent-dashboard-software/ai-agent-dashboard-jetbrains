package tools.automatis.aiagentdashboard.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a layout of the Terminal tool window must be to be stored: at least two panes with tabs, bounded, with clean names and shares. */
class SavedLayoutTest {
    private fun pane(
        vararg names: String,
        selected: String? = null,
    ) = SavedPane(names.map { TabPlace(it, 0) }, selected?.let { TabPlace(it, 0) })

    @Test
    fun aPaneWithoutATabIsLeftOutAndItsSplitIsReplacedByTheOtherSide() {
        val layout = SavedSplit(false, 0.5f, SavedSplit(true, 0.5f, pane("a"), pane()), pane("b"))

        assertEquals(SavedSplit(false, 0.5f, pane("a"), pane("b")), layout.cleaned())
    }

    @Test
    fun aLayoutOfOnePaneIsNoLayout() {
        assertNull(pane("a", "b").cleaned())
        assertNull(SavedSplit(false, 0.5f, pane("a"), pane()).cleaned())
    }

    @Test
    fun aPlaceThatIsInTwoPanesStaysInTheFirstOne() {
        val layout = SavedSplit(false, 0.5f, pane("a", "b"), pane("b", "c"))

        assertEquals(SavedSplit(false, 0.5f, pane("a", "b"), pane("c")), layout.cleaned())
    }

    @Test
    fun theSelectedTabIsOneOfTheTabsOfItsPaneOrNone() {
        val layout = SavedSplit(false, 0.5f, pane("a", "b", selected = "z"), pane("c", selected = "c"))

        assertEquals(SavedSplit(false, 0.5f, pane("a", "b"), pane("c", selected = "c")), layout.cleaned())
    }

    @Test
    fun theShareIsKeptBetweenTheLimitsAndRoundedToThousandths() {
        assertEquals(0.05f, (SavedSplit(false, 0.0f, pane("a"), pane("b")).cleaned() as SavedSplit).proportion)
        assertEquals(0.95f, (SavedSplit(false, 3f, pane("a"), pane("b")).cleaned() as SavedSplit).proportion)
        assertEquals(0.333f, (SavedSplit(false, 0.33333f, pane("a"), pane("b")).cleaned() as SavedSplit).proportion)
        assertEquals(0.5f, (SavedSplit(false, Float.NaN, pane("a"), pane("b")).cleaned() as SavedSplit).proportion)
    }

    @Test
    fun aLayoutOfTooManyTabsOrTooDeepIsNoLayout() {
        val many = SavedSplit(false, 0.5f, SavedPane((0 until MAX_LAYOUT_TABS).map { TabPlace("t", it) }), pane("x"))
        var deep: SavedNode = pane("a")
        repeat(MAX_LAYOUT_DEPTH + 1) { deep = SavedSplit(false, 0.5f, deep, pane("n$it")) }

        assertNull(many.cleaned())
        assertNull(deep.cleaned())
    }

    @Test
    fun theLeastTabsAndPanesAreCountedForTheWholeTree() {
        val layout = SavedSplit(false, 0.5f, pane("a", "b"), SavedSplit(true, 0.5f, pane("c"), pane("d")))

        assertEquals(3, layout.panes().size)
        assertEquals(2, layout.depth())
    }
}
