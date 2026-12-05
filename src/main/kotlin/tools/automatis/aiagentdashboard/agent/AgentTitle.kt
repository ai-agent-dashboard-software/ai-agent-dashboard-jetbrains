package tools.automatis.aiagentdashboard.agent

/** What the title that a harness sets says about the harness. */
internal enum class TitleSignal {
    /** The harness shows its mark of work. */
    WORKING,

    /** The harness says that it asks the user a question or for a permission. */
    ASKS,

    /** The turn of the harness ended with an error, and the harness waits for the next prompt. It is a rest that the user has not seen yet. */
    FAILED,

    /** Anything else, which includes the title of a harness that waits for the next prompt. */
    OTHER,
}

/**
 * Reads the title that a harness sets for its terminal. A title is text that the program in the terminal controls, so it is
 * never trusted: only the first characters are compared with fixed patterns, nothing is copied from it, and its length does not
 * matter. The states of Codex and Grok come from this title alone, and any program in the terminal can set the title, so such a state is
 * a hint and not a verified fact, and the plugin takes no action on it. The patterns are those that the harnesses were seen to write:
 * - Claude Code starts the title with `◐` or `◑` while it works, and with another mark otherwise; the title never says that
 *   it asks;
 * - Codex starts the title with a braille spinner while it works, and with `[ ! ] Action Required` or `[ . ] Action Required`
 *   when it asks, the two alternating;
 * - Grok starts the title with a braille spinner while it works, and with the spinner followed by ` - Waiting for answers:`
 *   when it asks a question, the spinner still turning;
 * - Antigravity CLI writes the title that the title script of the plugin prints, see [AgyTitles]: its own title tells nothing. A title
 *   of any other text, and the title of the start, give no signal, so that an Antigravity CLI that the plugin did not start with the
 *   script looks as it did before.
 */
internal object AgentTitle {
    const val CLAUDE_CODE = "claude-code"
    private const val CODEX = "codex"
    private const val GROK = "grok"
    private const val ANTIGRAVITY = "antigravity-cli"

    private const val CLAUDE_WORKING_MARKS = "\u25D0\u25D1"
    private val BRAILLE = '\u2800'..'\u28FF'
    private val CODEX_ASKS = listOf("[ ! ] Action Required", "[ . ] Action Required")
    private const val GROK_ASKS = " - Waiting for answers:"

    /** The signal of [title] for the harness with the id [harnessId], or null for a harness whose title tells nothing. */
    fun classify(
        harnessId: String,
        title: String,
    ): TitleSignal? {
        val first = title.firstOrNull() ?: NO_MARK
        return when (harnessId) {
            CLAUDE_CODE -> if (first in CLAUDE_WORKING_MARKS) TitleSignal.WORKING else TitleSignal.OTHER
            CODEX -> if (CODEX_ASKS.any(title::startsWith)) TitleSignal.ASKS else spinner(first)
            GROK -> if (first in BRAILLE && title.startsWith(GROK_ASKS, 1)) TitleSignal.ASKS else spinner(first)
            ANTIGRAVITY -> antigravity(title)
            else -> null
        }
    }

    private fun antigravity(title: String): TitleSignal? =
        when {
            title.startsWith(AgyTitles.WORKING) -> TitleSignal.WORKING
            title.startsWith(AgyTitles.ASKS) -> TitleSignal.ASKS
            title.startsWith(AgyTitles.IDLE) -> TitleSignal.OTHER
            else -> null
        }

    /**
     * Two numbers that tell whether the program rewrote its title, in one: the length of [title] and its hash, packed in a [Long]. Any
     * change of the title changes them, except a hash collision of two titles of the same length. They are not the title and cannot give
     * it back. The title is read once for each change of it; the classification reads only the first characters of a title, and the
     * fingerprint all of it, which the platform has already built and handled whole.
     */
    fun fingerprintOf(title: String): Long = (title.length.toLong() shl 32) or Integer.toUnsignedLong(title.hashCode())

    /**
     * Whether the [title] that is on a terminal when the harness [replacement] replaces the harness [outgoing] counts for the replacement.
     * The terminal does not say who wrote a title, so it is decided from [rewritten], whether the title changed after the outgoing harness
     * was last confirmed, and from how the patterns classify it. The title counts only if it was rewritten, and not when both harnesses
     * read it as work, because then it can be the last spinner of the one that went. The patterns of the outgoing harness are looked at
     * only when the replacement reads the title as work:
     * ```
     * rewritten  replacement  outgoing   counts now
     * no         any          any        no: it is the outgoing one's; wait for the next change of the title
     * yes        asks         any        yes
     * yes        other/none   any        yes (a resting title is the idle look)
     * yes        works        not works  yes (the mark of work is only the replacement's)
     * yes        works        works      no: a shared spinner; wait for the next change of the title
     * ```
     * A title that does not count is not looked at again until the title changes, and the replacement shows the idle look meanwhile.
     */
    fun countsForReplacement(
        rewritten: Boolean,
        title: String,
        replacement: String,
        outgoing: String,
    ): Boolean = rewritten && (classify(replacement, title) != TitleSignal.WORKING || classify(outgoing, title) != TitleSignal.WORKING)

    private fun spinner(first: Char): TitleSignal = if (first in BRAILLE) TitleSignal.WORKING else TitleSignal.OTHER

    // The first character of an empty title: no mark.
    private const val NO_MARK = ' '
}
