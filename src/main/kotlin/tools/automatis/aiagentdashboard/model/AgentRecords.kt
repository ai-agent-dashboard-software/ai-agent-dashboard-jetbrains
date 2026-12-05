package tools.automatis.aiagentdashboard.model

import tools.automatis.aiagentdashboard.history.SessionIds

/** The most records of agents that are stored for one project: the stored list cannot grow without limit, and a bad file cannot make the model slow. */
internal const val MAX_STORED_AGENTS = 100

/**
 * What the plugin remembers of an agent that runs in a terminal, to offer its restore after an IDE restart: where it ran, which harness it
 * is, and the session when the plugin knows it. The place is the one that [TerminalOrder] uses for a terminal, the stored form of the name of the tab
 * ([storedNameOf]) and the number of the tab among the tabs of that name, counted from 0 in the order of the IDE, because a terminal has no
 * identity that survives a restart. The place counts the tabs of the Terminal tool window only: the IDE restores no other terminal. It
 * holds no working directory, no command line and no text of a conversation.
 *
 * @property sessionId the session id of the agent, in the shape that its resume command takes (see [SessionIds.forCommand]: a lower-case
 * UUID, and `session_` and a UUID for Kimi Code), or null when the plugin does not know it: the id of Claude Code comes from its session
 * file, and the id of the other agents is known for a session that the plugin opened itself or that its live marker names (Kimi Code, Grok).
 * A restore without an id starts the agent fresh when the stores showed that it had no session of its own ([fresh]), and continues the latest
 * session of the directory when the plugin could not tell
 * @property fresh whether the agent had no session of its own: it has no id and the stores of its agent showed that no session of it was active in
 * its folder since it began, which is an agent that showed its prompt only. Such an agent is restored as a fresh start of the same agent, because the
 * latest session of the folder is not its session. False when the plugin could not tell, and always false for a record with an id
 */
internal data class AgentRecord(
    val name: String,
    val ordinal: Int,
    val harnessId: String,
    val sessionId: String?,
    val fresh: Boolean = false,
) {
    /** The place of the record: records of one project are told apart by it, and a terminal has the same one. */
    val place: Pair<String, Int> get() = name to ordinal
}

/**
 * The records of the agents of one project, and the offer to restore them. It follows the snapshots of the terminals of the project, and it
 * is the one owner of its records for the session: they are read from the state once, when the model first needs them, and the state is only
 * a copy for the next start of the IDE. Not thread safe: the model calls it under its lock. It looks at the terminals of the Terminal tool
 * window only, see [TerminalEntry.inToolWindow]; the agents of the terminals in the editor area are not recorded.
 *
 * **What the records are.** The agents that run now: each terminal that runs a harness has a record at its place, with the session id that
 * the tracker read last (a Claude Code whose session has had no turn has no record: there is nothing to resume), made again from every snapshot, so a record goes when its agent ends while the IDE runs: the user quit the agent or
 * closed the tab. Besides them, the records that the run before stored.
 *
 * **When a record meets its tab: once.** The tabs of the Terminal tool window are restored when the tool window is first shown. Until
 * [tabsListed] says that they are listed, the records of the run before are *pending*: nothing settles them, whatever the snapshots show
 * (a tab that runs a shell and no harness, or no tab at all, is a state of a start that is not over), and nothing is offered. At that
 * moment each pending record is matched with the tab that has its place, **one time**, and from then on it is *bound* to the id of that
 * terminal. A later snapshot never matches by name or by number again: a tab that closes moves the numbers of the tabs of its name, and a
 * record must not follow the number to another tab. A record that has no tab at the listing is dropped. A bound record is dropped when its
 * terminal goes (the tab was closed), when the tab was started by the user (not the one that the IDE started itself, and not one that the restore
 * started, see [hold]), and when a harness runs in it (the record of that agent takes its place). The tab that the IDE started itself keeps its
 * record only until something is run in it: an agent, or a command that ended (see [TerminalEntry.commandRan]); an idle shell after that is
 * the tab of the user. A restore that sent the line and found no agent drops the record, see [forget]. The name and the number are made again
 * from the terminal only when the record is written for the next start.
 *
 * **What it offers.** After the listing, the bound records of the terminals that are not started, and of the terminal that the IDE started itself
 * while nothing runs in it and no command ran there, as [steps], see [planRestore], in the order of the IDE.
 *
 * **When it is frozen.** [freeze] stops every change: the processes end because the project or the IDE closes, and that must not remove
 * the records of the agents that ran. Nothing is offered from then on.
 */
internal class ProjectAgents(
    stored: List<AgentRecord>,
) {
    /** The records to store: the bound or pending ones and those of the agents that run. It is replaced, never changed. */
    var records: List<AgentRecord> = stored.distinctBy(AgentRecord::place).take(MAX_STORED_AGENTS)
        private set

    /** The terminals that can be restored now, with what the restore does with each. It is replaced, never changed. */
    var steps: List<RestoreStep> = emptyList()
        private set

    // The session ids of the records of the run before. A record is stored only for a session that had a conversation, so such an id is one that
    // can be resumed, and the agent that the restore started with it is recorded again before it works.
    private val resumable: Set<String> = records.mapNotNullTo(HashSet()) { it.sessionId }

    // The records of the run before until the tabs are listed, and none after.
    private var pending: List<AgentRecord> = records

    // After the listing: the record of each terminal that it was matched with, by the id of the terminal, in the order of the listing.
    private var bound: Map<String, AgentRecord> = emptyMap()
    private var latest: List<TerminalEntry> = emptyList()
    private var listed = false
    private var startedByIde: String? = null

    // The terminals that the layout of the panes of the Terminal tool window started or may start: it selects tabs, and the IDE starts the shell of
    // a tab that it selects. Such a tab is treated like the tab that the IDE started itself, and not like a tab that the user started.
    private var layoutStarted: Set<String> = emptySet()

    // The terminals whose agent continues a session that it had before the restart, which the restore resumed without an id: the agent has not worked
    // here yet, and its record must still say that it has a conversation, or the next restart would start it fresh.
    private var carried: Set<String> = emptySet()

    // The session id that each terminal that runs an agent had last, with the harness: see [settle].
    private var lastIds: Map<String, Pair<String, String>> = emptyMap()

    // The terminals that took a record by their position, because the IDE restored them without a name.
    private var byPosition: Set<String> = emptySet()
    private var held: Set<String> = emptySet()
    private var frozen = false

    /**
     * Takes the terminals of the project in the order of the IDE, and settles the records. Returns whether [records] or [steps] changed.
     * Does nothing after [freeze].
     */
    fun update(terminals: List<TerminalEntry>): Boolean {
        if (frozen) return false
        latest = terminals
        return settle(tabs())
    }

    /**
     * The tabs of the Terminal tool window are listed: the pending records are matched with their tabs, once, and bound. [startedByIde] is the
     * id of the terminal that the IDE started itself when it restored the tabs, the first tab, which it selects and starts without the user,
     * or null. Its record stays while no agent runs in it and no command ran there. Returns whether something changed.
     */
    fun tabsListed(startedByIde: String?): Boolean {
        if (frozen || listed) return false
        listed = true
        this.startedByIde = startedByIde
        val placed = tabs()
        val byName =
            placed.mapNotNull { (terminal, place) ->
                pending.firstOrNull { it.place == place }?.takeIf { isWaiting(terminal) }?.let { terminal.id to it }
            }
        // IDE 2026.1 restores the tab of a split pane without its name. Such a tab has no record under its name: it takes the record whose
        // name no restored tab has, and the next such tab the next one, in the order of the tabs. A record whose name a tab has is never
        // taken, and a tab without a name that finds no record left is a tab of the user.
        val places = placed.mapTo(HashSet()) { it.second }
        val unmatched = ArrayDeque(pending.filter { it.place !in places })
        val matchedIds = byName.mapTo(HashSet()) { it.first }
        val nameless =
            placed
                .map { it.first }
                .filter { it.tabName.isEmpty() && it.id !in matchedIds && isWaiting(it) }
                .mapNotNull { terminal -> unmatched.removeFirstOrNull()?.let { terminal.id to it } }
        byPosition = nameless.mapTo(HashSet()) { it.first }
        bound = (byName + nameless).toMap()
        pending = emptyList()
        return settle(placed)
    }

    /**
     * The layout of the panes is about to select and move tabs: [terminalIds] are the terminals that are not started and that it may start. Until
     * [layoutDone], a shell of one of them that is idle, with no command that ran, keeps its record and is offered like the tab that the IDE
     * started itself. Does nothing before the tabs are listed, because the records are bound to the tabs only then, in the order that the IDE
     * restored them. Returns whether something changed.
     */
    fun layoutBuilding(terminalIds: Set<String>): Boolean {
        if (frozen || !listed) return false
        layoutStarted = terminalIds
        return settle(tabs())
    }

    /**
     * The layout is done: [started] are the terminals that it started. The others are no longer protected, so that a tab that the user starts later is
     * the tab of the user. Returns whether something changed.
     */
    fun layoutDone(started: Set<String>): Boolean {
        if (frozen || !listed) return false
        layoutStarted = started
        return settle(tabs())
    }

    /**
     * The restore starts the tab of this terminal: its record stays while the shell starts, runs the command and the agent is found, which is
     * a few seconds after the command was sent. It is the record of one turn, and [release] ends it, on every skip and when the agent has been
     * waited for. A held terminal is also let go when a harness runs in it, when its shell exits and when it closes. Returns whether something
     * changed.
     */
    fun hold(terminalId: String): Boolean {
        if (frozen) return false
        held = held + terminalId
        return settle(tabs())
    }

    /** The turn of this terminal is over: its record is no longer kept for the restore. Returns whether something changed. */
    fun release(terminalId: String): Boolean {
        if (frozen || terminalId !in held) return false
        held = held - terminalId
        return settle(tabs())
    }

    /**
     * The restore sent the line of this terminal and its agent did not come back: the bound record is dropped, and so is its hold, also when
     * the terminal is the tab that the IDE started itself, so that it is not offered again and not stored for the next start. The record of
     * an agent that runs in the terminal is not touched. Returns whether something changed.
     */
    fun forget(terminalId: String): Boolean {
        if (frozen || (terminalId !in bound && terminalId !in held)) return false
        bound = bound - terminalId
        held = held - terminalId
        return settle(tabs())
    }

    /** Whether the record of the terminal is bound to it still: it is on offer, or the restore holds it. */
    fun isBound(terminalId: String): Boolean = terminalId in bound

    /** Stops every change of the records and withdraws the offer. Returns whether the offer changed. */
    fun freeze(): Boolean {
        frozen = true
        val changed = steps.isNotEmpty()
        steps = emptyList()
        return changed
    }

    // A terminal that can be restored: its tab is not started, or it is the tab that the IDE started and nothing has run in it yet: no agent
    // runs there and no command ran and ended. Not one that runs an agent, which has its own record.
    private fun isWaiting(terminal: TerminalEntry): Boolean =
        terminal.state == TerminalState.NOT_STARTED ||
            (
                isStartedWithoutTheUser(terminal) && terminal.state == TerminalState.RUNNING && terminal.harness == null &&
                    !terminal.commandRan
            )

    // The tab that the IDE started itself when it restored the tabs, or that the layout of the panes started: the user did not start it.
    private fun isStartedWithoutTheUser(terminal: TerminalEntry): Boolean = terminal.id == startedByIde || terminal.id in layoutStarted

    // The tabs of the Terminal tool window with their places, in the order of the tabs. The order of [latest] is the order in which the
    // terminals were found, which is another order, and a terminal that was found in the editor area and moved to the tool window stands
    // where it was found.
    private fun tabs(): List<Pair<TerminalEntry, Pair<String, Int>>> =
        latest
            .filter {
                it.inToolWindow
            }.sortedBy { it.tabPosition }
            .placedByName()

    private fun settle(placed: List<Pair<TerminalEntry, Pair<String, Int>>>): Boolean {
        val byId = placed.associate { (terminal, place) -> terminal.id to (terminal to place) }
        carried =
            carried.filterTo(HashSet()) { byId[it]?.first?.harness != null } +
            placed.mapNotNull { (terminal, _) ->
                terminal.id.takeIf {
                    terminal.state == TerminalState.RUNNING &&
                        bound[terminal.id]?.let { record ->
                            !record.fresh && record.sessionId == null && record.harnessId == terminal.harness?.id
                        } == true
                }
            }
        // The session that an agent had stays its session until the agent shows another one: the id that the terminal published, or the one that the record
        // bound to its tab named when the restore resumed it, and not the lack of an id that a tracker can have after it forgot (the plugin was updated, or the
        // process was read again). It goes with the agent: a terminal without an agent has none.
        val previousIds = lastIds
        lastIds =
            placed
                .mapNotNull { (terminal, _) ->
                    val harness = terminal.harness?.takeIf { terminal.state == TerminalState.RUNNING } ?: return@mapNotNull null
                    val id =
                        SessionIds.forCommand(harness.id, terminal.sessionId)
                            ?: previousIds[terminal.id]?.takeIf { it.first == harness.id }?.second
                            ?: bound[terminal.id]?.takeIf { it.harnessId == harness.id }?.sessionId
                            ?: return@mapNotNull null
                    terminal.id to (harness.id to id)
                }.toMap()
        // A held terminal is let go when it is neither waiting to start nor a shell without a harness: a harness runs in it, or it is gone.
        held =
            held.filterTo(HashSet()) { id ->
                byId[id]?.first?.let {
                    it.state == TerminalState.NOT_STARTED || (it.state == TerminalState.RUNNING && it.harness == null)
                } ==
                    true
            }
        bound = bound.filter { (id, _) -> byId[id]?.first?.let { id in held || isWaiting(it) } == true }
        val running = placed.mapNotNull { (terminal, place) -> recordOf(terminal, place) }
        val runningPlaces = running.mapTo(HashSet()) { it.place }
        val left = sessionTakenElsewhere(placed)
        val offered = bound.filterKeys { it !in left }
        // The place of a bound record is the one that its terminal has now, because that is what the next start finds.
        val fromTheRunBefore =
            if (listed) {
                placed.mapNotNull { (terminal, place) ->
                    // A tab that has no name keeps the name that its record stored.
                    offered[terminal.id]?.let {
                        if (terminal.id in byPosition &&
                            place.first.isEmpty()
                        ) {
                            it
                        } else {
                            it.copy(name = place.first, ordinal = place.second)
                        }
                    }
                }
            } else {
                pending
            }
        val kept = running.take(MAX_STORED_AGENTS)
        val stored = fromTheRunBefore.filterNot { it.place in runningPlaces }.take(MAX_STORED_AGENTS - kept.size) + kept
        val planned =
            planRestore(
                placed.mapNotNull { (terminal, _) ->
                    offered[terminal.id]?.takeIf { isWaiting(terminal) }?.let {
                        MatchedAgent(
                            terminal.id,
                            terminal.title,
                            it,
                            isStartedWithoutTheUser(terminal),
                            terminal.id in byPosition,
                        )
                    }
                },
            )
        val changed = stored != records || planned != steps
        records = stored
        steps = planned
        return changed
    }

    // The ids of the terminals whose bound record is left out, because the session of the record is in use somewhere else: it runs in another
    // terminal or is being resumed there, or an earlier terminal has a record of the same session. Resuming it a second time would break it. The
    // record stays bound, so it is offered again when that other terminal is gone.
    private fun sessionTakenElsewhere(placed: List<Pair<TerminalEntry, Pair<String, Int>>>): Set<String> {
        val inUse = HashMap<Pair<String, String>, MutableSet<String>>()
        for ((terminal, _) in placed) {
            val keys =
                listOfNotNull(
                    terminal.resuming?.let { keyOf(it.first, it.second) },
                    terminal.harness?.let { keyOf(it.id, terminal.sessionId) },
                )
            for (key in keys) inUse.getOrPut(key) { HashSet() }.add(terminal.id)
        }
        val left = HashSet<String>()
        val seen = HashSet<Pair<String, String>>()
        for ((terminal, _) in placed) {
            val record = bound[terminal.id] ?: continue
            val key = keyOf(record.harnessId, record.sessionId) ?: continue
            if (inUse[key].orEmpty().any { it != terminal.id } || !seen.add(key)) left += terminal.id
        }
        return left
    }

    // The harness and the session in the shape of the resume command, or null for a session without an id.
    private fun keyOf(
        harnessId: String,
        sessionId: String?,
    ): Pair<String, String>? = SessionIds.forCommand(harnessId, sessionId)?.let { harnessId to it }

    // The place of each terminal: the stored name of its tab, and the number of the tab among those that have that name, from 0, in the
    // order of the terminals, which is the order of the IDE. It is the rule by which [TerminalOrder] finds a terminal again after a restart.
    private fun List<TerminalEntry>.placedByName(): List<Pair<TerminalEntry, Pair<String, Int>>> {
        val counts = HashMap<String, Int>()
        return map { terminal ->
            val name = storedNameOf(terminal.tabName)
            val ordinal = counts.merge(name, 1, Int::plus)!! - 1
            terminal to (name to ordinal)
        }
    }

    // The record of the agent that runs in the terminal, or null when none does. A terminal that does not run has no harness.
    private fun recordOf(
        terminal: TerminalEntry,
        place: Pair<String, Int>,
    ): AgentRecord? {
        val harness = terminal.harness?.takeIf { terminal.state == TerminalState.RUNNING } ?: return null
        val ownId = SessionIds.forCommand(harness.id, terminal.sessionId)
        val sessionId = ownId ?: lastIds[terminal.id]?.takeIf { it.first == harness.id }?.second
        // Claude Code keeps no transcript before the first message: the id of a session that has had no turn cannot be resumed, and there is
        // nothing to restore in such a terminal, so it has no record. An agent without an id (its file could not be read) keeps one.
        if (ownId != null && !terminal.conversationStarted && ownId !in resumable) return null
        // An agent without an id has no session of its own only when the stores of the agent show that, and it was not seen at work, and it does not
        // continue a session that it had before the restart. When that is not known, the record continues the latest session of the folder.
        val fresh = sessionId == null && terminal.noSessionOfItsOwn && !terminal.workedHere && terminal.id !in carried
        return AgentRecord(place.first, place.second, harness.id, sessionId, fresh)
    }
}
