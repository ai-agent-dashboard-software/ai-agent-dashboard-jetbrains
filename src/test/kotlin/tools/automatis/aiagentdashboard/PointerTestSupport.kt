package tools.automatis.aiagentdashboard

import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.event.MouseEvent

/**
 * The entries of the tests that look at every kind of row: the blocks are alpha with its terminal, beta and the Hidden group
 * (collapsed), which holds gamma.
 */
internal object EveryKindOfRow {
    val alpha = ProjectEntry("/work/alpha", "alpha", "/work/alpha", terminals = listOf(TerminalEntry("t1", "bash", TerminalState.RUNNING)))
    val beta = ProjectEntry("/work/beta", "beta", "/work/beta")
    val hiddenGamma = ProjectEntry("/work/gamma", "gamma", "/work/gamma", hidden = true)
    val entries = listOf(alpha, beta, hiddenGamma)
}

/**
 * A click as the platform delivers it: the press first, which the pointer behaviour needs to know what is under the pointer, and then
 * the release. The press is built from the release, so it has the same place, button and modifier keys.
 */
internal fun RowPointerBehaviour.pressAndRelease(
    release: MouseEvent,
    clickCount: Int = 1,
): Boolean {
    gestureListener.mousePressed(
        MouseEvent(
            release.component,
            MouseEvent.MOUSE_PRESSED,
            release.`when`,
            release.modifiersEx,
            release.x,
            release.y,
            clickCount,
            false,
            release.button,
        ),
    )
    return clickListener.onClick(release, clickCount)
}
