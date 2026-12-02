package tools.automatis.aiagentdashboard.kimi

/**
 * The block of hooks that the plugin adds to `config.toml` of Kimi Code, and the edits of the text of the file that add and remove it. The
 * block is one `[[hooks]]` entry for each event that the hook script reports, between a begin line and an end line, both comments. The
 * edits work on the text and change nothing but the block: the entries of the user stay as they are, and removing the block gives back
 * the text that was there before.
 *
 * The file is TOML, and there is no TOML parser here, so the edits do only what they can verify, and refuse the rest: a block with a missing
 * or doubled marker, another spelling of the hooks of the file (`hooks = [...]`, `[hooks]`, `[hooks.x]`), and text that has a control
 * character. An array of tables `[[hooks]]` can be appended to a file at any place, so an entry of the user of that kind is no conflict.
 */
internal object KimiConfigBlock {
    const val BEGIN = "# BEGIN AI Agent Dashboard: hooks that report the state of Kimi Code to the IDE (added by the plugin)"
    const val END = "# END AI Agent Dashboard"

    /** Why an edit was refused: the file is left as it is. */
    enum class Reason {
        /** A begin or an end marker is missing, or there are two blocks. */
        DAMAGED_BLOCK,

        /** The file defines `hooks` in a way that a `[[hooks]]` entry may not be added to. */
        OTHER_HOOKS,

        /** The text has a control character: it is not a file that the plugin should write. */
        NOT_TEXT,

        /** The path of the script has a control character. */
        BAD_PATH,
    }

    sealed interface Edit {
        /** The edited text. */
        data class Changed(
            val text: String,
        ) : Edit

        /** The text already is as the edit would make it. */
        data object Unchanged : Edit

        data class Refused(
            val reason: Reason,
        ) : Edit
    }

    // A tool event of these tools only: the hook of every other tool call would start a process for each call.
    private const val ASKING_TOOLS_MATCHER = "^(AskUserQuestion|ExitPlanMode)$"
    private const val TIMEOUT_SECONDS = 5
    private val OTHER_HOOKS = Regex("""^\s*(\[\s*"?hooks"?\s*[\].]|"?hooks"?\s*[.=])""", RegexOption.MULTILINE)
    private val ANY_CONTROL = Regex("\\p{Cntrl}")
    private val CONTROL = Regex("[\\p{Cntrl}&&[^\\t\\r\\n]]")

    /** The text of the block for the script at [scriptPath], with the line ending [eol], and a line ending after its last line. */
    fun block(
        scriptPath: String,
        eol: String,
    ): String {
        val command = tomlString("exec /bin/sh " + shellQuote(scriptPath))
        val entries =
            KimiEvent.entries.joinToString("") { event ->
                val matcher = if (event in TOOL_EVENTS) "matcher = ${tomlString(ASKING_TOOLS_MATCHER)}$eol" else ""
                "[[hooks]]${eol}event = \"${event.name}\"$eol${matcher}command = $command${eol}timeout = $TIMEOUT_SECONDS$eol$eol"
            }
        return BEGIN + eol + entries + END + eol
    }

    /** Whether [text] has the block, whole. */
    fun isPresent(text: String): Boolean = locate(text) is Located.Found

    /** The text with the block added at the end, or [Edit.Unchanged] when it is there. */
    fun add(
        text: String,
        scriptPath: String,
    ): Edit {
        if (ANY_CONTROL.containsMatchIn(scriptPath)) return Edit.Refused(Reason.BAD_PATH)
        if (CONTROL.containsMatchIn(text)) return Edit.Refused(Reason.NOT_TEXT)
        when (val found = locate(text)) {
            Located.Damaged -> return Edit.Refused(Reason.DAMAGED_BLOCK)
            is Located.Found -> return Edit.Unchanged
            Located.None -> Unit
        }
        if (OTHER_HOOKS.containsMatchIn(text)) return Edit.Refused(Reason.OTHER_HOOKS)
        val eol = if (text.contains("\r\n")) "\r\n" else "\n"
        // The empty line before the block is the block's own, so that removing the block gives the text back.
        val separator =
            when {
                text.isEmpty() -> ""
                text.endsWith("\n") -> eol
                else -> eol + eol
            }
        return Edit.Changed(text + separator + block(scriptPath, eol))
    }

    /** The text without the block, or [Edit.Unchanged] when there is none. */
    fun remove(text: String): Edit =
        when (val found = locate(text)) {
            Located.Damaged -> Edit.Refused(Reason.DAMAGED_BLOCK)
            Located.None -> Edit.Unchanged
            is Located.Found -> Edit.Changed(text.removeRange(found.start, found.end))
        }

    private sealed interface Located {
        data object None : Located

        data object Damaged : Located

        // [start, end) is the block with its own empty line before it and the line ending of its end line.
        data class Found(
            val start: Int,
            val end: Int,
        ) : Located
    }

    private fun locate(text: String): Located {
        val begins = markerLines(text, BEGIN)
        val ends = markerLines(text, END)
        if (begins.isEmpty() && ends.isEmpty()) return Located.None
        if (begins.size != 1 || ends.size != 1 || ends[0].first < begins[0].first) return Located.Damaged
        var start = begins[0].first
        val end = ends[0].second
        // The empty line that the add put before the block: only that one.
        val before = text.substring(0, start)
        start -=
            when {
                before.endsWith("\r\n\r\n") -> 2
                before.endsWith("\n\n") -> 1
                else -> 0
            }
        return Located.Found(start, end)
    }

    // The start of each line that is the marker, and the index after its line ending.
    private fun markerLines(
        text: String,
        marker: String,
    ): List<Pair<Int, Int>> {
        val found = ArrayList<Pair<Int, Int>>()
        var index = 0
        while (index <= text.length) {
            val lineEnd = text.indexOf('\n', index).let { if (it < 0) text.length else it }
            val line = text.substring(index, lineEnd).trimEnd('\r')
            if (line == marker) found += index to minOf(lineEnd + 1, text.length)
            index = lineEnd + 1
        }
        return found
    }

    // The shell reads a name in single quotes literally; a quote inside is closed, written escaped, and opened again.
    private fun shellQuote(text: String): String = "'" + text.replace("'", "'\\''") + "'"

    private fun tomlString(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private val TOOL_EVENTS = setOf(KimiEvent.PreToolUse, KimiEvent.PostToolUse, KimiEvent.PostToolUseFailure)
}
