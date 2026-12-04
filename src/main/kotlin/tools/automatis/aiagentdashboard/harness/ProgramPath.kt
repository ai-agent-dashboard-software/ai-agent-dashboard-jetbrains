package tools.automatis.aiagentdashboard.harness

import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

/** The kind of the shell that runs in a terminal, which decides how a path is quoted in a line that is typed there. */
enum class ShellKind {
    /** sh, bash, zsh, dash, ksh and the like: single quotes, and a quote inside is written `'\''`. */
    POSIX,

    /** fish: single quotes, and the backslash and the quote inside are escaped with a backslash. */
    FISH,

    /** PowerShell, Windows or not: a quoted program is called with `&`, and a quote inside is doubled. */
    POWERSHELL,

    /** The command prompt of Windows: double quotes. */
    CMD,

    /** Any other shell, and a shell whose program is not known. */
    UNKNOWN,
    ;

    companion object {
        private val posix = setOf("sh", "bash", "zsh", "dash", "ksh", "ash", "mksh", "ksh93")

        /** The kind of the shell that is started by [shellCommand], the program and its arguments: its first element names the shell. */
        fun of(shellCommand: List<String>): ShellKind {
            val program = shellCommand.firstOrNull() ?: return UNKNOWN
            val name =
                program
                    .substringAfterLast('/')
                    .substringAfterLast('\\')
                    .removePrefix("-")
                    .lowercase()
                    .removeSuffix(".exe")
            return when {
                name in posix -> POSIX
                name == "fish" -> FISH
                name == "pwsh" || name == "powershell" -> POWERSHELL
                name == "cmd" -> CMD
                else -> UNKNOWN
            }
        }
    }
}

/** Why a path that the user chose for an agent is not accepted. */
enum class ProgramProblem {
    EMPTY,
    TOO_LONG,

    /** A control character, a line or a paragraph separator: such a character would end or change the line that is typed. */
    CONTROL_CHARACTER,
    NOT_ABSOLUTE,

    /** The path is not an existing file (a missing path, a directory). */
    NOT_A_FILE,
    NOT_EXECUTABLE,
}

/** The answer to the question whether a path that the user chose can be the program of an agent. */
internal sealed interface ProgramCheck {
    /** The path of an existing executable file, as the user wrote it. */
    data class Usable(
        val path: Path,
    ) : ProgramCheck

    data class Rejected(
        val problem: ProgramProblem,
    ) : ProgramCheck
}

/**
 * The path of the program that the user chose for an agent. After a checked session id it is the only text that comes from outside and
 * reaches a shell, so it is accepted only as an absolute path of an existing executable file without a control character, see [check], and
 * it is typed only quoted for the shell of the terminal, see [quoted]. The file is checked when the line is made, so a file that was
 * deleted or changed since the settings were saved is not run.
 */
internal object ProgramPath {
    private const val MAX_LENGTH = 4096

    // What a word of any shell takes as it is: nothing in it is special in sh, fish, PowerShell or cmd.
    private val plain = Regex("[A-Za-z0-9_./+-]+")

    // PowerShell takes these for the single quote too.
    private val typographicQuotes = setOf('‘', '’', '‚', '‛')

    /** Whether [path] holds a character that would end or change the line: a control character, or a separator of lines or paragraphs. */
    private fun hasControlCharacter(path: String) = path.any { Character.isISOControl(it) || it == ' ' || it == ' ' }

    /**
     * What is wrong with the text of a path, or null when the text can be the path of a program: not empty, not too long, no control character,
     * absolute. It looks at no file, so it is safe to call at every keystroke on the event dispatch thread. The surrounding spaces of [text] are
     * not part of the path.
     */
    fun checkText(text: String): ProgramProblem? {
        val trimmed = text.trim()
        val problem =
            when {
                trimmed.isEmpty() -> ProgramProblem.EMPTY
                trimmed.length > MAX_LENGTH -> ProgramProblem.TOO_LONG
                hasControlCharacter(trimmed) -> ProgramProblem.CONTROL_CHARACTER
                else -> null
            }
        if (problem != null) return problem
        val path =
            try {
                Path.of(trimmed)
            } catch (_: InvalidPathException) {
                return ProgramProblem.NOT_ABSOLUTE
            }
        return if (path.isAbsolute) null else ProgramProblem.NOT_ABSOLUTE
    }

    /** The path as a usable program, or why it is not one: the text is good, see [checkText], and the file exists and can be run. */
    fun check(text: String): ProgramCheck {
        checkText(text)?.let { return ProgramCheck.Rejected(it) }
        val path = Path.of(text.trim())
        return when {
            !Files.isRegularFile(path) -> ProgramCheck.Rejected(ProgramProblem.NOT_A_FILE)
            !Files.isExecutable(path) -> ProgramCheck.Rejected(ProgramProblem.NOT_EXECUTABLE)
            else -> ProgramCheck.Usable(path)
        }
    }

    /**
     * [path] written so that [shell] takes it for the one word that is the program, or null when that cannot be done safely: when the shell is
     * not known and the path needs quotes, when the path has a character that the shell would read inside quotes (`%`, `!` and `"` for cmd,
     * the typographic quotes for PowerShell), and when it has a control character. A path of letters, digits and `_ . / + -` is returned as
     * it is, for every shell.
     */
    fun quoted(
        path: String,
        shell: ShellKind,
    ): String? {
        if (path.isEmpty() || hasControlCharacter(path)) return null
        if (plain.matches(path)) return path
        return when (shell) {
            ShellKind.POSIX -> "'" + path.replace("'", "'\\''") + "'"
            ShellKind.FISH -> "'" + path.replace("\\", "\\\\").replace("'", "\\'") + "'"
            ShellKind.POWERSHELL -> if (path.any { it in typographicQuotes }) null else "& '" + path.replace("'", "''") + "'"
            ShellKind.CMD -> if (path.any { it == '"' || it == '%' || it == '!' }) null else "\"$path\""
            ShellKind.UNKNOWN -> null
        }
    }
}
