package tools.automatis.aiagentdashboard.terminal

import kotlinx.coroutines.CancellationException
import tools.automatis.aiagentdashboard.model.SavedNode
import tools.automatis.aiagentdashboard.model.panes
import java.awt.Component

/** Where the layout of a project is kept between two runs of the IDE. */
internal interface LayoutStore {
    /** The stored layout, or null when none is stored. */
    fun load(): SavedNode?

    /** Stores [layout], or removes the stored one when it is null. Does nothing when it is stored already. */
    fun save(layout: SavedNode?)
}

/**
 * Whether the layout of the project was decided already in this run of the IDE: the mark outlives the plugin, so that the next version of the
 * plugin that is loaded into the running IDE does not arrange the tabs again, and it is cleared when the project closes.
 */
internal interface LayoutRun {
    fun started(): Boolean

    fun start()

    fun clear()
}

/** What the restore of the layout tells the records of the agents, which must not lose a record because the layout started a tab. */
internal interface LayoutAgents {
    /** The layout is about to select and move tabs: [tabs] are the tabs that are not started and that it may start. */
    fun building(tabs: Collection<TerminalHandle>)

    /** The layout is done: [built] are the tabs that it started. */
    fun done(built: Collection<TerminalHandle>)
}

/** The keyboard focus, which the layout may move into a terminal and gives back. */
internal interface LayoutFocus {
    /**
     * Calls [task] on the event dispatch thread when the requests of focus that the IDE has queued are carried out, at once when none is queued: a
     * tool window that is activated, or a tab that is opened, asks for the focus a moment after the tabs are listed.
     */
    fun whenSettled(task: () -> Unit)

    /** The component that has the keyboard focus now, or null. */
    fun owner(): Component?

    /**
     * Gives the focus back to [before] when the layout moved it and the user did not move it meanwhile: when the IDE has settled the focus, and
     * it is in a component for which [isTerminal] is true, and [before] still can have it.
     */
    fun giveBack(
        before: Component,
        isTerminal: (Component) -> Boolean,
    )
}

/** Runs a task once after a delay, on the event dispatch thread, unless the returned registration is closed first. */
internal fun interface LayoutTimer {
    fun after(
        millis: Long,
        task: () -> Unit,
    ): AutoCloseable
}

/** Runs the decision about the layout, which waits for the calls of the platform, on the event dispatch thread, in the context of no modal dialog. */
internal fun interface LayoutLauncher {
    fun launch(block: suspend () -> Unit)
}

/** The log of the layout: debug for each step, one info line for the result of the restore. */
internal interface LayoutLog {
    fun debug(message: String)

    fun info(message: String)

    fun warn(
        message: String,
        error: Throwable? = null,
    )
}

/**
 * Restores the layout of the Terminal tool window of a project once, when the IDE has restored its tabs, and stores the layout when the user changes
 * it. Every call is made on the event dispatch thread.
 *
 * **Restore.** [tabsListed] runs when the tabs are listed and the records of the agents are bound to them, see
 * [TerminalSource.onTabsListed]. It acts only when the tool window is still the one pane that the IDE restored, a layout is stored, it
 * finds at least two panes of it among the tabs that exist, and this run of the IDE did not decide the layout of the project before (the mark of
 * [LayoutRun], which the next version of the plugin finds too). Whatever it decides, the layout is settled after that call, and from then on
 * what the user does is stored.
 *
 * **Store.** A change of the panes is stored after a short delay, from the panes as they are then, never before the layout is settled: the tool
 * window that the IDE shows after the start has all tabs in one pane, and storing that would lose the layout. After [freeze], which the project
 * calls when it starts to close and the tabs end with their processes, nothing is stored.
 *
 * **Setting.** When [enabled] says no, nothing is restored (the run still counts as decided) and nothing is stored, and the stored layout stays; the
 * keeper asks each time, so turning the setting on makes the next change of the panes stored.
 *
 * **Agents.** The tabs that the restore may start are told to [LayoutAgents] before the first call of the IDE and the tabs that it started after the
 * last one, whatever happens between.
 */
internal class TerminalLayoutKeeper(
    private val source: TerminalSource,
    private val store: LayoutStore,
    private val mark: LayoutRun,
    private val agents: LayoutAgents,
    private val focus: LayoutFocus,
    private val timer: LayoutTimer,
    private val log: LayoutLog,
    private val launcher: LayoutLauncher,
    // Whether the user wants the layout restored and stored (the setting "restore the terminal layout"); asked each time, so a change acts at once.
    private val enabled: () -> Boolean = { true },
) : AutoCloseable {
    private enum class Phase { WAITING, DECIDING, SETTLED, OFF }

    private var phase = Phase.WAITING
    private var listening: AutoCloseable? = null
    private var pending: AutoCloseable? = null
    private var ignoredBefore = false
    private val told = HashSet<String>()
    private var applying = false
    private var dirty = false

    // Whether this run saw the tool window split: only then is a window of one pane the unsplitting of the user and not a window that the IDE shows.
    private var sawSplit = false

    // Whether the project started to close, which is the reason for being off that is not an IDE without panes.
    private var closing = false

    /** Whether the layout is decided and what the user does is stored: the tests wait for it. */
    internal val isSettled: Boolean get() = phase == Phase.SETTLED

    /** Listens to the panes. Call it once, when the source is started. */
    fun start() {
        val panes = source.panes
        if (panes == null) {
            phase = Phase.OFF
            log.debug("layout: this IDE gives no panes to read; the layout is left as the IDE made it")
            log.info("Terminal layout not restored: this IDE gives no panes to read; the layout is left as the IDE made it")
            return
        }
        listening = panes.onChanged(::changed)
    }

    /**
     * The tabs of the tool window are listed: decides the layout, once, when the requests of focus that are queued are carried out, so that the focus that
     * the layout finds is the one that the user has: a tool window that was activated, or a tab that was opened, has asked for it already.
     */
    fun tabsListed() {
        if (phase != Phase.WAITING) return
        phase = Phase.DECIDING
        focus.whenSettled { launcher.launch { decide() } }
    }

    private suspend fun decide() {
        if (phase != Phase.DECIDING) return
        var built = false
        try {
            built = restore(checkNotNull(source.panes))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("The layout of the Terminal tool window could not be restored", e)
        } finally {
            // A project that started to close meanwhile, and a keeper that ended, stay off.
            if (phase == Phase.DECIDING) phase = Phase.SETTLED
        }
        if (phase != Phase.SETTLED) return
        // The panes are read once, so that the dividers are listened to also when nothing was arranged: a drag of one is a change to store.
        try {
            source.panes?.read()
            // A split that exists now is the layout of the user, whether he made it before the plugin looked, or while the decision waited: it is
            // stored, and a window of one pane is not, because it says nothing of what the user arranged.
            dirty = false
            if (!built) storeNow(onlyASplit = true, quiet = true)
        } catch (e: Exception) {
            log.warn("The panes of the Terminal tool window could not be read", e)
        }
    }

    // Whether the panes were built from the stored layout.
    private suspend fun restore(panes: ToolWindowPanes): Boolean {
        if (mark.started()) {
            skipped("this run of the IDE decided the layout of the project already; nothing is arranged again")
            return false
        }
        mark.start()
        if (!enabled()) {
            skipped("switched off by the setting")
            return false
        }
        val saved = store.load()
        if (saved == null) {
            skipped("nothing stored")
            return false
        }
        val root = panes.read()
        if (root == null) {
            skipped(
                "the panes cannot be read (${panes.unreadableBecause() ?: "the tool window has no content"}); the layout is left as the IDE made it",
            )
            return false
        }
        if (root !is PaneTabs) {
            sawSplit = true
            skipped("the tool window is already split; it stays as it is")
            return false
        }
        val flat = root.tabs
        val before = focus.owner()
        val focused = before?.let { component -> flat.firstOrNull { it.holds(component) } }
        val resolution = TerminalLayouts.resolve(saved, flat, focused, root.selected)
        log.debug(
            "layout: stored ${saved.panes().size} panes, ${flat.size} tabs now, ${resolution.matched} found by place, " +
                "${resolution.adopted} without a place, ${resolution.missing} places without a tab",
        )
        val target =
            resolution.target ?: run {
                skipped("fewer than two panes are left among the tabs; the layout is left as the IDE made it")
                return false
            }
        val mayStart = flat.filter { it.viewComponent == null }
        log.debug("layout: ${mayStart.size} tabs are not started and may be started by it")
        agents.building(mayStart)
        var application: LayoutApplication? = null
        var built: List<TerminalHandle> = emptyList()
        applying = true
        sawSplit = true
        try {
            application = TerminalLayouts.apply(target, panes, log::debug) { phase == Phase.DECIDING }
        } finally {
            applying = false
            built = mayStart.filter { it.viewComponent != null }
            agents.done(built)
        }
        val same = application.failure == null && TerminalLayouts.matches(panes.read(), target)
        val counts =
            "${TerminalLayouts.panesOf(target).size} panes, ${flat.size} tabs, ${application.splits} splits, " +
                "${application.moves} moves, ${built.size} tabs started"
        log.info(
            when {
                application.failure != null -> "Terminal layout left incomplete: $counts, stopped at ${application.failure}"
                same -> "Terminal layout restored: $counts"
                else -> "Terminal layout restored with differences when it was read back: $counts"
            },
        )
        // The focus goes back to where it was, unless the user is going to a tab that he opened: that tab was kept selected, and the focus is on its way.
        val goingToANewTab = focused == null && resolution.kept != null
        if (before != null && !goingToANewTab) focus.giveBack(before) { component -> flat.any { it.holds(component) } }
        return true
    }

    /** The panes may have changed. */
    fun changed() {
        // What the building does itself is not told.
        if (!(phase == Phase.DECIDING && applying)) once("heard", "Terminal layout: a change of the panes was heard (the layout is $phase)")
        when (phase) {
            Phase.OFF -> {
                if (closing) {
                    once("closing", "Terminal layout not stored: the project is closing")
                } else {
                    once("no-panes", "Terminal layout not stored: no panes to read in this IDE")
                }
                return
            }

            // The layout is being decided: a change that the user makes before the building starts is stored after it. What the building does itself
            // is not a change of the user.
            Phase.DECIDING -> {
                if (!applying) {
                    dirty = true
                    once(
                        "deciding",
                        "Terminal layout not stored yet: a change came while the layout is decided; it is looked at when that is done",
                    )
                }
                return
            }

            Phase.WAITING -> {
                if (!ignoredBefore) {
                    ignoredBefore = true
                    log.debug("layout: a change before the layout is settled is stored only when the tool window is split")
                }
            }

            Phase.SETTLED -> {
                Unit
            }
        }
        pending?.close()
        pending = timer.after(STORE_DELAY_MILLIS) { storeNow(onlyASplit = phase == Phase.WAITING) }
    }

    // [onlyASplit]: before the layout is settled the tool window is the one pane that the IDE restored, which must not be stored over the stored
    // layout, but a window that is split is the layout of the user (a plugin that was installed or updated into a running IDE, a tool window that
    // the plugin did not see shown), and it is stored. Every reason for not storing is told once, with the reason, in the log at INFO.
    private fun storeNow(
        onlyASplit: Boolean,
        quiet: Boolean = false,
    ) {
        pending?.close()
        pending = null
        if (phase != Phase.SETTLED && phase != Phase.WAITING) {
            once("not-storing", "Terminal layout not stored: the keeper is $phase")
            return
        }
        if (!enabled()) {
            // The restore has told it already, when the keeper was settled by it.
            if (!quiet) once("off", "Terminal layout not stored: switched off by the setting")
            return
        }
        val panes = source.panes
        if (panes == null) {
            once("no-panes", "Terminal layout not stored: this IDE gives no panes to read")
            return
        }
        val root = panes.read()
        if (root == null) {
            once(
                "unreadable",
                "Terminal layout not stored: the panes cannot be read (${panes.unreadableBecause() ?: "the tool window has no content"})",
            )
            return
        }
        val layout = TerminalLayouts.capture(root)
        if (layout != null) sawSplit = true
        if (layout == null && (onlyASplit || !sawSplit)) {
            if (!quiet) {
                once(
                    "one-pane",
                    "Terminal layout not stored: the tool window is one pane (${TerminalLayouts.tabsOf(
                        root,
                    ).size} tabs) that this run did not see split",
                )
            }
            return
        }
        if (layout == store.load()) {
            if (!quiet) once("unchanged", "Terminal layout not stored: unchanged")
            return
        }
        store.save(layout)
        val tabs = layout?.panes()?.sumOf { it.tabs.size }
        log.info(
            if (layout ==
                null
            ) {
                "Terminal layout removed: the tool window is one pane"
            } else {
                "Terminal layout stored: ${layout.panes().size} panes, $tabs tabs"
            },
        )
    }

    // A message once for each key in the life of the keeper: the log shows why the keeper did not act, and is not filled by it.
    private fun once(
        key: String,
        message: String,
    ) {
        if (told.add(key)) log.info(message)
    }

    private fun skipped(reason: String) {
        log.debug("layout: $reason")
        log.info("Terminal layout not restored: $reason")
    }

    /** The project starts to close: nothing is stored from now on, and the project that opens again is a new start. */
    fun freeze() {
        // A change that waits for its delay is stored now: the tabs are still there, they end with their processes after this.
        if ((phase == Phase.SETTLED || phase == Phase.WAITING) && pending != null) {
            try {
                storeNow(onlyASplit = phase == Phase.WAITING)
            } catch (e: Exception) {
                log.warn("The layout of the Terminal tool window could not be stored", e)
            }
        }
        phase = Phase.OFF
        closing = true
        pending?.close()
        pending = null
        mark.clear()
    }

    /** Ends the keeper: its listener and its timer go. The mark of the run stays, because the plugin can be loaded again in this run. */
    override fun close() {
        phase = Phase.OFF
        pending?.close()
        pending = null
        listening?.close()
        listening = null
    }

    private companion object {
        const val STORE_DELAY_MILLIS = 600L
    }
}
