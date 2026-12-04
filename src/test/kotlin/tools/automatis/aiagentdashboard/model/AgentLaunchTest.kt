package tools.automatis.aiagentdashboard.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tools.automatis.aiagentdashboard.harness.ShellKind

/** The line that is sent for an agent: its bare name, or the path that the user chose, quoted for the shell of the terminal. */
class AgentLaunchTest {
    private val id = "11111111-1111-1111-1111-111111111111"
    private val resume = checkNotNull(RestoreCommands.resumeCommand("claude-code", id))
    private val fresh = checkNotNull(RestoreCommands.newSession("claude-code"))
    private val latest = checkNotNull(RestoreCommands.continueCommand("claude-code"))

    private fun launch(choice: ProgramChoice) = AgentLaunch { choice }

    @Test
    fun withoutAChoiceTheBareNameIsSentForEveryKindOfLine() {
        val launch = launch(ProgramChoice.Bare)

        assertEquals("claude", launch.line(fresh, ShellKind.UNKNOWN))
        assertEquals("claude --resume $id", launch.line(resume, ShellKind.POSIX))
        assertEquals("claude --continue", launch.line(latest, ShellKind.CMD))
    }

    @Test
    fun aChosenPathReplacesTheNameInEveryKindOfLine() {
        val launch = launch(ProgramChoice.Custom("/opt/tools/my-claude"))

        assertEquals("/opt/tools/my-claude", launch.line(fresh, ShellKind.POSIX))
        assertEquals("/opt/tools/my-claude --resume $id", launch.line(resume, ShellKind.POSIX))
        assertEquals("/opt/tools/my-claude --continue", launch.line(latest, ShellKind.UNKNOWN))
    }

    @Test
    fun aChosenPathIsQuotedForTheShellOfTheTerminal() {
        val launch = launch(ProgramChoice.Custom("/Users/a b/it's/claude"))

        assertEquals("'/Users/a b/it'\\''s/claude' --resume $id", launch.line(resume, ShellKind.POSIX))
        assertEquals("'/Users/a b/it\\'s/claude' --resume $id", launch.line(resume, ShellKind.FISH))
        assertEquals("& '/Users/a b/it''s/claude' --resume $id", launch.line(resume, ShellKind.POWERSHELL))
    }

    @Test
    fun nothingIsSentWhenThePathNeedsQuotesAndTheShellIsNotKnown() {
        val launch = launch(ProgramChoice.Custom("/Users/a b/claude"))

        assertNull(launch.line(resume, ShellKind.UNKNOWN))
        assertNull(launch.line(fresh, ShellKind.UNKNOWN))
    }

    @Test
    fun nothingIsSentWhenTheChosenProgramIsNotUsable() {
        val launch = launch(ProgramChoice.Unusable)

        for (shell in ShellKind.entries) assertNull(shell.name, launch.line(resume, shell))
    }

    @Test
    fun theChoiceIsAskedForTheHarnessOfTheCommand() {
        val asked = mutableListOf<String>()
        val launch =
            AgentLaunch {
                asked += it
                ProgramChoice.Bare
            }

        launch.line(checkNotNull(RestoreCommands.newSession("kimi-code")), ShellKind.POSIX)
        launch.line(checkNotNull(RestoreCommands.continueCommand("codex")), ShellKind.POSIX)

        assertEquals(listOf("kimi-code", "codex"), asked)
    }
}
