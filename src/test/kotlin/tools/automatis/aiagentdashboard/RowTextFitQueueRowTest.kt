package tools.automatis.aiagentdashboard

import com.intellij.ui.SimpleTextAttributes
import junit.framework.TestCase

/** What a row of the Queue block paints in a given room, with a font in which every character is one pixel wide: the name of the project goes first, then its icon. */
internal class RowTextFitQueueRowTest : TestCase() {
    private val terminal = TextPart("review-log", SimpleTextAttributes.REGULAR_ATTRIBUTES, null)
    private val place = TextPart("inventory", SimpleTextAttributes.REGULAR_ATTRIBUTES, null)
    private val warning =
        TextPart(" Claude Code status unavailable", SimpleTextAttributes.GRAYED_ATTRIBUTES, " status", yieldsToName = true)

    // The icon with its small gap is 6 pixels wide, and the name of the project stands 2 pixels after it.
    private fun fit(
        room: Int,
        vararg parts: TextPart,
    ) = fitQueueRow(parts.toList(), room, iconWidth = 6, textGap = 2) { text, _ -> text.length }

    fun testEverythingThatFitsIsPaintedWithTheIcon() {
        // 10 + 9 for the texts, 6 for the icon and 2 before the name of the project.
        val fit = fit(27, terminal, place)

        assertEquals(listOf("review-log", "inventory"), fit.texts)
        assertTrue(fit.iconShown)
    }

    fun testTheNameOfTheProjectIsCutFirstAndTheNameOfTheTerminalStaysWhole() {
        val fit = fit(24, terminal, place)

        assertEquals(listOf("review-log", "inven…"), fit.texts)
        assertTrue(fit.iconShown)
        assertEquals(listOf("review-log", "inv…"), fit(22, terminal, place).texts)
    }

    fun testAProjectNameThatWouldShowFewerThanThreeCharactersIsDroppedAndTheIconStaysAlone() {
        val fit = fit(19, terminal, place)

        assertEquals(listOf("review-log", ""), fit.texts)
        assertTrue("the icon is what is left", fit.iconShown)
        assertEquals(listOf("review-log", ""), fit(16, terminal, place).texts)
        assertTrue(fit(16, terminal, place).iconShown)
    }

    fun testWhenTheNameOfTheTerminalDoesNotFitWholeWithTheIconBothGoAndTheNameIsCutOnlyIfItDoesNotFitAlone() {
        // 15 pixels hold the name of the terminal alone (10) but not with the icon (6): the icon goes, and the name stays whole.
        val alone = fit(15, terminal, place)
        assertEquals(listOf("review-log", ""), alone.texts)
        assertFalse(alone.iconShown)

        val cut = fit(8, terminal, place)
        assertEquals(listOf("review-…", ""), cut.texts)
        assertFalse(cut.iconShown)
    }

    fun testThePartAfterTheProjectKeepsItsPlaceWhenTheProjectNameIsCut() {
        val fit = fit(54, terminal, place, warning)

        assertEquals("review-log", fit.texts[0])
        assertEquals(3, fit.texts.size)
        assertTrue(fit.texts[1].endsWith("…"))
        assertEquals(" Claude Code status unavailable", fit.texts[2])
        assertTrue(fit.iconShown)
    }

    fun testARowWithoutAProjectIsFittedAsEverRowIs() {
        val fit = fit(20, terminal)

        assertEquals(listOf("review-log"), fit.texts)
        assertFalse(fit.iconShown)
    }

    // The row paints the name of the project in the plain text of a project row: the colour and the weight of the attributes.
    fun testTheNameOfTheProjectIsNeitherGreyNorBold() {
        val attributes = place.attributes

        assertEquals(SimpleTextAttributes.REGULAR_ATTRIBUTES, attributes)
        assertEquals(0, attributes.fontStyle and java.awt.Font.BOLD)
        assertNull(attributes.fgColor)
    }
}
