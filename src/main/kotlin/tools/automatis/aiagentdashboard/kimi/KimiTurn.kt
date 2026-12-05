package tools.automatis.aiagentdashboard.kimi

import tools.automatis.aiagentdashboard.agent.TitleSignal

/**
 * What the events of one Kimi Code process say about its turn: works, asks, rests or has failed. The rules, from what was seen on a live Kimi Code:
 * - A turn works from `TurnStarted` until `Stop`, `StopFailure` or `Interrupt` (Escape while the model streams gives only `Interrupt`).
 * - A turn that ends with `StopFailure` (an API error, a usage limit, no network) has failed, and the signal stays failed until the next turn
 *   starts, or `Interrupt` or `SessionEnd` comes. `Stop` and `StopFailure` of a turn that has ended change nothing: the turn is final.
 * - It asks from `PermissionRequest` until `PermissionResult`, and from `PreToolUse` until `PostToolUse` or `PostToolUseFailure` of a
 *   tool that asks the user (see [ASKING_TOOLS]); the script is configured to report no other tool.
 * - The hooks run as parallel processes, so a line can come out of order, within a millisecond. A turn that has ended is final: a tool event
 *   that comes after its end is ignored until the next `TurnStarted`, and so is a `Stop` of an earlier turn after a later one began. A request that
 *   lost its result to such an order is cleared at the end of the turn, which ends every question.
 * - A subagent has its own `TurnStarted` and `Stop`, between `SubagentStart` and `SubagentStop`, and its `Stop` has a turn number that can be
 *   the one of the main turn. While a subagent runs in an open turn, `TurnStarted`, `Stop` and `StopFailure` are ignored. A subagent that starts
 *   while no turn is open (a line that came out of order) counts for nothing, and a turn that begins while none is open has no subagents. `Interrupt` ends the turn also then,
 *   because the user stops all of it. A `SubagentStop` that never comes (a subagent that failed) keeps the turn working until `Interrupt`,
 *   `SessionEnd` or the end of the process, which the reader of the files notices.
 */
internal class KimiTurn {
    private var open = false
    private var number: Long? = null
    private var permissions = 0
    private var questions = 0
    private var subagents = 0
    private var failed = false

    /** What the turn does now. */
    val signal: TitleSignal
        get() =
            when {
                !open -> if (failed) TitleSignal.FAILED else TitleSignal.OTHER
                permissions > 0 || questions > 0 -> TitleSignal.ASKS
                else -> TitleSignal.WORKING
            }

    fun accept(line: KimiHookLine) {
        when (line.event) {
            KimiEvent.TurnStarted -> {
                if (!open || subagents == 0) begin(line.turn)
            }

            KimiEvent.Stop, KimiEvent.StopFailure -> {
                if (open && subagents == 0 && !isEarlier(line.turn)) end(failed = line.event == KimiEvent.StopFailure)
            }

            KimiEvent.Interrupt, KimiEvent.SessionEnd -> {
                end(failed = false)
                subagents = 0
            }

            KimiEvent.PermissionRequest -> {
                if (open) permissions++
            }

            KimiEvent.PermissionResult -> {
                if (open && permissions > 0) permissions--
            }

            KimiEvent.PreToolUse -> {
                if (open && line.tool in ASKING_TOOLS) questions++
            }

            KimiEvent.PostToolUse, KimiEvent.PostToolUseFailure -> {
                if (open && line.tool in ASKING_TOOLS && questions > 0) questions--
            }

            KimiEvent.SubagentStart -> {
                if (open) subagents++
            }

            KimiEvent.SubagentStop -> {
                if (subagents > 0) subagents--
            }
        }
    }

    // A turn that begins while none is open is the main turn: no subagent of an earlier turn is left in it.
    private fun begin(turn: Long?) {
        open = true
        failed = false
        number = turn
        permissions = 0
        questions = 0
        subagents = 0
    }

    private fun end(failed: Boolean) {
        open = false
        this.failed = failed
        permissions = 0
        questions = 0
    }

    // The end of an earlier turn that arrives after the start of a later one.
    private fun isEarlier(turn: Long?): Boolean {
        val current = number
        return open && turn != null && current != null && turn < current
    }

    internal companion object {
        /** The tools that ask the user: the question tool and the review of a plan. */
        val ASKING_TOOLS = setOf("AskUserQuestion", "ExitPlanMode")
    }
}
