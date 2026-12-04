package tools.automatis.aiagentdashboard.terminal

import tools.automatis.aiagentdashboard.agent.AgentObservation
import tools.automatis.aiagentdashboard.agent.AgentStateMachine
import tools.automatis.aiagentdashboard.agent.AgentTitle
import tools.automatis.aiagentdashboard.agent.AgyTitles
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionMemory
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.agent.TitleSignal
import tools.automatis.aiagentdashboard.agy.AgyQuestionSignals
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.history.ClosedSession
import tools.automatis.aiagentdashboard.history.HistoryTerminal
import tools.automatis.aiagentdashboard.kimi.KimiSignals
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import java.util.UUID

/**
 * Follows the terminals of a [TerminalSource] and publishes the list of them each time it changes.
 *
 * A terminal that appears or closes is published at once. A change of a title or a state is published after
 * [schedule] ran the flush: changes that come before the flush runs make one publication with the latest values,
 * and no list is published when it equals the one published last. Event callbacks can run on any thread.
 *
 * The harness of a terminal comes from a detection pass over the terminals that have a shell. The passes run on the
 * job that [poll] starts, which exists only while some terminal has a shell. A pass reads the processes outside the
 * lock, and it drops the result for a terminal whose shell changed or that closed meanwhile. A terminal without a
 * shell has no harness.
 *
 * @param publish receives an immutable list; it is called under the tracker's lock, so the lists arrive in order
 * @param schedule runs the task it gets once, later; closing the result cancels the task. The task suspends while it waits
 * @param poll runs the task it gets now and again after each period, off the event dispatch thread, never twice at the
 * same time; closing the result stops it
 * @param harnessesOf reads the processes under the shells of one pass, which takes time, and returns a
 * [HarnessReading] for each shell. A shell that is missing from the result could not be read, and it keeps its
 * harness. It throws a [RuntimeException] when the processes cannot be read at all; the pass then leaves the harness
 * of every terminal as it is. For a shell that was read, the harness of its terminal is the closest to the shell of
 * two candidates, and none when there is no candidate:
 * - the match among the readable processes;
 * - the harness that the terminal has, when the process that supplied it runs under the same shell but cannot be
 * read (it is in [HarnessReading.unreadable], with the same id and start time): it still runs, and only its details
 * are hidden. It wins only when it is strictly closer to the shell than the match.
 * The terminal remembers the process of the harness. The process belongs to the shell that it was read under: another
 * shell, a terminal that is not running and a terminal without a shell drop both.
 *
 * The [AgentState] of a terminal comes from [AgentStateMachine], which the tracker feeds each time it looks at the terminals:
 * after a title or a state changed (the flush), after a detection pass, and when the focused terminal changes. A look reads
 * the application title of each terminal that runs a harness whose title says something, see [AgentTitle]. The session file
 * of Claude Code, which [sessionStatus] reads, tells whether the harness asks or waits for a shell that it started, which its
 * title does not. A look after a detection pass reads it for every Claude Code terminal.
 *
 * Whether the user was looking when work ended is decided at the moment the title changed, not at the look that publishes it: a
 * title that leaves the mark of work is observed once when the event arrives, and the terminal that loses the keyboard focus is
 * observed before the focus is cleared, and each notes whether the terminal had the focus. So a turn that ends while the user is in
 * the terminal is never Finished, also when the user leaves before the flush. A working title begins a new turn at the moment it is
 * observed, and that drops the pending end, the note of the user and the reads of the turn before. A harness that replaces another
 * (`exec` keeps the id and the start time) starts from nothing: its state, file and pending end are not those of the one it replaced,
 * and the title that is on the terminal then counts for it by the table of [AgentTitle.countsForReplacement]: it counts only if the title
 * changed after the one that went was last confirmed by a detection pass (a change of the state, of the shell or of the name of the tab is not that), and not when
 * the patterns of both harnesses classify it as work, which is the spinner that Grok and Codex share. A title that does not count
 * leaves the replacement in the idle look, as a harness seen for the first time, until the title changes.
 * A look reads the file of a Claude Code terminal only if its harness is active and its title observation of that look is not
 * Working, because the file says nothing about a turn that goes on; the same observation serves the evaluation and the plan.
 *
 * The rule of a look, in two steps. The first, under the lock, publishes what needs no session file: the harnesses that the pass
 * found, and the states that the titles give. A Claude Code terminal whose state needs its file keeps the state it had, a turn that
 * ended stays Working, and a process that is seen for the first time shows the idle look, which claims nothing. The second step reads
 * the files of the terminals that need it, all of them at once and inside one deadline, so that blocked files delay the look once
 * and not once for each terminal, and then commits the outcomes under the lock. The commit does not depend on the order in which the
 * looks ended or the reads came; four rules keep a late outcome from changing what a newer one has settled:
 * - Every outcome of a read of a session file has a marker, also a read that gave nothing in time, see [SessionMemory]. It is taken
 *   when the worker BEGINS the read, or when the caller gives up, and not when the look planned the read. The newest usable result
 *   wins, and a failed attempt never moves the marker that usable results are compared with, so a slow read cannot bring back an
 *   older status, a failure cannot discard a usable result that began before it, and a read that waited for its file cannot lose
 *   against one that began before it; a failed attempt counts toward the expiry of a `shell` only if it is later than the newest
 *   usable result. When the harness works again, every attempt that had begun is dropped, so a read of an earlier turn never settles
 *   a later one.
 * - The end of a turn is a pending end, one record for each terminal in Working whose title left the mark of work. The record
 *   has a generation, which the flush that is scheduled for it carries, and a flush resolves only the pending ends that it
 *   captured in its snapshot and whose file it read, and that are not newer than its own generation. A pending end that comes
 *   after the snapshot stays pending, and its terminal stays in Working, until a flush that was scheduled after it, which runs
 *   after the full delay of [schedule], captures it and reads its file.
 * - A pending end is decided only by a read that began after the deciding flush started, which is after the delay: the settled
 *   read, which the flush itself asks for, or a read that began even later. The status that a read gave before, which the cache may
 *   still hold, never decides it. When no such read gave a usable result, the end is the fallback, Your Turn.
 * - The pending end remembers whether the user looked: whether the terminal had the keyboard focus when the end was first seen,
 *   or got it at any moment until the end is resolved. A turn that the user saw is never Finished; it is the idle look.
 * The cache of the status serves the ordinary idle look, which is the plain agent icon or the clock, and nothing else.
 *
 * The title of Claude Code leaves the mark of work a moment before the file says `waiting` or `shell`, and a file can lead the
 * title as well, so the end of a turn is never decided at the first look that sees it, but by the flush that follows after the full
 * delay: Your Turn when the settled read says `waiting`, and otherwise the end of the turn, which is Finished, or the idle look
 * when the user looked. Whether a shell that the harness started in the background still runs (`shell`) does not change that
 * decision, and only decides what is shown once the user has looked: the state machine shows the clock in place of the plain agent
 * icon while the file says `shell`. A clock needs a status `shell` that a read confirmed lately: after two reads in a row without a
 * usable result it is dropped, and the row goes quietly back to the plain agent icon. Without a usable settled read the end of a
 * turn is Your Turn, because nothing tells a question from a finished task.
 *
 * The session id of Claude Code is the one that the newest usable read of the session file of its process gave, see [SessionMemory]. It is
 * published with the terminal, and it is the only thing of the file that the tracker keeps besides the status.
 *
 * The state of Kimi Code does not come from its title but from its hooks, see [KimiSignals]: the hook script of the plugin writes the events of
 * its turn into a file that the IDE named for the shell, and [kimi] reads them. The signal is that of the Kimi Code process that the terminal
 * runs, so the end of a process that was killed in the middle of a turn leaves nothing behind. [pollKimi] runs the reading while some terminal
 * runs Kimi Code, and a change that it finds is a change of the terminal as a change of the title is: observed at once and published after the flush.
 * A Kimi Code without a hook has no signal and is idle, as before.
 *
 * Antigravity keeps its state in the title, see [AgentTitle], and its hook adds one thing the title does not say: that the agent asks the user
 * a question with its question tool, while the title still says Working. [agy] tells it, by the Antigravity process that the terminal runs, and
 * a question that is open turns the Working of the title into Asks. It changes nothing else: Asks of the title stays, a title that says the agent
 * rests ends the question, and an Antigravity without the hook is shown by its title alone. [pollAgy] runs the reading of the hook files like
 * [pollKimi].
 *
 * The session of Kimi Code and of Grok changes inside the process (`/new`, a switch of the session), and their live markers name the one that runs
 * now. The tracker reads no marker itself: after each detection pass that sees one of these agents it calls [followSessions], which asks the session
 * history of the project to look, and the history tells the tracker the session of the process, see [sessionFound]. Codex and Antigravity keep
 * no marker that names the session of a process, so the session that the plugin knows for them is the one that it resumed.
 *
 * @param followSessions called outside the lock after a detection pass in which a terminal runs Kimi Code or Grok, and after a terminal was closed
 * @param clock the time in milliseconds, which stamps the closing of a tab
 * @param sessionStatus the outcome of a read of the session file of each of the Claude Code processes, in their order: the status and
 * the session id, or no status when the file is not usable or no read gave a result in time, with the marker that orders it. It reads files, so the
 * tracker calls it outside the lock, and it suspends the caller and does not block a thread while it waits
 */
class TerminalTracker internal constructor(
    private val source: TerminalSource,
    private val publish: (List<TerminalEntry>) -> Unit,
    private val schedule: (task: suspend () -> Unit) -> AutoCloseable,
    private val poll: (task: suspend () -> Unit) -> AutoCloseable,
    private val harnessesOf: (shellPids: List<Long>) -> Map<Long, HarnessReading>,
    private val sessionStatus: suspend (List<ProcessId>) -> List<ReadResult>,
    private val kimi: KimiSignals = KimiSignals.None,
    private val pollKimi: (task: suspend () -> Unit) -> AutoCloseable = { AutoCloseable {} },
    private val agy: AgyQuestionSignals = AgyQuestionSignals.None,
    private val pollAgy: (task: suspend () -> Unit) -> AutoCloseable = { AutoCloseable {} },
    private val followSessions: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Tracked(
        val id: String,
        val handle: TerminalHandle,
    ) {
        val registrations = mutableListOf<AutoCloseable>()

        /** The harness that the last successful read found with the process that is it, and the shell it was read under. */
        var harness: HarnessMatch? = null
            private set
        var harnessShellPid: Long? = null
            private set

        var agent = AgentStateMachine()
            private set

        /** What is known of the session file of the Claude Code process of the terminal; a new one for another process. */
        var session = SessionMemory()
            private set

        /**
         * The session that the plugin resumed in this terminal, as the id of the harness and the id of the session, or null: see
         * [TerminalTracker.sessionOpened]. It belongs to the process that the harness has when it is first seen, see [openedProcess], and is
         * dropped with it.
         */
        var opened: Pair<String, String>? = null
            private set

        /**
         * The session that the agent of this terminal ran when the shell of the terminal went away (it exited, or the tab is closing), as it
         * was seen before the harness was dropped with the shell; null while the terminal has an agent or had none. A tab that closes then is
         * still the tab of that session, see [TerminalTracker.closedSessions].
         */
        var lastAgent: Held? = null

        /** The session that the agent of the terminal runs now and the process that is it, or null when the plugin does not know a session. */
        fun held(): Held? {
            val match = harness ?: return null
            val id = match.harness.id
            val sessionId =
                session.sessionId.takeIf { id == AgentTitle.CLAUDE_CODE } ?: opened?.takeIf { it.first == id }?.second ?: return null
            return Held(id, sessionId, match.process.pid, harnessShellPid)
        }

        /** The process of the agent that resumed [opened], or null while that agent is not seen yet. */
        private var openedProcess: ProcessId? = null

        // The readings of the shell since [opened] was taken that found no agent. The first of them can have begun before the command was sent.
        private var unanswered = 0

        /** Takes the session that was resumed in the terminal, to be given to the agent that starts there. */
        fun resumed(
            harnessId: String,
            sessionId: String,
        ) {
            opened = harnessId to sessionId
            openedProcess = null
            unanswered = 0
        }

        /**
         * The history found the session that the agent of the terminal runs, by its process. Returns whether the terminal changed: it does
         * not for an agent of another harness than [harnessId], nor for a terminal without an agent, and not for the session it has.
         */
        fun found(
            harnessId: String,
            sessionId: String,
        ): Boolean {
            val match = harness?.takeIf { harnessId == it.harness.id } ?: return false
            if (opened == harnessId to sessionId && openedProcess == match.process) return false
            opened = harnessId to sessionId
            openedProcess = match.process
            unanswered = 0
            return true
        }

        // The agent that resumed the session is the first agent of that harness that is seen after the command was sent. It is no other one: not
        // an agent of another harness, not the agent that the user starts after that one ended or was replaced, and not one that starts after
        // the resume failed (the command was not found, the agent found no conversation and ended before a reading saw it): when
        // [READINGS_FOR_AGENT] readings of the shell in a row found no agent, nothing runs the session, and it is forgotten.
        private fun followOpened(match: HarnessMatch?) {
            val session = opened ?: return
            val process = openedProcess
            when {
                process == null -> {
                    if (match != null) {
                        if (match.harness.id == session.first) openedProcess = match.process else opened = null
                    } else if (++unanswered >= READINGS_FOR_AGENT) {
                        opened = null
                    }
                }

                match?.process != process -> {
                    opened = null
                    openedProcess = null
                }
            }
        }

        /** The end of a turn that waits for the flush that decides it, or null. It is dropped with the process. */
        var pendingEnd: PendingEnd? = null

        /** The signal of the title at the last observation, or null when there was none. See [TerminalTracker.observe]. */
        var signal: TitleSignal? = null

        /** Whether the terminal had the keyboard focus when the title last left the mark of work: the user was looking at the end. */
        var endSeen = false

        /** The id of the harness that the terminal last had, to tell a harness that replaces another; it is an id, never a title. */
        private var lastHarnessId: String? = null

        /**
         * Whether the title of the terminal changed since the last detection pass that confirmed a harness in it: a title that comes after
         * that moment was written after the harness that was there was last seen. Only a change of the title sets it, see
         * [TerminalHandle.onTitleChanged]; a change of the state or of the shell does not.
         */
        var titleRewrittenSinceConfirmation = false

        /**
         * Set when a harness replaces another one in the terminal and the title that is on the terminal cannot be taken for the new one's
         * ([AgentTitle.countsForReplacement]), and cleared by the next change of the title. Until then the new one shows the idle look,
         * as a harness seen for the first time. It holds no title: only the fact that the title has not changed since.
         */
        var awaitsTitle = false

        /**
         * Sets the harness of the terminal and the shell it was read under. What the tracker knows of the harness that is gone, its
         * state, its file and its end of work, is dropped with it, so that it never reaches another one: another process, and also
         * another harness in the same process, as when a process replaces itself with another program (`exec`) and keeps its id.
         */
        fun setHarness(
            match: HarnessMatch?,
            shellPid: Long?,
        ) {
            if (match?.process != harness?.process || match?.harness?.id != harness?.harness?.id) {
                agent = AgentStateMachine()
                session = SessionMemory()
                pendingEnd = null
                signal = null
                endSeen = false
            }
            val id = match?.harness?.id
            if (id != null) {
                val outgoing = lastHarnessId
                if (outgoing != null && outgoing != id) {
                    awaitsTitle = !AgentTitle.countsForReplacement(titleRewrittenSinceConfirmation, handle.applicationTitle, id, outgoing)
                }
                lastHarnessId = id
                titleRewrittenSinceConfirmation = false
            }
            if (match != null) lastAgent = null
            harness = match
            harnessShellPid = shellPid
            followOpened(match)
        }

        /** A new turn begins: everything that belongs to the turn before it is dropped, and the reads that began before say nothing of it. */
        fun newTurn() {
            endSeen = false
            pendingEnd = null
            session.forget()
            session.markTurn()
        }
    }

    /** A session that an agent runs in a terminal, with the process of the agent and the shell it was seen under. */
    private class Held(
        val harnessId: String,
        val sessionId: String,
        val agentPid: Long?,
        val shellPid: Long?,
    )

    /**
     * The end of the turn of a terminal, which a flush decides. [generation] is the one of the flush that was scheduled for it, and a
     * flush decides only pending ends that are not newer than it. [seen] says that the user looked at the terminal since the end
     * was first seen, or before.
     */
    private class PendingEnd(
        val generation: Long,
        var seen: Boolean,
    )

    /** A session read that a look makes: the file of [process], the [memory] that takes its outcome, and the end that it decides. */
    private class ReadPlan(
        val process: ProcessId,
        val memory: SessionMemory,
        val end: PendingEnd?,
    )

    private val lock = Any()
    private val tracked = mutableListOf<Tracked>()
    private val claims = HashSet<Pair<String, String>>()
    private val closed = ArrayList<ClosedSession>()
    private var appearance: AutoCloseable? = null
    private var flush: AutoCloseable? = null
    private var endGeneration = 0L
    private var detection: AutoCloseable? = null
    private val kimiPoll = HookPoll(KIMI_CODE, kimi::refresh, pollKimi)
    private val agyPoll = HookPoll(ANTIGRAVITY, agy::refresh, pollAgy)
    private var focused: String? = null
    private var published: List<TerminalEntry>? = null
    private var started = false
    private var disposed = false

    /**
     * Subscribes to the source, lists its terminals, and publishes the first list. A second call does nothing, and
     * so does a call after [dispose].
     */
    fun start() {
        synchronized(lock) {
            if (started || disposed) return
            appearance = source.onTerminalAppeared(::add)
            source.terminals().forEach(::add)
            started = true
            refresh()
        }
    }

    /**
     * The live terminal with that id, or null for an unknown id and for a terminal that closed: a closed terminal is no
     * longer tracked. The caller uses the handle outside the lock, because focusing runs platform code.
     */
    fun terminal(terminalId: String): TerminalHandle? = synchronized(lock) { tracked.firstOrNull { it.id == terminalId }?.handle }

    /** The id of the live terminal that holds [component], or null when none does. Call it on the event dispatch thread. */
    fun terminalHolding(component: Component): String? = synchronized(lock) { tracked.firstOrNull { it.handle.holds(component) }?.id }

    /** The id of the live terminal of [handle], or null when the handle is not one of a terminal that is tracked. */
    fun idOf(handle: TerminalHandle): String? = synchronized(lock) { tracked.firstOrNull { it.handle === handle }?.id }

    /**
     * Tells the tracker that the plugin resumed the session [sessionId] of the harness [harnessId] in the terminal of [handle], see
     * [SessionOpener]: the entry of that terminal gets the id once the agent of that harness runs in it, which is the id that the restore of
     * the agents stores. Does nothing for a handle that is not tracked.
     */
    fun sessionOpened(
        handle: TerminalHandle,
        harnessId: String,
        sessionId: String,
    ) {
        synchronized(lock) {
            if (disposed) return
            tracked.firstOrNull { it.handle === handle }?.resumed(harnessId, sessionId)
        }
    }

    /**
     * The session that the plugin resumed in the terminal with that id, as the id of the harness and the id of the session, or null: for an
     * unknown terminal, for a terminal in which the plugin resumed none, and when the agent that resumed it is gone.
     */
    fun openedSession(terminalId: String): Pair<String, String>? =
        synchronized(lock) { tracked.firstOrNull { it.id == terminalId }?.opened }

    /**
     * Tells the tracker that the history found, by the process, that the agent of the harness [harnessId] in the terminal with that id runs
     * the session [sessionId], which the plugin did not know: the entry gets the id once, as for a session that the plugin resumed
     * itself, and the restore of the agents resumes that session. It counts for the agent that runs now, and is gone with it. Does nothing for
     * an unknown terminal and for a terminal whose agent is of another harness.
     */
    fun sessionFound(
        terminalId: String,
        harnessId: String,
        sessionId: String,
    ) {
        synchronized(lock) {
            if (disposed) return
            // The harness that the terminal publishes counts: a process that does not run in the shell it was read under has none.
            val terminal = tracked.firstOrNull { it.id == terminalId }?.takeIf { harnessOf(it)?.id == harnessId } ?: return
            if (terminal.found(harnessId, sessionId)) publishIfChanged()
        }
    }

    /**
     * The terminals as the history of the project needs them, see [HistoryTerminal]: where each shell runs, and which session the plugin
     * knows each agent runs. Claude Code gives its session by its session file; any agent that the plugin resumed gives the session that it
     * resumed, also before the agent is seen.
     */
    internal fun historyTerminals(): List<HistoryTerminal> =
        synchronized(lock) {
            tracked.map { terminal ->
                val harness = harnessOf(terminal)
                val claude = harness?.id == AgentTitle.CLAUDE_CODE
                val opened = terminal.opened
                val own = terminal.session.sessionId.takeIf { claude }
                HistoryTerminal(
                    terminal.id,
                    terminal.handle.state == TerminalState.RUNNING,
                    terminal.handle.shellPid,
                    if (own != null) harness?.id else opened?.first ?: harness?.id,
                    own ?: opened?.second,
                )
            }
        }

    /**
     * Takes the session for one opening: the history menu opening it in a new tab, or the restore resuming it in a tab. Returns false, and
     * takes nothing, when the session runs here already (a terminal resumed it, or its session file says so), or an opening of it is
     * under way: a second opening would resume the same session twice. [releaseSession] gives it back, when the line was sent or the
     * opening failed.
     */
    fun claimSession(
        harnessId: String,
        sessionId: String,
    ): Boolean =
        synchronized(lock) {
            val key = harnessId to sessionId
            val runsHere =
                tracked.any {
                    it.opened == key ||
                        (harnessId == AgentTitle.CLAUDE_CODE && harnessOf(it)?.id == harnessId && it.session.sessionId == sessionId)
                }
            !runsHere && claims.add(key)
        }

    /** Gives back a session that [claimSession] took. */
    fun releaseSession(
        harnessId: String,
        sessionId: String,
    ) {
        synchronized(lock) { claims.remove(harnessId to sessionId) }
    }

    /** The sessions that [claimSession] took and nobody has given back, as harness id and session id. */
    internal fun claimedSessions(): Set<Pair<String, String>> = synchronized(lock) { claims.toSet() }

    /**
     * The sessions whose tab was closed for good, oldest first, at most [MAX_CLOSED] of them, in memory only: the session that the plugin knew the
     * agent of the tab ran (see [historyTerminals]), the process of the agent, the shell of the tab and the time of the closing. A tab that moves
     * to the editor area is no closed tab. The history takes the session of a record out of the processes that run outside this IDE when its
     * live marker names the process of the record, which can outlive the tab for a long time.
     */
    internal fun closedSessions(): List<ClosedSession> = synchronized(lock) { closed.toList() }

    /** Tells the tracker which of its terminals has the keyboard focus, or null when none has. */
    fun focusedTerminalChanged(terminalId: String?) {
        synchronized(lock) {
            if (focused == terminalId) return
            // The title of the terminal that loses the focus may have changed before its flush: it is observed while the terminal still
            // has the focus, so that the end of a turn that came while the user looked is not taken for one that came after.
            tracked.firstOrNull { it.id == focused }?.let(::observe)
            focused = terminalId
        }
        // A change of the focus reads no file, so it commits at once.
        commit(emptyList(), emptyList(), null)
    }

    /** Releases every registration, cancels the pending flush, and ends all publication. */
    fun dispose() {
        synchronized(lock) {
            disposed = true
            appearance?.close()
            flush?.close()
            detection?.close()
            kimiPoll.close()
            agyPoll.close()
            tracked.forEach { it.registrations.forEach(AutoCloseable::close) }
            tracked.clear()
        }
    }

    private fun add(handle: TerminalHandle) {
        synchronized(lock) {
            if (disposed || tracked.any { it.handle === handle }) return
            val terminal = Tracked(UUID.randomUUID().toString(), handle)
            tracked += terminal
            terminal.registrations += handle.onTitleChanged { titleRewritten(terminal) }
            terminal.registrations += handle.onChanged { changed(terminal) }
            terminal.registrations += handle.onClosed { remove(terminal) }
            refresh()
        }
    }

    private fun remove(terminal: Tracked) {
        synchronized(lock) {
            if (disposed || !tracked.remove(terminal)) return
            terminal.registrations.forEach(AutoCloseable::close)
            noteClosed(terminal)
            refresh()
        }
        // The sessions of the history change with the tab: a menu that opens right after the close must have them.
        followSessions()
    }

    // The session of the closed tab, which is the one that its agent ran, also when the shell went away first and the agent was dropped with it.
    // The caller holds the lock.
    private fun noteClosed(terminal: Tracked) {
        val handle = terminal.handle
        val held =
            terminal.held() ?: terminal.lastAgent ?: terminal.opened?.let { Held(it.first, it.second, null, handle.shellPid) } ?: return
        // The times differ, so that the order of the closings does not depend on the clock.
        val at = maxOf(clock(), (closed.lastOrNull()?.closedAt ?: Long.MIN_VALUE) + 1)
        closed += ClosedSession(held.harnessId, held.sessionId, held.agentPid, held.shellPid ?: handle.shellPid, at)
        if (closed.size > MAX_CLOSED) closed.removeAt(0)
    }

    // The title changed: it was written after the harness that was there was last confirmed, and it counts for a harness that replaced it.
    // This comes before the change itself, which is noted by [changed].
    private fun titleRewritten(terminal: Tracked) {
        synchronized(lock) {
            terminal.awaitsTitle = false
            terminal.titleRewrittenSinceConfirmation = true
        }
    }

    // A title or a state changed: the moment of the change is the moment that counts for whether the user was looking, so the title is
    // observed now, and the flush that publishes it comes later.
    private fun changed(terminal: Tracked) {
        synchronized(lock) {
            if (disposed) return
            observe(terminal)
            if (flush != null) return
            scheduleFlushAfterDelay()
        }
    }

    // The flush carries the generation of the newest pending end at this moment, so it can decide the ends that are not newer. The
    // caller holds the lock.
    private fun scheduleFlushAfterDelay() {
        val generation = endGeneration
        flush = schedule { flush(generation) }
    }

    private suspend fun flush(generation: Long) {
        // A flush that was replaced meanwhile by one for a newer end does not take the place of the one that replaced it.
        synchronized(lock) { if (endGeneration == generation) flush = null }
        look(generation)
    }

    /** Drops the harness of a terminal without a shell, runs the detection job while some terminal has a shell, and publishes. */
    private fun refresh() {
        tracked.forEach {
            if (it.handle.shellPid == null) {
                // The agent goes with the shell, but the tab that closes later was its tab.
                it.held()?.let { held -> it.lastAgent = held }
                it.setHarness(null, null)
            }
        }
        val needed = tracked.any { it.handle.shellPid != null }
        if (needed && detection == null) {
            detection = poll(::detect)
        } else if (!needed) {
            detection?.close()
            detection = null
        }
        kimiPoll.update()
        agyPoll.update()
        publishIfChanged()
    }

    /**
     * The reading of the hook files of one harness, which runs while some terminal runs that harness. It reads outside the lock, and a change of
     * what the hooks say is the change of each terminal that runs the harness.
     */
    private inner class HookPoll(
        private val harnessId: String,
        private val refreshFiles: () -> Long,
        private val start: (task: suspend () -> Unit) -> AutoCloseable,
    ) {
        private var polling: AutoCloseable? = null
        private var version = 0L

        // Called under the lock.
        fun update() {
            val runs = tracked.any { harnessOf(it)?.id == harnessId }
            if (runs && polling == null) {
                polling = start(::read)
            } else if (!runs) {
                close()
            }
        }

        // Called under the lock.
        fun close() {
            polling?.close()
            polling = null
        }

        private suspend fun read() {
            val now = refreshFiles()
            synchronized(lock) {
                if (disposed || now == version) return
                version = now
                tracked.filter { harnessOf(it)?.id == harnessId }.forEach(::changed)
            }
        }
    }

    /** One detection pass. It runs on the detection job, never under the lock while it reads the processes. */
    private suspend fun detect() {
        val shells = synchronized(lock) { tracked.mapNotNull { terminal -> terminal.handle.shellPid?.let { terminal to it } } }
        // A read that fails says nothing about the harness: the terminal keeps the one it has until a later pass reads it.
        val found =
            try {
                harnessesOf(shells.map { it.second }.distinct())
            } catch (_: RuntimeException) {
                emptyMap()
            }
        val followed =
            synchronized(lock) {
                if (disposed) return
                for ((terminal, pid) in shells) {
                    val reading = found[pid]
                    if (reading != null && terminal in tracked && terminal.handle.shellPid == pid) apply(terminal, pid, reading)
                }
                tracked.any { harnessOf(it)?.id in FOLLOWED_SESSION_HARNESSES }
            }
        look(null)
        if (followed) followSessions()
    }

    /**
     * Looks at the agent of every terminal and publishes, by the rule of the class, in two steps. The first, under the lock, publishes
     * what needs no session file: the harnesses, and the states from the titles. A Claude Code terminal whose state needs its file keeps
     * the state it had, and a turn that ended stays Working, until the second step. The second reads the files of one batch, which are
     * all the Claude Code terminals after a detection pass, and after the flush of [generation] the terminals whose pending end that
     * flush decides, and then commits their outcomes. A detection pass has no generation.
     */
    private suspend fun look(generation: Long?) {
        // The flush settles after its delay: a read that decides a pending end must have begun after this moment.
        val settledFloor = generation?.let { ReadMarkers.latest() }
        val plans =
            synchronized(lock) {
                if (disposed) return
                val plans =
                    tracked.mapNotNull { terminal ->
                        // One observation of the title serves the evaluation of the terminal and the plan of its read.
                        val signal = observe(terminal)
                        val plan = planOf(terminal, signal, generation)
                        updateAgent(terminal, signal, null, awaitsFile = plan != null)
                        plan
                    }
                refresh()
                plans
            }
        if (plans.isEmpty()) return
        commit(plans, sessionStatus(plans.map { it.process }), settledFloor)
    }

    // Applies the outcomes of the reads of a look, and updates every terminal, by the markers of the outcomes and not by the order in
    // which they came. A pending end that a plan names is decided by a read that began after the settled floor, which is the settled
    // read or a later one.
    private fun commit(
        plans: List<ReadPlan>,
        outcomes: List<ReadResult>,
        settledFloor: Long?,
    ) {
        synchronized(lock) {
            if (disposed) return
            plans.forEachIndexed { index, plan -> plan.memory.finishRead(outcomes[index]) }
            // The ends that the plans settle, found once: a pending end has no equality but its identity.
            val settled = plans.mapNotNullTo(HashSet()) { it.end }
            tracked.forEach { terminal ->
                updateAgent(terminal, observe(terminal), settledFloor?.takeIf { terminal.pendingEnd in settled })
            }
            refresh()
        }
    }

    // The one rule of a read in a look. The terminal has an active Claude Code harness, the one that updateAgent evaluates, and it does
    // not work now, because the file says nothing about a turn that is still going on; a detection pass reads it for its status, and a
    // flush reads it when a pending end of it is due. A terminal that works has its pending end dropped by the same observation.
    private fun planOf(
        terminal: Tracked,
        signal: TitleSignal?,
        generation: Long?,
    ): ReadPlan? {
        val process = terminal.harness?.process
        if (process == null || signal == TitleSignal.WORKING || harnessOf(terminal)?.id != AgentTitle.CLAUDE_CODE) return null
        val end = terminal.pendingEnd?.takeIf { generation != null && it.generation <= generation }
        return if (generation == null || end != null) ReadPlan(process, terminal.session, end) else null
    }

    // Observes the title of the terminal once, and notes what it shows: the signal that the harness gives, and, when the work has just
    // ended, whether the terminal has the keyboard focus, which is whether the user was looking when it ended. The events of the title,
    // the loss of the focus and the looks all observe, so the end is noted by whichever comes first, in the order that things happened.
    private fun observe(terminal: Tracked): TitleSignal? {
        val harness = harnessOf(terminal)
        val signal =
            if (harness?.id == KIMI_CODE) {
                // The hooks of the process are no title: a harness that replaced another has no old title to wait for.
                terminal.harness?.process?.let { kimi.signalOf(it.pid) }
            } else {
                val title =
                    harness?.takeUnless { terminal.awaitsTitle }?.let {
                        AgentTitle.classify(
                            it.id,
                            terminal.handle.applicationTitle,
                        )
                    }
                if (harness?.id == ANTIGRAVITY) withQuestion(terminal, title) else title
            }
        if (signal == TitleSignal.WORKING) {
            terminal.newTurn()
        } else if (signal != null && terminal.signal == TitleSignal.WORKING && terminal.id == focused) {
            terminal.endSeen = true
        }
        terminal.signal = signal
        return signal
    }

    // The title of Antigravity says Working while the agent waits for the answer to a question of its question tool. An open question of the
    // process of the terminal makes that Asks. The title says what else there is to say: a title that shows the agent at rest ends the question
    // (the turn was stopped, and the hook did not report the end of the tool), and a title that says nothing yet leaves it open.
    private fun withQuestion(
        terminal: Tracked,
        title: TitleSignal?,
    ): TitleSignal? {
        val pid = terminal.harness?.process?.pid ?: return title
        return when {
            title == TitleSignal.WORKING && agy.isAsking(pid) -> TitleSignal.ASKS
            title == TitleSignal.OTHER -> title.also { agy.clear(pid) }
            else -> title
        }
    }

    // Feeds the state machine with what the look found for the terminal, and whether the user looked at it. [settledFloor] is the
    // marker before the settled read when this look decides the pending end of the terminal, and null otherwise. [awaitsFile] says that
    // the terminal waits for the outcome of a read that this look made: its state stays what it was until that outcome comes.
    private fun updateAgent(
        terminal: Tracked,
        signal: TitleSignal?,
        settledFloor: Long?,
        awaitsFile: Boolean = false,
    ) {
        val focusedNow = terminal.id == focused
        val harness = harnessOf(terminal)
        val process = terminal.harness?.process.takeIf { harness != null }

        fun update(
            observation: AgentObservation?,
            seen: Boolean = focusedNow,
        ) {
            terminal.agent.update(process, observation, seen)
        }

        if (harness == null || signal == null) return update(null)
        if (harness.id != AgentTitle.CLAUDE_CODE) {
            return update(
                when (signal) {
                    TitleSignal.WORKING -> AgentObservation.WORKING
                    TitleSignal.ASKS -> AgentObservation.ASKS
                    TitleSignal.OTHER -> AgentObservation.RESTING
                },
                focusedNow || terminal.endSeen,
            )
        }
        if (focusedNow) terminal.pendingEnd?.seen = true
        if (signal == TitleSignal.WORKING) return update(AgentObservation.WORKING)
        // What a process that is gone did is not what the one that replaced it does.
        val previous = terminal.agent.stateFor(process)
        val end = terminal.pendingEnd.takeIf { previous == AgentState.WORKING }
        if (previous == AgentState.WORKING && (end == null || settledFloor == null)) {
            if (end == null) {
                terminal.pendingEnd = PendingEnd(++endGeneration, seen = focusedNow || terminal.endSeen)
                // The flush that decides runs after the full delay: one that is waiting may run sooner, so it is replaced.
                flush?.close()
                scheduleFlushAfterDelay()
            }
            return update(AgentObservation.WORKING)
        }
        if (awaitsFile) {
            // What this terminal shows now, its file decides: it keeps its state, and a process that is seen for the first time starts
            // as the idle look, which claims nothing.
            if (previous == AgentState.NONE) update(AgentObservation.RESTING)
            return
        }
        terminal.pendingEnd = null
        // A pending end is decided by the settled read only. Without a usable result of it nothing tells the question from the end,
        // and the row shows Your Turn, until the harness works again or a file says that it does not wait.
        if (previous == AgentState.WORKING && settledFloor != null && terminal.session.statusSince(settledFloor) == null) {
            terminal.session.fallBackToAsking()
        }
        val observation =
            when (terminal.session.status) {
                SessionStatus.ASKS -> AgentObservation.ASKS
                SessionStatus.SHELL -> AgentObservation.SHELL
                else -> AgentObservation.RESTING
            }
        return update(observation, focusedNow || end?.seen == true)
    }

    // The process of the current harness counts only under the shell it was read under. A reading lists the unreadable
    // processes that are strictly closer to the shell than its match, so one of them is a reason to keep the harness.
    private fun apply(
        terminal: Tracked,
        shellPid: Long,
        reading: HarnessReading,
    ) {
        val current = terminal.harness.takeIf { terminal.harnessShellPid == shellPid }
        if (current != null && current.process in reading.unreadable) return
        terminal.setHarness(reading.match, shellPid)
    }

    private fun publishIfChanged() {
        if (!started) return
        val entries =
            tracked.map {
                val harness = harnessOf(it)
                val claude = harness?.id == AgentTitle.CLAUDE_CODE
                // The session that the plugin resumed in the terminal counts for the harness that it was resumed in.
                val opened = it.opened?.takeIf { opened -> opened.first == harness?.id }
                val ownSession = it.session.sessionId.takeIf { claude }
                TerminalEntry(
                    it.id,
                    titleOf(it, harness),
                    it.handle.state,
                    harness,
                    if (harness == null) AgentState.NONE else it.agent.state,
                    it.handle.tabName,
                    // The id that the plugin reads is the one of Claude Code, and only for the process that the terminal runs now: the memory
                    // of the session file is dropped with the process. The id of any other agent is known only for a session that the plugin
                    // resumed itself, and it is the one that was resumed, which has a conversation.
                    ownSession ?: opened?.second,
                    it.handle.tabPosition,
                    it.handle.commandRan,
                    // The session file of Claude Code names the session that runs now, and it wins: after /clear it names a new one, which
                    // has no conversation, whatever the plugin resumed before. Without a usable file the session that was resumed has one.
                    if (ownSession != null) it.session.hasConversation || ownSession == opened?.second else opened != null,
                    it.opened,
                )
            }
        if (entries == published) return
        published = entries
        publish(entries)
    }

    // The title of Antigravity says Working while its question tool waits for the answer, and the row must say what the state of the row
    // says. An open question made the signal Asks, so the row shows the Asks title of Antigravity. Only that one title is replaced.
    private fun titleOf(
        terminal: Tracked,
        harness: Harness?,
    ): String {
        val title = terminal.handle.title
        return if (harness?.id == ANTIGRAVITY && terminal.signal == TitleSignal.ASKS &&
            title == AgyTitles.WORKING
        ) {
            AgyTitles.ASKS
        } else {
            title
        }
    }

    /** The harness is published only while the terminal runs the shell that it was read under. */
    private fun harnessOf(terminal: Tracked): Harness? {
        val pid = terminal.handle.shellPid
        return terminal.harness?.harness.takeIf {
            terminal.handle.state == TerminalState.RUNNING && pid != null &&
                pid == terminal.harnessShellPid
        }
    }

    private companion object {
        /**
         * How many readings of the shell of a terminal in a row may find no agent after a session was resumed in it before the session is
         * taken for one that did not start. The readings come every few seconds, the first may have begun before the command was sent, and a
         * shell can take a while to start the agent (a function that loads a version manager).
         */
        const val READINGS_FOR_AGENT = 3

        /** The most closed sessions that the tracker remembers. */
        const val MAX_CLOSED = 50
        const val KIMI_CODE = "kimi-code"
        const val ANTIGRAVITY = "antigravity-cli"

        // The agents whose live marker names the session that a process runs now, see [followSessions].
        val FOLLOWED_SESSION_HARNESSES = setOf(KIMI_CODE, "grok")
    }
}
