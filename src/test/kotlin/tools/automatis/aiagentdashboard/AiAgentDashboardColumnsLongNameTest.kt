package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage

/**
 * A name that does not fit in a column is cut with an ellipsis, and the grey text after it stays; what is shown always ends
 * before the arrow of the row. The platform component paints a text up to the right edge of the row, so the row paints the
 * text itself. The tests ask the row for the text that it paints; two of them paint a row into an image in memory.
 */
internal class AiAgentDashboardColumnsLongNameTest : ColumnsTestCase() {
    private val longName = "pinecone-gallery-the-game-with-a-very-long-name"
    private val long = ProjectEntry("/work/long", longName, "/work/long", terminals = listOf(shell))

    private fun widthOf(
        row: ColumnRow,
        texts: List<String>,
    ): Int {
        val attributes = fragmentsOf(row).map { it.second }
        return texts.indices.sumOf { index ->
            row.getFontMetrics((row.font ?: UIUtil.getLabelFont()).deriveFont(attributes[index].fontStyle)).stringWidth(texts[index])
        }
    }

    /**
     * The right end of what the row paints, which must not pass the start of the arrow, or the icon of the summary of a row without one,
     * or the right padding of a row with neither.
     */
    private fun assertShownEndsBeforeTheArrow(
        what: String,
        row: ColumnRow,
    ) {
        val limit =
            when {
                row.arrow.shown -> row.arrowArea().first
                row.summaryWidth() > 0 -> row.summaryLeft() - row.iconTextGap
                else -> row.width - row.ipad.right
            }
        // A row that is narrower than its icon and its mark has no room for any text, and shows none.
        if (limit <= row.textLeft()) {
            assertEquals("$what: no room", listOf(""), row.shownText())
            return
        }
        val end = row.textLeft() + widthOf(row, row.shownText())
        assertTrue("$what: the text ends at $end, the arrow starts at $limit", end <= limit)
    }

    private fun rowsAt(
        width: Int,
        projects: List<ProjectEntry>,
    ): List<ColumnRow> {
        val columns = columnsOn(MutableStateFlow(projects))
        layOut(columns, width)
        return columns.blocks.flatMap { it.rows }
    }

    private fun checkAllRowsAt(width: Int) {
        assertShownEndsBeforeTheArrow("a visible project at $width", rowsAt(width, listOf(long)).first())

        model.setProjectCollapsed(long.id, true)
        assertShownEndsBeforeTheArrow("a collapsed project with its count at $width", rowsAt(width, listOf(long)).single())
        model.setProjectCollapsed(long.id, false)

        // In Focus Mode the project row has its icon of work in the place of the arrow and no arrow, and the listed row has its mark.
        model.setFocusMode(true)
        val working = TerminalEntry("t8", "a working agent", TerminalState.RUNNING, claude, AgentState.WORKING)
        val listed = TerminalEntry("t9", "a terminal with a very long title", TerminalState.RUNNING, claude, AgentState.IDLE)
        val focusRows = rowsAt(width, listOf(long.copy(terminals = listOf(working, listed))))
        assertShownEndsBeforeTheArrow("a project row of Focus Mode at $width", focusRows.first())
        assertShownEndsBeforeTheArrow("a terminal row of Focus Mode at $width", focusRows.last())
        model.setFocusMode(false)

        assertShownEndsBeforeTheArrow("a minimized project at $width", rowsAt(width, listOf(long.copy(minimized = true))).first())

        assertShownEndsBeforeTheArrow("the Hidden header at $width", rowsAt(width, listOf(alpha, gamma)).last())

        val terminal = TerminalEntry("t9", "a terminal with a very long title", TerminalState.RUNNING, claude)
        assertShownEndsBeforeTheArrow("a terminal row at $width", rowsAt(width, listOf(long.copy(terminals = listOf(terminal)))).last())
    }

    fun testTheTextEndsBeforeTheArrowAtTheMinimumWidthOfAColumn() = checkAllRowsAt(220)

    // One view leaves the name room for a few characters, the other less room than the ellipsis takes. What the view and the row
    // take around the text, the paddings, the icon, the gap and the arrow place, is measured once at a width at which the
    // column is as wide as the view allows, so the room is the same at any scale and for any size of the icons.
    fun testTheTextEndsBeforeTheArrowInANarrowerView() {
        val reference = 200
        val row = rowsAt(reference, listOf(long)).first()
        val aroundTheText = reference - (row.arrowArea().first - row.textLeft())
        val metrics = row.getFontMetrics(row.font ?: UIUtil.getLabelFont())
        checkAllRowsAt(aroundTheText + metrics.stringWidth("paper"))
        checkAllRowsAt(aroundTheText + metrics.stringWidth("…") - 1)
    }

    fun testTheTextEndsBeforeTheArrowAtAnotherScale() {
        val scale = JBUIScale.scale(1f)
        JBUIScale.setUserScaleFactorForTest(scale * 1.5f)
        Disposer.register(testRootDisposable) { JBUIScale.setUserScaleFactorForTest(scale) }

        checkAllRowsAt(330)
        checkAllRowsAt(130)
    }

    fun testTheNameIsCutAndTheCountStaysAfterIt() {
        model.setProjectCollapsed(long.id, true)
        val shown = rowsAt(220, listOf(long)).single().shownText()

        assertEquals(listOf(longName, " 1").size, shown.size)
        assertTrue(shown[0], shown[0].endsWith("…"))
        assertTrue(shown[0], longName.startsWith(shown[0].dropLast(1)))
        assertEquals(" 1", shown[1])
    }

    // The full word stays while the name keeps at least 8 characters, and a narrower row shows the compact word.
    fun testTheMinimizedWordIsCompactInANarrowColumnAndFullWhenItFits() {
        val minimized = long.copy(minimized = true)
        assertEquals(listOf("alpha", " minimized"), rowsAt(1000, listOf(alpha.copy(minimized = true))).first().shownText())

        // The widths are tried from a wide view down, so the first compact word is found at any scale and for any font. One
        // view is laid out again at each width: the text that a row shows depends only on its width.
        val columns = columnsOn(MutableStateFlow(listOf(minimized)))

        fun shownAt(width: Int): List<String> {
            layOut(columns, width)
            return rowOf(columns, 0, 0).shownText()
        }
        val firstCompact = (1000 downTo 1).first { shownAt(it).getOrNull(1) == " min" }
        val lastFull = shownAt(firstCompact + 1)
        assertEquals(" minimized", lastFull[1])
        assertTrue(lastFull[0], lastFull[0].length - 1 >= 8)
    }

    fun testTextThatFitsIsShownAsItIsAndTheFragmentsKeepTheFullText() {
        val row = rowsAt(220, listOf(alpha)).first()
        assertEquals(listOf("alpha"), row.shownText())

        val cut = rowsAt(220, listOf(long.copy(minimized = true))).first()
        assertEquals(listOf(longName, " minimized"), fragmentsOf(cut).map { it.first })
    }

    // The name is longer than the widest row of a column, so that it does not fit in the widest column either, also where the
    // paddings and the column grow with the scale and the font of the test does not: the width of that row is measured.
    fun testTheCutDoesNotChangeThePreferredWidthOfARow() {
        val widest = rowsAt(1000, listOf(long.copy(minimized = true))).first().width
        val longer = long.copy(name = textWiderThan("$longName-$longName", widest, "-$longName"), minimized = true)
        val wide = rowsAt(1000, listOf(longer)).first()
        val narrow = rowsAt(220, listOf(longer)).first()

        assertTrue(narrow.width < wide.width)
        assertEquals(wide.preferredSize.width, narrow.preferredSize.width)
        assertTrue(narrow.preferredSize.width > wide.width)
    }

    // The mark is painted by the row before its text, and the text of the row, cut, ends before the right padding.
    fun testAMarkedRowPaintsTheCutTextOverTheMarkAndNothingInTheRightPadding() {
        val terminal = TerminalEntry("t9", "a terminal with a very long title", TerminalState.RUNNING)
        val row = rowsAt(220, listOf(long.copy(terminals = listOf(terminal)))).last()
        row.marked = true
        val image = BufferedImage(row.width, row.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            row.paint(graphics)
        } finally {
            graphics.dispose()
        }

        val middle = row.height / 2
        val mark = image.getRGB(row.width - 1 - row.ipad.right / 2, middle)
        assertTrue("the mark is painted", mark ushr 24 != 0)
        for (x in row.width - row.ipad.right until row.width - 1) {
            for (y in middle - 3..middle + 3) assertEquals("the pixel $x,$y of the right padding", mark, image.getRGB(x, y))
        }
        val text = (row.textLeft() until row.width - row.ipad.right).flatMap { x -> (0 until row.height).map { y -> image.getRGB(x, y) } }
        assertTrue("the text is painted over the mark", text.any { it != mark })
    }

    // The font is sheared so that the top of every glyph reaches far beyond its advance, which the width of the text does not
    // include: the text that was fitted before the padding must still leave the padding free of ink.
    fun testTheTextIsClippedAtTheRightPaddingWhenGlyphsReachBeyondTheirAdvance() {
        val terminal = TerminalEntry("t9", "a terminal with a very long title", TerminalState.RUNNING)
        val row = rowsAt(220, listOf(long.copy(terminals = listOf(terminal)))).last()
        row.font = (row.font ?: UIUtil.getLabelFont()).deriveFont(AffineTransform(1.0, 0.0, -0.9, 1.0, 0.0, 0.0))
        val image = BufferedImage(row.width, row.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            row.paint(graphics)
        } finally {
            graphics.dispose()
        }

        val padding = (row.width - row.ipad.right until row.width).flatMap { x -> (0 until row.height).map { y -> image.getRGB(x, y) } }
        assertTrue("the padding is free of ink", padding.all { it ushr 24 == 0 })
        val text = (row.textLeft() until row.width - row.ipad.right).flatMap { x -> (0 until row.height).map { y -> image.getRGB(x, y) } }
        assertTrue("the text is painted", text.any { it ushr 24 != 0 })
    }
}
