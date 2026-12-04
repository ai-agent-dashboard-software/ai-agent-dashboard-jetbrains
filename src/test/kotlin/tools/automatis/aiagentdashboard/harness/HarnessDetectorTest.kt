package tools.automatis.aiagentdashboard.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * The tests are the specification of what is and is not a harness. The snapshots have the shape that
 * `ProcessHandle.Info` reports: `command` is the executable path, `arguments` leaves out argv[0].
 */
class HarnessDetectorTest {
    private val shellPid = 100L

    private val claudeCode = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")
    private val geminiCli = Harness("gemini-cli", "Gemini CLI")
    private val grok = Harness("grok", "Grok")
    private val kimiCode = Harness("kimi-code", "Kimi Code")
    private val antigravityCli = Harness("antigravity-cli", "Antigravity")

    private fun process(
        pid: Long,
        parentPid: Long,
        command: String?,
        vararg arguments: String,
    ) = ProcessSnapshot(pid, parentPid, command, arguments.toList(), startInstant = started(pid))

    // Every process has the start time that its id says, so a test names a process by its id.
    private fun started(pid: Long): Instant = Instant.ofEpochSecond(pid)

    private fun id(pid: Long) = ProcessId(pid, started(pid))

    /** The harness is the only process under the shell. */
    private fun detectAlone(
        command: String?,
        vararg arguments: String,
    ): Harness? = detect(listOf(process(200, shellPid, command, *arguments)))

    /** The harness is the only process under the shell, and the processes run on Windows. */
    private fun detectOnWindows(
        command: String?,
        vararg arguments: String,
    ): Harness? = HarnessDetector.detect(shellPid, listOf(process(200, shellPid, command, *arguments)), windows = true).match?.harness

    // The processes run on a system that is not Windows unless a test says so.
    private fun detect(processes: Collection<ProcessSnapshot>): Harness? =
        HarnessDetector.detect(shellPid, processes, windows = false).match?.harness

    // Native binaries

    @Test
    fun claudeCodeIsRecognisedByTheLauncherItWasStartedThrough() {
        assertEquals(claudeCode, detectAlone("/Users/someone/.local/bin/claude"))
    }

    @Test
    fun claudeCodeIsRecognisedByTheVersionFileWhereTheSystemReportsTheResolvedPath() {
        assertEquals(claudeCode, detectAlone("/home/someone/.local/share/claude/versions/9.8.7"))
    }

    @Test
    fun codexIsRecognisedByTheLauncher() {
        assertEquals(codex, detectAlone("/Users/someone/.local/bin/codex"))
    }

    @Test
    fun codexIsRecognisedByTheReleaseFileAndByTheHelpersShippedBesideIt() {
        val releaseBin = "/Users/someone/.codex/packages/standalone/releases/0.99.1-aarch64-apple-darwin/bin"

        assertEquals(codex, detectAlone("$releaseBin/codex"))
        assertEquals(codex, detectAlone("$releaseBin/codex-exec-server"))
    }

    @Test
    fun kimiCodeIsRecognisedByItsExecutableWhenItChangedItsProcessTitle() {
        // The new title replaces argv[0], which the JDK does not report, so the arguments are empty.
        assertEquals(kimiCode, detectAlone("/Users/someone/.kimi-code/bin/kimi"))
    }

    @Test
    fun antigravityCliIsRecognisedByItsExecutableName() {
        assertEquals(antigravityCli, detectAlone("/Users/someone/.local/bin/agy"))
    }

    @Test
    fun grokIsRecognisedByTheLauncherAndByTheDownloadedFile() {
        assertEquals(grok, detectAlone("/Users/someone/.local/bin/grok"))
        assertEquals(grok, detectAlone("/Users/someone/.grok/downloads/grok-3.4.5-macos-aarch64"))
    }

    // Harnesses that run as a script of an interpreter

    @Test
    fun geminiCliIsRecognisedFromTheScriptOfNode() {
        val bin = "/Users/someone/.nvm/versions/node/v22.0.0/bin"

        assertEquals(geminiCli, detectAlone("$bin/node", "$bin/gemini"))
    }

    @Test
    fun geminiCliIsRecognisedFromTheScriptInsideItsPackage() {
        val script = "/usr/local/lib/node_modules/@google/gemini-cli/bundle/gemini.js"

        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "--max-old-space-size=4096", script, "--model", "x"))
    }

    @Test
    fun ampIsNoLongerRecognised() {
        val node = "C:\\Program Files\\nodejs\\node.exe"
        val npm = "C:\\Users\\someone\\AppData\\Roaming\\npm"

        assertNull(detectAlone("/opt/homebrew/Cellar/node/24.0.0/bin/node", "/opt/homebrew/bin/amp"))
        assertNull(detectAlone("/opt/homebrew/bin/node", "/opt/homebrew/lib/node_modules/@sourcegraph/amp/dist/main.js"))
        assertNull(detectOnWindows(node, "$npm\\node_modules\\@sourcegraph\\amp\\dist\\main.js"))
        assertNull(detectAlone("/Users/someone/.local/bin/amp"))
    }

    @Test
    fun bunIsReadTheSameWayAsNodeAndItsRunSubcommandIsNotTheScript() {
        val script = "/Users/someone/.bun/bin/gemini"

        assertEquals(geminiCli, detectAlone("/Users/someone/.bun/bin/bun", script))
        assertEquals(geminiCli, detectAlone("/Users/someone/.bun/bin/bun", "run", script))
    }

    @Test
    fun theScriptComesAfterTheNodeOptionsThatTakeAValue() {
        val script = "/Users/someone/.nvm/versions/node/v22.0.0/bin/gemini"

        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "--require", "/Users/someone/setup.js", script))
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "-r", "dotenv/config", "--import", "x.mjs", script))
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "--loader", "ts-node/esm", script))
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "--require=/Users/someone/setup.js", script))
    }

    @Test
    fun aValueOfANodeOptionNamedAfterAHarnessIsNotTheScript() {
        assertNull(detectAlone("/usr/local/bin/node", "-r", "./gemini", "app.js"))
        assertNull(detectAlone("/usr/local/bin/node", "--import", "gemini", "/Users/someone/projects/tool/app.js"))
    }

    @Test
    fun theValueOfAnotherNodeOptionIsNotTheScript() {
        assertNull(detectAlone("/usr/local/bin/node", "--conditions", "gemini", "server.js"))
        assertNull(detectAlone("/usr/local/bin/node", "-C", "gemini", "/Users/someone/projects/tool/server.js"))
        assertNull(detectAlone("/usr/local/bin/node", "--input-type", "module", "--env-file", "gemini", "server.js"))
    }

    @Test
    fun theLettersOfAnAttachedOptionValueDoNotMakeEvalFlags() {
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "-r=./preload.cjs", "/usr/local/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "-pe=1", "/usr/local/bin/gemini"))
    }

    @Test
    fun theProgramFromTheStandardInputIsNotAScript() {
        assertNull(detectAlone("/usr/local/bin/node", "-", "gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "-", "/Users/someone/bin/gemini"))
    }

    @Test
    fun theArgumentAfterTwoDashesIsTheScript() {
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "--", "/Users/someone/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "--"))
    }

    @Test
    fun aTaskOfBunWithoutADirectoryIsNotAScript() {
        assertNull(detectAlone("/Users/someone/.bun/bin/bun", "run", "gemini"))
        assertEquals(geminiCli, detectAlone("/Users/someone/.bun/bin/bun", "run", "/Users/someone/.bun/bin/gemini"))
    }

    @Test
    fun nodeThatEvaluatesCodeRunsNoScript() {
        assertNull(detectAlone("/usr/local/bin/node", "-e", "require('x')", "/Users/someone/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "--print", "1", "/Users/someone/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "--eval", "/Users/someone/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "--eval=0", "/Users/someone/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "--print=1", "/Users/someone/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "-pe", "1", "/Users/someone/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "-p", "/Users/someone/bin/gemini"))
    }

    @Test
    fun pythonIsNotAnInterpreterOfAnyHarness() {
        assertNull(detectAlone("/usr/bin/python3", "-m", "gemini"))
        assertNull(detectAlone("/usr/bin/python3.12", "/Users/someone/bin/gemini"))
    }

    // A script with the launcher name of a product is the product when its path is absolute and its directory is `bin`

    @Test
    fun theLauncherOfHomebrewAndOfNvmIsRecognisedByItsNameAndItsBinDirectory() {
        assertEquals(geminiCli, detectAlone("/opt/homebrew/Cellar/node/24.0.0/bin/node", "/opt/homebrew/bin/gemini"))
        assertEquals(
            geminiCli,
            detectAlone("/Users/someone/.nvm/versions/node/v26.5.1/bin/node", "/Users/someone/.nvm/versions/node/v26.5.1/bin/gemini"),
        )
    }

    @Test
    fun aRelativeScriptWithTheNameOfALauncherIsNotThatProduct() {
        assertNull(detectAlone("/usr/local/bin/node", "./gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "../bin/gemini"))
    }

    @Test
    fun anAbsoluteScriptWhoseDirectoryIsNotBinIsNotThatProduct() {
        assertNull(detectAlone("/usr/local/bin/node", "/Users/someone/work/tools/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "/usr/local/sbin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "/Users/someone/bin/tools/gemini"))
    }

    @Test
    fun aScriptInABinDirectoryWithAnotherFileNameIsNotAProduct() {
        assertNull(detectAlone("/usr/local/bin/node", "/usr/local/bin/geminix"))
        assertNull(detectAlone("/usr/local/bin/node", "/usr/local/bin/gemini-tools"))
        assertNull(detectAlone("/usr/local/bin/node", "/usr/local/bin/server.js"))
    }

    // The launcher name counts only where the system is not Windows. On Windows npm starts a product through its shim,
    // with the package directory in the path of the script.
    @Test
    fun aWindowsPathIsNotRecognisedByTheLauncherName() {
        val node = "C:\\Program Files\\nodejs\\node.exe"

        assertNull(detectOnWindows(node, "C:\\Users\\someone\\bin\\gemini"))
        assertNull(detectOnWindows(node, "C:/Users/someone/.bin/gemini"))
        assertNull(detectOnWindows("\\\\server\\tools\\node.exe", "\\\\server\\tools\\bin\\gemini"))
        assertNull(detectOnWindows(node, "\\workspace\\bin\\gemini"))
        assertNull(detectOnWindows(node, "/usr/local/bin/gemini"))
    }

    @Test
    fun aPathOfAnotherSystemThanWindowsIsReadWithTheSlashAsTheOnlySeparator() {
        assertNull(detectAlone("/usr/bin/node", "\\fixtures/bin/gemini"))
        assertNull(detectAlone("/usr/bin/node", "C:/fixtures/.bin/gemini"))
        assertNull(detectAlone("/usr/bin/node", "/work/@google\\gemini-cli\\server.js"))
        assertNull(detectAlone("/usr/bin/node", "/work/node_modules/@google\\gemini-cli/bundle/gemini.js"))
        assertNull(detectAlone("/usr/local/bin/node", "/usr/local\\bin/gemini"))
        assertEquals(geminiCli, detectAlone("/usr/bin/node", "/work/node_modules/@google/gemini-cli/dist/main.js"))
    }

    @Test
    fun aWindowsPathWithThePackageDirectoryIsRecognisedWithAnySeparators() {
        val node = "C:\\Program Files\\nodejs\\node.exe"
        val npm = "C:\\Users\\someone\\AppData\\Roaming\\npm"

        assertEquals(geminiCli, detectOnWindows(node, "$npm\\node_modules\\@google\\gemini-cli\\bundle\\gemini.js"))
        assertEquals(geminiCli, detectOnWindows(node, "C:/Users/someone/AppData/Roaming/npm/node_modules/@google/gemini-cli/dist/main.js"))
        val shareNode = "\\\\server\\tools\\node.exe"
        assertEquals(geminiCli, detectOnWindows(shareNode, "//server/share/node_modules\\@google\\gemini-cli\\dist\\main.js"))
        assertEquals(geminiCli, detectOnWindows(node, "\\\\server\\share\\node_modules\\@google\\gemini-cli\\dist\\main.js"))
    }

    @Test
    fun theMatchNamesTheProcessThatIsTheHarness() {
        val processes =
            listOf(
                process(200, shellPid, "/usr/bin/zsh"),
                process(300, 200, "/Users/someone/.local/bin/claude"),
                process(400, 300, "/Users/someone/.local/bin/codex"),
            )

        assertEquals(HarnessMatch(claudeCode, id(300)), HarnessDetector.detect(shellPid, processes, windows = false).match)
    }

    private fun unreadable(
        pid: Long,
        parentPid: Long,
        startInstant: Instant? = started(pid),
    ) = ProcessSnapshot(pid, parentPid, null, emptyList(), unreadable = true, startInstant = startInstant)

    @Test
    fun theReadingListsTheUnreadableProcessesThatAreStrictlyCloserToTheShellThanTheMatch() {
        val processes =
            listOf(
                process(200, shellPid, "/usr/bin/zsh"),
                unreadable(210, shellPid),
                unreadable(300, 200),
                process(400, 300, "/Users/someone/.local/bin/codex"),
                unreadable(500, 400),
            )

        val reading = HarnessDetector.detect(shellPid, processes, windows = false)

        // Codex (depth 3) is the match; the unreadable process below it (500) is farther from the shell.
        assertEquals(HarnessMatch(codex, id(400)), reading.match)
        assertEquals(setOf(id(210), id(300)), reading.unreadable)
    }

    @Test
    fun withoutAMatchTheReadingListsEveryUnreadableProcess() {
        val processes = listOf(process(200, shellPid, "/usr/bin/zsh"), unreadable(300, 200), unreadable(400, 300))

        val reading = HarnessDetector.detect(shellPid, processes, windows = false)

        assertNull(reading.match)
        assertEquals(setOf(id(300), id(400)), reading.unreadable)
    }

    @Test
    fun anUnreadableProcessAtTheDepthOfTheMatchIsNotListedSoTheReplacementShows() {
        val processes =
            listOf(
                process(200, shellPid, "/usr/bin/zsh"),
                unreadable(300, 200),
                process(310, 200, "/Users/someone/.local/bin/codex"),
            )

        val reading = HarnessDetector.detect(shellPid, processes, windows = false)

        assertEquals(HarnessMatch(codex, id(310)), reading.match)
        assertEquals(emptySet<ProcessId>(), reading.unreadable)
    }

    @Test
    fun anUnreadableProcessWithoutAStartTimeIsNotListed() {
        val processes = listOf(process(200, shellPid, "/usr/bin/zsh"), unreadable(300, 200, startInstant = null))

        assertEquals(emptySet<ProcessId>(), HarnessDetector.detect(shellPid, processes, windows = false).unreadable)
    }

    @Test
    fun aProcessThatEndedWithoutACommandIsNotListedAsUnreadable() {
        val reading = HarnessDetector.detect(shellPid, listOf(process(200, shellPid, null)), windows = false)

        assertEquals(emptySet<ProcessId>(), reading.unreadable)
    }

    @Test
    fun aPathThatLeavesTheBinDirectoryThroughDoubleDotsIsNotThatProduct() {
        assertNull(detectAlone("/usr/local/bin/node", "/usr/local/bin/../tools/gemini"))
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "/usr/local/lib/../bin/gemini"))
    }

    @Test
    fun aPathThatLeavesThePackageThroughDoubleDotsIsNotThatProduct() {
        assertNull(detectAlone("/usr/local/bin/node", "/work/node_modules/@google/gemini-cli/../../../server.js"))
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "/work/node_modules/x/../@google/gemini-cli/./dist/main.js"))
    }

    @Test
    fun theLauncherThatNpxPutsInNodeModulesBinIsRecognised() {
        val bin = "/Users/someone/.npm/_npx/0123abcd/node_modules/.bin"

        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "$bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "$bin/tool"))
        assertNull(detectAlone("/usr/local/bin/node", "/Users/someone/.npm/_npx/0123abcd/node_modules/.cache/gemini"))
    }

    @Test
    fun repeatedSeparatorsDoNotChangeWhetherAPathIsAbsolute() {
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "/usr/local/bin//gemini"))
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "/usr//local/./bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "tools/..//bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "./bin//gemini"))
    }

    @Test
    fun theProductOfThePackageDirectoryWinsOverTheLauncherName() {
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "/work/node_modules/@google/gemini-cli/bin/gemini"))
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "/work/node_modules/@google/gemini-cli/bin/tool"))
    }

    @Test
    fun aScriptInsideThePackageIsRecognisedWhateverItsNameAndDirectory() {
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "/usr/local/lib/node_modules/@google/gemini-cli/dist/main.js"))
        assertEquals(geminiCli, detectAlone("/usr/local/bin/node", "/x/node_modules/@google/gemini-cli/bundle/gemini.js"))
    }

    @Test
    fun geminiCliThatRestartedItselfIsTheOuterProcess() {
        val node = "/Users/someone/.nvm/versions/node/v22.0.0/bin/node"
        val script = "/Users/someone/.nvm/versions/node/v22.0.0/bin/gemini"
        val processes =
            listOf(
                process(200, shellPid, node, script),
                process(201, 200, node, "--max-old-space-size=4096", script),
            )

        assertEquals(geminiCli, detect(processes))
    }

    // Windows paths

    @Test
    fun windowsExecutablesAreRecognisedWithBackslashesCaseAndExtension() {
        assertEquals(claudeCode, detectOnWindows("C:\\Users\\someone\\.local\\bin\\Claude.EXE"))
        assertEquals(claudeCode, detectOnWindows("C:\\Users\\someone\\.local\\share\\claude\\versions\\9.8.7.exe"))
    }

    @Test
    fun windowsNodeScriptInsideThePackageIsRecognised() {
        val script = "C:\\Users\\someone\\AppData\\Roaming\\npm\\node_modules\\@google\\gemini-cli\\bundle\\gemini.js"

        assertEquals(geminiCli, detectOnWindows("C:\\Program Files\\nodejs\\node.exe", script))
    }

    // The agent name of two products

    @Test
    fun theAgentAliasOfGrokIsRecognisedByItsDirectory() {
        assertEquals(grok, detectAlone("/Users/someone/.grok/bin/agent"))
    }

    @Test
    fun anAgentExecutableThatNothingIdentifiesIsNotAHarness() {
        assertNull(detectAlone("/Users/someone/.local/bin/agent"))
        assertNull(detectAlone("/usr/local/bin/agent", "--help"))
    }

    // Look-alikes

    @Test
    fun anInterpreterAloneIsNotAHarness() {
        assertNull(detectAlone("/usr/local/bin/node"))
        assertNull(detectAlone("/usr/bin/python3", "-m", "http.server"))
        assertNull(detectAlone("/usr/local/bin/node", "--version"))
    }

    @Test
    fun aScriptThatOnlyHasAHarnessNameInItsDirectoryIsNotAHarness() {
        assertNull(detectAlone("/usr/local/bin/node", "/Users/someone/projects/claude/server.js"))
        assertNull(detectAlone("/usr/local/bin/node", "/Users/someone/gemini/index.js"))
        assertNull(detectAlone("/usr/local/bin/node", "/Users/someone/work/@google/gemini-cli-notes/build.js"))
    }

    @Test
    fun aHarnessNameAfterTheScriptIsAnArgumentAndNotTheScript() {
        assertNull(detectAlone("/usr/local/bin/node", "/Users/someone/projects/tool/server.js", "/Users/someone/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/node", "--inspect", "/Users/someone/projects/tool/server.js", "gemini"))
    }

    @Test
    fun anEditorOrViewerThatOpensAFileNamedAfterAHarnessIsNotAHarness() {
        assertNull(detectAlone("/usr/bin/vim", "/Users/someone/.local/bin/claude"))
        assertNull(detectAlone("/usr/bin/less", "/Users/someone/notes/codex"))
        assertNull(detectAlone("/usr/bin/grep", "-r", "grok", "/Users/someone/.grok/bin"))
    }

    @Test
    fun anExecutableWhoseNameOnlyContainsAHarnessNameIsNotAHarness() {
        assertNull(detectAlone("/usr/local/bin/claude-notes"))
        assertNull(detectAlone("/usr/local/bin/mycodex"))
    }

    @Test
    fun nativeExecutablesNamedGeminiAndAmpAreNotCataloguedBecauseNoOneSawThem() {
        assertNull(detectAlone("/usr/local/bin/gemini"))
        assertNull(detectAlone("/usr/local/bin/amp"))
    }

    @Test
    fun aFileInTheDirectoryOfAHarnessThatIsNotItsProgramIsNotAHarness() {
        assertNull(detectAlone("/Users/someone/.local/share/claude/config/helper"))
        assertNull(detectAlone("/Users/someone/.codex/sessions/viewer"))
        assertNull(detectAlone("/Users/someone/.grok/hooks/notify.sh"))
    }

    @Test
    fun theNodeProcessOfNpmExecIsNotAHarnessWhenItsTitleHidesTheArguments() {
        // The title "npm exec @google/gemini-cli" replaced argv[0]; the area of the arguments is left empty.
        assertNull(detectAlone("/usr/local/bin/node", ""))
    }

    // The tree

    @Test
    fun nothingIsReportedUnderAShellThatRunsOnlyOrdinaryPrograms() {
        val processes =
            listOf(
                process(200, shellPid, "/usr/bin/git", "status"),
                process(201, shellPid, "/usr/bin/vim", "notes.txt"),
                process(202, shellPid, "/usr/local/bin/node", "/Users/someone/projects/tool/server.js"),
                process(203, 202, "/bin/sh", "-c", "tsc --watch"),
            )

        assertNull(detect(processes))
    }

    @Test
    fun noProcessesGiveNoHarness() {
        assertNull(detect(emptyList()))
    }

    @Test
    fun aProcessWithoutInformationIsSkipped() {
        val processes =
            listOf(
                process(200, shellPid, null),
                process(201, shellPid, "/Users/someone/.local/bin/codex"),
            )

        assertNull(detect(processes.take(1)))
        assertEquals(codex, detect(processes))
    }

    @Test
    fun aHarnessBelowOrdinaryProgramsIsFound() {
        val processes =
            listOf(
                process(200, shellPid, "/bin/sh", "-c", "run.sh"),
                process(201, 200, "/usr/bin/env", "bash", "run.sh"),
                process(202, 201, "/Users/someone/.local/bin/claude"),
            )

        assertEquals(claudeCode, detect(processes))
    }

    @Test
    fun theShallowestOfNestedHarnessesIsReported() {
        val processes =
            listOf(
                process(202, 201, "/Users/someone/.local/bin/codex"),
                process(201, 200, "/Users/someone/.local/bin/claude"),
                process(200, shellPid, "/bin/zsh"),
            )

        assertEquals(claudeCode, detect(processes))
    }

    @Test
    fun anOuterHarnessWithHelperChildrenIsReported() {
        val processes =
            listOf(
                process(200, shellPid, "/Users/someone/.local/bin/claude"),
                process(201, 200, "/usr/local/bin/node", "npm exec @playwright/mcp@latest"),
                process(202, 201, "/bin/sh", "-c", "playwright-mcp"),
                process(203, 202, "/usr/local/bin/node", "/Users/someone/.npm/_npx/x/node_modules/.bin/playwright-mcp"),
                process(204, 200, "/Users/someone/.local/bin/codex", "mcp-server"),
            )

        assertEquals(claudeCode, detect(processes))
    }

    @Test
    fun amongHarnessesAtTheSameDepthTheLowestProcessIdWins() {
        val processes =
            listOf(
                process(300, shellPid, "/Users/someone/.local/bin/codex"),
                process(250, shellPid, "/Users/someone/.local/bin/claude"),
                process(400, shellPid, "/Users/someone/.local/bin/agy"),
            )

        assertEquals(claudeCode, detect(processes))
    }

    @Test
    fun aHarnessThatReplacedTheShellItselfIsReported() {
        val processes = listOf(process(shellPid, 1, "/Users/someone/.local/bin/claude"))

        assertEquals(claudeCode, detect(processes))
    }

    @Test
    fun processesThatDoNotDescendFromTheShellAreIgnored() {
        val processes =
            listOf(
                process(50, 1, "/Users/someone/.local/bin/codex"),
                process(90, 50, "/bin/zsh"),
                process(150, 90, "/Users/someone/.local/bin/claude"),
                process(300, 1, "/Users/someone/.local/bin/agy"),
            )

        assertNull(detect(processes))
    }

    // Programs that the user chose

    private fun detectWith(
        programs: Map<String, Harness>,
        command: String?,
        vararg arguments: String,
        windows: Boolean = false,
    ): Harness? =
        HarnessDetector
            .detect(shellPid, listOf(process(200, shellPid, command, *arguments)), windows, programs)
            .match
            ?.harness

    @Test
    fun aProgramThatTheUserChoseIsTheHarnessWhateverItsFileIsNamed() {
        val programs = mapOf("/opt/tools/my-agent" to claudeCode)

        assertEquals(claudeCode, detectWith(programs, "/opt/tools/my-agent"))
        assertNull("without the choice it is no harness", detectAlone("/opt/tools/my-agent"))
        assertNull("another file in the same place is not", detectWith(programs, "/opt/tools/other-agent"))
    }

    @Test
    fun theComparisonOfAChosenProgramIgnoresTheCaseLikeTheRestOfTheDetector() {
        assertEquals(codex, detectWith(mapOf("/Opt/Tools/My-Agent" to codex), "/opt/tools/my-agent"))
    }

    @Test
    fun aChosenProgramOnWindowsIsFoundWithEitherSeparator() {
        val programs = mapOf("C:\\Tools\\my-agent.exe" to grok)

        assertEquals(grok, detectWith(programs, "c:/tools/my-agent.exe", windows = true))
        assertEquals(grok, detectWith(programs, "C:\\Tools\\my-agent.exe", windows = true))
    }

    @Test
    fun aChosenProgramThatAnInterpreterRunsIsTheHarnessToo() {
        val programs = mapOf("/opt/tools/gemini-wrapper.js" to geminiCli)

        assertEquals(geminiCli, detectWith(programs, "/usr/local/bin/node", "/opt/tools/gemini-wrapper.js", "--flag"))
        assertNull(detectWith(programs, "/usr/local/bin/node", "/opt/tools/another.js"))
    }

    @Test
    fun aChosenProgramNeverTakesAnotherProcessForTheHarness() {
        val programs = mapOf("/opt/tools/my-agent" to kimiCode)

        assertNull(detectWith(programs, "/usr/bin/vim", "/opt/tools/my-agent"))
        assertNull(detectWith(programs, "/usr/bin/tail", "-f", "/opt/tools/my-agent"))
    }
}
