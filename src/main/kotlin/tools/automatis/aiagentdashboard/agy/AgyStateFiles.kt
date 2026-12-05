package tools.automatis.aiagentdashboard.agy

import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.hooks.HookStateFiles
import java.nio.file.Path

/** What the terminal tracker asks for the questions of Antigravity, which the hook gives besides the title. */
internal interface AgyQuestionSignals {
    /**
     * Reads what the hook wrote since the last call, and returns the version of the signals: a number that rises each time the answer of
     * [isAsking] may have changed. Every caller keeps the version it saw last.
     */
    fun refresh(): Long

    /** Whether the Antigravity process with this id has asked the user a question that is not answered yet. */
    fun isAsking(pid: Long): Boolean

    /** The turn of the process ended: a question that is still open is no longer open. */
    fun clear(pid: Long)

    /**
     * How many turns of the Antigravity process with this id the hook has reported as ended with an error, or 0 when none. The count is as
     * of the last [refresh]. It can fall, when a state file is deleted or replaced; the tracker only compares it with what it saw.
     */
    fun failures(pid: Long): Int = 0

    /**
     * The conversation that the Antigravity [process] runs now, as its title script reported it in the last [refresh], or null when it reported none.
     * A line that is older than the process is of another process that had the same id.
     */
    fun conversation(process: ProcessId): String? = null

    object None : AgyQuestionSignals {
        override fun refresh() = 0L

        override fun isAsking(pid: Long) = false

        override fun clear(pid: Long) = Unit
    }
}

/**
 * The state files that the hook script of Antigravity writes, see [HookStateFiles] and [AgyHookLine]. A file whose questions are all
 * answered is deleted ten minutes after its last change, and its failed turns are forgotten with it; the shell goes on and writes a new one.
 */
internal class AgyStateFiles(
    directory: Path,
    clock: () -> Long = System::currentTimeMillis,
) : HookStateFiles<AgyStateFiles.Source>(directory, clock),
    AgyQuestionSignals {
    /** What the lines of one file say: the open questions, the failed turns and the conversations. */
    class Source {
        val questions = AgyQuestions()
        val failures = AgyFailures()
        val conversations = AgyConversations()

        fun accept(line: AgyHookLine) {
            questions.accept(line)
            failures.accept(line)
            conversations.accept(line)
        }
    }

    override val keepAfterEnd = 10 * 60_000L

    override fun newState() = Source()

    override fun accept(
        state: Source,
        line: String,
    ) {
        AgyHookLine.parse(line)?.let(state::accept)
    }

    override fun reset(state: Source) {
        state.questions.reset()
        state.failures.reset()
        state.conversations.reset()
    }

    override fun view(state: Source): Any? = Triple(state.questions.snapshot, state.failures.snapshot, state.conversations.snapshot)

    override fun isEnded(state: Source) = state.questions.isEmpty

    override fun refresh(): Long = readFiles()

    override fun isAsking(pid: Long): Boolean = locked { states -> states.any { it.questions.asks(pid) } }

    override fun clear(pid: Long) = locked { states -> states.forEach { it.questions.clear(pid) } }

    override fun failures(pid: Long): Int = locked { states -> states.sumOf { it.failures.of(pid) } }

    override fun conversation(process: ProcessId): String? =
        locked { states ->
            // The newest line of the files that name the process. A line that is older than the process (the clock of the line is in whole seconds, so a
            // second of slack) is of a process that had the same id before.
            val began = process.startInstant?.epochSecond
            states
                .mapNotNull { it.conversations.of(process.pid) }
                .filter { seen -> began == null || seen.time == null || seen.time >= began - 1 }
                .maxByOrNull { it.time ?: 0L }
                ?.id
        }
}
