package tools.automatis.aiagentdashboard

import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Color
import java.awt.Component
import java.awt.Font
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Rectangle
import java.awt.image.BufferedImage
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.math.abs

/**
 * The mark of the harness at the right edge of a terminal row in the columns: its place, the room that it takes from the text,
 * and what the row shows in its place. The tests ask the rows for their geometry and for the texts that they paint; a few
 * paint a row into an image in memory.
 */
internal class AiAgentDashboardColumnsHarnessMarkTest : ColumnsTestCase() {
    private val rework = TerminalEntry("t1", "rework login flow", TerminalState.RUNNING, claude)
    private val review = TerminalEntry("t2", "review schema migration", TerminalState.RUNNING, claude)
    private val local = TerminalEntry("t3", "Local (4)", TerminalState.RUNNING)

    // The middle of the mark of a terminal row, which is the middle of its box.
    private fun ColumnRow.markCentre(): Int = markLeft() + HarnessMarks.width(markScale) / 2

    private val harbor = ProjectEntry("/work/harbor-core", "harbor-core", "/work/harbor-core", terminals = listOf(rework, review, local))

    private fun columnsAt(
        width: Int,
        vararg projects: ProjectEntry,
    ): AiAgentDashboardColumns {
        val columns = columnsOn(MutableStateFlow(projects.toList()))
        layOut(columns, width)
        return columns
    }

    // The scale of the IDE that the test starts with, which is not 1 when the tests run with another UI scale: the scales that the tests
    // use are factors of it.
    private var baseScale = 1f

    override fun setUp() {
        super.setUp()
        baseScale = JBUIScale.scale(1f)
    }

    override fun tearDown() {
        try {
            JBUIScale.setUserScaleFactorForTest(baseScale)
        } finally {
            super.tearDown()
        }
    }

    private fun scaled(factor: Float) = JBUIScale.setUserScaleFactorForTest(baseScale * factor)

    private fun widthOf(
        row: ColumnRow,
        text: String,
        metrics: (Font) -> FontMetrics = row::getFontMetrics,
    ): Int = metrics(row.font ?: UIUtil.getLabelFont()).stringWidth(text)

    private fun paint(row: ColumnRow): BufferedImage {
        val image = BufferedImage(row.width, row.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            row.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return image
    }

    // The centre of the arrow icon of a header row as it is painted: the place of the arrow starts at its first x, the icon stands in
    // the middle of the place.
    private fun arrowCentre(header: ColumnRow): Double {
        val icon = UIUtil.getTreeExpandedIcon()
        val x = header.arrowArea().first + (arrowPlaceWidth() - icon.iconWidth) / 2
        return x + icon.iconWidth / 2.0
    }

    fun testATerminalRowWithAHarnessHasItsNameAsTheOnlyTextAndTheRowOfAProjectHasNoMark() {
        val columns = columnsAt(JBUI.scale(1000), harbor)
        val rows = columns.blocks.single().rows

        assertEquals("harbor-core", textOf(rows[0]))
        assertEquals(listOf("rework login flow", "review schema migration", "Local (4)"), rows.drop(1).map { textOf(it) })
        assertNull("the project row", rows[0].markIcon())
        assertSame(HarnessMarks.icon(claude), rows[1].markIcon())
        assertNull("a terminal without a harness", rows[3].markIcon())
        assertEquals(listOf("rework login flow"), rows[1].shownText())
    }

    // An arrow that is as wide as the arrow of the IDE: the icon of its theme is an SVG that is 16 by 16 pixels in the new UI
    // (`/expui/general/chevronRight.svg`) and 9 by 11 in the classic one, loaded as a scalable icon, so its width follows the UI scale.
    // The icons of a test do not: the Swing look of the tests has `OceanTheme$COIcon` that is 18 pixels at every UI scale, and the icons
    // of AllIcons are `DummyIconImpl` of 16 pixels. With a fixed arrow the box of the mark leaves its row by one pixel at a scale of 4.5
    // (markLeft 1259 + mark 74 = 1333 against the row of 1332), which the IDE does not do.
    private class ScalingArrow : Icon {
        override fun getIconWidth(): Int = JBUIScale.scale(16)

        override fun getIconHeight(): Int = JBUIScale.scale(16)

        // The test asks for places and never paints the arrow.
        override fun paintIcon(
            c: Component?,
            g: Graphics,
            x: Int,
            y: Int,
        ) = Unit
    }

    // The test gives the tree the arrows that scale, for the scales that it sets, which are factors of the scale that it starts with.
    fun testTheMarksOfAColumnStandInTheLineOfTheArrowAtEveryWidthAndScale() {
        // The overrides that the keys had, none included, so that the keys fall back to the current look again.
        val collapsed = UIManager.put("Tree.collapsedIcon", ScalingArrow())
        val expanded = UIManager.put("Tree.expandedIcon", ScalingArrow())
        try {
            for (factor in listOf(1f, 1.5f, 2f)) {
                scaled(factor)
                for (width in listOf(330, 220, 130)) {
                    val block = columnsAt(JBUI.scale(width), harbor).blocks.single()
                    val header = block.header
                    val what = "scale $factor, width $width"
                    for (row in block.rows.drop(1)) {
                        assertEquals(what, row.markCentre(), block.rows[1].markCentre())
                        // The arrow icon and the mark have each their own width, so their centres can differ by a pixel of rounding.
                        assertTrue(
                            "$what: ${row.markCentre()} against ${arrowCentre(header)}",
                            abs(row.markCentre() - arrowCentre(header)) <= 1.0,
                        )
                        assertTrue(what, row.markLeft() >= 0 && row.markLeft() + HarnessMarks.width() <= row.width)
                    }
                }
                JBUIScale.setUserScaleFactorForTest(baseScale)
            }
        } finally {
            UIManager.put("Tree.collapsedIcon", collapsed)
            UIManager.put("Tree.expandedIcon", expanded)
        }
    }

    fun testTheMarksOfEveryColumnStandUnderTheArrowOfTheirOwnBlock() {
        val other =
            harbor.copy(
                id = "/work/other",
                name = "other",
                location = "/work/other",
                terminals = listOf(review.copy(id = "t9")),
            )
        val columns = columnsAt(JBUI.scale(1000), harbor, other)

        assertEquals(2, columns.blocks.size)
        for (block in columns.blocks) {
            val shift = block.x
            for (row in block.rows.drop(1)) {
                assertTrue(abs(shift + row.markCentre() - (shift + arrowCentre(block.header))) <= 1.0)
            }
        }
        assertTrue(columns.blocks[1].x > columns.blocks[0].x)
    }

    // The painted mark and the painted arrow stand in the same line.
    fun testThePaintedMarkAndThePaintedArrowHaveTheSameMiddle() {
        val block = columnsAt(JBUI.scale(220), harbor).blocks.single()

        fun inkMiddle(
            row: ColumnRow,
            from: Int,
        ): Double {
            val image = paint(row)
            val columns = (from until row.width).filter { x -> (0 until row.height).any { y -> image.getRGB(x, y) ushr 24 != 0 } }
            return (columns.min() + columns.max()) / 2.0
        }
        val from = block.rows[1].markLeft() - 2

        assertTrue(abs(inkMiddle(block.rows[1], from) - inkMiddle(block.header, from)) <= 1.5)
    }

    fun testARowWithoutAHarnessPaintsNothingInTheMarkPlaceAndAHarnessRowPaintsItsMark() {
        val block = columnsAt(JBUI.scale(220), harbor).blocks.single()

        fun inkInMarkPlace(row: ColumnRow): Int {
            val image = paint(row)
            return (row.markLeft() until row.markLeft() + HarnessMarks.width()).sumOf { x ->
                (0 until row.height).count { y -> image.getRGB(x, y) ushr 24 != 0 }
            }
        }

        assertTrue(inkInMarkPlace(block.rows[1]) > 20)
        assertEquals(0, inkInMarkPlace(block.rows[3]))
    }

    // A terminal without a harness stops at the same edge as its neighbours: the room of the mark belongs to the row, not to the mark.
    fun testARowWithoutAHarnessKeepsTheRoomOfTheMarkAndItsNameEndsAtTheSameEdge() {
        val block = columnsAt(JBUI.scale(220), harbor).blocks.single()

        assertEquals(block.rows[1].ipad.right, block.rows[3].ipad.right)
        assertEquals(block.rows[1].markLeft(), block.rows[3].markLeft())
    }

    // The names of the example fit whole at the widest width of a column, whichever font the display has: the fonts of a real display
    // are wider than those of a headless one, and the minimum width of a column cuts the longer name there.
    fun testTheExampleNamesFitWholeAtTheMaximumWidthOfAColumn() {
        val rows = columnsAt(JBUI.scale(320), harbor).blocks.single().rows

        for (row in rows.drop(1)) {
            val name = (row.item as TerminalEntry).title
            assertEquals(listOf(name), row.shownText())
            assertTrue("$name ends before the mark", row.textLeft() + widthOf(row, name) < row.markLeft())
        }
    }

    // A wider font stands for a longer name: the text that does not fit is cut, and what is shown ends before the mark.
    fun testANameThatDoesNotFitIsCutEarlierThanTheMarkWithAnyFont() {
        val row = columnsAt(JBUI.scale(220), harbor).blocks.single().rows[2]
        val title = (row.item as TerminalEntry).title

        // The font of a test does not grow with the UI scale as the column does, so the font that fills the room of the name is measured:
        // the fonts are wider than it by a tenth, by a half, twice and three times.
        val fills = (row.width - row.ipad.right - row.textLeft()).toFloat() / widthOf(row, title)
        for (factor in listOf(1.1f, 1.5f, 2f, 3f).map { it * fills }) {
            val metrics = { font: Font -> row.getFontMetrics(font.deriveFont(font.size2D * factor)) }
            val shown = row.shownText(metricsOf = metrics).single()

            assertTrue("$factor: $shown", shown.endsWith("…"))
            assertTrue(shown, title.startsWith(shown.dropLast(1)))
            assertTrue(
                "$factor: ends at ${row.textLeft() + widthOf(row, shown, metrics)}, the mark starts at ${row.markLeft()}",
                row.textLeft() + widthOf(row, shown, metrics) < row.markLeft(),
            )
        }
    }

    fun testTheTextOfAVeryLongNameEndsBeforeTheMarkAtEveryWidthAndScale() {
        val long =
            harbor.copy(
                terminals =
                    listOf(
                        TerminalEntry(
                            "t5",
                            "pinecone-gallery-the-game-with-a-very-long-name-".repeat(6),
                            TerminalState.RUNNING,
                            claude,
                        ),
                    ),
            )
        for (factor in listOf(1f, 1.5f)) {
            scaled(factor)
            for (width in listOf(330, 220, 150)) {
                val row = columnsAt(JBUI.scale(width), long).blocks.single().rows[1]
                val shown = row.shownText().single()

                assertTrue("$factor, $width: $shown", shown.endsWith("…"))
                assertTrue("$factor, $width", row.textLeft() + widthOf(row, shown) < row.markLeft())
            }
            JBUIScale.setUserScaleFactorForTest(baseScale)
        }
    }

    // A vertical scrollbar takes room from the view, and so from the column: the room of the mark is still kept.
    fun testTheTextEndsBeforeTheMarkInAViewWithAScrollBar() {
        val columns = columnsInScrollPaneOn(MutableStateFlow(listOf(harbor)))
        val pane = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, columns) as JScrollPane
        pane.setSize(240, 80)
        pane.doLayout()
        layOut(columns, 240 - (pane.verticalScrollBar?.preferredSize?.width ?: 0))
        val row = columns.blocks.single().rows[2]
        val shown = row.shownText(metricsOf = { font -> row.getFontMetrics(font.deriveFont(font.size2D * 2)) }).single()

        assertTrue(row.textLeft() + widthOf(row, shown) { row.getFontMetrics(it.deriveFont(it.size2D * 2)) } < row.markLeft())
    }

    fun testTheStateIconAtTheLeftAndTheCollapsedSummaryAreUnchanged() {
        val working = rework.copy(agentState = AgentState.WORKING)
        val project = harbor.copy(terminals = listOf(working, review, local))
        val block = columnsAt(JBUI.scale(220), project).blocks.single()

        assertEquals(AgentState.WORKING, (block.rows[1].icon as ColumnRow.AgentIcon).state)
        assertEquals(block.header.textStart(), block.rows[1].ipad.left)

        model.setProjectCollapsed(project.id, true)
        val collapsed = columnsAt(JBUI.scale(220), project).blocks.single()

        assertEquals(1, collapsed.rows.size)
        assertEquals(AgentState.WORKING, collapsed.header.summary)
        assertNull(collapsed.header.markIcon())
    }

    // Focus Mode has no arrow on the project row, and the marks stay where the arrow would be, so that nothing jumps when the mode is
    // switched: the header keeps no room for the arrow.
    fun testInFocusModeAListedTerminalHasItsMarkAtTheSameXAsWithoutTheModeAndTheHeaderKeepsNoRoomForTheArrow() {
        val normal = columnsAt(JBUI.scale(220), harbor).blocks.single()
        // The views follow the model, so what is compared with the mode is read before the mode is on.
        val roomWithTheArrow = normal.header.ipad.right
        model.setFocusMode(true)
        val focus = columnsAt(JBUI.scale(220), harbor).blocks.single()

        assertEquals(listOf("harbor-core", "rework login flow", "review schema migration"), focus.rows.map { textOf(it) })
        assertEquals(normal.rows.subList(1, 3).map { it.markLeft() }, focus.rows.drop(1).map { it.markLeft() })
        assertEquals(normal.rows.subList(1, 3).map { it.markCentre() }, focus.rows.drop(1).map { it.markCentre() })
        assertTrue(focus.rows.drop(1).all { it.markIcon() === HarnessMarks.icon(claude) })
        assertEquals(Arrow.NONE, focus.header.arrow)
        assertEquals("no room for the arrow", arrowPlaceWidth(), roomWithTheArrow - focus.header.ipad.right)
        assertFalse("a click at the right edge toggles nothing", focus.header.arrowContains(focus.header.width - focus.header.ipad.right))
        assertEquals(normal.rows[1].shownText(), focus.rows[1].shownText())
    }

    // The summary icon of a collapsed project row stands before the place of the arrow, and in Focus Mode, where the row has no arrow,
    // it stands in the place of the arrow, in the line of the marks of the rows below it.
    fun testTheSummaryIconOfAProjectRowStandsBeforeTheArrowAndInFocusModeInTheLineOfTheMarks() {
        val working = TerminalEntry("t7", "busy", TerminalState.RUNNING, claude, AgentState.WORKING)
        val project = harbor.copy(terminals = listOf(working, rework, review))
        model.setProjectCollapsed(project.id, true)
        val collapsed = columnsAt(JBUI.scale(220), project).blocks.single().header
        // The views follow the model, so the collapsed row is read before the model changes.
        assertEquals(AgentState.WORKING, collapsed.summary)
        val icon = collapsed.summaryLeft() until collapsed.summaryLeft() + collapsed.summaryWidth()
        assertTrue("the icon ends before the place of the arrow", icon.last < collapsed.arrowArea().first)
        assertTrue(arrowCentre(collapsed).toInt() !in icon)
        val collapsedArrowCentre = arrowCentre(collapsed)
        model.setProjectCollapsed(project.id, false)
        model.setFocusMode(true)
        val focus = columnsAt(JBUI.scale(220), project).blocks.single()

        assertEquals(AgentState.WORKING, focus.header.summary)
        val focusIcon = focus.header.summaryLeft() until focus.header.summaryLeft() + focus.header.summaryWidth()
        assertTrue("the icon is on the line of the marks", focus.rows[1].markCentre() in focusIcon)
        val focusCentre = focus.header.summaryLeft() + focus.header.summaryWidth() / 2
        assertTrue("the icon stands where the arrow stands without the mode", abs(collapsedArrowCentre - focusCentre) <= 1.0)
    }

    fun testTheToolTipOfARowGivesTheFullNameOfTheHarnessAndKeepsTheStateWord() {
        val exited = TerminalEntry("t4", "old", TerminalState.EXITED, claude)
        val notStarted = TerminalEntry("t5", "build", TerminalState.NOT_STARTED)
        val rows = columnsAt(JBUI.scale(300), harbor.copy(terminals = listOf(rework, exited, notStarted, local))).blocks.single().rows

        assertEquals(listOf(null, "Claude Code", "Claude Code · Exited", "Not started", null), rows.map { it.toolTip })
        assertEquals("Claude Code", rows[1].accessibleContext.accessibleDescription)
        assertNull(rows[4].accessibleContext.accessibleDescription)
    }

    fun testAHarnessThatAppearsOrChangesShowsItsMarkAtOnce() {
        val codex = Harness("codex", "Codex")
        val flow = MutableStateFlow(listOf(harbor))
        val columns = columnsOn(flow)
        val row = rowOf(columns, 0, 3)
        assertNull(row.markIcon())

        flow.value = listOf(harbor.copy(terminals = listOf(rework, review, local.copy(harness = codex))))
        settle()

        assertSame(row, rowOf(columns, 0, 3))
        assertSame(HarnessMarks.icon(codex), row.markIcon())
        assertEquals("Codex", row.toolTip)
        assertEquals("Codex", row.accessibleContext.accessibleDescription)
    }

    // The same icon object is painted for every paint and every row of a harness, and the row creates none of its own.
    fun testEveryPaintOfARowUsesTheOneIconOfTheHarness() {
        val block = columnsAt(JBUI.scale(220), harbor).blocks.single()
        val icon = HarnessMarks.icon(claude)

        repeat(3) {
            paint(block.rows[1])
            paint(block.rows[2])
            assertSame(icon, block.rows[1].markIcon())
            assertSame(icon, block.rows[2].markIcon())
        }
    }

    // The ink of the mark in the pixels of an image of a row: the pixels of the box of the mark that are not the background.
    private fun inkIn(
        image: BufferedImage,
        from: Int,
        to: Int,
    ): List<Pair<Int, Int>> =
        (maxOf(from, 0) until minOf(to, image.width)).flatMap { x ->
            (0 until image.height).filter { y -> image.getRGB(x, y) ushr 24 != 0 }.map { y -> x to y }
        }

    // The screen of the view has another scale than the default screen: the row reserves, centres and paints the mark of that scale, so
    // the painted mark is in the box that was measured, under the arrow, and the name ends before it.
    fun testARowIsMeasuredAndPaintedWithTheScaleOfItsScreen() =
        withScales(user = 1f, system = 1f) {
            assertEquals("the default screen of the tests", 1f, JBUIScale.sysScale())
            val columns = columnsAt(260, harbor)
            columns.screenScale = 2f
            layOut(columns, 260)
            val block = columns.blocks.single()
            val row = block.rows[1]
            val box = HarnessMarks.width(2f)

            assertTrue("the marks of the two screens differ in width", box != HarnessMarks.width(1f))
            assertEquals(2f, row.markScale)
            assertTrue("the box is wholly in the row", row.markLeft() >= 0 && row.markLeft() + box <= row.width)
            assertTrue(
                "under the arrow: ${row.markCentre()} against ${arrowCentre(block.header)}",
                abs(row.markCentre() - arrowCentre(block.header)) <= 1.0,
            )
            val ink = inkIn(paint(row), row.markLeft() - 2, row.width)
            assertTrue("the mark is painted", ink.isNotEmpty())
            assertTrue(
                "the ink ${ink.minOf { it.first }}..${ink.maxOf { it.first }} is in the box",
                ink.all { (x, _) ->
                    x in
                        row.markLeft() until row.markLeft() + box
                },
            )
            val end = row.textLeft() + widthOf(row, row.shownText().single())
            assertTrue("the name ends at $end before the mark at ${row.markLeft()}", end < row.markLeft())
        }

    // A change of the scale of the screen measures the rows again, and a row that is made later is measured with the scale of the view.
    fun testAChangeOfTheScaleOfTheScreenMeasuresTheRowsAgainAndNewRowsGetIt() =
        withScales(user = 1f, system = 1f) {
            val flow = MutableStateFlow(listOf(harbor))
            val columns = columnsOn(flow)
            layOut(columns, 260)
            val row = columns.blocks.single().rows[1]
            val reservedAtOne = row.ipad.right

            columns.screenScale = 2f
            assertEquals(2f, row.markScale)
            assertEquals(
                "the room follows the width of the mark",
                reservedAtOne + HarnessMarks.width(2f) / 2 - HarnessMarks.width(1f) / 2,
                row.ipad.right,
            )

            flow.value = listOf(harbor.copy(terminals = harbor.terminals + TerminalEntry("t9", "later", TerminalState.RUNNING, claude)))
            settle()
            assertEquals(
                2f,
                columns.blocks
                    .single()
                    .rows
                    .last()
                    .markScale,
            )

            columns.screenScale = 1f
            assertEquals(reservedAtOne, row.ipad.right)
        }

    // The mark is painted only where it stands wholly to the right of the icon at the left and the gap after it. The row is compared with
    // the same row without a harness, which has the same icon, the same layout and the same text, so that what differs is the mark and
    // nothing else, whatever else a neighbour paints: at every width down to one pixel the two rows are the same where the mark does not
    // fit, and where it fits they differ, and only in the box of the mark.
    fun testTheMarkIsNotPaintedOverTheIconOfANarrowRowAtAnyWidth() {
        val bare = harbor.copy(terminals = listOf(rework.copy(harness = null), review, local))
        for (width in JBUI.scale(260) downTo 1) {
            val marked = columnsAt(width, harbor).blocks.single().rows[1]
            val reference = columnsAt(width, bare).blocks.single().rows[1]
            val fits = marked.markLeft() >= marked.textStart()
            val box = marked.markLeft() until marked.markLeft() + HarnessMarks.width(marked.markScale)
            val withMark = paint(marked)
            val without = paint(reference)

            assertEquals("at $width the rows have the same size", without.width, withMark.width)
            val differing =
                (0 until withMark.width).flatMap { x ->
                    (0 until withMark.height).filter { y -> withMark.getRGB(x, y) != without.getRGB(x, y) }.map { y -> x to y }
                }
            assertEquals(
                "at $width the mark differs from none when it fits: ${marked.markLeft()} against ${marked.textStart()}",
                fits,
                differing.isNotEmpty(),
            )
            assertTrue("at $width the rows differ only in the box of the mark", differing.all { (x, _) -> x in box })
        }
    }

    // On the background of the row, hovered or marked, the letters are the grey of the ink in the themes of the tests.
    fun testTheLettersAreTheGreyOfTheInkOnAPlainAHoveredAndAMarkedRow() {
        val row = columnsAt(JBUI.scale(260), harbor).blocks.single().rows[1]
        val ink = (0xFF shl 24) or (HarnessMarks.INK.rgb and 0xFFFFFF)
        val box = row.markLeft() until row.markLeft() + HarnessMarks.width(row.markScale)

        for (state in listOf("plain", "hovered", "marked")) {
            row.hovered = state == "hovered"
            row.marked = state == "marked"
            val image = paint(row)

            assertTrue(
                "$state: the dots are in the grey of the ink",
                box.any { x -> (0 until image.height).any { y -> image.getRGB(x, y) == ink } },
            )
        }
    }

    // A theme can give a hover that is translucent. The fill is painted over the background of the view, so the letters are read on the
    // colour that is on the screen. The fill is chosen for the palette that is current, in the light and in the dark one, so that the
    // letters of the composed background and those of the fill taken as opaque are in different colours; the row must have the first.
    fun testATranslucentHoverIsComposedOverTheBackgroundOfTheViewBeforeTheLettersAreReadInBothPalettes() {
        inBothPalettes { dark ->
            val row = columnsAt(JBUI.scale(260), harbor).blocks.single().rows[1]
            row.foreground = Color(if (dark) 0xDFE1E5 else 0x1F1F1F)
            val base = HarnessMarks.paintedBackground(row)
            val hover = highlightThatChangesTheInk(row.foreground, base)
            val expected = HarnessMarks.inkOn({ row.foreground }, hover, base)
            val raw = HarnessMarks.inkOn({ row.foreground }, Color(hover.red, hover.green, hover.blue), base)
            assertEquals(
                "the preferred grey of the palette",
                if (dark) HarnessMarks.INK_DARK else HarnessMarks.INK_LIGHT,
                HarnessMarks.INK.rgb and 0xFFFFFF,
            )
            assertTrue(
                "the palette is dark when it should be",
                (HarnessMarks.contrast(base, 0) < HarnessMarks.contrast(base, 0xFFFFFF)) == dark,
            )

            withUiColor("Tree.hoverInactiveBackground", hover) {
                row.hovered = true
                val image = paint(row)
                val box = row.markLeft() until row.markLeft() + HarnessMarks.width(row.markScale)
                val painted = box.flatMap { x -> (0 until image.height).map { y -> image.getRGB(x, y) } }.toSet()

                assertTrue(
                    "dark=$dark: the letters are in the colour that was chosen",
                    ((0xFF shl 24) or (expected.rgb and 0xFFFFFF)) in painted,
                )
                assertFalse(
                    "dark=$dark: and not in the colour that the raw fill would have given",
                    ((0xFF shl 24) or (raw.rgb and 0xFFFFFF)) in painted,
                )
            }
        }
    }

    // A row that paints no mark reads no colour for its ink: the background of the view reaches the code only through the choice of the
    // ink, so a header, a terminal without a harness and a row that is too narrow for its mark do not read it, and a row with a mark does.
    fun testARowThatPaintsNoMarkReadsNoColourForItsInk() {
        val base = RecordingColor(0xFFFFFFFF.toInt())
        withUiColor("Tree.background", base) {
            val wide = columnsAt(JBUI.scale(260), harbor).blocks.single()
            val narrow = columnsAt(JBUI.scale(60), harbor).blocks.single().rows[1]
            assertTrue("the narrow row cannot hold its mark", narrow.markLeft() < narrow.textStart())
            wide.rows[3].hovered = true
            val before = base.reads

            for (row in listOf(wide.header, wide.rows[3], narrow)) paint(row)
            assertEquals("a header, a terminal without a harness and a narrow row read nothing", before, base.reads)

            paint(wide.rows[1])
            assertTrue("a row that paints its mark reads the background", base.reads > before)
        }
    }

    private fun hasPixel(
        row: ColumnRow,
        colour: Color,
    ): Boolean {
        val image = paint(row)
        val box = row.markLeft() until row.markLeft() + HarnessMarks.width(row.markScale)

        return box.any { x -> (0 until image.height).any { y -> image.getRGB(x, y) == ((0xFF shl 24) or (colour.rgb and 0xFFFFFF)) } }
    }

    // The background of the view can be translucent, as a theme can give it: it is painted over the parent that is behind it, so the
    // letters are read on that colour, and not on the colour of the view taken as opaque. The view has an opaque parent of the palette.
    fun testATranslucentBackgroundOfTheViewIsComposedOverItsParentBeforeTheLettersAreReadInBothPalettes() {
        inBothPalettes { dark ->
            val parent =
                JPanel().also {
                    it.isOpaque = true
                    it.background = Color(if (dark) 0x2B2D30 else 0xFFFFFF)
                }
            val columns = columnsOn(MutableStateFlow(listOf(harbor)))
            parent.add(columns)
            columns.background = if (dark) Color(255, 255, 255, 102) else Color(0, 0, 0, 102)
            layOut(columns, 260)
            val row = columns.blocks.single().rows[1]
            row.foreground = Color(if (dark) 0xDFE1E5 else 0x1F1F1F)
            val painted = HarnessMarks.paintedBackground(row)
            val expected = HarnessMarks.inkOn({ row.foreground }, null, painted)
            val raw = HarnessMarks.inkOn({ row.foreground }, null, columns.background.rgb and 0xFFFFFF)

            assertEquals(
                "dark=$dark: the colour behind the row",
                HarnessMarks.composite(columns.background.rgb, parent.background.rgb),
                painted,
            )
            assertNotSame("dark=$dark: the parent changes the choice", raw, expected)
            assertTrue("dark=$dark: the letters are in the colour that was chosen", hasPixel(row, expected))
            assertFalse("dark=$dark: and not in the colour that the view taken as opaque would have given", hasPixel(row, raw))
        }
    }

    // Swing repaints one row from the first opaque component at or above it, without the parent of that component: the pixels that are
    // there already stay below what that component paints. This paints the way it does, into the image of the whole hierarchy.
    private fun repaintLikeSwing(
        root: JComponent,
        row: ColumnRow,
        image: BufferedImage,
    ) {
        var painting: JComponent = row
        while (!painting.isOpaque) painting = painting.parent as JComponent
        val area = SwingUtilities.convertRectangle(row, Rectangle(0, 0, row.width, row.height), root)
        val origin = SwingUtilities.convertPoint(painting, 0, 0, root)
        val graphics = image.createGraphics()
        try {
            graphics.clipRect(area.x, area.y, area.width, area.height)
            graphics.translate(origin.x, origin.y)
            painting.paint(graphics)
        } finally {
            graphics.dispose()
        }
    }

    // The background of the view can be translucent, and the view is opaque, so a repaint of one row paints it again over the pixels of
    // the last paint. The view paints the colour that the letters are read against, in one opaque colour, so the row has the same pixels
    // after the repaint, and its letters have the colour that the rule gives for those pixels, in both palettes.
    fun testARepaintOfOneRowOverATranslucentBackgroundOfTheViewKeepsItsPixelsAndItsLettersInBothPalettes() {
        inBothPalettes { dark ->
            val parent =
                JPanel(null).also {
                    it.isOpaque = true
                    it.background = Color(if (dark) 0x2B2D30 else 0xFFFFFF)
                }
            val columns = columnsOn(MutableStateFlow(listOf(harbor)))
            parent.add(columns)
            columns.background = if (dark) Color(255, 255, 255, 102) else Color(0, 0, 0, 102)
            layOut(columns, 260)
            parent.size = columns.size
            val row = columns.blocks.single().rows[1]
            row.foreground = Color(if (dark) 0xDFE1E5 else 0x1F1F1F)
            val area = SwingUtilities.convertRectangle(row, Rectangle(0, 0, row.width, row.height), parent)
            val image = BufferedImage(parent.width, parent.height, BufferedImage.TYPE_INT_RGB)
            image.createGraphics().also {
                parent.paint(it)
                it.dispose()
            }

            fun pixels() =
                (area.y until area.y + area.height).flatMap { y -> (area.x until area.x + area.width).map { x -> image.getRGB(x, y) } }
            val first = pixels()
            val background = HarnessMarks.paintedBackground(row)

            repaintLikeSwing(parent, row, image)

            assertEquals(
                "dark=$dark: the colour behind the row",
                HarnessMarks.composite(columns.background.rgb, parent.background.rgb),
                background,
            )
            assertEquals(
                "dark=$dark: the row has the colour that the letters were read against",
                background,
                image.getRGB(area.x + 1, area.y + 1) and 0xFFFFFF,
            )
            assertEquals("dark=$dark: the pixels of the row after the repaint are those of the first paint", first, pixels())
            val ink = HarnessMarks.inkOn({ row.foreground }, null, background)
            assertNotSame("dark=$dark: the grey is not enough on this background", HarnessMarks.INK, ink)
            val box = row.markLeft() until row.markLeft() + HarnessMarks.width(row.markScale)
            val painted = box.flatMap { x -> (area.y until area.y + area.height).map { y -> image.getRGB(area.x + x, y) } }.toSet()
            assertTrue(
                "dark=$dark: the letters are in the colour that the rule gives",
                ((0xFF shl 24) or (ink.rgb and 0xFFFFFF)) in painted,
            )
            assertTrue(
                "dark=$dark: with the contrast of the rule on the pixels that are on the screen",
                HarnessMarks.contrast(ink.rgb, background) > HarnessMarks.contrast(HarnessMarks.INK.rgb, background),
            )
        }
    }

    // A view that is not in a window can have no background and no foreground, as Swing allows: it is painted into an image without an
    // exception, and as the platform paints a component without a background, with the colour that the graphics has.
    fun testAnOpaqueViewWithoutABackgroundOrAForegroundIsPaintedWithTheColourOfTheGraphics() {
        // The parent is dark enough for the grey of the mark not to be enough, so that the colour of the name, which is none, is asked for.
        val parent =
            JPanel().also {
                it.isOpaque = true
                it.background = Color(0x999999)
                it.foreground = null
            }
        val columns = columnsOn(MutableStateFlow(listOf(harbor)))
        parent.add(columns)
        columns.background = null
        columns.foreground = null
        layOut(columns, 260)
        val rows = columns.blocks.single().rows
        columns.blocks.single().foreground = null
        rows.forEach { it.foreground = null }
        assertNull("the name has no colour", rows[1].foreground)
        assertEquals("the grey is not enough", 0x999999, HarnessMarks.paintedBackground(rows[1]))

        fun paintedWith(graphicsColour: Color): Int {
            val image = BufferedImage(columns.width, columns.height, BufferedImage.TYPE_INT_RGB)
            val graphics = image.createGraphics()
            try {
                graphics.color = graphicsColour
                columns.paint(graphics)
            } finally {
                graphics.dispose()
            }
            return image.getRGB(1, 1) and 0xFFFFFF
        }

        assertTrue("the view is opaque", columns.isOpaque)
        assertEquals("in a parent the view has the colour of the parent", 0x999999, paintedWith(Color(0x336699)))
        parent.remove(columns)
        assertEquals("without a parent the colour of the graphics fills the view", 0x336699, paintedWith(Color(0x336699)))
    }

    // A translucent background over a parent that is an unknown base, an opaque component that has no background of its own, is painted
    // as the colour that the letters are read against: the translucent colour taken as opaque, which is what the walk gives where nothing
    // is known. The paint does not throw, and a repaint of one row gives the same pixels.
    fun testATranslucentBackgroundOfTheViewOverAnUnknownBaseIsPaintedAsItsOpaqueColour() {
        val parent =
            object : JPanel(null) {
                override fun getBackground(): Color? = null
            }.also { it.isOpaque = true }
        val columns = columnsOn(MutableStateFlow(listOf(harbor)))
        parent.add(columns)
        columns.background = Color(0x66, 0x33, 0x99, 102)
        layOut(columns, 260)
        parent.size = columns.size
        val row = columns.blocks.single().rows[1]
        val area = SwingUtilities.convertRectangle(row, Rectangle(0, 0, row.width, row.height), parent)
        val image = BufferedImage(parent.width, parent.height, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().also {
            parent.paint(it)
            it.dispose()
        }

        fun pixels() =
            (area.y until area.y + area.height).flatMap { y -> (area.x until area.x + area.width).map { x -> image.getRGB(x, y) } }
        val first = pixels()

        repaintLikeSwing(parent, row, image)

        assertEquals("the colour that the letters are read against", 0x663399, HarnessMarks.paintedBackground(row))
        assertEquals("the view is painted with it", 0x663399, image.getRGB(area.x + 1, area.y + 1) and 0xFFFFFF)
        assertEquals("a repaint of the row gives the same pixels", first, pixels())
    }

    // The name of a terminal that is not running is painted in grey, and the letters are read against that colour and not against the
    // foreground of the row: with a hover that is translucent the two lead to different inks, in both palettes.
    fun testTheLettersAreReadAgainstTheGreyOfTheNameOfATerminalThatIsNotRunningInBothPalettes() {
        inBothPalettes { dark ->
            val hover = if (dark) Color(255, 255, 255, 128) else Color(0, 0, 0, 77)
            val exited = TerminalEntry("t8", "old", TerminalState.EXITED, claude)
            withUiColor("Tree.hoverInactiveBackground", hover) {
                val row = columnsAt(JBUI.scale(260), harbor.copy(terminals = listOf(exited))).blocks.single().rows[1]
                row.hovered = true
                row.foreground = Color(if (dark) 0xDFE1E5 else 0x1F1F1F)
                val painted = HarnessMarks.paintedBackground(row)
                val grey = SimpleTextAttributes.GRAYED_ATTRIBUTES.fgColor
                val expected = HarnessMarks.inkOn({ grey }, hover, painted)
                val wrong = HarnessMarks.inkOn({ row.foreground }, hover, painted)

                assertNotSame("dark=$dark: the grey of the name changes the choice", wrong, expected)
                assertTrue("dark=$dark: the letters are in the colour that was chosen", hasPixel(row, expected))
                assertFalse("dark=$dark: and not in the colour that the foreground of the row would have given", hasPixel(row, wrong))
            }
        }
    }
}
