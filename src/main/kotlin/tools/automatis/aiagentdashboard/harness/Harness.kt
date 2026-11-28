package tools.automatis.aiagentdashboard.harness

/**
 * An AI coding harness that runs in a terminal.
 *
 * @param id stable lower-case key
 * @param productName the short name of the product, as a row of the terminal tree shows it
 */
data class Harness(
    val id: String,
    val productName: String,
)

/**
 * How the processes of one [harness] look in a [ProcessSnapshot]. All text is lower case with `/` as separator;
 * [HarnessDetector] normalises a process the same way before it compares.
 *
 * @param executables file names of the executable, without `.exe`
 * @param directories directories that hold only the program of the harness: any executable inside one is the harness
 * @param scripts file names of the script that an interpreter runs, for a harness that is a script: the launcher that
 * npm, Homebrew or nvm put in a `bin` directory, and npx in `node_modules/.bin`. A Unix script path that starts with `/`,
 * has such a name and a parent directory named `bin` or `.bin` is the harness. On Windows only [packages] counts: npm
 * starts a product there through its shim, with the package directory in the path
 * @param packages directories of the package of such a script: a script in one of them is the harness
 */
internal class HarnessSignature(
    val harness: Harness,
    val executables: Set<String> = emptySet(),
    val directories: List<String> = emptyList(),
    val scripts: Set<String> = emptySet(),
    val packages: List<String> = emptyList(),
)

/**
 * The harnesses that are recognised. Each of them was seen on a real process, except where a comment says
 * otherwise. The product names are the short names that the rows of the terminal tree show.
 */
internal val harnessCatalogue =
    listOf(
        // The launcher is a link into the versions directory; a system that resolves links reports the version file.
        HarnessSignature(
            Harness("claude-code", "Claude Code"),
            executables = setOf("claude"),
            directories = listOf("/.local/share/claude/versions/"),
        ),
        // The launcher links to a release directory that also holds the helper programs of the harness.
        HarnessSignature(
            Harness("codex", "Codex"),
            executables = setOf("codex"),
            directories = listOf("/.codex/packages/"),
        ),
        // A script of node. It restarts itself as a second node process with the same script. A process shows the
        // launcher that npm, Homebrew or nvm created (`node .../bin/gemini`), so a script with this name in a directory
        // named `bin` or `.bin` is reported as this harness, also when it is another script that has the same name. Not verified
        // on a running process: the launcher shape was checked on an installed package.
        HarnessSignature(
            Harness("gemini-cli", "Gemini CLI"),
            scripts = setOf("gemini"),
            packages = listOf("/@google/gemini-cli/"),
        ),
        // The launcher and the program `agent` are links to the same download. The launcher was seen on a real process
        // as a single executable without arguments under the shell.
        HarnessSignature(
            Harness("grok", "Grok"),
            executables = setOf("grok"),
            directories = listOf("/.grok/bin/", "/.grok/downloads/"),
        ),
        // The process changes its own title, so the arguments of the process are not reliable; the executable is.
        // Seen on a real process as a single executable without arguments under the shell.
        HarnessSignature(
            Harness("kimi-code", "Kimi Code"),
            executables = setOf("kimi"),
        ),
        // Seen on a real process: the executable under the shell, with node and dart helper processes below it.
        HarnessSignature(
            Harness("antigravity-cli", "Antigravity"),
            executables = setOf("agy"),
        ),
        // A script of node. A process shows the launcher that npm or Homebrew created (`node /opt/homebrew/bin/amp`),
        // so a script with this name in a directory named `bin` or `.bin` is reported as this harness, also when it is
        // another script that has the same name. Not verified on a running process: the launcher shape was checked on an
        // installed package.
        HarnessSignature(
            Harness("amp", "Amp"),
            scripts = setOf("amp"),
            packages = listOf("/@sourcegraph/amp/"),
        ),
    )
