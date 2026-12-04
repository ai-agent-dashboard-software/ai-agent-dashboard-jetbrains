package tools.automatis.aiagentdashboard.harness

import com.intellij.util.EnvironmentUtil
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * The one search for the program of an agent: the directories of the path first, then the usual install folders. The IDE can be started from
 * the desktop, which on macOS gives it a path without the directories of the shell (`~/.local/bin`), so the path that the IDE took from the
 * login shell is read too. The search reads files, so it runs off the event dispatch thread, see [ProgramCache].
 */
internal object ProgramSearch {
    /**
     * A list of directories, separated like a path, that the search looks at instead of every other place: the tests set it, so that no test
     * finds the agents of the person who runs it.
     */
    const val DIRECTORIES_PROPERTY = "aiAgentDashboard.programDirectories"

    // Under the home directory: the places where an agent puts its launcher, and where its package manager does.
    private val USUAL = listOf(".local/bin", "bin", ".kimi-code/bin", ".grok/bin", ".claude/local", ".bun/bin", ".npm-global/bin")
    private val SYSTEM = listOf("/opt/homebrew/bin", "/usr/local/bin")
    private val WINDOWS_EXTENSIONS = listOf(".exe", ".cmd", ".bat")

    val isWindows: Boolean get() = System.getProperty("os.name").startsWith("Windows")

    /** The program [command] as this computer finds it, or null. It can wait for the shell of the IDE to tell its path: call it off the event dispatch thread. */
    fun find(command: String): Path? {
        System.getProperty(DIRECTORIES_PROPERTY)?.let { only ->
            return find(command, only.split(File.pathSeparator), null, emptyList(), isWindows)
        }
        val shellPath = runCatching { EnvironmentUtil.getValue("PATH") }.getOrNull()
        return find(
            command,
            listOfNotNull(shellPath, System.getenv("PATH")).flatMap { it.split(File.pathSeparator) },
            System.getProperty("user.home"),
            SYSTEM,
            isWindows,
        )
    }

    /**
     * The first program [command] in [pathEntries], and then in the usual places under [home] and in [system]. On Windows the name is
     * tried with the extensions of programs.
     */
    fun find(
        command: String,
        pathEntries: List<String>,
        home: String?,
        system: List<String> = SYSTEM,
        windows: Boolean = isWindows,
    ): Path? {
        val names = if (windows) WINDOWS_EXTENSIONS.map { command + it } + command else listOf(command)
        val directories = pathEntries.filter { it.isNotBlank() } + listOfNotNull(home).flatMap { h -> USUAL.map { "$h/$it" } } + system
        return directories
            .asSequence()
            .flatMap { directory -> names.asSequence().map { directory to it } }
            .mapNotNull { (directory, name) -> runCatching { Path.of(directory, name) }.getOrNull() }
            .firstOrNull(::isProgram)
    }

    private fun isProgram(path: Path) = Files.isRegularFile(path) && Files.isExecutable(path)
}
