package tools.automatis.aiagentdashboard

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.JBColor
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.swing.JPanel
import kotlin.math.pow

/**
 * The mark of a harness: the letters, the dots of their grids, the grey, the contrast against the backgrounds that a row can have,
 * and the painting of the icon. The tests paint into an image in memory and look at its pixels; they never need a screen.
 */
internal class HarnessMarksTest : BasePlatformTestCase() {
    // The letters of the table of the design; the harnesses of the catalogue must be exactly these.
    private val expectedLetters =
        mapOf(
            "claude-code" to "CC",
            "codex" to "CX",
            "gemini-cli" to "GM",
            "grok" to "GK",
            "kimi-code" to "KM",
            "antigravity-cli" to "AG",
            "amp" to "AM",
        )

    private val catalogue = harnessCatalogue.map { it.harness }
    private var systemScale = 1f
    private var userScale = 1f

    // The marks are sized for the scale of the screen and the scale of the IDE; the tests that paint images paint them at scales of 1,
    // whatever screen the tests run on and whatever UI scale they run with.
    override fun setUp() {
        super.setUp()
        systemScale = JBUIScale.sysScale()
        userScale = JBUIScale.scale(1f)
        JBUIScale.setSystemScaleFactor(1f)
        JBUIScale.setUserScaleFactorForTest(1f)
    }

    override fun tearDown() {
        try {
            JBUIScale.setSystemScaleFactor(systemScale)
            JBUIScale.setUserScaleFactorForTest(userScale)
        } finally {
            super.tearDown()
        }
    }

    // WCAG 2.x: the relative luminance of an sRGB colour and the contrast ratio of two colours.
    private fun luminance(rgb: Int): Double {
        fun channel(shift: Int): Double {
            val value = (rgb shr shift and 0xFF) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    private fun contrast(
        first: Int,
        second: Int,
    ): Double {
        val a = luminance(first)
        val b = luminance(second)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    // The backgrounds that a row of a terminal can have in the default themes of the IDE: the tool window, the hover and the
    // grey of a row that is marked as the focused terminal.
    private val lightBackgrounds =
        mapOf(
            "row" to 0xF7F8FA,
            "hover" to 0xE3E5EA,
            "focus" to 0xDFE1E5,
            "focus, darker theme variant" to 0xD5D7DD,
        )
    private val darkBackgrounds = mapOf("row" to 0x2B2D30, "hover" to 0x393B40, "focus" to 0x43454A, "focus, blue variant" to 0x2E436E)

    fun testTheCatalogueAndTheTableOfLettersHaveTheSameHarnesses() {
        assertEquals(expectedLetters.keys, catalogue.map { it.id }.toSet())
        for (harness in catalogue) assertEquals(harness.id, expectedLetters.getValue(harness.id), HarnessMarks.icon(harness).letters)
    }

    fun testNoTwoHarnessesShareTheirLettersAndEveryMarkHasTwoCapitals() {
        val letters = catalogue.map { HarnessMarks.icon(it).letters }

        assertEquals(letters.toString(), letters.size, letters.toSet().size)
        assertTrue(letters.all { it.length == 2 && it.all { c -> c.isUpperCase() } })
    }

    // The letters of the mark are drawn with the grids of the approved mock; the test holds them as written there, rows
    // from the top, `#` being a dot, and does not take them from the code.
    private val grids =
        mapOf(
            'C' to listOf(".###.", "#...#", "#....", "#....", "#....", "#...#", ".###."),
            'G' to listOf(".###.", "#...#", "#....", "#.###", "#...#", "#...#", ".###."),
            'X' to listOf("#...#", "#...#", ".#.#.", "..#..", ".#.#.", "#...#", "#...#"),
            'M' to listOf("#...#", "##.##", "#.#.#", "#.#.#", "#...#", "#...#", "#...#"),
            'K' to listOf("#...#", "#..#.", "#.#..", "##...", "#.#..", "#..#.", "#...#"),
            'A' to listOf(".###.", "#...#", "#...#", "#####", "#...#", "#...#", "#...#"),
        )

    // The lit cells of a mark: the column in the 11 columns of the mark, and the row.
    private fun cellsOf(letters: String): Set<Pair<Int, Int>> =
        letters
            .flatMapIndexed { index, letter ->
                grids.getValue(letter).flatMapIndexed { row, line ->
                    line.indices.filter { line[it] == '#' }.map { column -> (index * 6 + column) to row }
                }
            }.toSet()

    fun testTheGridsOfTheCodeAreTheGridsOfTheMockAndTheTableUsesOnlyTheirLetters() {
        for ((letter, rows) in grids) {
            for (row in 0 until 7) {
                for (column in 0 until 5) {
                    assertEquals(
                        "$letter $column,$row",
                        rows[row][column] == '#',
                        HarnessMarks.lit(letter, column, row),
                    )
                }
            }
        }
        assertEquals(grids.keys, expectedLetters.values.flatMap { it.toList() }.toSet())
    }

    // The letters must tell the harnesses apart at a glance, so any two different letters differ in many cells; C and G are the
    // closest pair with 4 cells, and two marks differ in at least 4 cells too.
    fun testTheLettersAndTheMarksDifferInAtLeastFourCells() {
        val letters = grids.keys.toList()
        for (a in letters.indices) {
            for (b in a + 1 until letters.size) {
                val differing = cellsOf(letters[a].toString()).symmetricDifference(cellsOf(letters[b].toString())).size
                assertTrue("${letters[a]} and ${letters[b]}: $differing", differing >= 4)
            }
        }
        val marks = catalogue.map { HarnessMarks.icon(it).letters }
        for (a in marks.indices) {
            for (b in a + 1 until marks.size) {
                val differing = cellsOf(marks[a]).symmetricDifference(cellsOf(marks[b])).size
                assertTrue("${marks[a]} and ${marks[b]}: $differing", differing >= 4)
            }
        }
    }

    private fun <T> Set<T>.symmetricDifference(other: Set<T>): Set<T> = (this - other) + (other - this)

    // A harness that the table does not know shows `??`, and its icon is one object like the others.
    fun testAHarnessThatIsNotInTheTableShowsTwoQuestionMarks() {
        val unknown = Harness("zed-code", "Zed Code")

        assertEquals("??", HarnessMarks.icon(unknown).letters)
        assertSame(HarnessMarks.icon(unknown), HarnessMarks.icon(Harness("another", "Another")))
        assertNotSame(HarnessMarks.icon(unknown), HarnessMarks.icon(catalogue.first()))
        assertTrue(HarnessMarks.lit('?', 2, 0))
    }

    // The grey pair is pinned: the lightest light grey and the dimmest dark grey that give 4.5 to 1 on the hover and on the mark of
    // the focused terminal.
    fun testTheGreyPairIsPinnedAndEveryBackgroundGivesTheMinimumContrast() {
        assertEquals(0x565A66, HarnessMarks.INK_LIGHT)
        assertEquals(0xB8BCC4, HarnessMarks.INK_DARK)
        assertEquals(4.5f, HarnessMarks.MINIMUM_CONTRAST)

        val ratios =
            lightBackgrounds.map { (name, background) -> "light $name" to contrast(HarnessMarks.INK_LIGHT, background) } +
                darkBackgrounds.map { (name, background) -> "dark $name" to contrast(HarnessMarks.INK_DARK, background) }
        for ((name, ratio) in ratios) assertTrue("$name: $ratio", ratio >= MINIMUM_CONTRAST)
    }

    // The same minimum against the colours that the platform gives in the theme that the test runs in.
    fun testTheGreyGivesTheMinimumContrastOnTheBackgroundsOfTheCurrentTheme() {
        val ink = HarnessMarks.INK.rgb and 0xFFFFFF
        val backgrounds =
            mapOf(
                "tree" to
                    com.intellij.util.ui.UIUtil
                        .getTreeBackground(),
                "hover" to
                    JBUI.CurrentTheme.Tree.Hover
                        .background(false),
                "focus" to
                    JBUI.CurrentTheme.Tree.Selection
                        .background(false),
            )

        for ((name, background) in backgrounds) {
            val ratio = contrast(ink, background.rgb and 0xFFFFFF)
            assertTrue("$name: $ratio", ratio >= MINIMUM_CONTRAST)
        }
    }

    private val device = 2f

    // The mark at a scale of 2: every dot is 2 by 2 device pixels, the pitch is 3, the second letter follows after one empty column,
    // and the box is 32 by 20 device pixels. These are the approved dimensions; the test compares every pixel.
    private fun paintAtTwo(harness: Harness): BufferedImage {
        val image = BufferedImage(48, 36, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            g.scale(device.toDouble(), device.toDouble())
            HarnessMarks.icon(harness).paintWith(g, 4, 4, device)
        } finally {
            g.dispose()
        }
        return image
    }

    fun testTheDotsOfEveryMarkAtAScaleOfTwoAreExactlyTheGridsOfTheMock() {
        val ink = (0xFF shl 24) or HarnessMarks.INK.rgb.and(0xFFFFFF)
        for (harness in catalogue) {
            val image = paintAtTwo(harness)
            val expected = mutableSetOf<Pair<Int, Int>>()
            for ((column, row) in cellsOf(HarnessMarks.icon(harness).letters)) {
                for (dx in 0 until 2) for (dy in 0 until 2) expected.add((8 + column * 3 + dx) to (8 + row * 3 + dy))
            }
            val painted = mutableSetOf<Pair<Int, Int>>()
            for (x in 0 until image.width) {
                for (y in 0 until image.height) {
                    val pixel = image.getRGB(x, y)
                    if (pixel ushr 24 == 0) continue
                    painted.add(x to y)
                    assertEquals("${harness.id} $x,$y is the ink, not blurred", ink, pixel)
                }
            }

            assertEquals(harness.id, expected, painted)
        }
    }

    // Dots that touch are no dots: between two lit cells there is a device pixel that is not painted.
    fun testTheDotsOfAMarkNeverTouchAtAScaleOfTwo() {
        for (harness in catalogue) {
            val image = paintAtTwo(harness)
            for (x in 0 until image.width - 2) {
                for (y in 0 until image.height) {
                    // Every third column from the origin of the mark is the gap after a dot.
                    if ((x - 8) % 3 == 2 && x >= 8) assertEquals("${harness.id} $x,$y", 0, image.getRGB(x, y) ushr 24)
                }
            }
        }
    }

    fun testTheGridIsWholeDevicePixelsWithTheDotsApartAtEveryScaleAndPinnedAtTheMainOnes() {
        val scales = listOf(1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f)
        try {
            for (scale in scales) {
                JBUIScale.setUserScaleFactorForTest(1f)
                val grid = HarnessMarks.grid(scale)

                assertTrue("pitch $scale", grid.pitch > grid.dot && grid.dot >= 1)
                // The design is 16 by 10 pixels; the grid follows it within a third, because it has to be whole pixels.
                assertTrue("$scale: ${grid.deviceWidth}", grid.deviceWidth in (16 * scale * 0.8).toInt()..(16 * scale * 1.35).toInt() + 1)
                assertTrue("$scale: ${grid.deviceHeight}", grid.deviceHeight in (10 * scale * 0.8).toInt()..(10 * scale * 1.35).toInt() + 1)
                assertEquals("the grid of a scale is made once", grid, HarnessMarks.grid(scale))
            }
            val one = HarnessMarks.grid(1f)
            val two = HarnessMarks.grid(2f)
            val three = HarnessMarks.grid(3f)

            assertEquals(1 to 2, one.dot to one.pitch)
            assertEquals(21 to 13, one.width to one.height)
            assertEquals(2 to 3, two.dot to two.pitch)
            assertEquals("the design, 16 by 10 pixels", 16 to 10, two.width to two.height)
            assertEquals(32 to 20, two.deviceWidth to two.deviceHeight)
            assertEquals(3 to 5, three.dot to three.pitch)
        } finally {
            JBUIScale.setUserScaleFactorForTest(1f)
        }
    }

    // The box of a mark is the grid of the scale of the IDE and of the screen, whole user pixels, and the same for every mark.
    fun testTheBoxOfTheMarksIsTheGridAtEveryScaleOfTheIdeAndOfTheScreen() {
        try {
            for (factor in listOf(1f, 1.5f, 2f)) {
                JBUIScale.setUserScaleFactorForTest(factor)
                for (screen in listOf(1f, 2f)) {
                    val grid = HarnessMarks.grid(screen)

                    assertEquals("width at $factor on $screen", grid.width, HarnessMarks.width(screen))
                    assertEquals("height at $factor on $screen", grid.height, HarnessMarks.height(screen))
                }
                assertEquals(HarnessMarks.grid(JBUIScale.sysScale()).width, HarnessMarks.width())
            }
        } finally {
            JBUIScale.setUserScaleFactorForTest(1f)
        }
    }

    fun testTheMarkIsOneObjectForAHarnessWhateverTheNumberOfRenders() {
        for (harness in catalogue) {
            val icon = HarnessMarks.icon(harness)

            repeat(3) { assertSame(icon, HarnessMarks.icon(harness)) }
            assertSame(icon, HarnessMarks.icon(harness))
        }
        assertEquals(catalogue.size, catalogue.map { HarnessMarks.icon(it) }.toSet().size)
    }

    fun testEveryMarkIsPaintedDifferentlyBecauseTheLettersAreDifferent() {
        val pictures = catalogue.map { paintedPixels(paintAtTwo(it)) }

        for (i in pictures.indices) {
            for (j in i + 1 until pictures.size) assertTrue("${catalogue[i].id} and ${catalogue[j].id}", pictures[i] != pictures[j])
        }
    }

    // The paint puts everything back: the colour, the smoothing and the position of the graphics, and it stays in its box.
    fun testThePaintLeavesTheGraphicsAsItWasAndStaysInsideItsBoxAtEveryScale() {
        for (scale in listOf(1f, 1.5f, 2f, 3f)) {
            for (harness in catalogue) {
                val grid = HarnessMarks.grid(scale)
                val image = BufferedImage(grid.deviceWidth + 20, grid.deviceHeight + 20, BufferedImage.TYPE_INT_ARGB)
                val g = image.createGraphics()
                val color = Color(1, 2, 3)
                g.color = color
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g.scale(scale.toDouble(), scale.toDouble())
                val transform = g.transform
                HarnessMarks.icon(harness).paintWith(g, 5, 5, scale)
                HarnessMarks.icon(harness).paintWith(g, 5, 5, scale)

                assertSame(color, g.color)
                assertEquals(RenderingHints.VALUE_ANTIALIAS_ON, g.getRenderingHint(RenderingHints.KEY_ANTIALIASING))
                assertEquals(transform, g.transform)
                g.dispose()
                val from = (5 * scale).toInt() - 1
                val outside =
                    (0 until image.width)
                        .flatMap { x -> (0 until image.height).map { y -> x to y } }
                        .filter { (x, y) -> x < from || y < from || x > from + 1 + grid.deviceWidth || y > from + 1 + grid.deviceHeight }
                assertTrue("${harness.id} at $scale", outside.all { (x, y) -> image.getRGB(x, y) ushr 24 == 0 })
            }
        }
    }

    // The mark painted with the scale of a screen puts its dots in the grey of the ink, in the box of that scale.
    fun testThePaintOfTheMarkPutsDotsInTheGreyOfTheInk() {
        val mark = HarnessMarks.icon(catalogue.first())
        val image = BufferedImage(HarnessMarks.width(1f) + 4, HarnessMarks.height(1f) + 4, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            mark.paintWith(g, 2, 2, 1f)
        } finally {
            g.dispose()
        }
        val ink = (0xFF shl 24) or HarnessMarks.INK.rgb.and(0xFFFFFF)
        val pixels = paintedPixels(image).filter { it ushr 24 != 0 }

        assertTrue(pixels.isNotEmpty())
        assertTrue(pixels.all { it == ink })
    }

    // Two screens with different scales are asked for in turn, as the rows of two windows are painted: neither makes the other build its
    // grid or its dots again, and the number of the scales that are kept is bounded.
    fun testTwoScalesUsedInTurnDoNotBuildTheirGridsAndDotsAgainAndTheNumberOfKeptScalesIsBounded() {
        val icon = HarnessMarks.icon(catalogue.first())
        val one = HarnessMarks.grid(1f)
        val two = HarnessMarks.grid(2f)
        val dotsAtOne = one.dots(icon)
        val dotsAtTwo = two.dots(icon)

        repeat(3) {
            assertSame(one, HarnessMarks.grid(1f))
            assertSame(two, HarnessMarks.grid(2f))
            assertSame(dotsAtOne, HarnessMarks.grid(1f).dots(icon))
            assertSame(dotsAtTwo, HarnessMarks.grid(2f).dots(icon))
        }
        // The kept scales are the last ones: more of them than are kept make the oldest be made again, and never more is kept.
        val others = (1..HarnessMarks.KEPT_SCALES).map { HarnessMarks.grid(3f + it) }
        assertNotSame(one, HarnessMarks.grid(1f))
        assertSame(others.last(), HarnessMarks.grid(3f + HarnessMarks.KEPT_SCALES))
        // The dots belong to the grid: a grid that was dropped took its dots with it, and the new grid of the same scale has dots of its own.
        assertNotSame(dotsAtOne, HarnessMarks.grid(1f).dots(icon))
    }

    // WCAG 2.x, written again in double precision: the contrast of the code is the same to a hundredth.
    fun testTheContrastOfTheCodeIsTheContrastOfTheStandard() {
        for ((first, second) in listOf(
            0x565A66 to 0xFFFFFF,
            0xB8BCC4 to 0x2B2D30,
            0x000000 to 0xFFFFFF,
            0x666666 to 0x666666,
            0xB8BCC4 to 0x666666,
        )) {
            assertEquals("$first on $second", contrast(first, second), HarnessMarks.contrast(first, second).toDouble(), 0.01)
        }
    }

    // The preferred grey is used on every background of the themes that come with the IDE, in the light and in the dark one: as the
    // background of the view, and as the highlight of the hover and of the mark over the background of the view.
    fun testTheInkIsTheGreyOfTheThemeOnEveryBackgroundOfTheBundledThemes() {
        val bright = JBColor.isBright()
        try {
            for ((isDark, backgrounds, foreground) in listOf(
                Triple(false, lightBackgrounds.values, Color(0x1F1F1F)),
                Triple(true, darkBackgrounds.values, Color(0xDFE1E5)),
            )) {
                JBColor.setDark(isDark)
                val view = if (isDark) 0x2B2D30 else 0xFFFFFF
                for (background in backgrounds) {
                    val what = "${Integer.toHexString(background)} in a ${if (isDark) "dark" else "light"} theme"

                    var reads = 0
                    val name = {
                        reads++
                        foreground
                    }
                    assertSame("$what as the background", HarnessMarks.INK, HarnessMarks.inkOn(name, null, background))
                    assertSame("$what as a highlight", HarnessMarks.INK, HarnessMarks.inkOn(name, Color(background), view))
                    assertEquals("$what: the grey is enough, so the name is not looked up", 0, reads)
                }
            }
        } finally {
            JBColor.setDark(!bright)
        }
    }

    // One case of the specification of the ink: the colours as they are painted, as alpha, red, green and blue, the colour that
    // is on the screen under the letters, the colours of the candidates as they are painted on it, and the colour that is chosen.
    private class InkCase(
        val what: String,
        val foreground: Int,
        val highlight: Int?,
        val base: Int,
        val preferred: Int,
        val background: Int,
        val preferredPainted: Int,
        val foregroundPainted: Int,
        val chosen: Int,
    )

    // The specification of the rule, which does not depend on a theme: each row gives the four inputs, and what the function must find.
    // The grey that the table uses is #565A66 on light backgrounds and #B8BCC4 on dark ones, the name #1F1F1F and #DFE1E5.
    private val inkCases =
        listOf(
            InkCase(
                "light theme, no highlight",
                0xFF1F1F1F.toInt(),
                null,
                0xFFFFFFFF.toInt(),
                0xFF565A66.toInt(),
                0xFFFFFF,
                0x565A66,
                0x1F1F1F,
                0xFF565A66.toInt(),
            ),
            InkCase(
                "dark theme, no highlight",
                0xFFDFE1E5.toInt(),
                null,
                0xFF2B2D30.toInt(),
                0xFFB8BCC4.toInt(),
                0x2B2D30,
                0xB8BCC4,
                0xDFE1E5,
                0xFFB8BCC4.toInt(),
            ),
            InkCase(
                "opaque highlight",
                0xFF1F1F1F.toInt(),
                0xFFE3E5EA.toInt(),
                0xFFFFFFFF.toInt(),
                0xFF565A66.toInt(),
                0xE3E5EA,
                0x565A66,
                0x1F1F1F,
                0xFF565A66.toInt(),
            ),
            // The round 2 example: black at 30% over white is #B2B2B2, on which the grey has 3.25 to 1 and the name 7.77 to 1.
            InkCase(
                "black 30% over white",
                0xFF1F1F1F.toInt(),
                0x4D000000,
                0xFFFFFFFF.toInt(),
                0xFF565A66.toInt(),
                0xB2B2B2,
                0x565A66,
                0x1F1F1F,
                0xFF1F1F1F.toInt(),
            ),
            // The round 3 example: the name at 20% over #B2B2B2 is painted as #959595, on which it has 1.41 to 1, less than the grey has.
            InkCase(
                "name 20% over #B2B2B2",
                0x331F1F1F,
                0x4D000000,
                0xFFFFFFFF.toInt(),
                0xFF565A66.toInt(),
                0xB2B2B2,
                0x565A66,
                0x959595,
                0xFF565A66.toInt(),
            ),
            // A grey that a theme gives with an alpha is painted over the background too: #565A66 at 50% over white is #AAACB2, 2.27 to 1.
            InkCase(
                "grey 50% over white",
                0xFF1F1F1F.toInt(),
                null,
                0xFFFFFFFF.toInt(),
                0x80565A66.toInt(),
                0xFFFFFF,
                0xAAACB2,
                0x1F1F1F,
                0xFF1F1F1F.toInt(),
            ),
            // Both candidates translucent: #D5D6D9 at 1.45 to 1 and #C7C7C7 at 1.69 to 1, so the name, which is better, is chosen.
            InkCase(
                "grey and name 25% over white",
                0x401F1F1F,
                null,
                0xFFFFFFFF.toInt(),
                0x40565A66,
                0xFFFFFF,
                0xD5D6D9,
                0xC7C7C7,
                0x401F1F1F,
            ),
            // Equal contrast: the preferred grey wins. Both are #909090 on #808080.
            InkCase(
                "a tie",
                0xFF909090.toInt(),
                null,
                0xFF808080.toInt(),
                0xFF909090.toInt(),
                0x808080,
                0x909090,
                0x909090,
                0xFF909090.toInt(),
            ),
            // Dark theme: black at 30% leaves the grey at 8.65 to 1, so it is kept; white at 50% is #959698, where the name is better.
            InkCase(
                "dark theme, black 30%",
                0xFFDFE1E5.toInt(),
                0x4D000000,
                0xFF2B2D30.toInt(),
                0xFFB8BCC4.toInt(),
                0x1E1F22,
                0xB8BCC4,
                0xDFE1E5,
                0xFFB8BCC4.toInt(),
            ),
            InkCase(
                "dark theme, white 50%",
                0xFFDFE1E5.toInt(),
                0x80FFFFFF.toInt(),
                0xFF2B2D30.toInt(),
                0xFFB8BCC4.toInt(),
                0x959698,
                0xB8BCC4,
                0xDFE1E5,
                0xFFDFE1E5.toInt(),
            ),
            // The background that is on the screen: black at 40% over a white parent is #999999, where the grey is at 2.4 to 1 and the
            // name at 5.8 to 1, so the name is chosen (the bot's example of round 4; the composition is tested in the paint tests).
            InkCase(
                "light theme, painted background #999999",
                0xFF1F1F1F.toInt(),
                null,
                0xFF999999.toInt(),
                0xFF565A66.toInt(),
                0x999999,
                0x565A66,
                0x1F1F1F,
                0xFF1F1F1F.toInt(),
            ),
            // The name that is painted grey, as a name that is not running is, leads to another ink than the foreground of the row: on
            // #CCCCCC the grey is at 4.29 to 1, the name #1F1F1F at 10.3 to 1 and the grey name #8C8C8C at 2.1 to 1.
            InkCase(
                "a name of the foreground on #CCCCCC",
                0xFF1F1F1F.toInt(),
                null,
                0xFFCCCCCC.toInt(),
                0xFF565A66.toInt(),
                0xCCCCCC,
                0x565A66,
                0x1F1F1F,
                0xFF1F1F1F.toInt(),
            ),
            InkCase(
                "a name painted grey on #CCCCCC",
                0xFF8C8C8C.toInt(),
                null,
                0xFFCCCCCC.toInt(),
                0xFF565A66.toInt(),
                0xCCCCCC,
                0x565A66,
                0x8C8C8C,
                0xFF565A66.toInt(),
            ),
        )

    fun testTheRuleOfTheInkIsTheTableOfTheSpecification() {
        for (case in inkCases) {
            val foreground = Color(case.foreground, true)
            val preferred = Color(case.preferred, true)
            val highlight = case.highlight?.let { Color(it, true) }
            val background = if (highlight == null) case.base and 0xFFFFFF else HarnessMarks.composite(case.highlight!!, case.base)

            assertEquals("${case.what}: the colour under the letters", case.background, background)
            assertEquals("${case.what}: the grey as painted", case.preferredPainted, HarnessMarks.composite(case.preferred, background))
            assertEquals("${case.what}: the name as painted", case.foregroundPainted, HarnessMarks.composite(case.foreground, background))
            var reads = 0
            val chosen =
                HarnessMarks.inkOn(
                    {
                        reads++
                        foreground
                    },
                    highlight,
                    case.base,
                    preferred,
                )

            // The name is looked up once when the grey is not enough, and not at all when it is.
            val enough = HarnessMarks.contrast(case.preferredPainted, case.background) >= HarnessMarks.MINIMUM_CONTRAST
            assertEquals("${case.what}: the name is looked up only when the grey is not enough, and once", if (enough) 0 else 1, reads)
            assertEquals("${case.what}: the choice", case.chosen, chosen.rgb)
            assertSame(
                "${case.what}: it is the colour that was given",
                if (case.chosen ==
                    case.preferred
                ) {
                    preferred
                } else {
                    foreground
                },
                chosen,
            )
        }
    }

    // A row that has no colour for its name, as a component that is not in a window and has no foreground gives none, keeps the grey, also
    // where the grey is not enough, and asks for the colour once.
    fun testARowWithoutAColourForItsNameKeepsTheGrey() {
        var reads = 0
        val chosen =
            HarnessMarks.inkOn(
                {
                    reads++
                    null
                },
                null,
                0x999999,
            )

        assertSame("the grey has 2.4 to 1 on #999999, and there is no name to choose", HarnessMarks.INK, chosen)
        assertEquals(1, reads)
    }

    // The mix of a translucent colour over an opaque one follows the alpha, to the rounded value of each channel.
    fun testTheCompositeIsTheMixOfTheAlpha() {
        assertEquals("opaque", 0xE3E5EA, HarnessMarks.composite(0xFFE3E5EA.toInt(), 0xFFFFFF))
        assertEquals("fully transparent", 0xFFFFFF, HarnessMarks.composite(0x00112233, 0xFFFFFF))
        assertEquals("half red over blue", 0x80007F, HarnessMarks.composite(0x80FF0000.toInt(), 0x0000FF))
        assertEquals("the alpha of the background is ignored", 0x80007F, HarnessMarks.composite(0x80FF0000.toInt(), 0x1F0000FF))
    }

    // A panel with a background as a theme can give it, as alpha, red, green and blue, that paints it or not, in a parent.
    private fun panelOf(
        argb: Int,
        opaque: Boolean,
        parent: JPanel? = null,
    ): JPanel =
        JPanel().also {
            it.background = Color(argb, true)
            it.isOpaque = opaque
            parent?.add(it)
        }

    // The colour behind a row: the background of the first component up that paints one, and where it is translucent, composed over the
    // one behind that, which is found the same way. This is the specification of it, which does not depend on a theme.
    fun testThePaintedBackgroundIsTheFirstOpaqueColourBehindTheRow() {
        // The round 4 example: black at 40% over a white parent is #999999, where the colour itself taken as opaque would be black.
        val white = panelOf(0xFFFFFFFF.toInt(), true)
        assertEquals("black 40% over white", 0x999999, HarnessMarks.paintedBackground(panelOf(0x66000000, true, white)))

        // A component that does not paint its background is skipped, whatever its colour is.
        val skipping = panelOf(0xFFFFFFFF.toInt(), true)
        val middle = panelOf(0xFF123456.toInt(), false, skipping)
        assertEquals(
            "skipping a component that paints nothing",
            0x999999,
            HarnessMarks.paintedBackground(panelOf(0x66000000, true, middle)),
        )
        assertEquals("a component that paints nothing asks for its ancestor", 0xFFFFFF, HarnessMarks.paintedBackground(middle))

        // Two translucent colours: black at 50% over white is #7F7F7F, white at 50% over that is #BFBFBF.
        val root = panelOf(0xFFFFFFFF.toInt(), true)
        val half = panelOf(0x80000000.toInt(), true, root)
        assertEquals("two translucent colours", 0xBFBFBF, HarnessMarks.paintedBackground(panelOf(0x80FFFFFF.toInt(), true, half)))

        assertEquals("an opaque colour is itself", 0x123456, HarnessMarks.paintedBackground(panelOf(0xFF123456.toInt(), true, white)))
        // Nothing behind, as in a test or in an image that is painted off the screen: the translucent colour is taken as opaque.
        assertEquals("a translucent colour with nothing behind", 0x336699, HarnessMarks.paintedBackground(panelOf(0x66336699, true)))
        assertEquals(
            "a translucent colour over parents that paint nothing",
            0x336699,
            HarnessMarks.paintedBackground(panelOf(0x66336699, true, panelOf(0xFF000000.toInt(), false))),
        )
    }

    // A background that Swing gives as null is no colour: a Swing component takes the colour of its parent, so it has none only when no
    // ancestor has one. A component that is not opaque paints nothing and is passed over; an opaque one paints something that the code
    // cannot know (its UI fills with the colour that the graphics holds), so it is an unknown base, where the walk ends.
    fun testThePaintedBackgroundEndsAtAnOpaqueComponentWithoutABackgroundAndPassesOverOneThatIsNotOpaque() {
        val black = panelOf(0xFF000000.toInt(), true)
        val grey = panelOf(0xFF123456.toInt(), true)

        fun withoutBackground(
            parent: JPanel?,
            opaque: Boolean,
        ): JPanel =
            object : JPanel() {
                override fun getBackground(): Color? = null
            }.also {
                it.isOpaque = opaque
                parent?.add(it)
            }

        // The case of the review: a panel that answers null and has a white foreground paints white, not what its ancestor has. The
        // code does not claim a colour for it, so a translucent colour below it is not composed over black.
        val white = withoutBackground(black, true).also { it.foreground = Color.WHITE }
        assertEquals(
            "a translucent colour over an unknown base is taken as it is",
            0x336699,
            HarnessMarks.paintedBackground(panelOf(0x66336699, true, white)),
        )
        assertEquals("an unknown base has the colour of no component", 0xFFFFFF, HarnessMarks.paintedBackground(white))
        assertEquals(
            "nothing above an unknown base",
            0x336699,
            HarnessMarks.paintedBackground(panelOf(0x66336699, true, withoutBackground(null, true))),
        )

        assertEquals(
            "a component that is not opaque and answers null asks for its ancestor",
            0x123456,
            HarnessMarks.paintedBackground(withoutBackground(grey, false)),
        )
        assertEquals(
            "and a translucent colour below it is composed over that ancestor",
            HarnessMarks.composite(0x66336699, 0x123456),
            HarnessMarks.paintedBackground(panelOf(0x66336699, true, withoutBackground(grey, false))),
        )

        // Swing's own meaning of null: the colour of the parent.
        val parent = panelOf(0xFF123456.toInt(), true)
        val inheriting =
            JPanel().also {
                it.isOpaque = true
                it.background = null
                parent.add(it)
            }
        assertEquals("a component that inherits its colour from its parent", 0x123456, HarnessMarks.paintedBackground(inheriting))
        val detached =
            JPanel().also {
                it.isOpaque = true
                it.background = null
            }
        assertEquals("a component that inherits from nothing", 0xFFFFFF, HarnessMarks.paintedBackground(detached))
    }

    // The walk is bounded: a chain longer than the limit takes the translucent colour at the limit as if it were opaque, and composes the
    // colours below it over that.
    fun testThePaintedBackgroundWalkStopsAtTheLimit() {
        val translucent = 0x40FFFFFF
        var parent = panelOf(0xFF000000.toInt(), true)
        repeat(HarnessMarks.MAX_ANCESTORS + 3) { parent = panelOf(translucent, true, parent) }

        // The component at the limit counts as opaque, white, and the colours that are above it do not count.
        var expected = 0xFFFFFF
        repeat(HarnessMarks.MAX_ANCESTORS) { expected = HarnessMarks.composite(translucent, expected) }
        assertEquals(expected, HarnessMarks.paintedBackground(parent))
        assertTrue("more than the limit of translucent colours over black would not be white", expected == 0xFFFFFF)
    }

    private fun paintedPixels(image: BufferedImage): List<Int> =
        (0 until image.height).flatMap { y -> (0 until image.width).map { x -> image.getRGB(x, y) } }

    private companion object {
        const val MINIMUM_CONTRAST = 4.5
    }
}
