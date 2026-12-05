package tools.automatis.aiagentdashboard.claude

import tools.automatis.aiagentdashboard.hooks.HookStateFiles
import java.nio.file.Path

/** What the terminal tracker asks for the failed turns of Claude Code, which the hook gives besides the session file. */
internal interface ClaudeFailureSignals {
    /** Reads what the hook wrote since the last call. The tracker calls it in the flush that decides the end of a turn, and in the background. */
    fun refresh()

    /** How many turns of the Claude Code process with this id the hook has reported as failed, or 0 when none. */
    fun failures(pid: Long): Int

    object None : ClaudeFailureSignals {
        override fun refresh() = Unit

        override fun failures(pid: Long) = 0
    }
}

/**
 * The state files that the hook script writes: one file for each terminal shell that the IDE started, in the directory, see [HookStateFiles].
 * Each file holds the lines of [ClaudeHookLine] of the Claude Code processes that ran in that shell, one after another, and of the ones that run at the
 * same time in its environment (a `claude -p` that an agent starts inherits the variable). The process that wrote a line is the parent of the hook
 * script, which is Claude Code itself, and each process has a count of its own, so a failure of one never changes the count of another. A process that is
 * not in the terminal tracker as the harness of a terminal has no say.
 *
 * Only the number of the failed turns of each process is kept, for at most [MAX_PROCESSES] processes of a file (the oldest are forgotten): the tracker
 * compares it with what it has seen of the process. The file is deleted a minute after its last change when none of its processes runs. A shell whose
 * Claude Code never fails has no file.
 *
 * @param isAlive whether a process with this id runs
 */
internal class ClaudeStateFiles(
    directory: Path,
    private val isAlive: (Long) -> Boolean = { ProcessHandle.of(it).isPresent },
    clock: () -> Long = System::currentTimeMillis,
) : HookStateFiles<ClaudeStateFiles.Source>(directory, clock),
    ClaudeFailureSignals {
    class Source {
        // In the order of the first failure of each process.
        val failures = LinkedHashMap<Long, Int>()

        fun accept(line: ClaudeHookLine) {
            failures[line.pid] = (failures[line.pid] ?: 0) + 1
            if (failures.size > MAX_PROCESSES) failures.remove(failures.keys.first())
        }
    }

    override val keepAfterEnd = 60_000L

    override fun newState() = Source()

    override fun accept(
        state: Source,
        line: String,
    ) {
        ClaudeHookLine.parse(line)?.let(state::accept)
    }

    override fun reset(state: Source) {
        state.failures.clear()
    }

    override fun view(state: Source): Any? = HashMap(state.failures)

    override fun isEnded(state: Source): Boolean = state.failures.isNotEmpty() && state.failures.keys.none(isAlive)

    override fun refresh() {
        readFiles()
    }

    override fun failures(pid: Long): Int = locked { states -> states.sumOf { it.failures[pid] ?: 0 } }

    private companion object {
        const val MAX_PROCESSES = 64
    }
}
