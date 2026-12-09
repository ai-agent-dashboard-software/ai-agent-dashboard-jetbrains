package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import tools.automatis.aiagentdashboard.StateColours
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt

/**
 * How the blue frame of a terminal flashes after the user came to it from a notification. The curve and the times are those of the flash of a
 * row ([RowFlashStyle]), so the two have the same character. A thin line has little to show, so the flash is a glow: the line gets a band of its
 * own colour that lies inside it, is strongest at the line and fades inwards. All the numbers are here, because they are tuned by eye.
 */
internal object FrameFlashStyle {
    /** The most that the terminal can take to get the keyboard focus and to show its frame after the request, in milliseconds. After it the request is dropped. */
    const val WAIT_MILLIS = 3_000L

    /**
     * How long the frame must stay away (the keyboard focus rests in another component, or in none) before a flash that plays is over, in
     * milliseconds. While a window comes to the front or a tab opens the IDE moves the focus through other components and through nothing, so a
     * shorter absence is a pass: the flash goes on with its own clock and is not drawn meanwhile, as the notifications do not count a terminal
     * that the focus passes through as seen (`SEEN_SETTLE`).
     */
    const val LEAVE_MILLIS = 300L

    /**
     * The time in which two requests for the blue frame of one terminal can be one action of the user, in milliseconds: a click on a notification
     * raises the window, which is a switch to its project, so the request of the click and the request of the switch come together. The second one
     * does not restart the flash that the first one started. It is the same action only when nothing else arrived in between: an arrival in another
     * project (A, B, A, B) is a new action whatever the time. Two clicks of the same kind restart the flash, as a repeated click does.
     */
    const val SAME_ACTION_MILLIS = 1_500L

    /** The width of the glow band inside the line, in device independent pixels. */
    const val GLOW_WIDTH = 18

    /** The opacity of the glow at the line at the peak, from 0 to 1. */
    const val PEAK_ALPHA = 0.6f

    /** The whole time of a flash in milliseconds, and the time between two pictures of it. */
    const val TOTAL_MILLIS = RowFlashStyle.TOTAL_MILLIS
    const val FRAME_MILLIS = RowFlashStyle.FRAME_MILLIS

    /**
     * The opacity from 0 to 255 of the glow at [depth] pixels inside the line (0 is the line itself) in a band of [width] pixels, for a
     * [strength] of the flash from 0 to 1: it falls with the square of the distance, so there is no edge where the band ends.
     */
    fun alpha(
        depth: Int,
        width: Int,
        strength: Float,
    ): Int {
        if (width <= 0 || depth < 0 || depth >= width) return 0
        val rest = 1f - depth.toFloat() / width
        return (PEAK_ALPHA * strength * rest * rest * 255).roundToInt()
    }
}

/** What the notifier tells the frames. The seam of [WaitingTerminalNotifier]. */
internal interface FrameFlasher {
    /**
     * The user used a notification to go to [target], and the window is being brought to the front and the terminal focused: when its frame
     * shows, it flashes. Called before the switch, so that a frame that shows at once finds the request.
     */
    fun opened(target: TerminalTarget)

    /** A flasher that does nothing, for a notifier without frames. */
    object None : FrameFlasher {
        override fun opened(target: TerminalTarget) = Unit
    }
}

/**
 * Which frames flash and how strongly, as a function of the requests of the notifier, of what the frames show and of a clock. It knows no
 * component: the frame of each project tells it [update] which of its terminals have a visible frame, and paints the [levels] and the
 * [callLevels]. There are two kinds of flash, kept apart, because they end for different reasons:
 *
 * **The flash after a click** (the blue frame). A request ([opened]) waits until the frame of the terminal is really visible: the terminal has
 * the keyboard focus, the frame shows and the IDE is the active application. The window comes to the front late, the tab or the split opens, and
 * the focus arrives after that, so this can take a while, and the request is dropped after [FrameFlashStyle.WAIT_MILLIS]. Then the flash plays
 * once. It ends when the frame is not visible for [FrameFlashStyle.LEAVE_MILLIS], which is when the focus rests in another place, the terminal
 * closes, or the flashes are turned off (a pass of the focus through other components or through nothing, shorter than that, neither ends nor
 * restarts it). A new request for a terminal starts its flash again and never adds to it. A terminal that has no request does not flash, so an
 * ordinary change of the focus does not.
 *
 * **The flash after a switch to another project** (the blue frame). The user came to the window of another project, by any way ([switchedTo]):
 * the blue frame of the terminal that has the keyboard focus in that window flashes, once, by the same rule as after a click: the request waits for
 * that frame to be visible while the IDE is active, for at most [FrameFlashStyle.WAIT_MILLIS], so a focus that lands in the editor flashes nothing,
 * and a later click into a terminal does not. When the user asked for a terminal, the switch is for that terminal and for no other: the window
 * comes to the front with the focus where it was before and moves to the terminal a moment later, so a flash of the switch would be spent on the
 * terminal that the focus passes through, and the terminal of the user would not flash. A click on a notification is a request ([opened]); a click
 * on a row of the panel, or an action, tells [clicked], which becomes the request of that terminal when the window change arrives, and does
 * nothing when it does not (a click inside the active window flashes nothing). A switch that no terminal was asked for flashes the terminal that
 * has the focus. Every switch gives the frame of the new terminal a full flash from its start, and the flash of the
 * terminals of the other projects ends at once (the time that a brief loss of the focus is allowed is for a pass of the focus inside the project, not
 * for a switch). A click on a notification also switches to a project, and that is one flash: an arrival is a request of the click or of the window
 * change, and a request that finds the flash of the other kind playing for the same terminal, started less than [FrameFlashStyle.SAME_ACTION_MILLIS]
 * ago, does not restart it, when the last arrival was in the project of that terminal. Returning to a project after another one is a new arrival.
 *
 * **The flash of a call** (the yellow and the red frame). It follows the flash of the row, by the same calls of the notifier ([RowFlasher]):
 * [call] when the plugin notifies the user about an agent that asks or failed, [end] when the terminal leaves the waiting set or gets the
 * focus, [ideActivated] when the user returns to the IDE. The call waits for the frame of its state to be visible and for the IDE to be the
 * active application, as the row waits for the return of the user, as long as the agent still waits, and plays once from then. A frame that is
 * only redrawn, comes back after the focus left, after a change of the tab, of the layout, of the size or of the theme, or shows at the start of
 * the IDE does not flash, as no call is made for it. A new call (the agent asks, then fails) starts the flash again, in the colour of its
 * state. While its frame is away (another tab) a playing flash goes on with its clock and is not drawn. A call that has no frame (Finished)
 * makes no flash here.
 *
 * Both are off while [enabled] says so, and turn off at once: [settingsChanged] drops what plays.
 *
 * Call it on the event dispatch thread; the listeners run there too.
 *
 * @param clock the time in milliseconds, which only has to grow
 * @param ideActive whether the IDE is the active application of the system now
 * @param enabled whether the user wants the flashes (the setting of the plugin)
 */
internal class FrameFlashes(
    private val clock: () -> Long = { System.nanoTime() / NANOS_IN_MILLI },
    private val ideActive: () -> Boolean = { ApplicationManager.getApplication().isActive },
    private val enabled: () -> Boolean = { service<AiAgentDashboardSettings>().highlight },
) : FrameFlasher,
    RowFlasher {
    /** A flash of a call that plays: the frame of [state] of its terminal glows at [strength] (0 to 1). */
    class CallLevel(
        val state: AgentState,
        val strength: Float,
    )

    private class Call(
        val state: AgentState,
        val startedAt: Long,
    )

    // The requests that wait for their frame, with the time of the request, and the flashes that play, with the time of their start.
    private val requested = LinkedHashMap<TerminalTarget, Long>()
    private val playing = LinkedHashMap<TerminalTarget, Long>()

    // The switches to a project that wait for the focus to arrive in one of its terminals, with the time of the switch, and the kind of each
    // flash that plays, which tells whether a new request is the same action of the user.
    private val switching = LinkedHashMap<String, Long>()
    private val startedBySwitch = HashSet<TerminalTarget>()

    // The terminal that the user asked for by a click in the panel, for each project, with the time of the click: it becomes a request when the window
    // of that project becomes active.
    private val clicks = HashMap<String, Pair<TerminalTarget, Long>>()

    // The project that the user arrived in last, by a click on a notification or by a switch of the window, and for each switch that waits the project
    // of the arrival before it: a request is the same action as a flash that plays only when no other project was arrived in between.
    private var lastArrival: String? = null
    private val arrivalBefore = HashMap<String, String?>()

    // For a flash that plays while its frame is not visible: since when it is away.
    private val away = HashMap<TerminalTarget, Long>()

    // The calls that wait for their frame, with the state of the call, and the flashes of calls that play.
    private val calling = LinkedHashMap<TerminalTarget, AgentState>()
    private val calls = LinkedHashMap<TerminalTarget, Call>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Synchronized
    override fun opened(target: TerminalTarget) {
        if (!enabled()) return
        val running = playing[target]
        val previous = lastArrival
        lastArrival = target.projectId
        // The switch to the project of the terminal flashed it already, and this click is the same action: nothing was arrived in between.
        if (running != null && target in startedBySwitch && previous == target.projectId &&
            clock() - running < FrameFlashStyle.SAME_ACTION_MILLIS
        ) {
            return
        }
        playing.remove(target)
        startedBySwitch.remove(target)
        away.remove(target)
        requested[target] = clock()
        changed()
    }

    /**
     * The user came to the window of the project [projectId], and it is not the window of the project that was active before: the blue frame of the
     * terminal that has the keyboard focus there flashes when it shows.
     */
    @Synchronized
    fun switchedTo(projectId: String) {
        if (!enabled()) return
        val now = clock()
        val before = lastArrival
        lastArrival = projectId
        val clicked = clicks.remove(projectId)?.takeIf { now - it.second <= FrameFlashStyle.WAIT_MILLIS }?.first
        val asked = requested.any { (target, since) -> target.projectId == projectId && now - since <= FrameFlashStyle.WAIT_MILLIS }
        // A switch that waited for an earlier arrival has nothing to wait for now.
        if (asked || clicked != null) switching.remove(projectId)
        when {
            // A request for a terminal of the project waits already (a click on a notification): the flash is that request's. The window is
            // brought to the front with the focus where it was before, and a flash of the switch would be spent on that terminal first.
            asked -> {}

            // A click on a row in the panel is the same, and it comes as a request now, as the window change shows that it is a switch.
            clicked != null -> {
                playing.remove(clicked)
                startedBySwitch.remove(clicked)
                away.remove(clicked)
                requested[clicked] = now
            }

            else -> {
                arrivalBefore[projectId] = before
                switching[projectId] = now
            }
        }
        // The terminals that were left have no flash any more, and no request waits for them: the allowance for a brief loss of the focus is for a
        // pass of the focus inside a project, and a window change is not that.
        val left = playing.keys.filter { it.projectId != projectId }
        left.forEach {
            playing.remove(it)
            away.remove(it)
            startedBySwitch.remove(it)
        }
        switching.keys.retainAll { it == projectId }
        changed()
    }

    /**
     * The user asked for [target] by a click on its row in the panel, or by an action: the window of its project is being brought to the front and
     * the terminal focused. This is not a request for a flash, because a click inside the window that is already active flashes nothing: only when
     * the window change that it causes arrives ([switchedTo], within [FrameFlashStyle.WAIT_MILLIS]) the click becomes a request for the frame of
     * this terminal, and that switch flashes it and no other terminal of the window. Called before the window is raised.
     */
    @Synchronized
    fun clicked(target: TerminalTarget) {
        if (!enabled()) return
        val now = clock()
        clicks.values.removeAll { now - it.second > FrameFlashStyle.WAIT_MILLIS }
        clicks[target.projectId] = target to now
    }

    @Synchronized
    override fun call(
        target: TerminalTarget,
        state: AgentState,
    ) {
        if (!enabled()) return
        val replaced = calls.remove(target) != null
        calling.remove(target)
        // Only the states that have a frame flash it: Finished has none.
        if (state != AgentState.YOUR_TURN && state != AgentState.FAILED) {
            if (replaced) changed()
            return
        }
        if (StateColours.of(state) == null) return
        calling[target] = state
        changed()
    }

    /**
     * The plugin goes to [terminalId] of the project [projectId] on the request of the user: the window of the project is brought to the front by this, and its frames show
     * with the calls that wait for them. The calls of the other terminals of the project that wait now are dropped, before the window is raised, so the order of the events
     * of the window does not matter, and only the terminal of the user flashes. A call that comes due after this one, the terminals of other projects, and a return of the
     * user by himself are not touched. Without a [terminalId] all the waiting calls of the project are dropped.
     */
    @Synchronized
    fun navigating(
        projectId: String,
        terminalId: String?,
    ) {
        calling.keys.removeAll { it.projectId == projectId && it.terminalId != terminalId }
    }

    @Synchronized
    override fun end(target: TerminalTarget) {
        val had = calling.remove(target) != null || calls.remove(target) != null
        if (had) changed()
    }

    @Synchronized
    override fun ideActivated() {
        // A call that waits for the return of the user plays when the frames look again.
        if (calling.isNotEmpty()) changed()
    }

    /**
     * Looks at the terminals of the project [projectId], of which [visible] have a blue frame that shows now and [shown] have the frame of a
     * state that shows now, with that state: starts the flash of a request whose frame is visible while the IDE is active, ends the flash of a
     * terminal whose frame was not visible for [FrameFlashStyle.LEAVE_MILLIS], starts the flash of a call whose frame of that state is visible
     * while the IDE is active, and forgets the requests that waited too long and the flashes that ran out. The terminals of other projects are
     * not touched.
     */
    @Synchronized
    fun update(
        projectId: String,
        visible: Collection<TerminalTarget>,
        shown: Map<TerminalTarget, AgentState> = emptyMap(),
    ) {
        if (!enabled()) return
        val now = clock()
        requested.entries.removeAll { (target, since) -> target.projectId == projectId && now - since > FrameFlashStyle.WAIT_MILLIS }
        if (switching[projectId]?.let { now - it > FrameFlashStyle.WAIT_MILLIS } == true) switching.remove(projectId)
        playing.entries.removeAll { (target, since) ->
            when {
                target.projectId != projectId -> {
                    false
                }

                now - since >= FrameFlashStyle.TOTAL_MILLIS -> {
                    true
                }

                target in visible -> {
                    away.remove(target)
                    false
                }

                else -> {
                    now - away.getOrPut(target) { now } >= FrameFlashStyle.LEAVE_MILLIS
                }
            }
        }
        away.keys.retainAll(playing.keys)
        calls.entries.removeAll { (target, call) -> target.projectId == projectId && now - call.startedAt >= FrameFlashStyle.TOTAL_MILLIS }
        if (!ideActive()) return
        val starting = requested.keys.filter { it.projectId == projectId && it in visible }
        for (target in starting) {
            requested.remove(target)
            playing[target] = now
            startedBySwitch.remove(target)
        }
        if (switching.containsKey(projectId) && visible.isNotEmpty()) {
            switching.remove(projectId)
            val previous = arrivalBefore.remove(projectId)
            for (target in visible) {
                val running = playing[target]
                // One arrival is one flash: a click on a notification asked for the same frame, and its flash goes on. After an arrival in another
                // project (A, B, A, B) the flash of the last visit is old news, and the frame flashes from its start.
                if (running != null && previous == projectId && now - running < FrameFlashStyle.SAME_ACTION_MILLIS) continue
                playing[target] = now
                away.remove(target)
                startedBySwitch += target
            }
        }
        startedBySwitch.retainAll(playing.keys)
        val called = calling.entries.filter { (target, state) -> target.projectId == projectId && shown[target] == state }
        for ((target, state) in called) {
            calling.remove(target)
            calls[target] = Call(state, now)
        }
    }

    /** The flashes after a click that play now with their strength from 0 to 1, see [RowFlashStyle.strength]. A flash that ran out is not listed. */
    @Synchronized
    fun levels(): Map<TerminalTarget, Float> {
        if (!enabled()) return emptyMap()
        val now = clock()
        return playing.mapValues { (_, since) -> RowFlashStyle.strength(now - since) }.filterValues { it > 0f }
    }

    /** The flashes of calls that play now, with their state and strength. A flash that ran out is not listed. */
    @Synchronized
    fun callLevels(): Map<TerminalTarget, CallLevel> {
        if (!enabled()) return emptyMap()
        val now = clock()
        return calls
            .mapValues { (_, call) -> CallLevel(call.state, RowFlashStyle.strength(now - call.startedAt)) }
            .filterValues { it.strength > 0f }
    }

    /**
     * Whether the frames of the project [projectId] have something to look at every picture: a request that waits or a flash that plays. A request
     * that waited too long and a flash that ran out do not count, so what is asked for ends the looking by itself. A call that waits for its frame
     * does not count: it needs no looking until the frame shows, which the frames see at their own changes.
     */
    @Synchronized
    fun isActive(projectId: String): Boolean {
        if (!enabled()) return false
        val now = clock()
        return requested.any { (target, since) -> target.projectId == projectId && now - since <= FrameFlashStyle.WAIT_MILLIS } ||
            switching[projectId]?.let { now - it <= FrameFlashStyle.WAIT_MILLIS } == true ||
            playing.any { (target, since) -> target.projectId == projectId && now - since < FrameFlashStyle.TOTAL_MILLIS } ||
            calls.any { (target, call) -> target.projectId == projectId && now - call.startedAt < FrameFlashStyle.TOTAL_MILLIS }
    }

    /** Drops every request, call and flash of the project [projectId]. */
    @Synchronized
    fun clear(projectId: String) {
        away.keys.removeAll { it.projectId == projectId }
        startedBySwitch.removeAll { it.projectId == projectId }
        arrivalBefore.remove(projectId)
        clicks.remove(projectId)
        if (lastArrival == projectId) lastArrival = null
        val had =
            listOf(
                switching.remove(projectId) != null,
                requested.keys.removeAll { it.projectId == projectId },
                playing.keys.removeAll { it.projectId == projectId },
                calling.keys.removeAll { it.projectId == projectId },
                calls.keys.removeAll { it.projectId == projectId },
            ).any { it }
        if (had) changed()
    }

    /** The user changed the setting of the flashes: when they are off now, what waits and what plays is dropped at once, and the frames look again. */
    @Synchronized
    fun settingsChanged() {
        if (enabled()) return
        val had = requested.isNotEmpty() || playing.isNotEmpty() || calling.isNotEmpty() || calls.isNotEmpty() || switching.isNotEmpty()
        requested.clear()
        switching.clear()
        clicks.clear()
        startedBySwitch.clear()
        arrivalBefore.clear()
        lastArrival = null
        playing.clear()
        away.clear()
        calling.clear()
        calls.clear()
        if (had) changed()
    }

    /** Calls [listener] after a request or a call is made or dropped, until [parent] is disposed. */
    fun onChanged(
        parent: Disposable,
        listener: () -> Unit,
    ) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
    }

    /** How many listeners are registered, for the tests of the unload. */
    internal val listenerCount: Int get() = listeners.size

    private fun changed() = listeners.forEach { it() }

    private companion object {
        const val NANOS_IN_MILLI = 1_000_000L
    }
}
