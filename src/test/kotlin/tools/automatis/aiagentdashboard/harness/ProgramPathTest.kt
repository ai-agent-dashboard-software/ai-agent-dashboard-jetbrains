package tools.automatis.aiagentdashboard.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/**
 * The path of a program that the user chose is the second text, after a checked session id, that reaches a shell. These tests are the
 * specification of what is accepted and of how it is quoted for each kind of shell.
 */
class ProgramPathTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun program(
        name: String = "claude",
        executable: Boolean = true,
    ): Path {
        val file = folder.newFile(name).toPath()
        file.toFile().setExecutable(executable)
        return file
    }

    private fun rejected(text: String): ProgramProblem? = (ProgramPath.check(text) as? ProgramCheck.Rejected)?.problem

    @Test
    fun anAbsolutePathOfAnExecutableFileIsUsable() {
        val file = program()

        assertEquals(ProgramCheck.Usable(file), ProgramPath.check(file.toString()))
    }

    @Test
    fun aLinkToAnExecutableFileIsUsable() {
        val file = program("real")
        val link = Files.createSymbolicLink(folder.root.toPath().resolve("link"), file)

        assertEquals(ProgramCheck.Usable(link), ProgramPath.check(link.toString()))
    }

    @Test
    fun aRelativePathIsRejected() {
        program()

        assertEquals(ProgramProblem.NOT_ABSOLUTE, rejected("claude"))
        assertEquals(ProgramProblem.NOT_ABSOLUTE, rejected("./claude"))
        assertEquals(ProgramProblem.NOT_ABSOLUTE, rejected("~/bin/claude"))
    }

    @Test
    fun emptyTextAndTextThatIsTooLongAreRejected() {
        assertEquals(ProgramProblem.EMPTY, rejected(""))
        assertEquals(ProgramProblem.EMPTY, rejected("   "))
        assertEquals(ProgramProblem.TOO_LONG, rejected("/" + "a".repeat(5000)))
    }

    @Test
    fun aMissingFileADirectoryAndAFileThatIsNotExecutableAreRejected() {
        val plain = program("plain", executable = false)

        assertEquals(
            ProgramProblem.NOT_A_FILE,
            rejected(
                folder.root
                    .toPath()
                    .resolve("missing")
                    .toString(),
            ),
        )
        assertEquals(ProgramProblem.NOT_A_FILE, rejected(folder.root.toString()))
        assertEquals(ProgramProblem.NOT_EXECUTABLE, rejected(plain.toString()))
    }

    @Test
    fun noControlCharacterIsAccepted() {
        for (bad in listOf("\n", "\r", "\u0000", "\u001b", "\u007f", "\t", "\u0085", "\u2028", "\u2029")) {
            val text = folder.root.toString() + "/claude" + bad + "x"
            assertEquals("U+" + bad[0].code.toString(16), ProgramProblem.CONTROL_CHARACTER, rejected(text))
        }
    }

    @Test
    fun aPathWithoutSpecialCharactersNeedsNoQuotesAndFitsEveryShell() {
        for (shell in ShellKind.entries) {
            assertEquals(shell.name, "/usr/local/bin/claude", ProgramPath.quoted("/usr/local/bin/claude", shell))
            assertEquals(shell.name, "/opt/my-tools_1.2/bin/a+b", ProgramPath.quoted("/opt/my-tools_1.2/bin/a+b", shell))
        }
    }

    @Test
    fun aPosixShellGetsSingleQuotesAndAQuoteInThePathIsEscaped() {
        assertEquals("'/Users/a b/claude'", ProgramPath.quoted("/Users/a b/claude", ShellKind.POSIX))
        assertEquals("'/a'\\''b/claude'", ProgramPath.quoted("/a'b/claude", ShellKind.POSIX))
        // Nothing inside single quotes is expanded: these stay text.
        assertEquals(
            "'/x/\$(rm -rf ~)/`id`/\$HOME/!/;&|<>/claude'",
            ProgramPath.quoted("/x/\$(rm -rf ~)/`id`/\$HOME/!/;&|<>/claude", ShellKind.POSIX),
        )
        // A path that ends the quote on purpose stays inside it.
        assertEquals("''\\''; rm -rf ~; '\\'''", ProgramPath.quoted("'; rm -rf ~; '", ShellKind.POSIX))
    }

    @Test
    fun fishEscapesTheBackslashAndTheQuoteInsideSingleQuotes() {
        assertEquals("'/Users/a b/claude'", ProgramPath.quoted("/Users/a b/claude", ShellKind.FISH))
        assertEquals("'/a\\'b/claude'", ProgramPath.quoted("/a'b/claude", ShellKind.FISH))
        assertEquals("'/a\\\\b/claude'", ProgramPath.quoted("/a\\b/claude", ShellKind.FISH))
        assertEquals("'/a\\\\\\'; ls; \\\\\\''", ProgramPath.quoted("/a\\'; ls; \\'", ShellKind.FISH))
    }

    @Test
    fun powerShellCallsAQuotedPathAndDoublesTheQuote() {
        assertEquals(
            "& 'C:\\Program Files\\Claude\\claude.exe'",
            ProgramPath.quoted("C:\\Program Files\\Claude\\claude.exe", ShellKind.POWERSHELL),
        )
        assertEquals("& 'C:\\a''b\\claude.exe'", ProgramPath.quoted("C:\\a'b\\claude.exe", ShellKind.POWERSHELL))
        assertEquals("& '/a b/\$(x)/`n/claude'", ProgramPath.quoted("/a b/\$(x)/`n/claude", ShellKind.POWERSHELL))
    }

    @Test
    fun powerShellTakesTheTypographicQuotesForQuotesSoSuchAPathIsRefused() {
        for (quote in listOf('\u2018', '\u2019', '\u201a', '\u201b')) {
            assertNull(quote.toString(), ProgramPath.quoted("C:\\a${quote}b\\claude.exe", ShellKind.POWERSHELL))
        }
    }

    @Test
    fun cmdGetsDoubleQuotesAndRefusesWhatItExpandsInsideThem() {
        assertEquals(
            "\"C:\\Program Files\\Claude\\claude.exe\"",
            ProgramPath.quoted("C:\\Program Files\\Claude\\claude.exe", ShellKind.CMD),
        )
        assertNull(ProgramPath.quoted("C:\\%PATH%\\claude.exe", ShellKind.CMD))
        assertNull(ProgramPath.quoted("C:\\a\"b\\claude.exe", ShellKind.CMD))
        assertNull(ProgramPath.quoted("C:\\a!b\\claude.exe", ShellKind.CMD))
    }

    @Test
    fun aPathThatNeedsQuotesIsNotSentWhenTheShellIsNotKnown() {
        assertNull(ProgramPath.quoted("/Users/a b/claude", ShellKind.UNKNOWN))
        assertNull(ProgramPath.quoted("/a'b/claude", ShellKind.UNKNOWN))
        assertNull(ProgramPath.quoted("C:\\tools\\claude.exe", ShellKind.UNKNOWN))
        assertNull(ProgramPath.quoted("/x/\$HOME/claude", ShellKind.UNKNOWN))
    }

    @Test
    fun aControlCharacterIsNeverQuoted() {
        for (shell in ShellKind.entries) {
            assertNull(shell.name, ProgramPath.quoted("/a\nb/claude", shell))
            assertNull(shell.name, ProgramPath.quoted("/a\u0000b/claude", shell))
        }
    }

    @Test
    fun theKindOfAShellComesFromTheNameOfItsProgram() {
        assertEquals(ShellKind.POSIX, ShellKind.of(listOf("/bin/zsh", "-i")))
        assertEquals(ShellKind.POSIX, ShellKind.of(listOf("/usr/bin/bash")))
        assertEquals(ShellKind.POSIX, ShellKind.of(listOf("/bin/sh")))
        assertEquals(ShellKind.POSIX, ShellKind.of(listOf("-zsh")))
        assertEquals(ShellKind.POSIX, ShellKind.of(listOf("/usr/local/bin/dash")))
        assertEquals(ShellKind.FISH, ShellKind.of(listOf("/opt/homebrew/bin/fish", "--login")))
        assertEquals(ShellKind.POWERSHELL, ShellKind.of(listOf("C:\\Program Files\\PowerShell\\7\\pwsh.exe")))
        assertEquals(ShellKind.POWERSHELL, ShellKind.of(listOf("powershell.exe", "-NoExit")))
        assertEquals(ShellKind.CMD, ShellKind.of(listOf("C:\\Windows\\System32\\cmd.exe")))
        assertEquals(ShellKind.UNKNOWN, ShellKind.of(listOf("/usr/bin/tcsh")))
        assertEquals(ShellKind.UNKNOWN, ShellKind.of(listOf("/usr/local/bin/nu")))
        assertEquals(ShellKind.UNKNOWN, ShellKind.of(listOf("wsl.exe")))
        assertEquals(ShellKind.UNKNOWN, ShellKind.of(emptyList()))
        assertTrue(ShellKind.of(listOf("")) == ShellKind.UNKNOWN)
    }

    @Test
    fun theTextOfAPathIsCheckedWithoutLookingAtTheFile() {
        assertNull("a path that does not exist is a good text", ProgramPath.checkText("/definitely/not/here/claude"))
        assertEquals(ProgramProblem.EMPTY, ProgramPath.checkText(" "))
        assertEquals(ProgramProblem.NOT_ABSOLUTE, ProgramPath.checkText("claude"))
        assertEquals(ProgramProblem.CONTROL_CHARACTER, ProgramPath.checkText("/a\nb"))
        assertEquals(ProgramProblem.TOO_LONG, ProgramPath.checkText("/" + "a".repeat(5000)))
    }
}
