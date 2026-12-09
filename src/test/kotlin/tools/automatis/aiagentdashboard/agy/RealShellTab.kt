package tools.automatis.aiagentdashboard.agy

import com.intellij.openapi.project.Project
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.testFramework.PlatformTestUtil

/**
 * A tab of the IDE terminal with a real shell. A shell is a process of this test run, and it has to be gone when the test ends: a shell that
 * stays alive keeps a thread of the platform waiting for it, and the thread check at the end of a later test of the run reports that thread as
 * leaked. The check belongs to a different test, so the failure shows up there, and only when the timing puts the waiting thread in its way.
 *
 * The tab has to be closed while the event queue still runs: a close that is left to the disposal at the end of the test does not end the shell.
 *
 * The tab also has to be closed only after the IDE has finished to start its terminal session. The shell process runs, and prints its first prompt,
 * before the session is registered: a close in that moment removes the tab of the session that does not exist yet, the session that is registered a
 * moment later has no owner, and nothing ends its shell until the project is disposed.
 */
internal class RealShellTab(
    private val project: Project,
    private val create: () -> TerminalToolWindowTab,
) {
    private val shellsBefore = shells().map { it.pid() }.toSet()
    private var tab: TerminalToolWindowTab? = null

    /** Opens the tab. */
    fun open() {
        tab = create()
    }

    /** Closes the tab, once its session is started, and waits until the shells that it started are gone. */
    fun close() {
        val opened = tab ?: return
        tab = null
        val sessionDeadline = System.currentTimeMillis() + SESSION_START_TIMEOUT_MS
        while (opened.view.sessionState.value == TerminalViewSessionState.NotStarted && System.currentTimeMillis() < sessionDeadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(POLL_MS)
        }
        val sessionState = opened.view.sessionState.value
        TerminalToolWindowTabsManager.getInstance(project).closeTab(opened)
        val deadline = System.currentTimeMillis() + SHELL_END_TIMEOUT_MS
        while (started().isNotEmpty() && System.currentTimeMillis() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(POLL_MS)
        }
        val left = started()
        check(left.isEmpty()) {
            "The shells of the tab are still alive after $SHELL_END_TIMEOUT_MS ms (session at the close: $sessionState): " +
                left.joinToString { "${it.pid()} ${it.info().commandLine().orElse("?")}" }
        }
    }

    private fun started() = shells().filter { it.pid() !in shellsBefore }

    private fun shells(): List<ProcessHandle> {
        val children = ProcessHandle.current().children()
        return children.filter { it.isAlive }.toList()
    }

    private companion object {
        const val SESSION_START_TIMEOUT_MS = 30_000L
        const val SHELL_END_TIMEOUT_MS = 30_000L
        const val POLL_MS = 50L
    }
}
