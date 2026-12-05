package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import javax.swing.JLabel

/** The panes that the source of the terminals gives for the layout: none on IDE 2026.1, which lists the tabs of a split pane differently. */
class IdeTerminalSourcePanesTest : BasePlatformTestCase() {
    private fun createSource(): IdeTerminalSource {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        return IdeTerminalSource(project, scope, testRootDisposable) { true }
    }

    fun testTheSourceGivesNoPanesOnIde20261AndGivesThemOnTheLaterReleases() {
        val panes = createSource().panes

        if (tabsOnlyInTabManager) assertNull(panes) else assertNotNull(panes)
    }

    fun testAContentOfTheToolWindowIsToldToTheListenersOfThePanes() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val source = createSource()
        val panes = source.panes ?: return
        terminal.contentManager
        source.terminals()
        var told = 0
        val registration = panes.onChanged { told++ }

        terminal.contentManager.addContent(ContentFactory.getInstance().createContent(JLabel(), "tab", false))

        assertTrue(told > 0)
        registration.close()
    }
}
