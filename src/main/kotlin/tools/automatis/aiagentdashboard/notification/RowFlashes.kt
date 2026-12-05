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
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt

/** How the row of a terminal flashes: the strength and the times, all in one place, because they are tuned by eye. */
internal object RowFlashStyle {
    /**
     * The opacity of the colour of the state over the row at the peak, from 0 to 1, in a light theme and in a dark one. The bright marks of
     * the dark theme leave less room for the letters of the row: at this level the letters keep a contrast of 4.5 to 1 on the plain row, on
     * a hovered row and on a selected one, in both themes.
     */
    const val PEAK_ALPHA_LIGHT = 0.4f
    const val PEAK_ALPHA_DARK = 0.22f

    /** The time from the start to the peak, in milliseconds. */
    const val RISE_MILLIS = 150L

    /** The time from the peak to nothing, in milliseconds. */
    const val FADE_MILLIS = 1500L

    /** The time between two repaints of the flashing rows, in milliseconds: about 40 pictures in a second. */
    const val FRAME_MILLIS = 25L

    /** The whole time of a flash. */
    const val TOTAL_MILLIS = RISE_MILLIS + FADE_MILLIS

    /**
     * The strength of a flash [elapsed] milliseconds after its start, from 0 to 1: it rises to 1 in [RISE_MILLIS], fast at first and
     * slower near the top, falls to 0 in [FADE_MILLIS] along half a wave of a cosine, so that it has no corner at the top and none at the end, and is 0 before the start
     * and after the end. It never rises again: a flash is one pulse and not a blink.
     */
    fun strength(elapsed: Long): Float =
        when {
            elapsed <= 0 -> 0f
            elapsed < RISE_MILLIS -> 1f - (1f - elapsed.toFloat() / RISE_MILLIS).pow(2)
            elapsed < TOTAL_MILLIS -> (0.5 * (1 + cos(PI * (elapsed - RISE_MILLIS) / FADE_MILLIS))).toFloat()
            else -> 0f
        }

    /** The opacity of the colour from 0 to 255 for a [strength] of the flash, in a light theme ([bright]) or a dark one. */
    fun alpha(
        strength: Float,
        bright: Boolean,
    ): Int = ((if (bright) PEAK_ALPHA_LIGHT else PEAK_ALPHA_DARK) * strength * 255).roundToInt()
}

/** What the notifier tells the rows. The seam of [WaitingTerminalNotifier]. */
internal interface RowFlasher {
    /** The plugin notifies the user about [target], whose agent is in [state]: its row flashes, or flashes when the user returns to the IDE. */
    fun call(
        target: TerminalTarget,
        state: AgentState,
    )

    /** The terminal [target] left the waiting set, or the user went there: its flash ends, and one that waits for the return is dropped. */
    fun end(target: TerminalTarget)

    /** The IDE became the active application. */
    fun ideActivated()

    /** A flasher that does nothing, for a notifier without rows. */
    object None : RowFlasher {
        override fun call(
            target: TerminalTarget,
            state: AgentState,
        ) = Unit

        override fun end(target: TerminalTarget) = Unit

        override fun ideActivated() = Unit
    }
}

/** Tells every flasher of [all] what the notifier tells the rows: the rows of the panels and the frames of the terminals flash by one rule. */
internal class RowFlashers(
    private val all: List<RowFlasher>,
) : RowFlasher {
    override fun call(
        target: TerminalTarget,
        state: AgentState,
    ) = all.forEach { it.call(target, state) }

    override fun end(target: TerminalTarget) = all.forEach { it.end(target) }

    override fun ideActivated() = all.forEach { it.ideActivated() }
}

/**
 * Who flashes and how strongly at a time, as a function of the calls of the notifier and of a clock. It knows no component: the rows of the
 * panels ask [levels] and paint them, and listen to [onChanged] to know when to start looking.
 *
 * A terminal flashes once for each call, with the colour of its state, and a new call for it starts its flash again. While the IDE is not the
 * active application ([ideActive]) a call is kept and plays when the IDE becomes active ([ideActivated]), all kept calls at the same moment,
 * unless the terminal left the waiting set by then ([end]). A flash that ran out is forgotten, so nothing is kept for a row that does not flash.
 *
 * Call it on the event dispatch thread; the listeners run there too.
 *
 * @param clock the time in milliseconds, which only has to grow
 * @param ideActive whether the IDE is the active application of the system now
 * @param enabled whether the user wants the flashes (the setting of the plugin); while it is off nothing flashes, see [settingsChanged]
 */
internal class RowFlashes(
    private val clock: () -> Long = { System.nanoTime() / NANOS_IN_MILLI },
    private val ideActive: () -> Boolean = { ApplicationManager.getApplication().isActive },
    private val enabled: () -> Boolean = { service<AiAgentDashboardSettings>().flashes },
) : RowFlasher {
    /** A flash that plays: the row of [target] is painted with the colour of [state] at [strength] (0 to 1), see [RowFlashStyle.alpha]. */
    class Level(
        val target: TerminalTarget,
        val state: AgentState,
        val strength: Float,
    )

    private class Playing(
        val state: AgentState,
        val startedAt: Long,
    )

    private val playing = LinkedHashMap<TerminalTarget, Playing>()
    private val waitingForReturn = LinkedHashMap<TerminalTarget, AgentState>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Synchronized
    override fun call(
        target: TerminalTarget,
        state: AgentState,
    ) {
        // A state that has no colour is no call that the user waits for.
        if (StateColours.of(state) == null || !enabled()) return
        if (ideActive()) {
            waitingForReturn.remove(target)
            playing[target] = Playing(state, clock())
            changed()
        } else {
            // The rows see no change of what is kept for the return, only the end of a flash that played.
            val replaced = playing.remove(target) != null
            waitingForReturn[target] = state
            if (replaced) changed()
        }
    }

    @Synchronized
    override fun end(target: TerminalTarget) {
        val ended = playing.remove(target) != null
        waitingForReturn.remove(target)
        if (ended) changed()
    }

    @Synchronized
    override fun ideActivated() {
        if (waitingForReturn.isEmpty()) return
        val start = clock()
        for ((target, state) in waitingForReturn) playing[target] = Playing(state, start)
        waitingForReturn.clear()
        changed()
    }

    /** The user changed the setting of the flashes: when they are off now, every flash that plays or waits is dropped at once, and the rows look again. */
    @Synchronized
    fun settingsChanged() {
        if (enabled()) return
        val had = playing.isNotEmpty()
        playing.clear()
        waitingForReturn.clear()
        if (had) changed()
    }

    /** Whether some flash plays now. A flash that ran out is forgotten here. */
    @Synchronized
    fun isPlaying(): Boolean {
        if (!enabled()) return false
        forgetFinished(clock())
        return playing.isNotEmpty()
    }

    /** The flashes that play now with their strength, in the order of the calls. A flash that ran out is forgotten here. */
    @Synchronized
    fun levels(): List<Level> {
        if (!enabled()) return emptyList()
        val now = clock()
        forgetFinished(now)
        return playing.map { (target, flash) -> Level(target, flash.state, RowFlashStyle.strength(now - flash.startedAt)) }
    }

    private fun forgetFinished(now: Long) {
        if (playing.isEmpty()) return
        playing.values.removeAll { now - it.startedAt >= RowFlashStyle.TOTAL_MILLIS }
    }

    /** Calls [listener] after a flash starts or ends, until [parent] is disposed. A flash that runs out is no change: [isPlaying] tells. */
    fun onChanged(
        parent: Disposable,
        listener: () -> Unit,
    ) {
        listeners += listener
        Disposer.register(parent) { listeners -= listener }
    }

    private fun changed() = listeners.forEach { it() }

    private companion object {
        const val NANOS_IN_MILLI = 1_000_000L
    }
}
