package tools.automatis.aiagentdashboard.history

import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * A terminal of this IDE as the history needs it, to tell which session runs where.
 *
 * @property id the id of the terminal in the model
 * @property running whether its shell runs
 * @property shellPid the process of its shell, or null when the shell runs elsewhere (WSL, a container) or does not run
 * @property harnessId the harness that runs in the terminal, or that the plugin resumed there, when it is known
 * @property sessionId the session that the plugin knows the harness of the terminal runs: the one that the session file of Claude Code
 * names, or the one that the plugin resumed in the terminal itself; null when unknown
 * @property agentStartedAt when the process of the agent began, in milliseconds, or null when it is not known or the terminal has no agent
 * @property agentDirectory the real path of the working directory of the process of the agent, or null when it is not known; only asked for an agent
 * whose session is not known, see [OwnSessions]
 * @property sessionExact whether [sessionId] was tied to the process of the agent by the agent's own files (the thread of its turn, the conversation that it
 * reports), and not guessed from what the stores show: a session that is exact is never replaced by one of the stores, see [OwnSessions]
 */
internal data class HistoryTerminal(
    val id: String,
    val running: Boolean,
    val shellPid: Long?,
    val harnessId: String?,
    val sessionId: String?,
    val agentStartedAt: Long? = null,
    val agentDirectory: Path? = null,
    val sessionExact: Boolean = false,
)

/**
 * A session that ran in a terminal of this IDE when the tab of the terminal was closed for good. The agent can linger after that: the shell
 * of a closed tab that cannot end (its pty is not drained) keeps the agent as a child, and the agent's live marker names a process that no
 * terminal holds. The record ties the exception to that process, not to the id of the session. It lives in memory only.
 *
 * @property harnessId the harness of the agent
 * @property sessionId the session that the plugin knew the agent ran in the tab
 * @property agentPid the process of the agent, or null when the agent was not seen yet (a session that the plugin resumed, whose agent had
 * not started)
 * @property shellPid the process of the shell of the tab, or null when it had none; a process of the agent's marker that is in its tree is
 * the lingering agent as well
 * @property closedAt when the tab was closed, in milliseconds; the records of one tracker have different times
 */
internal data class ClosedSession(
    val harnessId: String,
    val sessionId: String,
    val agentPid: Long?,
    val shellPid: Long?,
    val closedAt: Long,
)

/** What the history of a project takes from the IDE, which the tests replace. All calls are made off the event dispatch thread. */
internal interface HistoryEnvironment {
    /** The folder of the project as the IDE has it (the base path), or null when the project has none or it is not on this machine. */
    fun folder(): Path?

    /** The terminals of the project. */
    fun terminals(): List<HistoryTerminal>

    /**
     * For each of the shells, the processes of its tree, the shell included. A shell that cannot be read is missing. May throw a
     * [RuntimeException] when the system does not list its processes.
     */
    fun processesUnder(shellPids: List<Long>): Map<Long, Set<Long>>

    /**
     * The sessions that the plugin is opening or restoring now, as harness id and session id: the command was not sent yet, or the agent is
     * not seen yet. They run, for the purposes of the history, in a terminal that is not known yet.
     */
    fun claimed(): Set<Pair<String, String>> = emptySet()

    /** The sessions whose tab was closed in this run of the IDE, see [ClosedSession]. */
    fun closed(): List<ClosedSession> = emptyList()

    /**
     * Tells that the agent of [harnessId] runs the session [sessionId] in the terminal [terminalId], and that the
     * plugin did not know it. It is told again at each look, as long as the plugin did not take it.
     */
    fun sessionFound(
        terminalId: String,
        harnessId: String,
        sessionId: String,
    )

    /**
     * Tells that the agent of [harnessId] in the terminal [terminalId] has no session of its own, as far as the stores show, see [OwnSessions]. It is
     * told again at each look.
     */
    fun noSessionOfItsOwn(
        terminalId: String,
        harnessId: String,
    ) = Unit
}

/**
 * The sessions of one project: what the agents' own stores say of the folder of the project, merged with what runs in the terminals of this
 * IDE.
 *
 * [current] never waits: it gives what the last look found, an empty view before the first one. [refresh] makes a look in the background; a
 * request that comes while a look runs makes one more look after it. A look asks each reader for the [HistoryView.PER_AGENT] newest sessions
 * of the real path of the folder, and keeps the answer of a reader while its stores look as they did ([stamps], which are the modification
 * times of the files that the reader reads) and for no longer than [MAX_AGE_MILLIS]; the running state is made again at each look, because
 * a process ends without any file changing. A reader that throws gives no sessions, and is named once in the log of the IDE.
 *
 * A session runs [Running.HERE] when a terminal holds it: the id that the plugin knows for the terminal is the id of the session, or the
 * process that the agent's live marker names is in the tree of the shell of a terminal (found that way, the id of a session of Kimi Code or
 * Grok goes to [HistoryEnvironment.sessionFound]). The marker of a live process that no terminal holds says [Running.OUTSIDE], unless the
 * process is the one that a closed tab of this IDE had for that session, see [ClosedSession]: it lingers after the close, and the session is
 * closed ([Running.NO]) with the time of the closing, which puts it first in [HistoryView.newest]. A project
 * that has a terminal whose shell runs elsewhere has no history ([HistoryView.ELSEWHERE]): the folders of the agents' stores are those of this machine.
 *
 * @param readers one reader for each agent
 * @param stamps tells for an agent a number that changes when its stores change
 * @param liveness tells whether the process of a live marker still runs
 * @param now the time in milliseconds
 * @param storesExist whether the machine has the folder of the stores of any agent, see [hasStores]
 */
internal class SessionHistory(
    private val readers: List<SessionReader>,
    private val environment: HistoryEnvironment,
    private val stamps: (harnessId: String) -> Long,
    private val liveness: ProcessLiveness,
    private val now: () -> Long,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val storesExist: () -> Boolean = { true },
) {
    private class Read(
        val folder: Path,
        val stamp: Long,
        val at: Long,
        val sessions: List<StoredSession>,
    )

    @Volatile
    private var view = HistoryView.LOADING

    private val reads = HashMap<String, Read>()
    private val complained = HashSet<String>()
    private val firstLookListeners = CopyOnWriteArrayList<() -> Unit>()
    private val firstAskedAt = AtomicLong(0L)
    private val looking = AtomicBoolean(false)
    private val again = AtomicBoolean(false)
    private val order = harnessCatalogue.map { it.harness.id }

    /** What the last look found, [HistoryView.LOADING] before the first one. Never waits. */
    fun current(): HistoryView = view

    /**
     * Calls [listener], once and on the thread that ends the look, when the first look has ended: a look that found sessions, found none, or
     * failed. It is called at once, on the calling thread, when the first look has ended already.
     */
    fun afterFirstLook(listener: () -> Unit) {
        firstLookListeners.add(listener)
        if (!view.loading) fireFirstLook()
    }

    private fun fireFirstLook() {
        if (view.loading) return
        // A listener that was removed by another thread was called by it.
        for (listener in firstLookListeners.toList()) {
            if (!firstLookListeners.remove(listener)) continue
            try {
                listener()
            } catch (e: RuntimeException) {
                LOG.warn("A listener of the first look at the sessions failed", e)
            }
        }
    }

    /**
     * Whether the machine has the folder of the stores of any agent. A machine without one has no sessions, so a menu that opens before the
     * first look need not say that they are loading. A few `stat` calls: call it off the event dispatch thread.
     */
    fun hasStores(): Boolean = storesExist()

    /** Makes a look in the background, now or when the one that runs is done. */
    fun refresh() {
        firstAskedAt.compareAndSet(0L, System.nanoTime())
        again.set(true)
        if (!looking.compareAndSet(false, true)) return
        scope.launch(dispatcher) {
            try {
                while (again.getAndSet(false)) {
                    try {
                        refreshNow()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RuntimeException) {
                        LOG.warn("The history of a project could not be read", e)
                    }
                }
            } finally {
                looking.set(false)
                if (again.get()) refresh()
            }
        }
    }

    /** Makes a look and waits for it. Call it off the event dispatch thread. */
    fun refreshNow() {
        try {
            lookAndNote()
        } finally {
            fireFirstLook()
        }
    }

    private fun lookAndNote() {
        synchronized(this) {
            val first = view.loading
            val started = System.nanoTime()
            try {
                view = look()
            } catch (e: RuntimeException) {
                // A history that could not be read is a history without sessions, not one that is loading for good.
                if (first) view = HistoryView.EMPTY
                throw e
            } finally {
                val now = System.nanoTime()
                val tookMillis = TimeUnit.NANOSECONDS.toMillis(now - started)
                // The first look of a project and every slow look are in the log: they tell whether a menu that opened before the sessions
                // were there waited for the look to be started or for the look itself.
                if (first) {
                    val asked = firstAskedAt.get()
                    val sinceAsked = if (asked == 0L) tookMillis else TimeUnit.NANOSECONDS.toMillis(now - asked)
                    LOG.info("The first look at the sessions of a project took $tookMillis ms, $sinceAsked ms after it was asked for")
                } else if (tookMillis >= SLOW_LOOK_MILLIS) {
                    LOG.info("A look at the sessions of a project took $tookMillis ms")
                }
            }
        }
    }

    private fun look(): HistoryView {
        val folder = realFolder() ?: return HistoryView.ELSEWHERE
        val terminals = environment.terminals()
        // A shell without a process of this machine runs elsewhere, and the stores of the agents here are not the ones of its sessions.
        if (terminals.any { it.running && it.shellPid == null }) return HistoryView.ELSEWHERE
        // The closed tabs are taken with the terminals, before the stores are read: a tab that closes meanwhile asks for one more look.
        val closed = environment.closed()
        val stored = readers.associate { it.harnessId to read(it, folder) }
        val here = Holders(terminals.filter { it.running }, stored.values.flatten(), closed)
        val claimed = environment.claimed()
        val sessions =
            stored.mapValues { (_, list) ->
                list
                    .map { session ->
                        agentSession(session, here.holder(session), claimed, here.closedRecordsOf(session))
                    }.sortedWith(NEWEST_FIRST)
            }
        here.report()
        reportOwnSessions(terminals, stored, folder, here, claimed)
        val byAgent =
            sessions.entries
                .filter { it.value.isNotEmpty() }
                .sortedBy { position(it.key) }
                .associate { it.key to it.value.take(HistoryView.PER_AGENT) }
        // The sessions that were started and then closed: not one that runs, and not one that runs without the history knowing it.
        val unseen = unseenRunning(terminals, sessions)
        val newest =
            sessions.values
                .flatten()
                .filter { it.openable && it !in unseen }
                .sortedWith(CLOSED_LAST_FIRST)
                .take(HistoryView.NEWEST)
        return HistoryView(newest, byAgent)
    }

    // What the stores say of the agents that no marker names: the session that an agent runs, or that it has none. See [OwnSessions].
    private fun reportOwnSessions(
        terminals: List<HistoryTerminal>,
        stored: Map<String, List<StoredSession>>,
        folder: Path,
        here: Holders,
        claimed: Set<Pair<String, String>>,
    ) {
        val holders =
            stored.values.flatten().mapNotNull { session ->
                here.holder(session)?.let {
                    it.id to
                        (session.harnessId to session.sessionId)
                }
            }
        // A session that a terminal holds is no candidate for another, and a terminal that a marker told the session of just now has its answer.
        val held = holders.mapTo(HashSet<Pair<String, String>>()) { it.second } + claimed
        val running = terminals.filter { it.running && it.id !in here.foundTerminals() }
        val answers = OwnSessions.of(running, stored, folder, held)
        for ((terminalId, answer) in answers) {
            val harnessId = running.first { it.id == terminalId }.harnessId ?: continue
            when (answer) {
                is OwnSession.Found -> environment.sessionFound(terminalId, harnessId, answer.sessionId)
                OwnSession.None -> environment.noSessionOfItsOwn(terminalId, harnessId)
            }
        }
    }

    /**
     * The sessions that are very likely running although no marker says so. Codex and Antigravity keep no live marker, so a session that the user
     * started by hand in a terminal has the state [Running.UNKNOWN] while it runs, and would be listed as closed. For each terminal of the project
     * that runs such an agent and whose session the plugin does not know (the plugin did not resume it there), the newest session of that agent
     * with an unknown state is taken for it: it is the one that the terminal most likely runs, because a session that was started has the newest
     * activity. This is a guess, not a fact: a session that the user resumed by hand there, an older one, stays listed as closed, and the newest
     * one is hidden from the part of the closed sessions (it stays in the submenu of its agent, with its state).
     */
    private fun unseenRunning(
        terminals: List<HistoryTerminal>,
        sessions: Map<String, List<AgentSession>>,
    ): Set<AgentSession> {
        val perAgent =
            terminals
                .filter { it.running && it.harnessId != null && SessionIds.forCommand(it.harnessId, it.sessionId) == null }
                .groupingBy { it.harnessId }
                .eachCount()
        return perAgent
            .flatMap { (harnessId, count) ->
                sessions[harnessId].orEmpty().filter { it.running == Running.UNKNOWN && it.closedAt == null }.take(count)
            }.toSet()
    }

    /**
     * The state of one session now, made again at the moment of the click and not taken from the last look, which can be old: the stores
     * are read again, without the cache, for the agent of the session only, and the terminals and the sessions that are being opened are asked
     * again. A session that the reader does not list any more (twenty newer sessions came) has no state of the store, and only the terminals
     * and the openings tell where it runs. It changes nothing in [current]. Call it off the event dispatch thread. The session that was
     * given is returned when the project has no folder here or the reader is unknown.
     */
    fun runningNow(session: AgentSession): AgentSession {
        val reader = readers.firstOrNull { it.harnessId == session.harnessId } ?: return session
        val folder = realFolder() ?: return session
        val terminals = environment.terminals().filter { it.running }
        if (terminals.any { it.shellPid == null }) return session
        val fresh =
            try {
                reader.sessions(folder, HistoryView.PER_AGENT)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        val stored =
            fresh.firstOrNull { it.sessionId == session.sessionId }
                ?: StoredSession(
                    session.harnessId,
                    session.sessionId,
                    session.title,
                    session.directory,
                    session.lastActive,
                    live = null,
                    pid = null,
                )
        val here = Holders(terminals, listOf(stored), environment.closed())
        val result = agentSession(stored, here.holder(stored), environment.claimed(), here.closedRecordsOf(stored))
        here.report()
        return result
    }

    private fun position(harnessId: String): Int = order.indexOf(harnessId).let { if (it < 0) order.size else it }

    private fun realFolder(): Path? =
        try {
            environment.folder()?.toRealPath()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }

    // The answer of the reader for the stores as they are: the one that it gave before when they have not changed.
    private fun read(
        reader: SessionReader,
        folder: Path,
    ): List<StoredSession> {
        val stamp = stamps(reader.harnessId)
        val time = now()
        reads[reader.harnessId]?.takeIf { it.folder == folder && it.stamp == stamp && time - it.at <= MAX_AGE_MILLIS }?.let {
            return it.sessions
        }
        val sessions =
            try {
                reader.sessions(folder, HistoryView.PER_AGENT)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A format that changed is no reason to fail the menu: the agent is left out, and the log names it once, without the text.
                val first = complained.add(reader.harnessId)
                if (first) LOG.info("The sessions of ${reader.harnessId} cannot be read: ${e.javaClass.simpleName}")
                emptyList()
            }
        reads[reader.harnessId] = Read(folder, stamp, time, sessions)
        return sessions
    }

    private fun agentSession(
        session: StoredSession,
        holder: HistoryTerminal?,
        claimed: Set<Pair<String, String>>,
        closed: ClosedRecords,
    ): AgentSession {
        val running =
            when {
                holder != null || (session.harnessId to session.sessionId) in claimed -> {
                    Running.HERE
                }

                session.live == true -> {
                    // A process that outlives the closed tab that ran it (its shell cannot end) is not running in any terminal, and it is not
                    // another application's: only the process that the closed tab had is let go, not the id of the session.
                    if (closed.lingers || (session.pid != null && !liveness.isAlive(session.pid, null))) Running.NO else Running.OUTSIDE
                }

                session.live == false -> {
                    Running.NO
                }

                else -> {
                    Running.UNKNOWN
                }
            }
        return AgentSession(
            session.harnessId,
            session.sessionId,
            session.title,
            session.directory,
            session.lastActive,
            running,
            holder?.id,
            closed.closedAt,
        )
    }

    /** What the closed tabs say of one session: when its tab was closed last, and whether its live process is the one that the tab had. */
    private class ClosedRecords(
        val closedAt: Long?,
        val lingers: Boolean,
    )

    /** Which terminal holds which session. */
    private inner class Holders(
        private val running: List<HistoryTerminal>,
        sessions: List<StoredSession>,
        private val closed: List<ClosedSession>,
    ) {
        private val trees: Map<Long, Set<Long>> =
            if (sessions.none { it.live == true && it.pid != null }) {
                emptyMap()
            } else {
                // The shells of the closed tabs too: the process that a live marker names can be under the one that the closed tab had.
                val shells = (running.mapNotNull { it.shellPid } + closed.mapNotNull { it.shellPid }).distinct()
                if (shells.isEmpty()) {
                    emptyMap()
                } else {
                    try {
                        environment.processesUnder(shells)
                    } catch (_: RuntimeException) {
                        emptyMap()
                    }
                }
            }
        private val found = LinkedHashMap<Pair<String, String>, String>()

        fun closedRecordsOf(session: StoredSession): ClosedRecords {
            val records = closed.filter { it.harnessId == session.harnessId && it.sessionId == session.sessionId }
            val pid = session.pid?.takeIf { session.live == true }
            val lingers =
                pid != null && records.any { it.agentPid == pid || (it.shellPid != null && pid in trees[it.shellPid].orEmpty()) }
            return ClosedRecords(records.maxOfOrNull { it.closedAt }, lingers)
        }

        fun holder(session: StoredSession): HistoryTerminal? {
            running
                .firstOrNull {
                    it.harnessId == session.harnessId &&
                        SessionIds.forCommand(session.harnessId, it.sessionId) == session.sessionId
                }?.let { return it }
            val pid = session.pid?.takeIf { session.live == true } ?: return null
            val terminal = running.firstOrNull { pid in trees[it.shellPid].orEmpty() } ?: return null
            if (SessionIds.forCommand(session.harnessId, terminal.sessionId) != session.sessionId) {
                found.putIfAbsent(terminal.id to session.harnessId, session.sessionId)
            }
            return terminal
        }

        /** The terminals whose session was found by the process in this look. */
        fun foundTerminals(): Set<String> = found.keys.mapTo(HashSet()) { it.first }

        // What the plugin did not know of the terminals that were found by the process.
        fun report() {
            for ((holder, sessionId) in found) environment.sessionFound(holder.first, holder.second, sessionId)
        }
    }

    companion object {
        /**
         * How long the answer of a reader is kept while the files of its stores look the same. A session can change in a way that no file
         * that is watched shows, as a title that an agent rewrites in the file of the session.
         */
        const val MAX_AGE_MILLIS = 30_000L

        // A look that takes this long is written to the log of the IDE.
        private const val SLOW_LOOK_MILLIS = 500L

        private val LOG = logger<SessionHistory>()

        // Newest first; the sessions that were active at the same moment keep an order that does not depend on the order of the stores.
        private val NEWEST_FIRST =
            compareByDescending<AgentSession> { it.lastActive }.thenBy { it.harnessId }.thenBy { it.sessionId }

        // The sessions whose tab was closed in this run of the IDE first, the one that was closed last at the top, and then the others.
        private val CLOSED_LAST_FIRST =
            compareByDescending<AgentSession> { it.closedAt != null }.thenByDescending { it.closedAt ?: 0L }.then(NEWEST_FIRST)
    }
}
