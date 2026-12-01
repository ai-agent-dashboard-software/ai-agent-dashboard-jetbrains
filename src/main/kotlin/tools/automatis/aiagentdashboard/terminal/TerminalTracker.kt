package tools.automatis.aiagentdashboard.terminal

import tools.automatis.aiagentdashboard.agent.AgentObservation
import tools.automatis.aiagentdashboard.agent.AgentStateMachine
import tools.automatis.aiagentdashboard.agent.AgentTitle
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionMemory
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.agent.TitleSignal
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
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
 * @param sessionStatus the outcome of a read of the session file of each of the Claude Code processes, in their order: the status and
 * the session id, or no status when the file is not usable or no read gave a result in time, with the marker that orders it. It reads files, so the
 * tracker calls it outside the lock, and it suspends the caller and does not block a thread while it waits
 */
class TerminalTracker(
    private val source: TerminalSource,
    private val publish: (List<TerminalEntry>) -> Unit,
    private val schedule: (task: suspend () -> Unit) -> AutoCloseable,
    private val poll: (task: suspend () -> Unit) -> AutoCloseable,
    private val harnessesOf: (shellPids: List<Long>) -> Map<Long, HarnessReading>,
    private val sessionStatus: suspend (List<ProcessId>) -> List<ReadResult>,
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
            harness = match
            harnessShellPid = shellPid
        }

        /** A new turn begins: everything that belongs to the turn before it is dropped, and the reads that began before say nothing of it. */
        fun newTurn() {
            endSeen = false
            pendingEnd = null
            session.forget()
        }
    }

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
    private var appearance: AutoCloseable? = null
    private var flush: AutoCloseable? = null
    private var endGeneration = 0L
    private var detection: AutoCloseable? = null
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
            refresh()
        }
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
        publishIfChanged()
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
        synchronized(lock) {
            if (disposed) return
            for ((terminal, pid) in shells) {
                val reading = found[pid]
                if (reading != null && terminal in tracked && terminal.handle.shellPid == pid) apply(terminal, pid, reading)
            }
        }
        look(null)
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
        val signal =
            harnessOf(terminal)?.takeUnless { terminal.awaitsTitle }?.let { AgentTitle.classify(it.id, terminal.handle.applicationTitle) }
        if (signal == TitleSignal.WORKING) {
            terminal.newTurn()
        } else if (signal != null && terminal.signal == TitleSignal.WORKING && terminal.id == focused) {
            terminal.endSeen = true
        }
        terminal.signal = signal
        return signal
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
                TerminalEntry(
                    it.id,
                    it.handle.title,
                    it.handle.state,
                    harness,
                    if (harness == null) AgentState.NONE else it.agent.state,
                    it.handle.tabName,
                    // Only Claude Code has a session id that the plugin reads, and only for the process that the terminal runs now: the memory
                    // of the session file is dropped with the process.
                    it.session.sessionId.takeIf { harness?.id == AgentTitle.CLAUDE_CODE },
                    it.handle.tabPosition,
                    it.handle.commandRan,
                )
            }
        if (entries == published) return
        published = entries
        publish(entries)
    }

    /** The harness is published only while the terminal runs the shell that it was read under. */
    private fun harnessOf(terminal: Tracked): Harness? {
        val pid = terminal.handle.shellPid
        return terminal.harness?.harness.takeIf {
            terminal.handle.state == TerminalState.RUNNING && pid != null &&
                pid == terminal.harnessShellPid
        }
    }
}
