package tools.automatis.aiagentdashboard.agent

import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState

/** What one look at the harness of a terminal found. The tracker finds one of them, and none for a harness without a signal. */
internal enum class AgentObservation {
    /** The harness works. */
    WORKING,

    /** The harness asks the user a question or for a permission. */
    ASKS,

    /** The harness neither works nor asks. */
    RESTING,

    /** The harness neither works nor asks, and a shell that it started in the background still runs. */
    SHELL,

    /** The harness neither works nor asks, and its last turn ended with an error: an API error, a usage limit, no network. */
    FAILED,
}

/**
 * The [AgentState] of the harness of one terminal. The tracker gives it what it sees each time it looks; the machine keeps
 * what came before, because Finished is a change: the harness worked, and the user has not looked since.
 *
 * - While the harness works, the state is Working.
 * - A harness that asks is in Your Turn, until it works again or stops asking. Focus does not clear it. When the question goes
 *   without work the user has answered, and the state is the idle look.
 * - When a turn ends, the state is Finished, unless the terminal has the keyboard focus at that moment, because then the user
 *   is looking and the state is the idle look. Finished stays while the terminal has no focus, whatever else the harness says,
 *   so that nothing takes the invitation away, and becomes the idle look when the terminal gets the focus.
 * - A turn that ends with an error is Failed, and it is a Finished of its own kind: the same look at the focus, the same stay while the
 *   terminal has no focus, the same end when it gets the focus, and work or a question replaces it. It comes from Working, Your Turn,
 *   Finished and Failed. From any other state the signal of the error gives the idle look, because the signal of a source can stay after the user looked.
 * - The idle look is Idle, or External Wait while a shell that the harness started in the background still runs: a harness that
 *   is not working and not asking and has such a shell shows the clock in place of the plain agent icon. It is a state of rest,
 *   not a wait of the agent: the focus does not matter, and when the shell ends and nothing follows the state is Idle, quietly.
 *   A turn that ends with such a shell is Finished first, because the shell can be a server that runs for hours across turns.
 * - A harness that is seen for the first time, and one that replaces another in the terminal, starts as the idle look unless it
 *   works or asks: nothing finished while the plugin watched. A harness without an observable signal is Idle.
 * - A terminal without a harness has no state.
 */
internal class AgentStateMachine {
    var state = AgentState.NONE
        private set

    private var process: ProcessId? = null

    /** The state after the last look, or [AgentState.NONE] when that look was of another process than [process]. */
    fun stateFor(process: ProcessId?): AgentState = if (process == this.process) state else AgentState.NONE

    /**
     * Takes one look and returns the state after it. [process] is the process of the harness, or null when none runs;
     * [observation] is null for a harness that has no signal to observe; [focused] tells whether the terminal has the keyboard
     * focus.
     */
    fun update(
        process: ProcessId?,
        observation: AgentObservation?,
        focused: Boolean,
    ): AgentState {
        state =
            when {
                process == null -> AgentState.NONE
                observation == null -> AgentState.IDLE
                else -> next(stateFor(process), observation, focused)
            }
        this.process = process
        return state
    }

    private fun next(
        previous: AgentState,
        observation: AgentObservation,
        focused: Boolean,
    ): AgentState =
        when {
            observation == AgentObservation.WORKING -> AgentState.WORKING
            observation == AgentObservation.ASKS -> AgentState.YOUR_TURN
            observation == AgentObservation.FAILED && !focused && previous in FAILS_FROM -> AgentState.FAILED
            observation != AgentObservation.FAILED && !focused && previous == AgentState.FAILED -> AgentState.FAILED
            !focused && (previous == AgentState.WORKING || previous == AgentState.FINISHED) -> AgentState.FINISHED
            observation == AgentObservation.SHELL -> AgentState.EXTERNAL_WAIT
            else -> AgentState.IDLE
        }

    private companion object {
        // The states from which an error of the harness is a failure that the user has not seen.
        val FAILS_FROM = setOf(AgentState.WORKING, AgentState.YOUR_TURN, AgentState.FINISHED, AgentState.FAILED)
    }
}
