package tools.automatis.aiagentdashboard.history

/**
 * The title of a session as the menu shows it: one line of at most [MAX_TITLE_LENGTH] characters, or null when [text] is missing or
 * holds nothing but white space. A stored title or a first message can span lines and be very long, and a menu item must stay one line;
 * a cut title ends with an ellipsis so that the reader sees that it goes on.
 */
internal fun oneLineTitle(text: String?): String? {
    if (text == null) return null
    val line = text.replace(WHITE_SPACE, " ").trim()
    if (line.isEmpty()) return null
    if (line.length <= MAX_TITLE_LENGTH) return line
    // The cut must not split a surrogate pair.
    var end = MAX_TITLE_LENGTH - 1
    if (Character.isHighSurrogate(line[end - 1])) end--
    return line.substring(0, end).trimEnd() + ELLIPSIS
}

/** The first of [candidates] that is a title, as [oneLineTitle] makes it. */
internal fun firstTitle(vararg candidates: String?): String? = candidates.firstNotNullOfOrNull { oneLineTitle(it) }

private val WHITE_SPACE = Regex("[\\s\\p{Cntrl}]+")
private const val ELLIPSIS = "…"
