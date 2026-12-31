package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.registry.Registry
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.impl.content.ToolWindowContentUi
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.EmptyIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import tools.automatis.aiagentdashboard.TabMarkIcon
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.notification.RowFlashes
import tools.automatis.aiagentdashboard.waitFor
import javax.swing.JLabel

/** Turns the action "Open in Editor Tab" of the platform on or off until the end of [parent]. */
internal fun setOpenInEditor(
    on: Boolean,
    parent: Disposable,
) = Registry.get("toolwindow.open.tab.in.editor").setValue(on, parent)

/** The marks over the contents of the platform, as the source of the terminals finds them: a tab that moves, that gets its view and that closes. */
class TabMarksContentTest : BasePlatformTestCase() {
    private val agent = TabAgent(Harness("claude-code", "Claude Code"), AgentState.FINISHED)
    private lateinit var life: Disposable
    private lateinit var source: IdeTerminalSource

    private fun restoredTab(name: String): Content = ContentFactory.getInstance().createContent(JLabel(), name, false)

    // The marks of a project whose terminals all have an agent.
    private fun start(): TabMarks {
        life = Disposer.newDisposable(testRootDisposable, "TabMarksContentTest")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        source = IdeTerminalSource(project, scope, life) { true }
        return TabMarks(
            source,
            life,
            agentOf = { agent },
            flashes = RowFlashes({ 0 }, { true }, { true }),
            projectId = "p",
            targetOf = { TerminalTarget("p", it.title) },
            tabRow = { null },
            repeatWhile = { AutoCloseable {} },
        ).also(TabMarks::start)
    }

    private fun assertMarked(content: Content) {
        assertTrue("the icon of ${content.displayName}: ${content.icon}", content.icon is TabMarkIcon)
        assertEquals(true, content.getUserData(ToolWindow.SHOW_CONTENT_ICON))
        assertEquals(false, content.getUserData(ToolWindowContentUi.NOT_SELECTED_TAB_ICON_TRANSPARENT))
    }

    private fun assertNotMarked(content: Content) {
        assertNull(content.icon)
        assertNull(content.getUserData(ToolWindow.SHOW_CONTENT_ICON))
        assertNull(content.getUserData(ToolWindowContentUi.NOT_SELECTED_TAB_ICON_TRANSPARENT))
        assertNull(content.tabColor)
    }

    private fun settle() = PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

    fun testTheTabsAreMarkedWhenTheToolWindowIsShownAndTheMarksDoNotCreateItsContent() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        start()
        settle()
        assertFalse(terminal.contentManagerCreated)

        val tab = restoredTab("agent")
        terminal.contentManager.addContent(tab)
        terminal.show()
        settle()

        assertMarked(tab)
    }

    // The IDE makes the editor tab from the content, with the icon that it has when the removal is over: it would keep an icon of the plugin.
    fun testATabThatMovesToTheEditorAreaHasItsOwnLookWhenTheRemovalIsOverAndTheMarkWhenItIsBack() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("agent")
        terminal.contentManager.addContent(tab)
        start()
        settle()
        assertMarked(tab)

        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        terminal.contentManager.removeContent(tab, false)
        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, null)
        assertNotMarked(tab)
        settle()
        assertNotMarked(tab)

        terminal.contentManager.addContent(tab)
        settle()
        assertMarked(tab)
    }

    fun testATabThatMovesToAnotherPaneKeepsItsMark() {
        val window = SimulatedToolWindow(project, testRootDisposable)
        LazyTerminalToolWindow.install(project, testRootDisposable, window.top).contentManager
        val first = FakeTerminalTabs.running(project, testRootDisposable, "first")
        val second = FakeTerminalTabs.running(project, testRootDisposable, "second")
        window.top.addContent(first)
        window.top.addContent(second)
        start()
        settle()

        window.splitOff(second, vertical = true)
        settle()
        assertMarked(first)
        assertMarked(second)

        window.moveTo(second, first.manager!!)
        settle()
        assertMarked(second)
        assertSame(first.manager, second.manager)
    }

    fun testARestoredTabKeepsItsMarkWhenItGetsItsView() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("agent")
        terminal.contentManager.addContent(tab)
        start()
        settle()
        val handle = source.terminals().single()
        assertNull(handle.viewComponent)
        var icons = 0
        tab.addPropertyChangeListener { if (it.propertyName == Content.PROP_ICON) icons++ }

        FakeTerminalTabs.running(project, testRootDisposable, "agent", tab)
        project.messageBus.syncPublisher(TerminalTabsManagerListener.TOPIC).tabAdded(tab.getUserData(TEST_TAB)!!)
        settle()

        waitFor("the view of the tab") { source.terminals().single().viewComponent != null }
        assertSame(handle, source.terminals().single())
        assertMarked(tab)
        assertEquals("the icon was not set again", 0, icons)
    }

    fun testAnotherIconInTheContentGivesItsPlaceToTheMarkAndComesBackAtTheEnd() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("agent")
        terminal.contentManager.addContent(tab)
        start()
        settle()

        tab.icon = EmptyIcon.ICON_16
        settle()
        assertMarked(tab)

        Disposer.dispose(life)
        assertSame(EmptyIcon.ICON_16, tab.icon)
    }

    // The icon is taken away and set again for it, and that is no change of something else, which would be looked at again and again.
    fun testTheLabelIsToldOfAChangeOfTheUserDataAloneAndTheMarksLookOnce() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("agent")
        terminal.contentManager.addContent(tab)
        val marks = start()
        settle()
        val shown = mutableListOf<Boolean?>()
        tab.addPropertyChangeListener { shown += tab.getUserData(ToolWindow.SHOW_CONTENT_ICON) }

        tab.putUserData(ToolWindow.SHOW_CONTENT_ICON, false)
        marks.refresh()
        settle()

        assertMarked(tab)
        assertEquals("the icon away and back, once", listOf<Boolean?>(true, true), shown)
    }

    // In 2026.1 and 2026.2 the action copies the icon into the editor tab before the plugin can take it back.
    fun testNoTabIsMarkedWhileTheIdeCanCopyItsIconIntoAnEditorTab() {
        val copies = ApplicationInfo.getInstance().build.baselineVersion < 263
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("agent")
        terminal.contentManager.addContent(tab)
        val marks = start()
        settle()
        assertMarked(tab)
        val on = Disposer.newDisposable(testRootDisposable, "open in editor")

        setOpenInEditor(true, on)
        marks.refresh()
        if (copies) assertNotMarked(tab) else assertMarked(tab)

        Disposer.dispose(on)
        marks.refresh()
        assertMarked(tab)
    }

    fun testATabThatClosesIsLeftAloneAndTheOthersKeepTheirMarks() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val closed = restoredTab("closed")
        val open = restoredTab("open")
        terminal.contentManager.addContent(closed)
        terminal.contentManager.addContent(open)
        start()
        settle()

        terminal.contentManager.removeContent(closed, true)
        var changes = 0
        closed.addPropertyChangeListener { changes++ }
        settle()

        assertEquals("nothing is set in a disposed content", 0, changes)
        assertMarked(open)
    }

    fun testTheEndOfTheServiceLeavesNoObjectOfThePluginInAContent() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val plain = restoredTab("plain")
        val launched = restoredTab("launched")
        launched.putUserData(ToolWindow.SHOW_CONTENT_ICON, true)
        launched.icon = EmptyIcon.ICON_16
        terminal.contentManager.addContent(plain)
        terminal.contentManager.addContent(launched)
        start()
        settle()
        assertMarked(plain)
        assertMarked(launched)

        Disposer.dispose(life)

        assertNotMarked(plain)
        assertSame(EmptyIcon.ICON_16, launched.icon)
        assertEquals(true, launched.getUserData(ToolWindow.SHOW_CONTENT_ICON))
        assertNull(launched.getUserData(ToolWindowContentUi.NOT_SELECTED_TAB_ICON_TRANSPARENT))
    }
}
