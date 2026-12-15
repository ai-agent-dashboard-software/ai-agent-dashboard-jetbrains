package tools.automatis.aiagentdashboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import kotlin.math.hypot
import kotlin.math.pow

/** The tint of the card with the colours of the IDE: the nine icon colours of the palette on the panel backgrounds of the light and the dark theme. */
class PanelTintsTest {
    private val palette =
        listOf("E08855", "B08B14", "A1A359", "3B92B8", "3574F0", "C84D8F", "955AE0", "24A394", "5FAD65").map(::colour)

    private val light = colour("F7F8FA")
    private val dark = colour("2B2D30")

    // The colours of text and of the marks of the light theme: the name, the grey text, the ink of the harness marks.
    private val lightText = listOf("1F1F1F", "999999", "565A66").map(::colour)
    private val darkText = listOf("DFE1E5", "787878", "B8BCC4").map(::colour)

    @Test
    fun theTextKeepsItsContrastOnTheTintOfTheLightPanelUpToAFewPercentAndTheNameStaysClear() {
        for (project in palette) {
            val tint = PanelTints.tint(light, project)
            for (text in lightText) {
                assertTrue("${hex(text)} on ${hex(tint)}", contrast(text, tint) >= contrast(text, light) * 0.93)
            }
            assertTrue(contrast(lightText[0], tint) >= 14.0)
            assertTrue(contrast(lightText[2], tint) >= 4.5)
        }
    }

    // The two dark themes that the panel is made for, with what they really use: the panel, the name of a row, the grey text of a row, the ink of the marks, the neutral card of
    // the Queue (the editor, or the panel with 5% of white when they are the same), and the fill of a selected row.
    private class DarkTheme(
        val name: String,
        val panel: Color,
        val name_: Color,
        val grey: Color,
        val queue: Color,
        val selection: Color,
    )

    private val islandsDark =
        DarkTheme("Islands Dark", colour("191A1C"), colour("D1D3D9"), colour("73767C"), colour("252527"), colour("33353B"))
    private val classicDark = DarkTheme("Dark", colour("2B2D30"), colour("DFE1E5"), colour("6F737A"), colour("1E1F22"), colour("43454A"))
    private val ink = colour("B8BCC4")

    @Test
    fun aDarkCardIsLiftedAboveThePanelAndTheTextKeepsItsContrastOnTheCardAndOnTheSelectedRow() {
        for (theme in listOf(islandsDark, classicDark)) {
            for (project in palette) {
                val card = PanelTints.tint(theme.panel, project)
                val selection = PanelTints.selection(card, theme.selection, theme.name_)
                val lift = contrast(card, theme.panel)
                println(
                    "${theme.name} ${hex(
                        project,
                    )} card ${hex(
                        card,
                    )} selection ${hex(
                        selection,
                    )} lift $lift name ${contrast(
                        theme.name_,
                        card,
                    )} / ${contrast(theme.name_, selection)} grey ${contrast(theme.grey, card)} ink ${contrast(ink, selection)}",
                )
                assertEquals("${theme.name}: lifted", 1.25, lift, 0.03)
                assertTrue("${theme.name}: lifted at least as much as the Queue card", lift >= contrast(theme.queue, theme.panel))
                assertTrue("name on the card", contrast(theme.name_, card) >= 7.0)
                assertTrue("name on the selected row", contrast(theme.name_, selection) >= 7.0)
                assertTrue("ink on the selected row", contrast(ink, selection) >= 4.5)
                // The Queue card of Islands Dark is lifted above the panel, and the grey text on the card is not worse than 90% of that on it. The Queue card
                // of the classic dark theme is darker than the panel, so a lifted card cannot keep that: there the grey text keeps 75% of what it has on the panel.
                val reference =
                    if (theme ===
                        islandsDark
                    ) {
                        0.9 * contrast(theme.grey, theme.queue)
                    } else {
                        0.75 * contrast(theme.grey, theme.panel)
                    }
                assertTrue("grey on the card: ${contrast(theme.grey, card)} against $reference", contrast(theme.grey, card) >= reference)
                assertTrue("the selected row is clear on the card", contrast(selection, card) >= 1.12)
            }
        }
    }

    @Test
    fun theTintsCanBeToldFromThePanelAndFromEachOther() {
        for (panel in listOf(light, dark, islandsDark.panel)) {
            val tints = palette.map { PanelTints.tint(panel, it) }
            println("tints on ${hex(panel)}: ${tints.joinToString { hex(it) }}")
            val lowest = tints.indices.flatMap { i -> (i + 1 until tints.size).map { j -> deltaE(tints[i], tints[j]) } }.min()
            val fromPanel = tints.minOf { deltaE(it, panel) }
            println("on ${hex(panel)}: smallest deltaE76 between two tints $lowest, smallest from the panel $fromPanel")
            assertTrue("two tints are too close: $lowest", lowest >= 3.0)
            assertTrue("a tint is too close to the panel: $fromPanel", fromPanel >= 4.0)
        }
    }

    @Test
    fun theFillsOfALightCardHaveTheLuminanceOfTheFillOfTheThemeSoTheTextHasTheContrastItHasThere() {
        for ((panel, platform, text) in listOf(Triple(light, colour("DFE1E5"), lightText))) {
            for (project in palette) {
                val card = PanelTints.tint(panel, project)
                val selection = PanelTints.selection(card, platform, lightText[0])
                val hover = PanelTints.hover(card, selection)
                for (ink in text) {
                    assertEquals(contrast(ink, platform), contrast(ink, selection), 0.1)
                    assertTrue(
                        contrast(ink, hover) in
                            minOf(
                                contrast(ink, card),
                                contrast(ink, selection),
                            ) - 0.05..maxOf(contrast(ink, card), contrast(ink, selection)) + 0.05,
                    )
                }
                assertTrue("the selected row is clear on the card", contrast(selection, card) >= 1.14)
            }
        }
    }

    @Test
    fun theLightTintIsDarkerAndTheDarkTintIsLighterThanThePanel() {
        val project = palette[4]
        assertTrue(luminance(PanelTints.tint(light, project)) < luminance(light))
        assertTrue(luminance(PanelTints.tint(dark, project)) > luminance(dark))
    }

    @Test
    fun aGreyProjectColourGivesNoTint() {
        assertTrue(deltaE(light, PanelTints.tint(light, Color(128, 128, 128))) < 2.0)
    }

    private fun colour(hex: String) = Color(hex.toInt(16))

    private fun hex(c: Color) = "#%06X".format(c.rgb and 0xFFFFFF)

    private fun linear(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }

    private fun luminance(c: Color) = 0.2126 * linear(c.red) + 0.7152 * linear(c.green) + 0.0722 * linear(c.blue)

    private fun contrast(
        a: Color,
        b: Color,
    ): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    private fun lab(c: Color): Triple<Double, Double, Double> {
        val r = linear(c.red)
        val g = linear(c.green)
        val b = linear(c.blue)
        val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047
        val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
        val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883

        fun f(t: Double) = if (t > 216.0 / 24389) Math.cbrt(t) else (24389.0 / 27 * t + 16) / 116
        return Triple(116 * f(y) - 16, 500 * (f(x) - f(y)), 200 * (f(y) - f(z)))
    }

    private fun deltaE(
        a: Color,
        b: Color,
    ): Double {
        val (l1, a1, b1) = lab(a)
        val (l2, a2, b2) = lab(b)
        return hypot(hypot(l1 - l2, a1 - a2), b1 - b2)
    }
}
