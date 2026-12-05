package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import tools.automatis.aiagentdashboard.TerminalTarget
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** How long the keyboard focus must stay in a terminal before the terminal counts as seen. */
internal val SEEN_SETTLE: Duration = 200.milliseconds

/**
 * The terminal that the user has seen: the one that the keyboard focus rests on.
 *
 * The keyboard focus does not always go straight to the terminal that the user goes to. A switch from a notification, a click on a row of
 * a panel and the activation of a window move the focus with several requests, and the focus can stand in another terminal between them (the
 * terminal of the window that was focused last, the next one in a split pane). Such a terminal is not seen by the user, and it must keep
 * its notification and its Finished or Failed state. So a terminal counts as seen only when the focus stays in it for [settle]; a focus that
 * moves on sooner is a pass and counts for nothing. Leaving a terminal is not delayed: the focus that is in no terminal is the same at once.
 *
 * This is for what the user has to have seen (the notifications and the states Finished and Failed). The mark of the focused row, the
 * frame and Focus Mode follow [AiAgentDashboardModel.focusedTerminal], which is not delayed.
 */
internal object SeenFocus {
    private val LOG = logger<SeenFocus>()
    private const val NANOS_PER_MILLI = 1_000_000L

    /**
     * The terminal of [focused] that has had the focus for [settle], in [scope]. [settle] is read when a terminal gets the focus.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun of(
        focused: Flow<TerminalTarget?>,
        scope: CoroutineScope,
        settle: () -> Duration,
    ): StateFlow<TerminalTarget?> =
        focused
            .transformLatest { target ->
                if (target != null) wait(settle())
                emit(target)
            }.stateIn(scope, SharingStarted.Eagerly, null)

    // A new value of the flow cancels the wait: the focus moved on, and the terminal was passed through. The log says how long the focus stayed,
    // so that the log of a real switch shows whether the pass was short; it holds no text of a terminal.
    private suspend fun wait(settle: Duration) {
        val started = System.nanoTime()
        try {
            delay(settle)
        } catch (e: CancellationException) {
            val stayed = (System.nanoTime() - started) / NANOS_PER_MILLI
            LOG.debug("The focus passed through a terminal after $stayed ms, less than $settle: it is not seen")
            throw e
        }
    }
}
