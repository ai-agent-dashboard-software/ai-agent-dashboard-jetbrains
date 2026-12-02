package tools.automatis.aiagentdashboard.agy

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

    object None : AgyQuestionSignals {
        override fun refresh() = 0L

        override fun isAsking(pid: Long) = false

        override fun clear(pid: Long) = Unit
    }
}

/**
 * The state files that the hook script of Antigravity writes, see [HookStateFiles] and [AgyHookLine]. A file whose questions are all
 * answered is deleted ten minutes after its last change; the shell goes on and writes a new one.
 */
internal class AgyStateFiles(
    directory: Path,
    clock: () -> Long = System::currentTimeMillis,
) : HookStateFiles<AgyQuestions>(directory, clock),
    AgyQuestionSignals {
    override val keepAfterEnd = 10 * 60_000L

    override fun newState() = AgyQuestions()

    override fun accept(
        state: AgyQuestions,
        line: String,
    ) {
        AgyHookLine.parse(line)?.let(state::accept)
    }

    override fun reset(state: AgyQuestions) = state.reset()

    override fun view(state: AgyQuestions): Any? = state.snapshot

    override fun isEnded(state: AgyQuestions) = state.isEmpty

    override fun refresh(): Long = readFiles()

    override fun isAsking(pid: Long): Boolean = locked { states -> states.any { it.asks(pid) } }

    override fun clear(pid: Long) = locked { states -> states.forEach { it.clear(pid) } }
}
