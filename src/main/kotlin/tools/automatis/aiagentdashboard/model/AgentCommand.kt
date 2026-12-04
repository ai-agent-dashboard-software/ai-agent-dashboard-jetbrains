package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.ProgramCache
import tools.automatis.aiagentdashboard.harness.ProgramCheck
import tools.automatis.aiagentdashboard.harness.ProgramPath
import tools.automatis.aiagentdashboard.harness.ProgramSearch
import tools.automatis.aiagentdashboard.harness.ShellKind
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import tools.automatis.aiagentdashboard.settings.AgentProgramSettings

/**
 * What an agent is told to do, apart from the program that does it: the harness, and the arguments that [RestoreCommands] made from a fixed
 * table and, for a resume, a session id that [tools.automatis.aiagentdashboard.history.SessionIds.forCommand] checked. The line that is sent
 * is the program and these arguments, see [AgentLaunch.line].
 *
 * @property harnessId the id of the harness
 * @property arguments what follows the program, or empty for a new session
 */
class AgentCommand internal constructor(
    val harnessId: String,
    val arguments: String,
) {
    /** The line with the bare name of the program, which a shell finds on its own path: what is sent when the user chose no program. */
    val bareLine: String get() = if (arguments.isEmpty()) bareName(harnessId) else bareName(harnessId) + " " + arguments

    override fun equals(other: Any?): Boolean = other is AgentCommand && other.harnessId == harnessId && other.arguments == arguments

    override fun hashCode(): Int = 31 * harnessId.hashCode() + arguments.hashCode()

    override fun toString(): String = "AgentCommand($bareLine)"

    internal companion object {
        /** The short name of the product of the harness, as a row of the tree shows it; the id of an unknown harness. */
        fun productNameOf(harnessId: String): String =
            harnessCatalogue.firstOrNull { it.harness.id == harnessId }?.harness?.productName ?: harnessId

        /** The name of the program of the harness, or an empty text for a harness that the catalogue does not know. */
        fun bareName(harnessId: String): String = harnessCatalogue.firstOrNull { it.harness.id == harnessId }?.command.orEmpty()
    }
}

/** The program that stands in a line for an agent. */
internal sealed interface ProgramChoice {
    /** The user chose none: the bare name of the program is sent, and the shell finds it. */
    data object Bare : ProgramChoice

    /** The user chose this program, and it is an absolute path of an executable file. It has to be quoted for the shell. */
    data class Custom(
        val path: String,
    ) : ProgramChoice

    /** The user chose a program that is not usable now: nothing is sent for the agent. */
    data object Unusable : ProgramChoice
}

/**
 * Makes the line that is typed in a terminal for a command. Without a choice of the user it is the bare name and the arguments, so that the
 * aliases and the path of the terminal count. With a choice it is that path, quoted for the shell of the terminal, in every kind of line.
 *
 * @param choose what the user chose for the harness with that id, asked each time a line is made
 */
internal class AgentLaunch(
    private val choose: (harnessId: String) -> ProgramChoice,
) {
    /**
     * The line to type for [command] in a terminal whose shell is [shell], or null when nothing may be typed: the program that the user chose is
     * not usable, or its path needs quotes and the shell is not known, or the shell would read something in the quotes, see [ProgramPath.quoted].
     */
    fun line(
        command: AgentCommand,
        shell: ShellKind,
    ): String? {
        val program =
            when (val choice = choose(command.harnessId)) {
                ProgramChoice.Bare -> AgentCommand.bareName(command.harnessId).takeIf { it.isNotEmpty() }
                is ProgramChoice.Custom -> ProgramPath.quoted(choice.path, shell)
                ProgramChoice.Unusable -> null
            } ?: return null
        return if (command.arguments.isEmpty()) program else program + " " + command.arguments
    }

    /** Whether a line can be made for the harness at all: false when the user chose a program that is not usable. */
    fun isUsable(harnessId: String): Boolean = choose(harnessId) != ProgramChoice.Unusable

    companion object {
        /** Always the bare name: for a test that has no settings. */
        val bare = AgentLaunch { ProgramChoice.Bare }

        /** What the user chose on the settings page, see [AgentPrograms.choose]. */
        val system: AgentLaunch get() = AgentLaunch { service<AgentPrograms>().choose(it) }
    }
}

/**
 * The programs of the agents of this computer: what the user chose on the settings page, which agents are installed, and where. The picture
 * of the installed agents is [cache], which answers at once and is renewed in the background.
 */
@Service(Service.Level.APP)
internal class AgentPrograms {
    val cache =
        ProgramCache(
            configured = { service<AgentProgramSettings>().path(it) },
            search = ProgramSearch::find,
            background = { ApplicationManager.getApplication().executeOnPooledThread(it) },
        )

    /**
     * The agents that are installed, in the order of the catalogue, as the last search left them: it never waits, and it is empty until the first search
     * has ended, which this starts when none has. Call [refresh] when a menu opens, so that an agent that was installed meanwhile is listed the next time.
     */
    fun installed(): List<Harness> {
        if (!cache.isSearched) cache.refresh()
        return cache.installed()
    }

    /**
     * The agents that are installed, or null while no search has ended, which this starts when none has. A menu that is built before the first
     * search says so and does not wait, see [afterSearched].
     */
    fun knownInstalled(): List<Harness>? {
        if (!cache.isSearched) {
            cache.refresh()
            return null
        }
        return cache.installed()
    }

    /** Calls [then] when the first search has ended, on the thread that ended it, or at once when it has ended already. */
    fun afterSearched(then: () -> Unit) = cache.afterFirstSearch(then)

    /**
     * The programs that the user chose, by their paths, for the recognition of the agents in the terminals, see [ProgramCache.recognised]. It is
     * empty until the first search has ended, which this starts when none has.
     */
    fun recognised(): Map<String, Harness> {
        if (!cache.isSearched) cache.refresh()
        return cache.recognised()
    }

    /** Looks for the agents again in the background, see [ProgramCache.refresh]. */
    fun refresh() = cache.refresh()

    /**
     * What the user chose for the harness, checked now: nothing, a usable program, or a program that is not usable (the file is gone, or is not
     * executable any more). It reads one file, so it is cheap, and it is read at the moment a line is made and not kept.
     */
    fun choose(harnessId: String): ProgramChoice {
        val text = service<AgentProgramSettings>().path(harnessId) ?: return ProgramChoice.Bare
        return when (val check = ProgramPath.check(text)) {
            is ProgramCheck.Usable -> ProgramChoice.Custom(check.path.toString())
            is ProgramCheck.Rejected -> ProgramChoice.Unusable
        }
    }
}
