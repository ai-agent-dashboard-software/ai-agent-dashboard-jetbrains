package tools.automatis.aiagentdashboard.harness

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.time.Instant
import java.util.Optional
import java.util.stream.Stream

class ProcessTreeReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val started = mutableListOf<Process>()

    // The tests start sleep, sh and true, and copy dash or bash.
    @Before
    fun requireUnixTools() = assumeFalse(System.getProperty("os.name").startsWith("Windows", ignoreCase = true))

    @After
    fun stopStartedProcesses() {
        started.forEach { process ->
            process.descendants().forEach(ProcessHandle::destroyForcibly)
            process.destroyForcibly()
        }
    }

    private fun start(vararg command: String): Process = ProcessBuilder(*command).start().also { started += it }

    private fun treeOf(pid: Long): List<ProcessSnapshot> = ProcessTreeReader.processTreesOf(listOf(pid)).getValue(pid)

    @Test
    fun aChildOfTheProcessIsListedWithItsParentAndItsArguments() {
        val child = start("sleep", "60")

        val snapshot = treeOf(ProcessHandle.current().pid()).single { it.pid == child.pid() }

        assertEquals(ProcessHandle.current().pid(), snapshot.parentPid)
        assertNotNull(snapshot.command)
        assertEquals(listOf("60"), snapshot.arguments)
    }

    @Test
    fun theProcessItselfComesFirstAndItsChildrenFollow() {
        val child = start("sleep", "60")

        val tree = treeOf(ProcessHandle.current().pid())

        assertEquals(ProcessHandle.current().pid(), tree.first().pid)
        assertTrue(tree.drop(1).any { it.pid == child.pid() })
    }

    @Test
    fun aProcessWithoutChildrenIsTheOnlyEntryOfItsTree() {
        val child = start("sleep", "60")

        val tree = treeOf(child.pid())

        assertEquals(listOf(child.pid()), tree.map { it.pid })
        assertEquals(0L, tree.single().parentPid)
    }

    @Test
    fun aGrandchildIsListedWithTheProcessIdOfItsParent() {
        val shell = start("sh", "-c", "sleep 60 & wait")
        val deadline = System.nanoTime() + 10_000_000_000L
        var grandchild: ProcessSnapshot? = null
        while (grandchild == null && System.nanoTime() < deadline) {
            // The shell forks a copy of itself before the copy becomes sleep, so wait for the arguments of sleep.
            grandchild =
                treeOf(shell.pid())
                    .firstOrNull { it.parentPid == shell.pid() && it.arguments == listOf("60") }
            if (grandchild == null) Thread.sleep(20)
        }

        assertNotNull(grandchild)
        val found = grandchild!!
        assertTrue(treeOf(ProcessHandle.current().pid()).any { it.pid == found.pid })
    }

    @Test
    fun theTreesOfSeveralProcessesAreReadTogether() {
        val first = start("sleep", "60")
        val second = start("sleep", "61")

        val trees = ProcessTreeReader.processTreesOf(listOf(first.pid(), second.pid(), first.pid()))

        assertEquals(setOf(first.pid(), second.pid()), trees.keys)
        assertEquals(listOf(first.pid()), trees.getValue(first.pid()).map { it.pid })
        assertEquals(
            listOf("61"),
            trees
                .getValue(second.pid())
                .single()
                .arguments,
        )
    }

    @Test
    fun aProcessThatDoesNotExistGivesAnEmptyList() {
        val finished = start("true")
        finished.waitFor()

        assertTrue(treeOf(finished.pid()).isEmpty())
    }

    @Test
    fun theRootProcessOfTheTreeCanBeTheHarness() {
        val harness = executableNamedClaude()
        // The shell waits for a line that never comes, so it stays the root process without a child until it is stopped.
        val root = startExecutable(harness, "-c", "read line")

        val tree = treeOf(root.pid())

        assertEquals(listOf(root.pid()), tree.map { it.pid })
        val command = tree.single().command.orEmpty()
        assertTrue("the command of the root: $command", command.endsWith("/claude"))
        assertEquals(
            Harness("claude-code", "Claude Code"),
            HarnessDetector.detect(root.pid(), tree, windows = false).match?.harness,
        )
    }

    /**
     * A copy of a shell named claude, which the system reports as the command of the process, as it reports a harness.
     * A link is not enough: Linux reports the file behind a link. A copy of sleep is not enough either: on Ubuntu sleep
     * is one program of a multi-call binary that chooses the program by its own file name. These shells run under any
     * name; /bin/sh is not one of them, because on macOS it starts another shell. The first shell that the host has is
     * copied: Ubuntu and macOS have dash, and Fedora has bash only. macOS stops a copy of one of its own programs because
     * its signature names a system program, so the copy is signed again there without an identity.
     */
    private fun executableNamedClaude(): Path {
        val shells = listOf("/bin/dash", "/bin/bash", "/usr/bin/bash").map { Path.of(it) }
        val shell = shells.firstOrNull { Files.isRegularFile(it) }
        assumeTrue("the host has none of the shells $shells", shell != null)
        val copy = folder.root.toPath().resolve("claude")
        Files.copy(shell!!, copy)
        Files.setPosixFilePermissions(copy, PosixFilePermissions.fromString("rwx------"))
        if (System.getProperty("os.name").startsWith("Mac", ignoreCase = true)) {
            val signing = ProcessBuilder("codesign", "--force", "--sign", "-", copy.toString()).redirectErrorStream(true).start()
            val output = signing.inputStream.bufferedReader().readText()
            assertEquals("codesign: $output", 0, signing.waitFor())
        }
        return copy
    }

    /**
     * Starts [executable], a file that the test made executable, with an empty environment: a shell reads files that the
     * environment names, such as `BASH_ENV`, before its command, and one of them can end the shell before the test reads
     * it. A file system mounted without execution refuses to start the file; the system then denies the execution of a
     * file whose execute bit is set, which is what the test checks, and the test is skipped. Any other failure fails the
     * test.
     */
    private fun startExecutable(
        executable: Path,
        vararg arguments: String,
    ): Process =
        try {
            val builder = ProcessBuilder(executable.toString(), *arguments)
            builder.environment().clear()
            builder.start().also { started += it }
        } catch (e: IOException) {
            val executeBit = PosixFilePermission.OWNER_EXECUTE in Files.getPosixFilePermissions(executable)
            assumeFalse(
                "the temporary directory ${executable.parent} does not allow execution: $e",
                executeBit && !Files.isExecutable(executable),
            )
            throw e
        }

    // A process whose reads can fail, as the JDK fails them when a process ends while it is read.
    private fun fakeProcess(
        pid: Long,
        parent: Long?,
        failingRead: String? = null,
        reportsCommand: Boolean = true,
        alive: Boolean = true,
        command: String = "/bin/p$pid",
    ): ProcessHandle {
        val info =
            java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ProcessHandle.Info::class.java)) { _, method, _ ->
                when (method.name) {
                    "command" -> if (reportsCommand) Optional.of(command) else Optional.empty()
                    "arguments" -> if (reportsCommand) Optional.of(arrayOf("a$pid")) else Optional.empty()
                    "startInstant" -> Optional.of(Instant.ofEpochSecond(pid))
                    else -> Optional.empty<Any>()
                }
            } as ProcessHandle.Info
        return java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ProcessHandle::class.java)) { _, method, _ ->
            if (method.name == failingRead) throw IllegalStateException("the process ended")
            when (method.name) {
                "pid" -> pid
                "parent" -> Optional.ofNullable(parent?.let { fakeProcess(it, null) })
                "info" -> info
                "isAlive" -> alive
                "hashCode" -> pid.hashCode()
                "equals" -> false
                else -> throw UnsupportedOperationException(method.name)
            }
        } as ProcessHandle
    }

    private fun read(
        pids: List<Long>,
        vararg processes: ProcessHandle,
    ) = ProcessTreeReader.processTreesOf(
        pids.toSet(),
        Stream.of(*processes),
    ) { pid -> Optional.ofNullable(processes.firstOrNull { it.pid() == pid }) }

    @Test
    fun aTreeWhoseProcessCannotBeReadHasNoEntryAndTheOthersStay() {
        val trees =
            read(
                listOf(1L, 10L),
                fakeProcess(1, 0),
                fakeProcess(2, 1, failingRead = "info"),
                fakeProcess(10, 0),
                fakeProcess(11, 10),
            )

        assertEquals(setOf(10L), trees.keys)
        assertEquals(listOf(10L, 11L), trees.getValue(10L).map { it.pid })
    }

    @Test
    fun aListedProcessWhoseParentCannotBeReadLeavesNoTreeComplete() {
        val trees = read(listOf(1L), fakeProcess(1, 0), fakeProcess(2, 1, failingRead = "parent"))

        assertTrue(trees.isEmpty())
    }

    @Test
    fun aProcessThatRunsAndCannotBeReadStaysInTheTreeWithoutACommandAndIsMarkedUnreadable() {
        val trees =
            read(
                listOf(1L, 10L),
                fakeProcess(1, 0),
                fakeProcess(2, 1, reportsCommand = false),
                fakeProcess(3, 2),
                fakeProcess(10, 0),
            )

        val tree = trees.getValue(1L)
        assertEquals(listOf(1L, 2L, 3L), tree.map { it.pid })
        assertNull(tree[1].command)
        assertEquals(2L, tree[2].parentPid)
        assertEquals(listOf(false, true, false), tree.map { it.unreadable })
        assertEquals(listOf(false), trees.getValue(10L).map { it.unreadable })
        assertEquals(Instant.ofEpochSecond(2), tree[1].startInstant)
    }

    @Test
    fun aHarnessBelowAnUnreadableProcessIsFoundByTheDetector() {
        val trees =
            read(
                listOf(1L),
                fakeProcess(1, 0),
                fakeProcess(2, 1, reportsCommand = false),
                fakeProcess(3, 2, command = "/Users/someone/.local/bin/claude"),
            )

        val reading = HarnessDetector.detect(1L, trees.getValue(1L), windows = false)

        assertEquals(HarnessMatch(Harness("claude-code", "Claude Code"), ProcessId(3L, Instant.ofEpochSecond(3))), reading.match)
        assertEquals(setOf(ProcessId(2L, Instant.ofEpochSecond(2))), reading.unreadable)
    }

    @Test
    fun aProcessThatEndedStaysInTheTreeWithoutACommandAndWithTheProcessesBelowIt() {
        val trees =
            read(
                listOf(1L),
                fakeProcess(1, 0),
                fakeProcess(2, 1, reportsCommand = false, alive = false),
                fakeProcess(3, 2),
            )

        val tree = trees.getValue(1L)
        assertEquals(listOf(1L, 2L, 3L), tree.map { it.pid })
        assertNull(tree[1].command)
        assertEquals(emptyList<String>(), tree[1].arguments)
        assertEquals(1L, tree[1].parentPid)
        assertEquals("/bin/p3", tree[2].command)
        assertEquals(listOf(false, false, false), tree.map { it.unreadable })
    }
}
