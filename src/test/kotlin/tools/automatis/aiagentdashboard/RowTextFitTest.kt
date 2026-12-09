package tools.automatis.aiagentdashboard

import com.intellij.ui.SimpleTextAttributes
import junit.framework.TestCase
import java.text.BreakIterator

/** What a row paints of its text in a given room, with a font in which every character is one pixel wide. */
internal class RowTextFitTest : TestCase() {
    private val longName = "pinecone-gallery-the-game"

    private fun name(text: String = longName) = TextPart(text, SimpleTextAttributes.REGULAR_ATTRIBUTES, null)

    private fun grey(
        text: String,
        compact: String? = null,
    ) = TextPart(text, SimpleTextAttributes.GRAYED_ATTRIBUTES, compact)

    private fun fit(
        room: Int,
        vararg parts: TextPart,
    ) = fitText(parts.toList(), room) { text, _ -> text.length }

    fun testTextThatFitsIsNotChanged() {
        assertEquals(listOf(longName, " 2"), fit(27, name(), grey(" 2")))
        assertEquals(listOf("alpha"), fit(5, name("alpha")))
    }

    fun testTheNameIsCutAndTheCountStays() {
        assertEquals(listOf("pinecone-gallery-…", " 2"), fit(20, name(), grey(" 2")))
        assertEquals(listOf("pinecone-gallery-…", " +3"), fit(21, name(), grey(" +3")))
    }

    fun testTheHarnessNameStaysAfterTheCutNameOfATerminal() {
        assertEquals(listOf("pinecone-…", " Claude Code"), fit(22, name(), grey(" Claude Code")))
    }

    fun testTheNameAloneIsCutWithAnEllipsisAndNothingIsPaintedWhereEvenThatDoesNotFit() {
        assertEquals(listOf("pinecone-…"), fit(10, name()))
        assertEquals(listOf(""), fit(0, name()))
    }

    // The word is compact when the full word leaves the name fewer than 8 characters.
    fun testTheMinimizedWordIsCompactWhenTheFullWordLeavesTheNameFewerThanEightCharacters() {
        val minimized = grey(" minimized", " min")
        val shop = "shop-with-a-long-name"
        assertEquals("8 characters of the name stay", listOf("shop-wit\u2026", " minimized"), fit(19, name(shop), minimized))
        assertEquals("7 would stay", listOf("shop-with-a-l\u2026", " min"), fit(18, name(shop), minimized))
    }

    // The warning of a terminal gives way to the name: it gets only the room that the whole name leaves.
    fun testAWordThatYieldsToTheNameIsShownFullThenCompactThenNotAtAllAndNeverCutsTheName() {
        val warning = TextPart(" Claude Code status unavailable", SimpleTextAttributes.GRAYED_ATTRIBUTES, " status unavailable", true)
        val terminal = "claude-code"
        assertEquals("the full warning fits", listOf(terminal, " Claude Code status unavailable"), fit(42, name(terminal), warning))
        assertEquals("the compact one fits", listOf(terminal, " status unavailable"), fit(30, name(terminal), warning))
        assertEquals("the compact one needs one more", listOf(terminal), fit(29, name(terminal), warning))
        assertEquals("no room for the whole name: it is cut, no warning", listOf("claude-co\u2026"), fit(10, name(terminal), warning))
        assertEquals(listOf("claude-code"), fit(11, name(terminal), warning))
    }

    fun testAWordThatYieldsToTheNameStaysWhenOtherGreyPartsAreDropped() {
        val warning = TextPart(" warning", SimpleTextAttributes.GRAYED_ATTRIBUTES, " warn", true)
        assertEquals(listOf("claude", " warn"), fit(11, name("claude"), warning))
        assertEquals(listOf("claude"), fit(10, name("claude"), warning))
    }

    fun testANameThatIsShorterThanTheThresholdIsComparedWithItsOwnLength() {
        val minimized = grey(" minimized", " min")
        assertEquals(listOf("alpha", " minimized"), fit(15, name("alpha"), minimized))
        assertEquals(listOf("alpha", " min"), fit(14, name("alpha"), minimized))
    }

    fun testTheNameKeepsThreeCharactersAndTheGreyPartsAreDroppedFromTheEnd() {
        val parts = arrayOf(name(), grey(" minimized", " min"), grey(" 12"))
        assertEquals(listOf("pinecone-ga\u2026", " min", " 12"), fit(19, *parts))
        assertEquals("the count goes first", listOf("pine\u2026", " min"), fit(9, *parts))
        assertEquals("then the word", listOf("pinec\u2026"), fit(6, *parts))
        assertEquals(listOf("pine\u2026", " 123456"), fit(12, name(), grey(" 123456")))
        assertEquals("two characters are too few", listOf("pinecone-\u2026"), fit(10, name(), grey(" 123456")))
        assertEquals(listOf("pinecone-\u2026"), fit(10, name(), grey(" Claude Code")))
    }

    fun testTheTextAlwaysEndsInTheRoom() {
        val parts = arrayOf(name(), grey(" minimized", " min"), grey(" 12"))
        for (room in 0..60) {
            val shown = fit(room, *parts)
            assertTrue("room $room: $shown", shown.sumOf { it.length } <= room)
        }
    }

    // The width of a character is its number of UTF-16 units here, so a cut in the middle of a pair would still fit.
    fun testTheNameIsNeverCutInTheMiddleOfASurrogatePair() {
        val smile = "ab\uD83D\uDE00cd"
        assertEquals(listOf("ab\u2026"), fit(4, name(smile)))
        assertEquals(listOf("ab\uD83D\uDE00\u2026"), fit(5, name(smile)))
        for (room in 0..smile.length) {
            val shown = fit(room, name(smile)).single()
            assertFalse("room $room: $shown has half of a pair", shown.codePoints().anyMatch { it in 0xD800..0xDFFF })
        }
    }

    fun testACombiningMarkStaysWithItsLetter() {
        val name = "ae\u0301xyz"
        assertEquals(listOf("a\u2026"), fit(3, name(name)))
        assertEquals(listOf("ae\u0301\u2026"), fit(4, name(name)))
        assertEquals(listOf("ae\u0301x\u2026"), fit(5, name(name)))
    }

    // A family of emoji joined by zero width joiners and a flag of two regional indicators are one character each.
    fun testJoinedEmojiAndFlagsAreCutAsWholes() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        val flag = "\uD83C\uDDFA\uD83C\uDDE6"
        assertEquals(listOf("a\u2026"), fit(family.length, name("a${family}bcd")))
        assertEquals(listOf("a$family\u2026"), fit(1 + family.length + 1, name("a${family}bcd")))
        assertEquals(listOf("a\u2026"), fit(flag.length, name("a${flag}bcd")))
        assertEquals(listOf("a$flag\u2026"), fit(1 + flag.length + 1, name("a${flag}bcd")))
    }

    // Every character of the name here is a letter and a combining mark, two units: the thresholds count the characters.
    fun testTheThresholdsCountCharactersAndNotUnits() {
        val accented = "e\u0301".repeat(9)
        val minimized = grey(" minimized", " min")
        assertEquals("seven characters would stay", listOf(accented, " min"), fit(25, name(accented), minimized))
        assertEquals(
            "eight characters stay",
            listOf("e\u0301".repeat(8) + "\u2026", " minimized"),
            fit(27, name(accented), minimized),
        )
        assertEquals(
            "two characters are too few, three units are not three characters",
            listOf("e\u0301".repeat(3) + "\u2026"),
            fit(8, name("e\u0301".repeat(6)), grey(" 12")),
        )
    }

    // The width of a text in which Arabic lam followed by alef is one narrow ligature, and a lam alone is a wide letter, so
    // that the prefix with the ligature is narrower than the prefix that ends in the lam.
    private fun shapedWidth(text: String): Int {
        var width = 0
        var index = 0
        while (index < text.length) {
            val lam = text[index] == '\u0644'
            val ligature = lam && text.getOrNull(index + 1) == '\u0627'
            width += if (lam && !ligature) 3 else 1
            index += if (ligature) 2 else 1
        }
        return width
    }

    fun testALongerPrefixThatIsNarrowerThanAShorterOneIsTaken() {
        val parts = listOf(name("ab\u0644\u0627WWW"), grey(" 2"))
        val widths = listOf("ab\u0644\u0627\u2026", "ab\u0644\u2026").map(::shapedWidth)
        assertEquals("the ligature prefix is 4 wide, the lam prefix is 6", listOf(4, 6), widths)

        assertEquals(listOf("ab\u0644\u0627\u2026", " 2"), fitText(parts, 6) { text, _ -> shapedWidth(text) })
    }

    // The texts that a width function was asked to measure, with the width of a text taken from [widthOf].
    private class Measured(
        private val widthOf: (String) -> Int = { it.length },
    ) {
        val texts = mutableListOf<String>()

        fun width(text: String): Int {
            texts += text
            return widthOf(text)
        }
    }

    private fun fitCounting(
        measured: Measured,
        room: Int,
        vararg parts: TextPart,
    ) = fitText(parts.toList(), room) { text, _ -> measured.width(text) }

    // Per pass at most one measure of a prefix for each unit of the scan, and the whole name measured once, whatever its length.
    private fun assertWorkIsBounded(
        measured: Measured,
        passes: Int,
    ) {
        assertTrue("${measured.texts.size} measures", measured.texts.size <= passes * (MAX_SCAN_UNITS + 2) + 1)
        assertTrue("a text of ${measured.texts.maxOf { it.length }} units", measured.texts.all { it.length <= MAX_WHOLE_NAME_UNITS })
    }

    // No character of the original is cut in two: what is shown before the ellipsis ends at a boundary of the original name.
    private fun assertCutBetweenCharacters(
        original: String,
        shown: String,
    ) {
        assertTrue("$shown ends in an ellipsis", shown.endsWith("\u2026"))
        val prefix = shown.removeSuffix("\u2026")
        assertTrue("the prefix is the start of the name", original.startsWith(prefix))
        val iterator = BreakIterator.getCharacterInstance()
        iterator.setText(original)
        assertTrue("a boundary of the name at ${prefix.length}", iterator.isBoundary(prefix.length))
    }

    // A name of any length costs the same: the bounds do not depend on it, and the name is cut at what fits.
    fun testAVeryLongNameIsMeasuredAConstantNumberOfTimesInTextsOfBoundedSize() {
        val measured = Measured()
        val shown = fitCounting(measured, 50, name("W".repeat(100_000)), grey(" 2"))

        assertEquals(listOf("W".repeat(47) + "\u2026", " 2"), shown)
        assertWorkIsBounded(measured, passes = 3)
        assertTrue("a name over the bound is not measured whole", measured.texts.all { it.length <= MAX_SCAN_UNITS })
    }

    fun testANameWithManyCombiningMarksIsCutBetweenCharactersWithinTheBounds() {
        val measured = Measured()
        val shown = fitCounting(measured, 100, name("e\u0301".repeat(100_000)))

        assertEquals(listOf("e\u0301".repeat(49) + "\u2026"), shown)
        assertWorkIsBounded(measured, passes = 1)
    }

    // One character of 50000 marks is longer than the scanned units: it may go on, so it is not used, and only the ellipsis stays.
    fun testACharacterWithMoreMarksThanTheBoundIsNotUsed() {
        val measured = Measured()
        val shown = fitCounting(measured, 100, name("e" + "\u0301".repeat(50_000)), grey(" 2"))

        assertEquals(listOf("\u2026", " 2"), shown)
        assertWorkIsBounded(measured, passes = 3)
    }

    // The characters that take no room fit however many there are, but a name over the whole name bound is never shown whole.
    fun testAVeryLongNameOfCharactersWithoutWidthIsCutAtTheScanBound() {
        val measured = Measured { text -> text.count { it != '\u200B' } }
        val shown = fitCounting(measured, 5, name("\u200B".repeat(100_000))).single()

        assertEquals("\u200B".repeat(MAX_SCAN_UNITS - 1) + "\u2026", shown)
        assertWorkIsBounded(measured, passes = 1)
        val withGrey =
            fitCounting(
                Measured { text ->
                    text.count { it != '\u200B' }
                },
                5,
                name("\u200B".repeat(MAX_WHOLE_NAME_UNITS + 1)),
                grey(" 2"),
            )
        assertEquals(listOf("\u200B".repeat(MAX_SCAN_UNITS - 1) + "\u2026", " 2"), withGrey)
    }

    // The three regions of a name of W: up to the scan bound, up to the whole name bound, and longer. Each has a room that fits
    // it whole, and one unit less.
    fun testTheSeamsBetweenTheRegionsOfTheLengthOfAName() {
        for (units in listOf(MAX_SCAN_UNITS, MAX_SCAN_UNITS + 1, MAX_WHOLE_NAME_UNITS, MAX_WHOLE_NAME_UNITS + 1)) {
            val name = "W".repeat(units)
            val whole = units <= MAX_WHOLE_NAME_UNITS
            assertEquals(
                "$units units, a room that is enough",
                if (whole) listOf(name) else listOf("W".repeat(255) + "\u2026"),
                fit(units, name(name)),
            )
            val oneLess = "W".repeat(minOf(MAX_SCAN_UNITS - 1, units - 2)) + "\u2026"
            assertEquals("$units units, a room of one unit less", listOf(oneLess), fit(units - 1, name(name)))
            assertEquals("$units units, a narrow room", listOf("W".repeat(99) + "\u2026"), fit(100, name(name)))
        }
    }

    // The scan, and not the whole name, is bounded by the scan bound: with two units for each character, 128 characters are whole.
    fun testTheScanBoundCountsUnitsAndNotCharacters() {
        val accent = "e\u0301"
        val whole = accent.repeat(MAX_SCAN_UNITS / 2 + 1)
        assertEquals(listOf(whole), fit(10_000, name(whole)))
        assertEquals(listOf(accent.repeat(MAX_SCAN_UNITS / 2 - 2) + "\u2026"), fit(MAX_SCAN_UNITS - 3, name(whole)))
    }

    // A name that is longer than the scan bound and fits whole is shown whole, with or without a grey part, however the font
    // measures its joiners.
    fun testANameOverTheScanBoundThatFitsWithoutAnySuffixIsShownWhole() {
        val joined = "a" + "\u034F".repeat(MAX_SCAN_UNITS - 1) + "b"
        val withoutWidth = { text: String -> text.count { it != '\u034F' } }
        assertEquals(listOf(joined), fitCounting(Measured(withoutWidth), 5, name(joined)))
        assertEquals(listOf(joined, " 2"), fitCounting(Measured(withoutWidth), 5, name(joined), grey(" 2")))
        assertEquals(
            "the last character of the slice is not used when the name does not fit",
            listOf("\u2026"),
            fitCounting(Measured(withoutWidth), 1, name(joined)),
        )
    }

    // The name is measured once, and the whole name is tried in every pass: it fits beside the compact word and not beside the full one.
    fun testAWholeNameThatFitsOnlyBesideTheCompactWordIsShownWholeAndMeasuredOnce() {
        for (units in listOf(MAX_SCAN_UNITS, MAX_SCAN_UNITS + 1, 600, MAX_WHOLE_NAME_UNITS)) {
            val whole = "x" + "\u200B".repeat(units - 2) + "y"
            val measured = Measured { text -> text.count { it != '\u200B' } }
            val shown = fitCounting(measured, 6, name(whole), grey(" minimized", " min"))

            assertEquals("$units units", listOf(whole, " min"), shown)
            assertEquals("$units units", 1, measured.texts.count { it == whole })
        }
    }

    // A name between the bounds that does not fit: the prefix comes from the first scanned units and ends at a boundary of the name.
    fun testANameBetweenTheBoundsThatDoesNotFitIsCutInItsFirstScannedUnits() {
        val name = "ab\uD83D\uDC4D\uD83C\uDFFD".repeat(100) + "tail"
        assertTrue(name.length in MAX_SCAN_UNITS + 1..MAX_WHOLE_NAME_UNITS)
        for (room in listOf(10, 100, MAX_SCAN_UNITS, name.length - 1)) {
            val shown = fit(room, name(name)).single()
            assertCutBetweenCharacters(name, shown)
            assertTrue("room $room: ${shown.length} units", shown.length <= room && shown.length <= MAX_SCAN_UNITS)
        }
    }

    // A pair, or a character, that falls across the end of the scanned units, in a name of each region.
    fun testAPairAndACharacterAcrossTheScanBoundInNamesOfTheTwoLongRegions() {
        for (tail in listOf(MAX_SCAN_UNITS, MAX_WHOLE_NAME_UNITS - 1 - MAX_SCAN_UNITS)) {
            val pairs = "a" + "\uD83D\uDE00".repeat(MAX_SCAN_UNITS / 2 + tail / 2)
            val joined = "a".repeat(MAX_SCAN_UNITS - 3) + "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67" + "b".repeat(tail)
            for (name in listOf(pairs, joined)) {
                val shown = fit(MAX_SCAN_UNITS, name(name)).single()
                assertCutBetweenCharacters(name, shown)
                assertTrue("${name.length} units", name.length > MAX_SCAN_UNITS)
            }
        }
    }

    // A name between the bounds is measured whole once, and every other text that is measured is a prefix of the first
    // scanned units: the scan does not grow with the length of the name.
    fun testANameBetweenTheBoundsIsMeasuredWholeOnceAndItsCutsComeFromTheScan() {
        val whole = "W".repeat(600)
        val measured = Measured()
        val shown = fitCounting(measured, 50, name(whole), grey(" 2"))

        assertEquals(listOf("W".repeat(47) + "\u2026", " 2"), shown)
        assertEquals("the whole name is measured once in three passes", 1, measured.texts.count { it == whole })
        assertTrue("every other text is a prefix of the scan", measured.texts.filter { it != whole }.all { it.length <= MAX_SCAN_UNITS })
        assertWorkIsBounded(measured, passes = 3)
    }

    // The names of the four lengths round the bounds, each with a surrogate pair, or a long character, across the end of the
    // scanned units. Whole when it fits and the whole name bound allows; else a cut that ends at a boundary of the name.
    fun testThePairAndTheCharacterAcrossTheScanBoundAtTheLengthsOfTheBounds() {
        val kinds =
            mapOf<String, (Int) -> String>(
                "pair" to { units -> "a" + "\uD83D\uDE00".repeat((units - 1) / 2) + "b".repeat((units - 1) % 2) },
                "marks" to { units -> "a".repeat(MAX_SCAN_UNITS - 3) + "e" + "\u0301".repeat(units - MAX_SCAN_UNITS + 2) },
            )
        for ((kind, build) in kinds) {
            for (units in listOf(MAX_SCAN_UNITS, MAX_SCAN_UNITS + 1, MAX_WHOLE_NAME_UNITS, MAX_WHOLE_NAME_UNITS + 1)) {
                val name = build(units)
                assertEquals("$kind of $units units", units, name.length)
                val shown = fit(units, name(name)).single()
                if (units <= MAX_WHOLE_NAME_UNITS) {
                    assertEquals("$kind of $units units fits whole", name, shown)
                } else {
                    assertCutBetweenCharacters(name, shown)
                    assertTrue("$kind of $units units: a cut of the scan", shown.length <= MAX_SCAN_UNITS)
                }
                val less = fit(units - 1, name(name)).single()
                assertCutBetweenCharacters(name, less)
                assertTrue("$kind of $units units: ${less.length} units", less.length <= minOf(units - 1, MAX_SCAN_UNITS))
            }
        }
        // The character of marks starts at unit 253 and ends with the name, whatever the length: it is never cut.
        for (units in listOf(MAX_SCAN_UNITS, MAX_SCAN_UNITS + 1, MAX_WHOLE_NAME_UNITS, MAX_WHOLE_NAME_UNITS + 1)) {
            assertEquals(
                "$units units",
                listOf("a".repeat(MAX_SCAN_UNITS - 3) + "\u2026"),
                fit(units - 1, name("a".repeat(MAX_SCAN_UNITS - 3) + "e" + "\u0301".repeat(units - MAX_SCAN_UNITS + 2))),
            )
        }
    }

    // The scan stops at the number of characters that the name must keep: nothing shorter is measured while that suffices.
    fun testNoPrefixShorterThanTheRequiredNameIsMeasuredWhenItFits() {
        val measured = Measured()
        val shown = fitCounting(measured, 7, name("W".repeat(20)), grey(" 12"))

        assertEquals(listOf("WWW\u2026", " 12"), shown)
        val shortest = measured.texts.filter { it.startsWith("W") }.minOf { it.length }
        assertEquals("a prefix of three and the ellipsis is the shortest", 4, shortest)
    }

    // The end of the scanned units falls at every place round a character of the kind: before it, in it, after it. The room is
    // the scan bound, which is less than every name, so that the whole name does not fit and the prefix is searched.
    private fun assertNoCharacterIsCutWhereTheBoundFalls(
        filler: (Int) -> String,
        character: String,
    ) {
        for (fillerUnits in MAX_SCAN_UNITS - character.length - 3..MAX_SCAN_UNITS + 2) {
            val name = filler(fillerUnits) + character + "tail-of-the-name"
            assertTrue("a name of ${name.length} units", name.length > MAX_SCAN_UNITS)
            val shown = fit(MAX_SCAN_UNITS, name(name)).single()
            assertCutBetweenCharacters(name, shown)
        }
    }

    // A base emoji and its modifier: the high unit of the modifier is the last unit that the scan would keep.
    fun testAnEmojiWithASkinToneIsNotCutWhereTheBoundFalls() {
        assertNoCharacterIsCutWhereTheBoundFalls({ "a" + "\u034F".repeat(it - 1) }, "\uD83D\uDC4D\uD83C\uDFFD")
        val name = "a" + "\u034F".repeat(MAX_SCAN_UNITS - 4) + "\uD83D\uDC4D\uD83C\uDFFD" + "xyz"
        assertEquals("the modifier starts at the last unit of the bound", '\uD83C', name[MAX_SCAN_UNITS - 1])
        assertEquals(listOf("a" + "\u034F".repeat(MAX_SCAN_UNITS - 4) + "\u2026"), fit(MAX_SCAN_UNITS, name(name)))
    }

    fun testAJoinedEmojiIsNotCutWhereTheBoundFalls() {
        assertNoCharacterIsCutWhereTheBoundFalls({ "a".repeat(it) }, "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67")
    }

    fun testALetterWithItsMarksIsNotCutWhereTheBoundFalls() {
        assertNoCharacterIsCutWhereTheBoundFalls({ "a".repeat(it) }, "e\u0301\u0302\u0303\u0304\u0305")
    }

    fun testAFlagIsNotCutWhereTheBoundFalls() {
        assertNoCharacterIsCutWhereTheBoundFalls({ "a".repeat(it) }, "\uD83C\uDDFA\uD83C\uDDE6\uD83C\uDDF5\uD83C\uDDF1")
    }

    // A pair that is the last two units of the scan is dropped with its unit, so no half of it is left.
    fun testAPairAcrossTheBoundIsNotUsed() {
        val name = "a" + "\uD83D\uDE00".repeat(200)
        assertEquals(listOf("a" + "\uD83D\uDE00".repeat(MAX_SCAN_UNITS / 2 - 2) + "\u2026"), fit(MAX_SCAN_UNITS, name(name)))
    }

    fun testTheNameThatIsEmptyOrHasNoRoomAtAll() {
        assertEquals(listOf(""), fit(0, name("")))
        assertEquals(listOf(""), fit(-1, name("")))
        assertEquals(listOf(""), fit(0, name("WWWW")))
        assertEquals(listOf("\u2026"), fit(1, name("WWWW")))
        assertEquals(listOf("\u2026"), fit(3, name("\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67")))
    }

    fun testGreyPartsThatAreWiderThanTheRoomAloneAreDropped() {
        assertEquals(listOf("abcd\u2026"), fit(5, name("abcdef"), grey(" 123456789")))
        assertEquals(listOf("\u2026"), fit(1, name("ab"), grey(" 123456789")))
        assertEquals(listOf("ab"), fit(2, name("ab"), grey(" 123456789")))
    }

    fun testANameOfOneCharacterWiderThanTheRoomIsTheEllipsisAndTheGreyPartsAreDropped() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(listOf("\u2026"), fit(3, name(family), grey(" 2")))
    }
}
