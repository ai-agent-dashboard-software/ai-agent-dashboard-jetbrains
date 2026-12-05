package tools.automatis.aiagentdashboard

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.AnimatedIcon
import org.jetbrains.plugins.terminal.TerminalIcons
import tools.automatis.aiagentdashboard.model.AgentState

/** The icons of the states of a harness: their files, how the row icon of a state is picked and sized, and what is animated. */
class AiAgentDashboardIconsTest : BasePlatformTestCase() {
    private val names =
        listOf("idle", "your-turn-attention", "external-wait", "unread", "failed") +
            (1..AiAgentDashboardIcons.WORKING_FRAMES).map { "works-$it" }

    private fun resourceOf(
        name: String,
        variant: String,
    ): String = "${AiAgentDashboardIcons.STATE_ICON_DIRECTORY}$name$variant.svg"

    fun testEveryStateIconHasAFileInBothVariants() {
        // IconLoader returns a placeholder for a missing file, so the test looks for the resources themselves.
        for (name in names) {
            for (variant in listOf("", "_dark")) {
                val path = resourceOf(name, variant)
                assertNotNull("class-path resource $path is missing", AiAgentDashboardIcons::class.java.getResource(path))
            }
        }
    }

    fun testTheIconFilesAreSixteenBySixteenAndHaveNoRasterOrExternalReferences() {
        for (name in names) {
            for (variant in listOf("", "_dark")) {
                val path = resourceOf(name, variant)
                val text = AiAgentDashboardIcons::class.java.getResourceAsStream(path)!!.use { it.readBytes().toString(Charsets.UTF_8) }

                assertTrue("$path is not 16 by 16", text.contains("width=\"16\" height=\"16\" viewBox=\"0 0 16 16\""))
                assertFalse("$path embeds a raster", text.contains("<image"))
                assertFalse("$path has an external reference", text.contains("href"))
                assertFalse("$path has a data URI", text.contains("data:"))
            }
        }
    }

    fun testTheIconsOfTheHarnessesAndOfTheAlternativeIdleGlyphAreGone() {
        assertNull(AiAgentDashboardIcons::class.java.getResource("/icons/harness/claude-code.svg"))
        assertNull(AiAgentDashboardIcons::class.java.getResource(resourceOf("idle-alt", "")))
    }

    // An SVG that is not loaded yet reports a size of one pixel in a headless JVM, so the test reads the files.
    fun testTheFocusModeIconHasBothVariantsSixteenBySixteenInTheNeutralColours() {
        val files =
            mapOf(
                AiAgentDashboardIcons.FOCUS_MODE_ICON_PATH to "#6C707E",
                AiAgentDashboardIcons.FOCUS_MODE_ICON_PATH.replace(".svg", "_dark.svg") to "#CED0D6",
            )

        for ((path, color) in files) {
            val stream = AiAgentDashboardIcons::class.java.getResourceAsStream(path)
            assertNotNull("class-path resource $path is missing", stream)
            val text = stream!!.use { it.readBytes().toString(Charsets.UTF_8) }

            assertTrue("$path is not 16 by 16", text.contains("width=\"16\" height=\"16\" viewBox=\"0 0 16 16\""))
            assertTrue("$path does not use $color", text.contains(color))
            // The focus frame: four corner brackets of a thin round stroke and a dot in the middle.
            assertEquals("$path: the four corners", 4, Regex("<path ").findAll(text).count())
            assertEquals("$path: the dot", 1, Regex("<circle cx=\"8\" cy=\"8\" r=\"1.75\" fill=\"$color\"/>").findAll(text).count())
            assertTrue("$path: round caps and joins", text.contains("stroke-linecap=\"round\" stroke-linejoin=\"round\""))
            assertFalse("$path embeds a raster", text.contains("<image"))
        }
    }

    // The robot is the icon of an idle agent in the rows, which a toggle in the title must not look like: the two icons are two resources
    // with two drawings, so that they cannot be merged back by accident.
    fun testTheFocusModeIconIsNotTheIconOfAnIdleAgentOfTheRows() {
        val focus = textOf(AiAgentDashboardIcons.FOCUS_MODE_ICON_PATH)
        val idle = textOf(resourceOf("idle", ""))

        assertFalse("two drawings", focus == idle)
        assertTrue("the idle agent keeps its robot", idle.contains("<rect x=\"1.5\" y=\"4.5\" width=\"13\" height=\"10\" rx=\"2\""))
        assertFalse("the focus frame has no robot", focus.contains("<rect"))
    }

    private fun textOf(path: String): String {
        val stream = AiAgentDashboardIcons::class.java.getResourceAsStream(path)
        assertNotNull("class-path resource $path is missing", stream)
        return stream!!.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    // The icon of Finished is a solid disc with the check mark cut out of it: one filled path, no stroke, and no colour of a
    // background, so the background of the row shows through the check.
    fun testTheIconOfFinishedIsASolidDiscWithACutOutCheckMarkInTheNormalColourOfIcons() {
        val colours = mapOf("" to "#6C707E", "_dark" to "#CED0D6")

        for ((variant, colour) in colours) {
            val path = resourceOf("unread", variant)
            val text = AiAgentDashboardIcons::class.java.getResourceAsStream(path)!!.use { it.readBytes().toString(Charsets.UTF_8) }

            assertEquals("$path has one path", 1, Regex("<path ").findAll(text).count())
            assertTrue("$path is filled in $colour", text.contains("fill=\"$colour\""))
            assertTrue("$path cuts the check out of the disc", text.contains("fill-rule=\"evenodd\""))
            assertTrue("$path has the disc of radius 7", text.contains("M1 8a7 7 0 1 0 14 0a7 7 0 1 0 -14 0Z"))
            assertFalse("$path is not the ring that it was", text.contains("<circle"))
            assertFalse("$path has a stroke", text.contains("stroke"))
            for (background in listOf(
                "#F7F8FA",
                "#2B2D30",
            )) {
                assertFalse("$path has the colour $background of a background", text.contains(background))
            }
        }
    }

    // The icon of Failed is the disc of Finished with a cross cut out of it instead of the check mark, in red.
    fun testTheIconOfFailedIsASolidDiscWithACutOutCrossInRed() {
        val colours = mapOf("" to "#DB3B4B", "_dark" to "#DB5C5C")
        val unread = textOf(resourceOf("unread", ""))
        val disc = "M1 8a7 7 0 1 0 14 0a7 7 0 1 0 -14 0Z"

        for ((variant, colour) in colours) {
            val path = resourceOf("failed", variant)
            val text = textOf(path)

            assertEquals("$path has one path", 1, Regex("<path ").findAll(text).count())
            assertTrue("$path is filled in $colour", text.contains("fill=\"$colour\""))
            assertTrue("$path cuts the cross out of the disc", text.contains("fill-rule=\"evenodd\""))
            assertTrue("$path has the disc of Finished", text.contains(disc) && unread.contains(disc))
            assertTrue("$path has a cut-out beyond the disc", text.substringAfter(disc).contains("M"))
            assertFalse("$path has a stroke", text.contains("stroke"))
            assertFalse("$path has a circle", text.contains("<circle"))
            for (background in listOf("#F7F8FA", "#2B2D30")) {
                assertFalse("$path has the colour $background of a background", text.contains(background))
            }
        }
    }

    // The disc of Your Turn and the one of Finished are solid, and the clock of External Wait and the dots are not.
    fun testOnlyTheDiscsAreSolidAndTheOtherStateIconsAreRingsOrDots() {
        fun text(name: String) =
            AiAgentDashboardIcons::class.java
                .getResourceAsStream(
                    resourceOf(name, ""),
                )!!
                .use { it.readBytes().toString(Charsets.UTF_8) }

        assertTrue(text("your-turn-attention").contains("fill-rule=\"evenodd\""))
        assertTrue(text("unread").contains("fill-rule=\"evenodd\""))
        assertTrue(text("failed").contains("fill-rule=\"evenodd\""))
        assertTrue(text("external-wait").contains("stroke"))
        assertFalse(text("external-wait").contains("fill-rule"))
        assertTrue(text("idle").contains("stroke"))
    }

    fun testEveryStateHasItsOwnIcon() {
        val icons = AgentState.entries.map(AiAgentDashboardIcons::terminal)

        assertEquals(AgentState.entries.size, icons.toSet().size)
    }

    // The row icon takes the space of the icon of the Terminal tool window, so the text of the rows stays aligned.
    fun testTheIconOfEveryStateHasTheSizeOfTheTerminalIcon() {
        for (state in AgentState.entries) {
            val icon = AiAgentDashboardIcons.terminal(state)

            assertEquals("$state width", TerminalIcons.OpenTerminal_13x13.iconWidth, icon.iconWidth)
            assertEquals("$state height", TerminalIcons.OpenTerminal_13x13.iconHeight, icon.iconHeight)
        }
    }

    fun testOnlyTheIconOfWorkIsAnimated() {
        assertEquals(
            listOf(AgentState.WORKING),
            AgentState.entries.filter { AiAgentDashboardIcons.terminal(it) is AnimatedIcon },
        )
    }

    fun testTheIconOfWorkIsOneObjectForEveryRow() {
        assertSame(AiAgentDashboardIcons.terminal(AgentState.WORKING), AiAgentDashboardIcons.terminal(AgentState.WORKING))
    }

    fun testTheFramesOfWorkAreEightFilesOfOneHundredAndTwentyFiveMilliseconds() {
        assertEquals(8, AiAgentDashboardIcons.WORKING_FRAMES)
        assertEquals(125, AiAgentDashboardIcons.WORKING_FRAME_DELAY)
    }

    // The opacity is the platform's own, which paints the terminal icon through a composite of half the opacity. A headless test
    // cannot paint the SVG, which is not loaded there, so it cannot measure the pixels: it checks that the icon is another icon
    // than the plain one that has its size.
    fun testATerminalWithoutAHarnessShowsAnIconThatIsNotThePlainTerminalIcon() {
        val faint = AiAgentDashboardIcons.terminal(AgentState.NONE)

        assertNotSame(TerminalIcons.OpenTerminal_13x13, faint)
        assertEquals(TerminalIcons.OpenTerminal_13x13.iconWidth, faint.iconWidth)
        assertEquals(TerminalIcons.OpenTerminal_13x13.iconHeight, faint.iconHeight)
    }
}
