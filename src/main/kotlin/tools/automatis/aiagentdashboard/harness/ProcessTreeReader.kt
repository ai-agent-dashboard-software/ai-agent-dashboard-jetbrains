package tools.automatis.aiagentdashboard.harness

import java.util.Optional
import java.util.stream.Stream

/** Reads the processes under a process from the operating system, through the JDK only. */
object ProcessTreeReader {
    private const val UNKNOWN_PARENT = 0L

    /** Whether the processes that this reader reads run on Windows: they run on the system of the IDE, which the JDK names. */
    val isWindows: Boolean = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    /**
     * Returns the tree of each process in [pids]: the process followed by its descendants, in breadth-first order. The
     * process itself has the parent id 0, because nothing above it belongs to the tree and a parent read costs a
     * snapshot of all processes on Windows. An unknown pid has an empty tree. The parent of a listed process is read
     * once for all trees, and the information of a process is read only for the processes of the trees. Throws a
     * [RuntimeException] when the JDK cannot list the processes, which happens on macOS when the list grows while the
     * JDK reads it; the caller tells that apart from an empty tree.
     *
     * Only the list of processes is one snapshot of the process table. The parent and the information of each
     * process are read afterwards, one process at a time, so a process can end between the reads. A process that
     * ended has a null command and no arguments, and one whose parent is unknown has the parent id 0; a process that
     * ended in the middle of the tree therefore cuts its subtree off the tree. That is a normal reading. A process
     * that still runs and has no command cannot be read, for example a process of another user: it stays in the
     * tree with a null command, so the processes below it stay connected, and its snapshot is marked [ProcessSnapshot.unreadable]. When the JDK throws while it reads a
     * process of a tree, the tree is incomplete: the result has no entry for its pid, and it has no entry at all when
     * the parent of a listed process cannot be read, because that process may belong to any tree. The next reading is
     * whole again.
     *
     * On Windows the JDK takes a snapshot of all processes for each parent it reads, so the candidates there are the
     * descendants of the requested processes only, and the parents are read for them alone.
     *
     * Some Windows runtimes do not report the arguments of a process. Their snapshots then have an empty argument
     * list, and a harness that runs as a script of an interpreter cannot be recognised there.
     */
    fun processTreesOf(pids: Collection<Long>): Map<Long, List<ProcessSnapshot>> {
        val roots = pids.toCollection(LinkedHashSet())
        val candidates =
            if (isWindows) {
                roots.stream().flatMap { pid -> ProcessHandle.of(pid).map(ProcessHandle::descendants).orElseGet { Stream.empty() } }
            } else {
                ProcessHandle.allProcesses()
            }
        return processTreesOf(roots, candidates, ProcessHandle::of)
    }

    /** Builds the trees of [pids] from the [candidates] that may belong to them. */
    internal fun processTreesOf(
        pids: Set<Long>,
        candidates: Stream<ProcessHandle>,
        handleOf: (Long) -> Optional<ProcessHandle>,
    ): Map<Long, List<ProcessSnapshot>> {
        val children = HashMap<Long, MutableList<ProcessHandle>>()
        try {
            candidates.forEach { handle ->
                handle.parent().ifPresent { parent ->
                    children.getOrPut(parent.pid()) { mutableListOf() } +=
                        handle
                }
            }
        } catch (_: RuntimeException) {
            return emptyMap()
        }
        val trees = LinkedHashMap<Long, List<ProcessSnapshot>>()
        for (pid in pids) {
            try {
                trees[pid] = handleOf(pid).map { root -> treeOf(root, children) }.orElse(emptyList())
            } catch (_: RuntimeException) {
                // The JDK throws when a process ends while it is read: this tree is read again by the next pass.
            }
        }
        return trees
    }

    private fun treeOf(
        root: ProcessHandle,
        children: Map<Long, List<ProcessHandle>>,
    ): List<ProcessSnapshot> {
        val visited = mutableSetOf(root.pid())
        val queue = ArrayDeque<Pair<ProcessHandle, Long>>()
        queue.add(root to UNKNOWN_PARENT)
        val processes = mutableListOf<ProcessSnapshot>()
        while (queue.isNotEmpty()) {
            val (handle, parentPid) = queue.removeFirst()
            val info = handle.info()
            val command = info.command().orElse(null)
            processes +=
                ProcessSnapshot(
                    handle.pid(),
                    parentPid,
                    command,
                    info
                        .arguments()
                        .orElse(null)
                        ?.asList()
                        .orEmpty(),
                    // A process that runs and has no command cannot be read; one that has ended is a normal reading.
                    unreadable = command == null && handle.isAlive,
                    startInstant = info.startInstant().orElse(null),
                )
            for (child in children[handle.pid()].orEmpty()) {
                if (visited.add(child.pid())) queue.addLast(child to handle.pid())
            }
        }
        return processes
    }
}
