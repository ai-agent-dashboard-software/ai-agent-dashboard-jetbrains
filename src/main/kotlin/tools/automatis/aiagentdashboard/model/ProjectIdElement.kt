package tools.automatis.aiagentdashboard.model

import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.util.xmlb.annotations.Transient
import java.util.HexFormat

// Writes a unit as four hexadecimal digits in capitals. Every unit that is escaped is one UTF-16 unit.
private val HEX = HexFormat.of().withUpperCase()

/**
 * The escaped form of a project id, or null when the state file can hold the id as it is. In the escaped form each backslash is
 * written as two backslashes, and each unit that the file cannot hold, which is a C0 control other than tab, line feed and carriage
 * return, U+FFFE, U+FFFF or half of a surrogate pair without the other half, is written as a backslash, the letter u and its four
 * hexadecimal digits in capitals. [projectIdOfEscaped] gives the id back for every id, so two different ids never have the same
 * attributes in the file.
 */
internal fun escapedProjectIdOf(id: String): String? {
    if (isXmlText(id)) return null
    val escaped = StringBuilder(id.length + 8)
    var index = 0
    while (index < id.length) {
        val codePoint = id.codePointAt(index)
        index += Character.charCount(codePoint)
        when {
            codePoint == '\\'.code -> escaped.append("\\\\")
            isXmlCodePoint(codePoint) -> escaped.appendCodePoint(codePoint)
            else -> escaped.append("\\u").append(HEX.toHexDigits(codePoint.toChar()))
        }
    }
    return escaped.toString()
}

/**
 * The project id of an escaped form, or null when the text is not an escaped form that [escapedProjectIdOf] could have written:
 * a backslash that is not followed by a backslash, or by the letter u and four hexadecimal digits without a sign. Only a damaged or
 * edited file has such a text. It never fails.
 */
internal fun projectIdOfEscaped(escaped: String): String? {
    val id = StringBuilder(escaped.length)
    var index = 0
    while (index < escaped.length) {
        val unit = escaped[index]
        when {
            unit != '\\' -> {
                id.append(unit)
                index++
            }

            escaped.startsWith("\\\\", index) -> {
                id.append('\\')
                index += 2
            }

            else -> {
                if (!escaped.startsWith("\\u", index) || index + 6 > escaped.length) return null
                val digits = escaped.substring(index + 2, index + 6)
                val unitCode = digits.takeUnless { it[0] == '+' || it[0] == '-' }?.toIntOrNull(16) ?: return null
                id.append(unitCode.toChar())
                index += 6
            }
        }
    }
    return id.toString()
}

/**
 * An element of the state file that holds a project id, which the state keeps in [path] as it is. The file has the id in one of
 * two attributes. The attribute `path` holds the id as it is, and it is the only one for every id that the file can hold, so a file
 * that any earlier version wrote reads as it did, whatever its ids look like. An id that the file cannot hold, which would make the
 * whole file unreadable, is written in the attribute `escapedPath` in the form of [escapedProjectIdOf], and `path` is then absent.
 *
 * When a file has both, the escaped form wins if it is well formed, and the literal id is the one otherwise. When it has only an
 * escaped form that is not well formed, the text is taken as the id as it is, so that no entry is lost silently and nothing fails.
 * A well formed escaped form of an id that the file could hold is taken as that id.
 */
abstract class ProjectIdElement {
    @get:Transient
    abstract var path: String

    private var literalRead: String? = null
    private var escapedRead: String? = null

    @get:Attribute("path")
    var literalPath: String?
        get() = path.takeIf(::isXmlText)
        set(value) {
            literalRead = value
            path = readPath()
        }

    @get:Attribute("escapedPath")
    var escapedPath: String?
        get() = escapedProjectIdOf(path)
        set(value) {
            escapedRead = value
            path = readPath()
        }

    private fun readPath(): String = escapedRead?.let(::projectIdOfEscaped) ?: literalRead ?: escapedRead.orEmpty()
}
