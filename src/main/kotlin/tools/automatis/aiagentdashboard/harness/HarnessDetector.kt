package tools.automatis.aiagentdashboard.harness

/** Finds the harness that runs under the shell of a terminal. */
object HarnessDetector {
    // deno is not read as an interpreter because no catalogued harness runs under it.
    private val interpreters = setOf("node", "nodejs", "bun")

    /** Options of node that take their value as the next argument. */
    private val optionsWithValue =
        setOf(
            "-r",
            "--require",
            "--import",
            "--loader",
            "--experimental-loader",
            "-C",
            "--conditions",
            "--input-type",
            "--env-file",
            "--disable-warning",
        )

    /**
     * Returns what the processes under the shell say about the harness: the harness of the process that is closest to
     * the shell, with the id of that process, or null when no process under the shell is a harness. Among processes at
     * the same depth, the one with the lowest process id decides. The shell itself counts when [processes] holds it,
     * because a shell that replaced itself with the harness is the harness. Processes that do not descend from
     * [shellPid] are ignored.
     *
     * A process is a harness when its executable or its directory is in the catalogue. An interpreter is a
     * harness only through the script it runs (see [scriptOf]): the script is in the package directory of the
     * product, or, on a system that is not Windows, it has the launcher name of the product, an absolute path and a
     * parent directory named `bin` or `.bin`. A name that appears anywhere else, such as a directory of the script
     * or an argument of an editor, does not make a harness. The result depends on the arguments only; no file is read.
     *
     * The result lists the processes that are [ProcessSnapshot.unreadable], have a known start time, and are strictly
     * closer to the shell than the match, or all of them without a match: they have no command, so they are no match.
     * A readable match at the same depth is listed first, because it is the process that runs there now.
     *
     * @param windows whether the processes run on Windows, which is a fact of the system that [processes] come from,
     * not of a path. On Windows both `\` and `/` separate the names of a path; elsewhere only `/` does, and a
     * backslash is an ordinary character of a name.
     * @param programs the programs that the user chose for the agents, by their paths: a process whose executable is one of them, or an
     * interpreter that runs one of them as its script, is the harness of that program, whatever the file is named. They are compared like
     * every other path here, so the case of a letter does not count.
     */
    fun detect(
        shellPid: Long,
        processes: Collection<ProcessSnapshot>,
        windows: Boolean,
        programs: Map<String, Harness> = emptyMap(),
    ): HarnessReading {
        val chosen = programs.mapKeys { normalise(it.key, windows) }
        val unreadable = mutableSetOf<ProcessId>()
        var parents = setOf(shellPid)
        var level = processes.filter { it.pid == shellPid }
        var rest = processes.filter { it.pid != shellPid }
        do {
            level
                .sortedBy { it.pid }
                .firstNotNullOfOrNull { process ->
                    identify(process, windows, chosen)?.let { HarnessMatch(it, ProcessId(process.pid, process.startInstant)) }
                }?.let { return HarnessReading(it, unreadable) }
            for (process in level) {
                if (process.unreadable && process.startInstant != null) unreadable.add(ProcessId(process.pid, process.startInstant))
            }
            val (children, others) = rest.partition { it.parentPid in parents }
            parents = children.mapTo(mutableSetOf()) { it.pid }
            level = children
            rest = others
        } while (level.isNotEmpty())
        return HarnessReading(null, unreadable)
    }

    private fun identify(
        process: ProcessSnapshot,
        windows: Boolean,
        chosen: Map<String, Harness>,
    ): Harness? {
        val command = normalise(process.command ?: return null, windows)
        chosen[command]?.let { return it }
        val executable = command.substringAfterLast('/').removeSuffix(".exe")
        harnessCatalogue
            .firstOrNull { signature -> executable in signature.executables || signature.directories.any { it in command } }
            ?.let { return it.harness }
        val written = scriptOf(executable, process.arguments, windows) ?: return null
        chosen[normalise(written, windows)]?.let { return it }
        // The package directory in the path is the evidence, and it comes first for every product. On Windows npm starts
        // a product through its `.cmd` or PowerShell shim, which runs `node "<prefix>\node_modules\<package>\<entry>"`,
        // so the package directory is in the path there too.
        val names = nameComponents(normalise(written, windows))
        val directories = names.joinToString("/", prefix = "/")
        harnessCatalogue.firstOrNull { signature -> signature.packages.any { it in directories } }?.let { return it.harness }
        // Without the package directory, a process shows only the launcher that npm, Homebrew or nvm created in a
        // `bin` directory, or that npx put in `node_modules/.bin` (`node /opt/homebrew/bin/gemini`), so the launcher name
        // in a path that starts with `/` and has such a parent directory is accepted. A relative path is not: the
        // working directory of the process is not known. The rule is for systems other than Windows, where a
        // product is started through the shim above and there is no launcher link to name.
        if (windows || !written.startsWith("/")) return null
        val launcher = names.lastOrNull()?.takeIf { names.getOrNull(names.size - 2) in launcherDirectories } ?: return null
        return harnessCatalogue.firstOrNull { launcher in it.scripts }?.harness
    }

    /**
     * The script that an interpreter runs: the first argument that is not an option and not the value of an option.
     * The argument after `--` is the script. The subcommand `run` of bun is skipped, and the name that follows it is a
     * task of the package when it has no directory, so it is not a script. Null when [executable] is not an
     * interpreter or runs no script, which includes code given on the command line (`--eval`, `--print`, and a short
     * option with `e` or `p` such as `-pe`) and the program that comes from the standard input (a lone `-`).
     */
    private fun scriptOf(
        executable: String,
        arguments: List<String>,
        windows: Boolean,
    ): String? {
        if (executable !in interpreters) return null
        var index = 0
        var afterRun = false
        while (index < arguments.size) {
            val argument = arguments[index]
            val option = argument.substringBefore('=')
            when {
                argument == "-" -> {
                    return null
                }

                argument == "--" -> {
                    return arguments.getOrNull(index + 1)
                }

                option == "--eval" || option == "--print" -> {
                    return null
                }

                option.startsWith("-") && !option.startsWith("--") && option.any { it == 'e' || it == 'p' } -> {
                    return null
                }

                argument in optionsWithValue -> {
                    index += 2
                }

                argument.startsWith("-") -> {
                    index++
                }

                executable == "bun" && argument == "run" && !afterRun -> {
                    afterRun = true
                    index++
                }

                afterRun && '/' !in argument && !(windows && '\\' in argument) -> {
                    return null
                }

                else -> {
                    return argument
                }
            }
        }
        return null
    }

    private fun normalise(
        path: String,
        windows: Boolean,
    ) = (if (windows) path.replace('\\', '/') else path).lowercase()

    private val launcherDirectories = setOf("bin", ".bin")

    // The names of a path without empty parts, `.` and `..`: `/work/node_modules/@google/gemini-cli/../../../server.js`
    // runs `/work/server.js`, not the package, and `tools/..//bin/gemini` is still relative.
    private fun nameComponents(path: String): List<String> {
        val names = mutableListOf<String>()
        for (part in path.split('/')) {
            when {
                part.isEmpty() || part == "." -> Unit
                part == ".." && names.isNotEmpty() && names.last() != ".." -> names.removeLast()
                else -> names += part
            }
        }
        return names
    }
}
