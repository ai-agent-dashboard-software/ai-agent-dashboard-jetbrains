package tools.automatis.aiagentdashboard.kimi

/**
 * The hooks that the plugin adds to `config.toml` of Kimi Code, and the edits of the text of the file that add and remove them. They are one
 * `[[hooks]]` entry for each event that the hook script reports, written as a block between a begin line and an end line, both comments.
 *
 * An entry is the plugin's by what only the plugin writes, not by the comments: its `command` is `exec /bin/sh '<dir>/ai-agent-dashboard/state-hook.sh'`
 * (the string is read with its escapes, so a writer that quotes it another way is no problem), its `event` is one that the script reports, and it
 * has no key but `event`, `matcher`, `command` and `timeout`. It may be a `[[hooks]]` table in any layout (order of the keys, quotes, spaces,
 * comments), or an item of an inline `hooks = [{ ... }]` array. Anything else stays as it is: an entry of the user or of another program, also when
 * it lies between ours, a comment, an empty line, a line ending. A program that rewrites the file can drop the comments or move the entries, so the
 * comments are only a mark that the plugin keeps for people.
 *
 * The file is TOML, and there is no full TOML parser here: [KimiToml] reads the structure, and the edits do only what they can verify, and refuse
 * the rest: a text that cannot be read, another spelling of the hooks of the file (`hooks = [...]`, `[hooks]`, `[hooks.x]`) where an entry would
 * have to be added, and text that has a control character. An array of tables `[[hooks]]` can be appended to a file at any place, so an entry of the
 * user of that kind is no conflict.
 *
 * Add leaves the text as it is when its entries are the twelve that it would write (the same for each event, once). Else it keeps the
 * marked block when that one is right, or writes a new block at the end, and drops every other entry of the plugin: so a copy that lost its
 * comments next to a copy that has them becomes one copy. Remove drops them all and the marker lines, and gives back the text from before the add.
 */
internal object KimiConfigBlock {
    const val BEGIN = "# BEGIN AI Agent Dashboard: hooks that report the state of Kimi Code to the IDE (added by the plugin)"
    const val END = "# END AI Agent Dashboard"

    /** Why an edit was refused: the file is left as it is. */
    enum class Reason {
        /** The text cannot be read as TOML, so what is an entry and what is not is not certain. */
        UNREADABLE,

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
    private const val HOOKS = "hooks"
    private val OUR_COMMAND = Regex("""exec /bin/sh '((?:[^']|'\\'')+)'""")
    private const val SCRIPT_SUFFIX = "/" + KimiHookInstaller.SCRIPT_DIRECTORY + "/" + KimiHookInstaller.SCRIPT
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

    /** Whether [text] has an entry of the plugin. */
    fun isPresent(text: String): Boolean = analyze(text)?.ours?.isNotEmpty() == true

    /** Whether [text] can be read as TOML, so that the edits know what they do. */
    fun isReadable(text: String): Boolean = KimiToml.parse(text) != null

    /** The text with the hooks added at the end, or [Edit.Unchanged] when they are there. */
    fun add(
        text: String,
        scriptPath: String,
    ): Edit {
        if (ANY_CONTROL.containsMatchIn(scriptPath)) return Edit.Refused(Reason.BAD_PATH)
        if (CONTROL.containsMatchIn(text)) return Edit.Refused(Reason.NOT_TEXT)
        val found = analyze(text) ?: return Edit.Refused(Reason.UNREADABLE)
        val expected = expectedKeys(scriptPath)
        if (found.ours.map { it.spec.key() }.sorted() == expected) return Edit.Unchanged
        // A static array or a table `hooks` cannot get an entry added, whatever else the file holds.
        if (found.otherHooks) return Edit.Refused(Reason.OTHER_HOOKS)
        val kept = keptBlock(found, expected)
        val drop = HashSet<Int>()
        found.ours.filter { it !in (kept ?: emptyList()) }.forEach { drop += (it as TableEntry).statements }
        if (kept == null) drop += found.begins + found.ends
        val base = if (drop.isEmpty()) text else applyCuts(text, statementCuts(found.statements, drop))
        if (kept != null) return if (base == text) Edit.Unchanged else Edit.Changed(base)
        val eol = if (text.contains("\r\n")) "\r\n" else "\n"
        // The empty line before the block is the block's own, so that removing the block gives the text back.
        val separator =
            when {
                base.isEmpty() -> ""
                base.endsWith("\n") -> eol
                else -> eol + eol
            }
        return Edit.Changed(base + separator + block(scriptPath, eol))
    }

    /** The text without the hooks and the marker lines, or [Edit.Unchanged] when there are none. */
    fun remove(text: String): Edit {
        val found = analyze(text) ?: return Edit.Refused(Reason.UNREADABLE)
        if (found.ours.isEmpty() && found.begins.isEmpty() && found.ends.isEmpty()) return Edit.Unchanged
        val drop = HashSet<Int>()
        found.ours.filterIsInstance<TableEntry>().forEach { drop += it.statements }
        drop += found.begins + found.ends
        val edits = inlineEdits(found, drop) ?: return Edit.Refused(Reason.OTHER_HOOKS)
        return Edit.Changed(applyCuts(text, statementCuts(found.statements, drop) + edits))
    }

    // What the plugin writes for one event, as it is compared: the value of each key, not the way that it is written.
    private data class Spec(
        val event: String,
        val matcher: String?,
        val command: String,
        val timeout: Long?,
    ) {
        fun key() = "$event|${matcher.orEmpty()}|${matcher != null}|$timeout|$command"
    }

    private sealed interface Ours {
        val spec: Spec
    }

    // A `[[hooks]]` table: the indexes of its statements (the header, then its keys) in the list of statements of the text.
    private class TableEntry(
        override val spec: Spec,
        val statements: List<Int>,
    ) : Ours

    // An item of the array of `hooks = [...]`.
    private class InlineItem(
        override val spec: Spec,
        val assignment: Int,
        val array: KimiToml.Items,
        val index: Int,
    ) : Ours

    private class Analysis(
        val text: String,
        val statements: List<KimiToml.Statement>,
        val ours: List<Ours>,
        val begins: List<Int>,
        val ends: List<Int>,
        val otherHooks: Boolean,
    )

    private fun expectedKeys(scriptPath: String): List<String> {
        val command = "exec /bin/sh " + shellQuote(scriptPath)
        return KimiEvent.entries
            .map { Spec(it.name, if (it in TOOL_EVENTS) ASKING_TOOLS_MATCHER else null, command, TIMEOUT_SECONDS.toLong()).key() }
            .sorted()
    }

    private fun analyze(text: String): Analysis? {
        val statements = KimiToml.parse(text) ?: return null
        val ours = ArrayList<Ours>()
        val begins = ArrayList<Int>()
        val ends = ArrayList<Int>()
        var otherHooks = false
        var inRoot = true
        for ((index, statement) in statements.withIndex()) {
            when (statement) {
                is KimiToml.Comment -> {
                    if (statement.text == BEGIN) begins += index
                    if (statement.text == END) ends += index
                }

                is KimiToml.Header -> {
                    inRoot = false
                    if (statement.path.firstOrNull() != HOOKS) continue
                    if (!statement.array || statement.path.size > 1) {
                        otherHooks = true
                        continue
                    }
                    val keys = ArrayList<Int>()
                    var next = index + 1
                    while (next < statements.size && statements[next] !is KimiToml.Header) {
                        if (statements[next] is KimiToml.Assignment) keys += next
                        next++
                    }
                    // A table below this one (`[hooks.x]`) belongs to the entry: it is not an entry that the plugin wrote.
                    val below =
                        (statements.getOrNull(next) as? KimiToml.Header)?.let {
                            it.path.firstOrNull() == HOOKS &&
                                (it.path.size > 1 || !it.array)
                        } ==
                            true
                    val spec = specOf(keys.map { (statements[it] as KimiToml.Assignment).let { a -> KimiToml.Field(a.path, a.value) } })
                    if (spec != null && !below) ours += TableEntry(spec, listOf(index) + keys)
                }

                is KimiToml.Assignment -> {
                    if (!inRoot || statement.path.firstOrNull() != HOOKS) continue
                    otherHooks = true
                    val array = statement.value as? KimiToml.Items
                    if (statement.path != listOf(HOOKS) || array == null) continue
                    for ((itemIndex, item) in array.items.withIndex()) {
                        val spec = (item as? KimiToml.Table)?.let { specOf(it.fields) } ?: continue
                        ours += InlineItem(spec, index, array, itemIndex)
                    }
                }

                is KimiToml.Blank -> {
                    Unit
                }
            }
        }
        return Analysis(text, statements, ours, begins, ends, otherHooks)
    }

    // The entry as a spec when it is surely the plugin's: its command, an event of the script, and no key but the four.
    private fun specOf(fields: List<KimiToml.Field>): Spec? {
        var event: String? = null
        var matcher: String? = null
        var command: String? = null
        var timeout: Long? = null
        val seen = HashSet<String>()
        for (field in fields) {
            val name = field.path.singleOrNull() ?: return null
            if (!seen.add(name)) return null
            when (name) {
                "event" -> event = (field.value as? KimiToml.Text)?.text ?: return null
                "matcher" -> matcher = (field.value as? KimiToml.Text)?.text ?: return null
                "command" -> command = (field.value as? KimiToml.Text)?.text ?: return null
                "timeout" -> timeout = (field.value as? KimiToml.Scalar ?: return null).text.toLongOrNull()
                else -> return null
            }
        }
        if (event == null || command == null || KimiEvent.entries.none { it.name == event }) return null
        val path =
            OUR_COMMAND
                .matchEntire(command)
                ?.groupValues
                ?.get(1)
                ?.replace("'\\''", "'") ?: return null
        if (!path.endsWith(SCRIPT_SUFFIX)) return null
        return Spec(event, matcher, command, timeout)
    }

    // The marked block, when there is one pair of markers and the entries between them are the right ones: it stays, and the other entries go.
    private fun keptBlock(
        found: Analysis,
        expected: List<String>,
    ): List<Ours>? {
        val begin = found.begins.singleOrNull() ?: return null
        val end = found.ends.singleOrNull() ?: return null
        if (end < begin) return null
        val between = found.ours.filter { it is TableEntry && it.statements.first() in begin..end }
        return between.takeIf { list -> list.map { it.spec.key() }.sorted() == expected }
    }

    private data class Cut(
        val start: Int,
        val end: Int,
        val replacement: String,
    )

    private fun applyCuts(
        text: String,
        cuts: List<Cut>,
    ): String {
        val out = StringBuilder()
        var at = 0
        for (cut in cuts.sortedBy { it.start }) {
            out.append(text, at, cut.start).append(cut.replacement)
            at = cut.end
        }
        return out.append(text, at, text.length).toString()
    }

    // The cuts that remove the statements at [drop]. Statements that are removed with only empty lines between them go as one piece, and one
    // empty line goes with it, so that no gap stays: the one before it when an empty line follows it or the text ends, else, at the start of the
    // text, the one after it. A comment between two of them is the user's, and ends the piece.
    private fun statementCuts(
        statements: List<KimiToml.Statement>,
        drop: Set<Int>,
    ): List<Cut> {
        val cuts = ArrayList<Cut>()
        var index = 0
        while (index < statements.size) {
            if (index !in drop) {
                index++
                continue
            }
            val first = index
            var last = index
            var probe = index + 1
            while (probe < statements.size) {
                if (probe in drop) {
                    last = probe
                } else if (statements[probe] !is KimiToml.Blank) {
                    break
                }
                probe++
            }
            var start = statements[first].start
            var end = statements[last].end
            val previousBlank = first > 0 && statements[first - 1] is KimiToml.Blank
            val hasNext = last + 1 < statements.size
            val nextBlank = hasNext && statements[last + 1] is KimiToml.Blank
            if (previousBlank && (nextBlank || !hasNext)) {
                start = statements[first - 1].start
            } else if (nextBlank && first == 0) {
                end = statements[last + 1].end
            }
            cuts += Cut(start, end, "")
            index = last + 1
        }
        return cuts
    }

    // The edits that take the items of the plugin out of inline arrays. An array that holds nothing else is dropped with its statement (added
    // to [drop]). Null when an item is in a layout that is not removed with certainty.
    private fun inlineEdits(
        found: Analysis,
        drop: MutableSet<Int>,
    ): List<Cut>? {
        val text = found.text
        val edits = ArrayList<Cut>()
        for ((assignment, items) in found.ours.filterIsInstance<InlineItem>().groupBy { it.assignment }) {
            val array = items.first().array
            val gone = items.map { it.index }.toSet()
            if (gone.size == array.items.size && onlySeparators(text, array)) {
                drop += assignment
            } else if (!text.substring(array.start, array.end).contains('\n')) {
                val kept = array.items.filterIndexed { i, _ -> i !in gone }.joinToString(", ") { text.substring(it.start, it.end) }
                edits += Cut(array.start, array.end, "[$kept]")
            } else {
                for (i in gone) edits += lineCut(text, array.items[i]) ?: return null
            }
        }
        return edits
    }

    // Whether the array has nothing but the items, white space and commas.
    private fun onlySeparators(
        text: String,
        array: KimiToml.Items,
    ): Boolean {
        var at = array.start + 1
        for (item in array.items + KimiToml.Scalar(array.end - 1, array.end - 1, "")) {
            if (text.substring(at, item.start).any { it != ',' && !it.isWhitespace() }) return false
            at = item.end
        }
        return true
    }

    // The cut of the lines of an item that has its lines to itself, with the comma after it.
    private fun lineCut(
        text: String,
        item: KimiToml.Value,
    ): Cut? {
        val lineStart = text.lastIndexOf('\n', item.start - 1) + 1
        if (text.substring(lineStart, item.start).any { it != ' ' && it != '\t' }) return null
        var at = item.end
        while (at < text.length && (text[at] == ' ' || text[at] == '\t')) at++
        if (at < text.length && text[at] == ',') at++
        while (at < text.length && (text[at] == ' ' || text[at] == '\t')) at++
        if (at < text.length && text[at] == '\r') at++
        if (at < text.length && text[at] != '\n') return null
        return Cut(lineStart, minOf(at + 1, text.length), "")
    }

    // The shell reads a name in single quotes literally; a quote inside is closed, written escaped, and opened again.
    private fun shellQuote(text: String): String = "'" + text.replace("'", "'\\''") + "'"

    private fun tomlString(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private val TOOL_EVENTS = setOf(KimiEvent.PreToolUse, KimiEvent.PostToolUse, KimiEvent.PostToolUseFailure)
}
