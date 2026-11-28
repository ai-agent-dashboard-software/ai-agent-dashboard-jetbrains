package tools.automatis.aiagentdashboard.model

// What replaces a character that a file cannot hold in a terminal name. A replaced unit keeps the length of the name, so the cut
// stays at 256 units, and distinct titles stay distinct unless they differ only in characters that were replaced.
private const val REPLACEMENT = 0xFFFD

// A code point that XML 1.0 can hold: tab, line feed, carriage return, U+0020 up to U+D7FF, U+E000 up to U+FFFD and the code
// points beyond the plane. The C0 controls, U+FFFE, U+FFFF and the halves of surrogate pairs that have no other half (a code point
// of the range D800 to DFFF is what a string gives for such a half) cannot be written to a file that can be read again.
internal fun isXmlCodePoint(codePoint: Int): Boolean =
    codePoint == 0x9 ||
        codePoint == 0xA ||
        codePoint == 0xD ||
        codePoint in 0x20..0xD7FF ||
        codePoint in 0xE000..0xFFFD ||
        codePoint in 0x10000..0x10FFFF

/** Whether the text can be written to the state file and read again as it is: XML 1.0 characters and surrogate pairs only. */
internal fun isXmlText(text: String): Boolean = text.codePoints().allMatch(::isXmlCodePoint)

/**
 * The stored form of a terminal title, for the state file and for finding a terminal again by its name, so the two cannot
 * differ. A title is text that a program sets: it can hold characters that XML 1.0 cannot hold, which make the whole state file
 * unreadable when it is loaded, and it has no length of its own. Each such character, and each half of a surrogate pair that has
 * no other half, is replaced by U+FFFD, and the result is cut to [MAX_STORED_TERMINAL_NAME_LENGTH] units, never between the two
 * halves of a pair. Only the first of those units of the title are examined, so the work does not depend on its length. Titles
 * that differ only in the characters that were replaced, or after the cut, are the same name, which only decides the place of a
 * terminal that is found again by its name. A title that the file can hold and that is not too long is returned as it is.
 */
internal fun storedNameOf(title: String): String {
    if (title.length <= MAX_STORED_TERMINAL_NAME_LENGTH && isXmlText(title)) return title
    val name = StringBuilder(minOf(title.length, MAX_STORED_TERMINAL_NAME_LENGTH))
    var index = 0
    while (index < title.length) {
        val codePoint = title.codePointAt(index)
        val width = Character.charCount(codePoint)
        if (index + width > MAX_STORED_TERMINAL_NAME_LENGTH) break
        name.appendCodePoint(if (isXmlCodePoint(codePoint)) codePoint else REPLACEMENT)
        index += width
    }
    return name.toString()
}
