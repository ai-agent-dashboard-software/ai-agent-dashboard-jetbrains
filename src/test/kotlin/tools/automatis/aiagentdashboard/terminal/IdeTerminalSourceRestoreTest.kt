package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.waitFor
import javax.swing.JLabel
import kotlin.time.Duration.Companion.milliseconds

/**
 * What [IdeTerminalSource] adds for the restore of agents, as far as a test can reach it without a terminal shell: the name of a tab, the
 * moment when the tabs are listed, the start of a restored tab, and the selection that the restore keeps. The tool window is the lazy one
 * of the tests, as the IDE has it before anybody uses it.
 */
class IdeTerminalSourceRestoreTest : BasePlatformTestCase() {
    private val listed = mutableListOf<TerminalHandle?>()

    private fun createSource(trusted: Boolean = true): IdeTerminalSource {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        return IdeTerminalSource(project, scope, testRootDisposable) { trusted }.also { it.onTabsListed { selected -> listed += selected } }
    }

    private fun restoredTab(title: String): Content = ContentFactory.getInstance().createContent(JLabel(), title, false)

    fun testTheTabNameOfARestoredTabIsItsNameAndFollowsItsRenaming() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("Build")
        terminal.contentManager.addContent(tab)
        val source = createSource()
        terminal.show()
        val handle = source.terminals().single()
        var changed = 0
        handle.onChanged { changed++ }

        assertEquals("Build", handle.tabName)
        tab.displayName = "Deploy"

        assertEquals("Deploy", handle.tabName)
        assertEquals(1, changed)
    }

    fun testATerminalIsATabOfTheToolWindowUntilItMovesToTheEditorAreaAndAgainWhenItReturns() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val tab = restoredTab("Build")
        terminal.contentManager.addContent(tab)
        val source = createSource()
        terminal.show()
        val handle = source.terminals().single()
        var changed = 0
        handle.onChanged { changed++ }
        assertTrue(handle.inToolWindow)

        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        terminal.contentManager.removeContent(tab, false)
        tab.putUserData(Content.TEMPORARY_REMOVED_KEY, null)
        assertFalse(handle.inToolWindow)
        assertEquals(1, changed)

        terminal.contentManager.addContent(tab)
        assertTrue(handle.inToolWindow)
        assertEquals(2, changed)
        assertEquals(listOf(handle), source.terminals())
    }

    fun testTheTabsOfTheToolWindowHaveTheirPlacesInTheOrderOfTheContentManagerAndNotInTheOrderOfAdoption() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val a = restoredTab("A")
        val b = restoredTab("B")
        val c = restoredTab("C")
        terminal.contentManager.addContent(a)
        terminal.contentManager.addContent(b)
        terminal.contentManager.addContent(c)
        val source = createSource()
        terminal.show()
        val (ta, tb, tc) = source.terminals()
        assertEquals(listOf(0, 1, 2), listOf(ta, tb, tc).map { it.tabPosition })

        // The tab C moves out and comes back in front: the list of the source keeps the order in which the terminals were found.
        c.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        terminal.contentManager.removeContent(c, false)
        assertEquals(-1, tc.tabPosition)
        assertFalse(tc.inToolWindow)
        c.putUserData(Content.TEMPORARY_REMOVED_KEY, null)
        terminal.contentManager.addContent(c, 0)

        assertEquals(listOf(ta, tb, tc), source.terminals())
        assertEquals(listOf(1, 2, 0), listOf(ta, tb, tc).map { it.tabPosition })
    }

    fun testATerminalFoundInTheEditorAreaTakesItsPlaceWhenItMovesIntoTheToolWindowBehindATab() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val a = restoredTab("A")
        val b = restoredTab("B")
        terminal.contentManager.addContent(a)
        terminal.contentManager.addContent(b)
        val source = createSource()
        terminal.show()
        val (ta, tb) = source.terminals()
        // A leaves, and returns behind B, which was found after it.
        a.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
        terminal.contentManager.removeContent(a, false)
        a.putUserData(Content.TEMPORARY_REMOVED_KEY, null)
        terminal.contentManager.addContent(a)

        assertEquals("B is the first tab now, though A was found first", listOf(1, 0), listOf(ta, tb).map { it.tabPosition })
    }

    fun testTheTabThatTheIdeStartedIsTheFirstTabEvenWhenAnotherTabWasSelectedBeforeTheSourceAttached() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val a = restoredTab("A")
        val b = restoredTab("B")
        terminal.contentManager.addContent(a)
        terminal.contentManager.addContent(b)
        terminal.contentManager.setSelectedContent(b, false)
        // The tool window was shown, and the IDE restored the tabs, before the source attached.
        terminal.visible = true
        val source = createSource()
        // The tracker lists the terminals of the source first, and then asks to be told when the tabs are listed.
        val terminals = source.terminals()

        waitFor("the tabs to be listed") { listed.isNotEmpty() }

        assertEquals("not the tab that is selected now", "A", listed.single()?.title)
        assertSame(terminals.first(), listed.single())
    }

    fun testASourceThatSawTheRestorationTakesTheFirstTabOnlyWhenItIsTheSelectedOne() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        terminal.contentManager.addContent(restoredTab("A"))
        val b = restoredTab("B")
        terminal.contentManager.addContent(b)
        createSource()

        // The IDE selected the first tab itself, and the user selected another one before the listing.
        terminal.contentManager.setSelectedContent(b, false)
        terminal.show()
        waitFor("the tabs to be listed") { listed.isNotEmpty() }

        assertNull("the selection says nothing, and the first tab was not the selected one", listed.single())
    }

    fun testTheTabsAreListedOneTurnAfterTheToolWindowIsShownAndOnlyOnce() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        terminal.contentManager.addContent(restoredTab("First"))
        terminal.contentManager.addContent(restoredTab("Second"))
        createSource()
        assertEquals("not before the tool window is shown", 0, listed.size)

        terminal.show()
        assertEquals("not in the event itself, where the tabs are still being restored", 0, listed.size)
        waitFor("the tabs to be listed") { listed.isNotEmpty() }
        terminal.show()
        repeat(3) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

        assertEquals(1, listed.size)
    }

    fun testAListenerThatComesAfterTheListingIsToldOnceOnALaterTurn() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        terminal.contentManager.addContent(restoredTab("First"))
        val source = createSource()
        terminal.show()
        waitFor("the tabs to be listed") { listed.isNotEmpty() }
        val late = mutableListOf<TerminalHandle?>()

        source.onTabsListed { late += it }
        assertEquals("not in the call that registers", 0, late.size)
        waitFor("the late listener to be told") { late.isNotEmpty() }
        repeat(3) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

        assertEquals(1, late.size)
        assertSame(listed.single(), late.single())
    }

    fun testAListenerThatIsClosedIsNotTold() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        terminal.contentManager.addContent(restoredTab("First"))
        val source = createSource()
        val never = mutableListOf<TerminalHandle?>()
        source.onTabsListed { never += it }.close()

        terminal.show()
        waitFor("the tabs to be listed") { listed.isNotEmpty() }

        assertEquals(emptyList<TerminalHandle?>(), never)
    }

    fun testTheTabsOfAProjectThatIsNotTrustedAreNeverListedBecauseTheIdeRestoresNone() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        terminal.contentManager.addContent(restoredTab("First"))
        createSource(trusted = false)

        terminal.show()
        repeat(5) { PlatformTestUtil.dispatchAllEventsInIdeEventQueue() }

        assertEquals(0, listed.size)
    }

    fun testTheTerminalOfTheSelectedTabIsToldWithTheTabs() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val first = restoredTab("First")
        terminal.contentManager.addContent(first)
        terminal.contentManager.addContent(restoredTab("Second"))
        val source = createSource()

        terminal.show()
        waitFor("the tabs to be listed") { listed.isNotEmpty() }

        assertEquals("First", listed.single()?.title)
        assertSame(first, terminal.contentManager.selectedContent)
        assertSame(source.terminals().first(), listed.single())
    }

    fun testARestoredTabThatDoesNotStartIsWaitedForUntilTheLimitAndItsTabIsSelectedWithoutTheFocus() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val first = restoredTab("First")
        val second = restoredTab("Second")
        terminal.contentManager.addContent(first)
        terminal.contentManager.addContent(second)
        val source = createSource()
        terminal.show()
        val handle = source.terminals().last()

        val started = runBlocking { handle.start(50.milliseconds) }

        assertEquals("no session starts here", StartResult.FAILED, started)
        assertSame("the tab of the terminal is selected", second, terminal.contentManager.selectedContent)
        assertEquals(TerminalState.NOT_STARTED, handle.state)
    }

    fun testNothingIsSentToATerminalThatIsNotRunning() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        terminal.contentManager.addContent(restoredTab("First"))
        val source = createSource()
        terminal.show()
        val handle = source.terminals().single()

        assertFalse(runBlocking { handle.send("claude --continue") { true } })
        assertFalse(runBlocking { handle.awaitPrompt(10.milliseconds) })
    }

    fun testTheRestoreKeepsTheSelectedTabAndSelectsItAgainOnceWhenItEnds() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val first = restoredTab("First")
        val second = restoredTab("Second")
        terminal.contentManager.addContent(first)
        terminal.contentManager.addContent(second)
        val source = createSource()
        terminal.show()
        assertSame(first, terminal.contentManager.selectedContent)

        val result =
            runBlocking {
                source.restoring {
                    terminal.contentManager.setSelectedContent(second, false)
                    assertSame(second, terminal.contentManager.selectedContent)
                    "done"
                }
            }

        assertEquals("done", result)
        assertSame(first, terminal.contentManager.selectedContent)
    }

    fun testTheSelectionIsSelectedAgainAlsoWhenTheRestoreFails() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val first = restoredTab("First")
        val second = restoredTab("Second")
        terminal.contentManager.addContent(first)
        terminal.contentManager.addContent(second)
        val source = createSource()
        terminal.show()

        val failure =
            runCatching {
                runBlocking {
                    source.restoring<Unit> {
                        terminal.contentManager.setSelectedContent(second, false)
                        throw IllegalStateException("the restore failed")
                    }
                }
            }.exceptionOrNull()

        assertEquals("the restore failed", failure?.message)
        assertSame(first, terminal.contentManager.selectedContent)
    }

    fun testATabThatWasClosedMeanwhileIsNotSelectedAgain() {
        val terminal = LazyTerminalToolWindow.install(project, testRootDisposable)
        val first = restoredTab("First")
        val second = restoredTab("Second")
        terminal.contentManager.addContent(first)
        terminal.contentManager.addContent(second)
        val source = createSource()
        terminal.show()

        runBlocking {
            source.restoring {
                terminal.contentManager.setSelectedContent(second, false)
                terminal.contentManager.removeContent(first, true)
            }
        }

        assertSame(second, terminal.contentManager.selectedContent)
    }
}
