package tools.automatis.aiagentdashboard.agy

import com.intellij.openapi.application.ApplicationManager
import tools.automatis.aiagentdashboard.harness.ProgramCheck
import tools.automatis.aiagentdashboard.harness.ProgramPath
import tools.automatis.aiagentdashboard.harness.ProgramSearch
import tools.automatis.aiagentdashboard.hooks.HookAgent
import tools.automatis.aiagentdashboard.hooks.HookFormat
import tools.automatis.aiagentdashboard.hooks.HookInstalling
import tools.automatis.aiagentdashboard.hooks.HookOutcome
import tools.automatis.aiagentdashboard.hooks.HookRefusal
import tools.automatis.aiagentdashboard.hooks.HookStatus
import tools.automatis.aiagentdashboard.settings.AgentProgramSettings
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Where Antigravity CLI is, if it is installed: the program `agy`, which [ProgramSearch] finds, as it finds the program of every agent. The
 * program that the user chose on the settings page stands before the search, when it is usable.
 */
internal object AgyExecutable {
    const val PROGRAM_PROPERTY = "aiAgentDashboard.agyExecutable"
    private const val HARNESS_ID = "antigravity-cli"
    private const val COMMAND = "agy"

    /**
     * The program, or null when there is none, and always null on Windows, where the hook script does not run. The property [PROGRAM_PROPERTY]
     * stands before all: the tests set it. Then the program that the user chose, when it is usable, and else the search. It can wait for the
     * shell of the IDE to tell its path: call it off the event dispatch thread.
     */
    fun find(): Path? {
        if (System.getProperty("os.name").startsWith("Windows")) return null
        System.getProperty(PROGRAM_PROPERTY)?.let { return it.takeIf(String::isNotBlank)?.let(Path::of)?.takeIf(::isProgram) }
        val chosen = ApplicationManager.getApplication()?.getService(AgentProgramSettings::class.java)?.path(HARNESS_ID)
        return resolve(chosen, { (ProgramPath.check(it) as? ProgramCheck.Usable)?.path }, { ProgramSearch.find(COMMAND) })
    }

    /**
     * The program for the text [chosen] by the user: the usable one that [usable] gives, else what [search] finds. A path that was chosen once
     * and is out of date (the file moved) must not hide an `agy` that is installed: the hook is a plugin of that program, and it could not be
     * removed from it.
     */
    fun resolve(
        chosen: String?,
        usable: (String) -> Path?,
        search: () -> Path?,
    ): Path? = chosen?.let(usable) ?: search()

    /** The first program `agy` in [pathEntries], and then in the usual places under [home] and the system. */
    fun find(
        pathEntries: List<String>,
        home: String?,
    ): Path? = ProgramSearch.find(COMMAND, pathEntries, home)

    private fun isProgram(path: Path) = Files.isRegularFile(path) && Files.isExecutable(path)
}

/** Runs the program of Antigravity, which installs and removes a plugin. */
internal object AgyCommand {
    private const val TIMEOUT_SECONDS = 15L

    /** The exit code of the command, or null when it could not be started or did not end in time. It reads nothing and prints nothing. */
    fun run(command: List<String>): Int? =
        try {
            val process =
                ProcessBuilder(command)
                    .redirectInput(ProcessBuilder.Redirect.from(File("/dev/null")))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
            if (process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.exitValue()
            } else {
                process.destroyForcibly()
                null
            }
        } catch (_: IOException) {
            null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
}

/**
 * Adds the hook of the plugin to Antigravity CLI, and removes it again. Both are done only on the explicit request of the user, or on the
 * agreement that the user gave to the offer.
 *
 * Antigravity reads hooks from a workspace, from a global file of the user and from an installed plugin, and not from its settings, and the
 * flag `--settings` does not carry them. So the hook is a plugin of Antigravity, [AgyHookPlugin]: it has only the hooks. The plugin is
 * installed with `agy plugin install <directory>` and removed with `agy plugin uninstall ai-agent-dashboard`, the commands that Antigravity
 * documents, and nothing is written to its files here. Antigravity puts the plugin into `config/plugins/ai-agent-dashboard` of its home
 * directory, which this class only looks at, to tell whether the hook is there and current.
 *
 * What is installed is made in a temporary directory, which is deleted at once. A plugin of the user that has the name of this one is never
 * replaced or removed. Nothing is done when `agy` is not installed.
 *
 * @param executable the program `agy`, or null when it is not installed
 * @param home the home directory of Antigravity (`~/.gemini`), or null where the plugin does not support it
 * @param run runs a command and returns its exit code, or null when it failed to run or to end
 */
internal class AgyHookInstaller(
    private val executable: () -> Path? = AgyExecutable::find,
    private val home: () -> Path? = ::defaultHome,
    private val run: (List<String>) -> Int? = AgyCommand::run,
) : HookInstalling {
    override val agent = HookAgent.ANTIGRAVITY

    private enum class Plugin { MISSING, OURS, OTHERS }

    override fun status(): HookStatus {
        if (executable() == null) return HookStatus.NOT_INSTALLED
        val directory = pluginDirectory() ?: return HookStatus.UNKNOWN
        return when (pluginAt(directory)) {
            Plugin.MISSING -> HookStatus.NOT_ADDED
            Plugin.OURS -> HookStatus.ADDED
            Plugin.OTHERS -> HookStatus.UNKNOWN
        }
    }

    override fun add(): HookOutcome {
        val program = executable() ?: return HookOutcome.NotInstalled
        val directory = pluginDirectory() ?: return HookOutcome.Refused(HookRefusal.IO_ERROR)
        return when (pluginAt(directory)) {
            Plugin.OTHERS -> {
                HookOutcome.Refused(HookRefusal.NAME_TAKEN)
            }

            // Files with a higher number come from a newer plugin, which an older one never replaces.
            Plugin.OURS -> {
                if (installedFormat(directory) > AgyHookPlugin.FORMAT ||
                    isCurrent(directory)
                ) {
                    HookOutcome.Nothing
                } else {
                    install(program, directory)
                }
            }

            Plugin.MISSING -> {
                install(program, directory)
            }
        }
    }

    override fun isOutdated(): Boolean {
        if (executable() == null) return false
        val directory = pluginDirectory() ?: return false
        return pluginAt(directory) == Plugin.OURS && installedFormat(directory) < AgyHookPlugin.FORMAT
    }

    override fun remove(): HookOutcome {
        val program = executable() ?: return HookOutcome.NotInstalled
        val directory = pluginDirectory() ?: return HookOutcome.Nothing
        return when (pluginAt(directory)) {
            Plugin.MISSING -> {
                HookOutcome.Nothing
            }

            Plugin.OTHERS -> {
                HookOutcome.Refused(HookRefusal.NAME_TAKEN)
            }

            Plugin.OURS -> {
                val code = run(listOf(program.toString(), "plugin", "uninstall", AgyHookPlugin.NAME))
                if (code == 0 &&
                    pluginAt(directory) == Plugin.MISSING
                ) {
                    HookOutcome.Done
                } else {
                    HookOutcome.Refused(HookRefusal.COMMAND_FAILED)
                }
            }
        }
    }

    // Writes the files of the plugin into a directory of their own and has Antigravity install them from there.
    private fun install(
        program: Path,
        directory: Path,
    ): HookOutcome {
        val staging =
            try {
                Files.createTempDirectory("ai-agent-dashboard-agy-plugin")
            } catch (_: IOException) {
                return HookOutcome.Refused(HookRefusal.IO_ERROR)
            }
        try {
            for ((name, text) in AgyHookPlugin.files) {
                val file = staging.resolve(name)
                Files.createDirectories(file.parent)
                Files.writeString(file, text)
            }
            val code = run(listOf(program.toString(), "plugin", "install", staging.toString()))
            return if (code == 0 &&
                pluginAt(directory) == Plugin.OURS
            ) {
                HookOutcome.Done
            } else {
                HookOutcome.Refused(HookRefusal.COMMAND_FAILED)
            }
        } catch (_: IOException) {
            return HookOutcome.Refused(HookRefusal.IO_ERROR)
        } finally {
            staging.toFile().deleteRecursively()
        }
    }

    private fun pluginDirectory(): Path? = home()?.resolve("config")?.resolve("plugins")?.resolve(AgyHookPlugin.NAME)

    // Whose plugin is in the directory: the manifest of this plugin has the marker in its description.
    private fun pluginAt(directory: Path): Plugin {
        if (!Files.exists(directory)) return Plugin.MISSING
        val manifest = directory.resolve("plugin.json")
        return try {
            if (Files.isRegularFile(manifest) && Files.size(manifest) <= MAX_MANIFEST &&
                AgyHookPlugin.MARKER in Files.readString(manifest)
            ) {
                Plugin.OURS
            } else {
                Plugin.OTHERS
            }
        } catch (_: IOException) {
            Plugin.OTHERS
        }
    }

    // The number of the format of the installed files, see HookFormat: 0 for files that have none.
    private fun installedFormat(directory: Path): Int = HookFormat.of(directory.resolve("scripts").resolve("state-hook.sh"))

    // Whether the installed files are the files of this version of the plugin.
    private fun isCurrent(directory: Path): Boolean =
        AgyHookPlugin.files.all { (name, text) ->
            try {
                Files.readString(directory.resolve(name)) == text
            } catch (_: IOException) {
                false
            }
        }

    internal companion object {
        const val HOME_PROPERTY = "aiAgentDashboard.antigravityHome"
        private const val MAX_MANIFEST = 64L * 1024

        /**
         * The home directory of Antigravity: `.gemini` in the home of the user, where its plugins are looked for. Null on Windows, where the
         * hook script does not run. The system property [HOME_PROPERTY] stands before: the tests of the plugin set it, so that no test reads
         * or writes the plugins of the Antigravity of the person who runs them.
         */
        fun defaultHome(): Path? {
            if (System.getProperty("os.name").startsWith("Windows")) return null
            val named = System.getProperty(HOME_PROPERTY)?.takeIf { it.isNotBlank() }
            return named?.let { Path.of(it) } ?: System.getProperty("user.home")?.let { Path.of(it, ".gemini") }
        }
    }
}
