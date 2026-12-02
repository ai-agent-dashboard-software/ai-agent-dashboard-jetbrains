package tools.automatis.aiagentdashboard.kimi

import tools.automatis.aiagentdashboard.agent.TitleSignal
import tools.automatis.aiagentdashboard.hooks.HookStateFiles
import java.nio.file.Path

/** What the terminal tracker asks for the signal of Kimi Code, which the hooks give instead of a title. */
internal interface KimiSignals {
    /**
     * Reads what the hooks wrote since the last call, and returns the version of the signals: a number that rises each time the signal of some
     * process may have changed. Every caller keeps the version it saw last, so that a change is seen by all the callers that read the same files
     * (the terminal trackers of all the projects), and not by the first one only.
     */
    fun refresh(): Long

    /** What the turn of the Kimi Code process with this id does, or null when no hook of it reported anything. */
    fun signalOf(pid: Long): TitleSignal?

    object None : KimiSignals {
        override fun refresh() = 0L

        override fun signalOf(pid: Long): TitleSignal? = null
    }
}

/**
 * The state files that the hook script writes: one file for each terminal shell that the IDE started, in [directory], which only the
 * IDE of this user writes to. Each file holds the lines of [KimiHookLine] of the Kimi Code processes that ran in that shell, one after
 * another. [refresh] reads what was added to the files, and [signalOf] says what the turn of a process does.
 *
 * The process that wrote a line is the parent of the hook script, which is Kimi Code itself (the hook command starts the script with
 * `exec`, so no shell stays between them). A process is identified by that id, and a line of another id in the file of the same shell
 * is a new Kimi Code process, which starts from nothing, so a Kimi Code that was killed in the middle of a turn leaves nothing behind
 * for the one that follows. A process that is not in the terminal tracker as the harness of a terminal has no say, and so a signal of a
 * process that ended is never shown.
 *
 * The files are read as [HookStateFiles] reads them. The file of a process that ended is deleted a minute after its last change.
 *
 * The signal holds only while the hook script is in place. A script that is gone (another IDE took the hook out of the shared home of Kimi
 * Code, or the user removed it) reports nothing more, so the last line of the file, which may be the start of a question, would stay for
 * good: a process has no signal then, as one without a hook has none. The signal comes back with the script.
 *
 * Thread-safe: the calls are serialised.
 *
 * @param isAlive whether a process with this id runs
 * @param clock the time in milliseconds
 * @param hookInstalled whether the hook script of the plugin is in the home of Kimi Code
 */
internal class KimiStateFiles(
    directory: Path,
    private val isAlive: (Long) -> Boolean = { ProcessHandle.of(it).isPresent },
    clock: () -> Long = System::currentTimeMillis,
    private val hookInstalled: () -> Boolean = { true },
) : HookStateFiles<KimiStateFiles.Source>(directory, clock),
    KimiSignals {
    class Source {
        var pid: Long? = null
        var turn = KimiTurn()

        fun accept(line: KimiHookLine) {
            if (pid != line.parentPid) {
                pid = line.parentPid
                turn = KimiTurn()
            }
            turn.accept(line)
        }
    }

    override val keepAfterEnd = 60_000L

    override fun newState() = Source()

    override fun accept(
        state: Source,
        line: String,
    ) {
        KimiHookLine.parse(line)?.let(state::accept)
    }

    override fun reset(state: Source) {
        state.pid = null
        state.turn = KimiTurn()
    }

    override fun view(state: Source): Any? = state.pid to state.pid?.let { state.turn.signal }

    override fun isEnded(state: Source): Boolean = state.pid?.let { !isAlive(it) } == true

    private var installedSeen = true
    private var installedChanges = 0L

    // The version also rises when the hook comes or goes, because what the readers see changes then although no file did.
    @Synchronized
    override fun refresh(): Long {
        val read = readFiles()
        val installed = hookInstalled()
        if (installed != installedSeen) {
            installedSeen = installed
            installedChanges++
        }
        return read + installedChanges
    }

    @Synchronized
    override fun signalOf(pid: Long): TitleSignal? =
        if (!installedSeen) {
            null
        } else {
            signalOfProcess(pid)
        }

    private fun signalOfProcess(pid: Long): TitleSignal? =
        locked { states ->
            states
                .firstOrNull { it.pid == pid }
                ?.turn
                ?.signal
        }
}
