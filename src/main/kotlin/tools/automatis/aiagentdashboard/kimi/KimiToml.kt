package tools.automatis.aiagentdashboard.kimi

/**
 * A reader of the structure of a TOML text, only as far as the edits of [KimiConfigBlock] need it: it cuts the text into statements (an empty
 * line, a comment, a table header, a key with its value) with the place of each in the text, and it reads the values that the plugin
 * compares (strings with their escapes, arrays, inline tables). It does not check what a value means: a number, a date and a boolean are
 * kept as the text that they are written with.
 *
 * It exists so that the edits never decide from a line of text alone: a line inside a multi-line string, or inside a comment or an array,
 * is not a statement. A text that it cannot read to the end gives null, and the edits then leave the file as it is.
 */
internal object KimiToml {
    sealed interface Statement {
        /** The start of the line of the statement. */
        val start: Int

        /** The index after the line ending of the last line of the statement, or the end of the text. */
        val end: Int
    }

    data class Blank(
        override val start: Int,
        override val end: Int,
    ) : Statement

    /** [text] is the comment without the white space around it and without the line ending. */
    data class Comment(
        override val start: Int,
        override val end: Int,
        val text: String,
    ) : Statement

    data class Header(
        override val start: Int,
        override val end: Int,
        val path: List<String>,
        val array: Boolean,
    ) : Statement

    data class Assignment(
        override val start: Int,
        override val end: Int,
        val path: List<String>,
        val value: Value,
    ) : Statement

    sealed interface Value {
        /** The place of the value in the text: from its first character to the index after its last. */
        val start: Int
        val end: Int
    }

    /** A string, with its escapes resolved. */
    data class Text(
        override val start: Int,
        override val end: Int,
        val text: String,
    ) : Value

    data class Items(
        override val start: Int,
        override val end: Int,
        val items: List<Value>,
    ) : Value

    data class Field(
        val path: List<String>,
        val value: Value,
    )

    data class Table(
        override val start: Int,
        override val end: Int,
        val fields: List<Field>,
    ) : Value

    /** A number, a boolean or a date, as it is written. */
    data class Scalar(
        override val start: Int,
        override val end: Int,
        val text: String,
    ) : Value

    /** The statements of [text], or null when it cannot be read as TOML. */
    fun parse(text: String): List<Statement>? =
        try {
            Parser(text).statements()
        } catch (_: Unreadable) {
            null
        }

    private class Unreadable : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    private const val MAX_DEPTH = 64
    private const val BOM = "\uFEFF"
    private const val BARE_KEY = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-"

    private class Parser(
        private val s: String,
    ) {
        private var i = 0
        private var depth = 0

        private fun fail(): Nothing = throw Unreadable()

        private fun peek(): Char? = if (i < s.length) s[i] else null

        private fun atEol(): Boolean = i >= s.length || s[i] == '\n' || (s[i] == '\r' && i + 1 < s.length && s[i + 1] == '\n')

        private fun consumeEol() {
            if (i < s.length && s[i] == '\r') i++
            if (i < s.length && s[i] == '\n') i++
        }

        private fun skipBlanks() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t')) i++
        }

        private fun skipComment() {
            while (i < s.length && s[i] != '\n' && !(s[i] == '\r' && i + 1 < s.length && s[i + 1] == '\n')) i++
        }

        // White space, line endings and comments, between the items of an array or an inline table.
        private fun skipSpace() {
            while (i < s.length) {
                when (s[i]) {
                    ' ', '\t', '\n', '\r' -> i++
                    '#' -> skipComment()
                    else -> return
                }
            }
        }

        private fun expect(c: Char) {
            if (peek() != c) fail()
            i++
        }

        fun statements(): List<Statement> {
            val out = ArrayList<Statement>()
            if (s.startsWith(BOM)) i = 1
            while (i < s.length) {
                val start = i
                skipBlanks()
                out +=
                    when {
                        atEol() -> {
                            consumeEol()
                            Blank(start, i)
                        }

                        s[i] == '#' -> {
                            val from = i
                            skipComment()
                            val comment = s.substring(from, i).trimEnd()
                            consumeEol()
                            Comment(start, i, comment)
                        }

                        s[i] == '[' -> {
                            header(start)
                        }

                        else -> {
                            assignment(start)
                        }
                    }
            }
            return out
        }

        private fun endLine() {
            skipBlanks()
            if (peek() == '#') skipComment()
            if (!atEol()) fail()
            consumeEol()
        }

        private fun header(start: Int): Header {
            i++
            val array = peek() == '['
            if (array) i++
            val path = key()
            skipBlanks()
            expect(']')
            if (array) expect(']')
            endLine()
            return Header(start, i, path, array)
        }

        private fun assignment(start: Int): Assignment {
            val path = key()
            skipBlanks()
            expect('=')
            skipBlanks()
            val value = value()
            endLine()
            return Assignment(start, i, path, value)
        }

        private fun key(): List<String> {
            val parts = ArrayList<String>()
            while (true) {
                skipBlanks()
                parts +=
                    when (peek()) {
                        '"' -> basic().text
                        '\'' -> literal().text
                        else -> bare()
                    }
                skipBlanks()
                if (peek() == '.') i++ else return parts
            }
        }

        private fun bare(): String {
            val from = i
            while (i < s.length && s[i] in BARE_KEY) i++
            if (i == from) fail()
            return s.substring(from, i)
        }

        private fun value(): Value {
            if (++depth > MAX_DEPTH) fail()
            try {
                return when (peek()) {
                    '"' -> if (s.startsWith("\"\"\"", i)) multiBasic() else basic()
                    '\'' -> if (s.startsWith("'''", i)) multiLiteral() else literal()
                    '[' -> array()
                    '{' -> table()
                    else -> scalar()
                }
            } finally {
                depth--
            }
        }

        private fun scalar(): Scalar {
            val start = i
            while (i < s.length && s[i] !in ",]}#\n\r") i++
            var end = i
            while (end > start && (s[end - 1] == ' ' || s[end - 1] == '\t')) end--
            val text = s.substring(start, end)
            if (text.isEmpty() || text.any { it == '"' || it == '\'' || it == '=' || it == '[' || it == '{' }) fail()
            return Scalar(start, end, text)
        }

        private fun array(): Items {
            val start = i
            i++
            val items = ArrayList<Value>()
            while (true) {
                skipSpace()
                if (peek() == ']') {
                    i++
                    break
                }
                items += value()
                skipSpace()
                when (peek()) {
                    ',' -> {
                        i++
                    }

                    ']' -> {
                        i++
                        break
                    }

                    else -> {
                        fail()
                    }
                }
            }
            return Items(start, i, items)
        }

        private fun table(): Table {
            val start = i
            i++
            val fields = ArrayList<Field>()
            while (true) {
                skipSpace()
                if (peek() == '}') {
                    i++
                    break
                }
                val path = key()
                skipBlanks()
                expect('=')
                skipBlanks()
                fields += Field(path, value())
                skipSpace()
                when (peek()) {
                    ',' -> {
                        i++
                    }

                    '}' -> {
                        i++
                        break
                    }

                    else -> {
                        fail()
                    }
                }
            }
            return Table(start, i, fields)
        }

        private fun basic(): Text {
            val start = i
            i++
            val out = StringBuilder()
            while (true) {
                val c = peek() ?: fail()
                when {
                    c == '"' -> {
                        i++
                        return Text(start, i, out.toString())
                    }

                    c == '\n' || c == '\r' -> {
                        fail()
                    }

                    c == '\\' -> {
                        escape(out)
                    }

                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
        }

        private fun literal(): Text {
            val start = i
            i++
            val from = i
            while (true) {
                val c = peek() ?: fail()
                if (c == '\n' || c == '\r') fail()
                if (c == '\'') break
                i++
            }
            val text = s.substring(from, i)
            i++
            return Text(start, i, text)
        }

        private fun multiBasic(): Text {
            val start = i
            i += 3
            skipFirstEol()
            val out = StringBuilder()
            while (true) {
                val c = peek() ?: fail()
                when {
                    c == '"' -> {
                        if (closesMulti('"', out)) return Text(start, i, out.toString())
                    }

                    c == '\\' && lineEndingBackslash() -> {
                        skipLineContinuation()
                    }

                    c == '\\' -> {
                        escape(out)
                    }

                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
        }

        private fun multiLiteral(): Text {
            val start = i
            i += 3
            skipFirstEol()
            val out = StringBuilder()
            while (true) {
                val c = peek() ?: fail()
                if (c == '\'') {
                    if (closesMulti('\'', out)) return Text(start, i, out.toString())
                } else {
                    out.append(c)
                    i++
                }
            }
        }

        private fun skipFirstEol() {
            if (s.startsWith("\r\n", i)) {
                i += 2
            } else if (peek() == '\n') {
                i++
            }
        }

        // At a run of [quote]: fewer than three are text; three to five end the string, and the quotes before the last three are text.
        private fun closesMulti(
            quote: Char,
            out: StringBuilder,
        ): Boolean {
            var run = 0
            while (i + run < s.length && s[i + run] == quote) run++
            if (run < 3) {
                out.append(quote.toString().repeat(run))
                i += run
                return false
            }
            if (run > 5) fail()
            out.append(quote.toString().repeat(run - 3))
            i += run
            return true
        }

        // A backslash, spaces and tabs, and a line ending: the string goes on at the next character that is not white space.
        private fun lineEndingBackslash(): Boolean {
            var k = i + 1
            while (k < s.length && (s[k] == ' ' || s[k] == '\t')) k++
            return k < s.length && (s[k] == '\n' || (s[k] == '\r' && k + 1 < s.length && s[k + 1] == '\n'))
        }

        private fun skipLineContinuation() {
            i++
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        private fun escape(out: StringBuilder) {
            i++
            val c = peek() ?: fail()
            i++
            when (c) {
                'b' -> out.append('\b')
                't' -> out.append('\t')
                'n' -> out.append('\n')
                'f' -> out.append('\u000C')
                'r' -> out.append('\r')
                'e' -> out.append('\u001B')
                '"' -> out.append('"')
                '\\' -> out.append('\\')
                'x' -> out.appendCodePoint(hex(2))
                'u' -> out.appendCodePoint(hex(4))
                'U' -> out.appendCodePoint(hex(8))
                else -> fail()
            }
        }

        private fun hex(digits: Int): Int {
            if (i + digits > s.length) fail()
            val code = s.substring(i, i + digits).toLongOrNull(16) ?: fail()
            if (code > Character.MAX_CODE_POINT || code in 0xD800..0xDFFF) fail()
            i += digits
            return code.toInt()
        }
    }
}
