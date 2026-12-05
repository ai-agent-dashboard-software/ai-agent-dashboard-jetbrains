package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.content.ContentManager
import com.intellij.ui.content.ContentManagerEvent
import com.intellij.ui.content.ContentManagerListener
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.runPumped

/**
 * The panes of the Terminal tool window as the plugin reads and changes them on the platform's content managers and splitters, in a window
 * that has the structure that the platform gives a split tool window. Only the action that splits a pane is the test's own: it does what the
 * platform's action does to the structure.
 */
class IdePanesTest : BasePlatformTestCase() {
    private lateinit var window: SimulatedToolWindow
    private val handles = LinkedHashMap<Content, FakeTerminal>()
    private val calls = mutableListOf<String>()
    private var splitCanBeMade = true
    private var actionDoes: (Content, Boolean) -> Unit = { content, vertical -> window.splitOff(content, vertical) }

    private val building =
        object : BuildingCalls {
            override suspend fun call(
                what: String,
                call: PlatformCall,
            ): Any? {
                calls += what
                return call.await()
            }
        }

    override fun setUp() {
        super.setUp()
        window = SimulatedToolWindow(project, testRootDisposable)
    }

    private fun tab(
        name: String,
        manager: com.intellij.ui.content.ContentManager = window.top,
    ): FakeTerminal {
        val content = window.add(name, manager)
        return FakeTerminal(name, TerminalState.NOT_STARTED).also { handles[content] = it }
    }

    private fun contentOf(handle: TerminalHandle) = handles.entries.first { it.value === handle }.key

    private fun panes(): IdePanes =
        IdePanes(
            topManager = { window.top },
            canSplit = { splitCanBeMade },
            handleOf = { handles[it] },
            contentOf = { handle -> handles.entries.firstOrNull { it.value === handle }?.key },
            split =
                PaneSplitter { content, vertical ->
                    calls += "action"
                    actionDoes(content, vertical)
                },
            building = building,
        ).also { panes -> Disposer.register(testRootDisposable) { panes.close() } }

    private fun titles(node: PaneNode?): String =
        when (node) {
            null -> "null"
            is PaneTabs -> node.tabs.joinToString(",", "[", "]") { it.title }
            is PaneSplit -> "${if (node.vertical) "V" else "H"}(${titles(node.first)} ${titles(node.second)})"
        }

    // ---- reading

    fun testAToolWindowOfOnePaneIsReadAsItsTabsInOrderWithTheSelectedOne() {
        val a = tab("a")
        tab("b")
        window.top.setSelectedContent(contentOf(a))

        assertEquals("[a,b]", titles(panes().read()))
        assertSame(handles[contentOf(a)], (panes().read() as PaneTabs).selected)
    }

    fun testAToolWindowWithoutContentManagerOrWithoutTabsIsNotRead() {
        val panes =
            IdePanes({ null }, { true }, { handles[it] }, { null }, split = PaneSplitter { _, _ -> }, building = building)
        assertNull(panes.read())
        assertNull(panes().read())
    }

    fun testASplitToolWindowIsReadWithItsDirectionItsShareAndTheTabsOfEachPaneInTheOrderOfItsRow() {
        val a = tab("a")
        val b = tab("b")
        val c = tab("c")
        window.splitOff(contentOf(c), vertical = false)
        window.splitterOf(contentOf(a), contentOf(c)).proportion = 0.3f
        window.top.contentsRecursively
            .first()
            .manager!!
            .setSelectedContent(contentOf(b))

        val read = panes().read() as PaneSplit

        assertFalse(read.vertical)
        assertEquals(0.3f, read.proportion)
        assertEquals("[a,b]", titles(read.first))
        assertSame(handles[contentOf(b)], (read.first as PaneTabs).selected)
        assertEquals("[c]", titles(read.second))
    }

    fun testASplitInsideASplitIsReadAsATree() {
        val a = tab("a")
        tab("b")
        val c = tab("c")
        tab("d")
        window.splitOff(contentOf(c), vertical = false)
        val e = window.add("e", contentOf(c).manager!!)
        handles[e] = FakeTerminal("e", TerminalState.NOT_STARTED)
        window.splitOff(e, vertical = true)

        val read = panes().read() as PaneSplit

        assertEquals("[a,b,d]", titles(read.first))
        val inner = read.second as PaneSplit
        assertTrue(inner.vertical)
        assertEquals("V([c] [e])", titles(inner))
        assertNotNull(a)
    }

    fun testAContentThatIsNoTerminalIsInNoPane() {
        val a = tab("a")
        val b = tab("b")
        window.add("foreign")

        assertEquals(listOf(a, b).map { it.title }, (panes().read() as PaneTabs).tabs.map { it.title })
    }

    // ---- splitting

    fun testAPaneIsSplitOffByTheSplitterWhenItHasMoreThanOneTabAndTheTabIsAloneInTheNewPane() {
        val a = tab("a")
        val b = tab("b")
        val panes = panes()

        assertTrue(runPumped { panes.splitOff(b, vertical = true) })

        assertEquals("V([a] [b])", titles(panes.read()))
        assertEquals(listOf("action"), calls)
        assertNotNull(a)
    }

    fun testTheActionOfThePlatformIsCalledByItsIdWithTheTabSelectedFirstAndTheIdsExistInThisIde() {
        assertNotNull("the action Split and Move Right", ActionManager.getInstance().getAction("TW.SplitAndMoveRight"))
        assertNotNull("the action Split and Move Down", ActionManager.getInstance().getAction("TW.SplitAndMoveDown"))
        val a = tab("a")
        val b = tab("b")
        window.top.setSelectedContent(contentOf(a))

        runPumped { ActionSplit(building).splitOff(contentOf(b), vertical = false) }
        runPumped { ActionSplit(building).splitOff(contentOf(b), vertical = true) }

        assertEquals(
            listOf(
                "select the tab to split off and run the action TW.SplitAndMoveRight",
                "select the tab to split off and run the action TW.SplitAndMoveDown",
            ),
            calls,
        )
        assertSame(contentOf(b), window.top.selectedContent)
    }

    fun testAPaneOfOneTabIsNotSplitAndTheActionIsNotCalled() {
        val a = tab("a")
        val panes = panes()

        assertFalse(runPumped { panes.splitOff(a, vertical = false) })

        assertEquals(emptyList<String>(), calls)
    }

    fun testAToolWindowThatDoesNotSplitTabsIsNotAskedToSplit() {
        tab("a")
        val b = tab("b")
        splitCanBeMade = false

        assertFalse(runPumped { panes().splitOff(b, vertical = false) })

        assertEquals(emptyList<String>(), calls)
    }

    fun testAnActionThatChangesNothingSaysSo() {
        tab("a")
        val b = tab("b")
        actionDoes = { _, _ -> }

        assertFalse(runPumped { panes().splitOff(b, vertical = false) })
    }

    // ---- moving

    fun testATabMovesToAnotherPaneWithItsContentAliveWithoutBeingAskedToCloseAndAtThePlaceThatWasAsked() {
        val a = tab("a")
        val b = tab("b")
        val c = tab("c")
        val d = tab("d")
        val panes = panes()
        assertTrue(runPumped { panes.splitOff(c, vertical = false) })
        val vetoes = mutableListOf<Content>()
        // A terminal that runs asks the user before its tab closes, unless the removal is temporary.
        contentOf(b).manager!!.addContentManagerListener(
            object : ContentManagerListener {
                override fun contentRemoveQuery(event: ContentManagerEvent) {
                    if (event.content.getUserData(Content.TEMPORARY_REMOVED_KEY) != true) {
                        vetoes += event.content
                        event.consume()
                    }
                }
            },
        )

        assertTrue(runPumped { panes.move(d, c, 0) })

        assertEquals("H([a,b] [d,c])", titles(panes.read()))
        assertEquals(emptyList<Content>(), vetoes)
        assertFalse(Disposer.isDisposed(contentOf(d)))
        assertNull("the temporary mark is gone", contentOf(d).getUserData(Content.TEMPORARY_REMOVED_KEY))
        assertEquals(listOf("move a tab to another pane"), calls.filter { it.startsWith("move") })
        assertNotNull(a)
    }

    fun testATabThatWasMarkedKeepsItsMarkAfterTheMove() {
        tab("a")
        val b = tab("b")
        val c = tab("c")
        tab("d")
        val panes = panes()
        runPumped { panes.splitOff(c, vertical = false) }
        contentOf(b).putUserData(Content.TEMPORARY_REMOVED_KEY, true)

        assertTrue(runPumped { panes.move(b, c, 5) })

        assertEquals(true, contentOf(b).getUserData(Content.TEMPORARY_REMOVED_KEY))
    }

    fun testAMoveThatWouldEmptyThePaneOrStaysInThePaneIsRefused() {
        val a = tab("a")
        val b = tab("b")
        val c = tab("c")
        val panes = panes()
        runPumped { panes.splitOff(c, vertical = false) }

        assertFalse("c is alone in its pane", runPumped { panes.move(c, a, 0) })
        assertFalse("a and b are in one pane", runPumped { panes.move(a, b, 0) })
        assertEquals(emptyList<String>(), calls.filter { it.startsWith("move") })
    }

    // ---- the share and the selection

    fun testTheShareOfTheSplitThatHasThePanesOfTwoTabsOnItsSidesIsSet() {
        val a = tab("a")
        tab("b")
        val c = tab("c")
        val d = tab("d")
        val panes = panes()
        runPumped { panes.splitOff(c, vertical = false) }
        runPumped { panes.move(d, c, 1) }
        runPumped { panes.splitOff(d, vertical = true) }

        assertTrue(panes.setProportion(c, d, 0.2f))
        assertTrue(panes.setProportion(a, d, 0.7f))

        val read = panes.read() as PaneSplit
        assertEquals(0.7f, read.proportion)
        assertEquals(0.2f, (read.second as PaneSplit).proportion)
    }

    fun testASelectionDoesNotMoveTheFocusAndGoesThroughTheDoor() {
        val a = tab("a")
        val b = tab("b")
        val panes = panes()

        assertTrue(runPumped { panes.select(b) })

        assertSame(contentOf(b), window.top.selectedContent)
        assertEquals(listOf("select the tab of a pane"), calls)
        assertNotNull(a)
    }

    // ---- the structure of the real window

    fun testASplitWindowWhosePanesSitInHoldersWithHeadersIsReadAsATree() {
        window = SimulatedToolWindow(project, testRootDisposable, wrapped = true)
        val a = tab("a")
        tab("b")
        val c = tab("c")
        tab("d")
        window.splitOff(contentOf(c), vertical = false)
        window.splitOff(contentOf(a), vertical = true)

        val read = panes().read()
        assertNotNull(read)
        assertEquals(4, TerminalLayouts.tabsOf(read!!).size)
        assertEquals(1, countOf(read) { it is PaneSplit && it.vertical })
        assertEquals(1, countOf(read) { it is PaneSplit && !it.vertical })
    }

    fun testAGridOfThreeColumnsAndTwoRowsIsReadWithEveryPaneAndEveryDivider() {
        window = SimulatedToolWindow(project, testRootDisposable, wrapped = true)
        val tabs = listOf("a", "b", "c", "d", "e", "f").map { tab(it) }
        // Three columns, then each column split into two rows.
        window.splitOff(contentOf(tabs[2]), vertical = false)
        window.splitOff(contentOf(tabs[1]), vertical = false)
        listOf(tabs[0], tabs[1], tabs[2]).forEachIndexed { index, upper ->
            val lower = listOf(tabs[3], tabs[4], tabs[5])[index]
            window.moveTo(contentOf(lower), contentOf(upper).manager!!)
            window.splitOff(contentOf(lower), vertical = true)
        }

        val read = panes().read()

        assertNotNull(read)
        assertEquals(6, TerminalLayouts.tabsOf(read!!).size)
        assertEquals(2, countOf(read) { it is PaneSplit && !it.vertical })
        assertEquals(3, countOf(read) { it is PaneSplit && it.vertical })
    }

    private fun countOf(
        node: PaneNode,
        test: (PaneNode) -> Boolean,
    ): Int =
        (if (test(node)) 1 else 0) +
            when (node) {
                is PaneSplit -> countOf(node.first, test) + countOf(node.second, test)
                is PaneTabs -> 0
            }

    fun testAWindowThatCannotBeReadSaysWhereTheReadingStoppedWithoutAnyNameOfATab() {
        // Two panes of one tool window that no splitter holds together: the structure of a window that the plugin does not know.
        val first = ContentFactory.getInstance().createContentManager(false, project)
        val second = ContentFactory.getInstance().createContentManager(false, project)
        Disposer.register(testRootDisposable, first)
        Disposer.register(testRootDisposable, second)
        val c1 = window.add("secret one", first)
        val c2 = window.add("secret two", second)
        handles[c1] = FakeTerminal("secret three", TerminalState.NOT_STARTED)
        handles[c2] = FakeTerminal("secret four", TerminalState.NOT_STARTED)
        val listing = listOf(c1, c2)
        val reading =
            IdePanes(
                topManager = {
                    object : ContentManager by window.top {
                        override fun getContentsRecursively() = listing
                    }
                },
                canSplit = { true },
                handleOf = { handles[it] },
                contentOf = { handle -> handles.entries.firstOrNull { it.value === handle }?.key },
                split = PaneSplitter { _, _ -> },
                building = building,
            )

        assertNull(reading.read())

        val why = checkNotNull(reading.unreadableBecause())
        assertTrue(why, why.contains("no splitter holds"))
        assertTrue(why, why.contains("2 content managers"))
        assertTrue(why, why.contains("2 tabs"))
        assertTrue(why, why.contains("pane 1:") && why.contains("pane 2:"))
        assertFalse(why, why.contains("secret"))
    }

    fun testAWindowThatIsReadHasNoReasonToGiveUp() {
        tab("a")
        tab("b")
        val panes = panes()

        assertNotNull(panes.read())
        assertNull(panes.unreadableBecause())
    }

    // ---- listening
    // ---- listening

    fun testADragOfADividerIsToldToTheListenersAfterThePanesWereReadAndNotAfterTheRegistrationEnds() {
        val a = tab("a")
        tab("b")
        val c = tab("c")
        window.splitOff(contentOf(c), vertical = false)
        val panes = panes()
        var told = 0
        val registration = panes.onChanged { told++ }
        panes.read()

        window.splitterOf(contentOf(a), contentOf(c)).proportion = 0.8f
        assertEquals(1, told)

        registration.close()
        window.splitterOf(contentOf(a), contentOf(c)).proportion = 0.9f
        assertEquals(1, told)
    }

    fun testClosingThePanesTakesTheirListenersOffTheSplitters() {
        val a = tab("a")
        tab("b")
        val c = tab("c")
        window.splitOff(contentOf(c), vertical = false)
        val panes = panes()
        panes.read()
        val splitter = window.splitterOf(contentOf(a), contentOf(c))
        val before = splitter.propertyChangeListeners.size

        panes.close()

        assertEquals(before - 1, splitter.propertyChangeListeners.size)
    }

    fun testASplitterThatLeftTheToolWindowIsNotListenedToAnymore() {
        val a = tab("a")
        tab("b")
        val c = tab("c")
        window.splitOff(contentOf(c), vertical = false)
        val panes = panes()
        panes.read()
        val splitter = window.splitterOf(contentOf(a), contentOf(c))
        val before = splitter.propertyChangeListeners.size
        // The tool window is one pane again: the contents come back to the top manager and the splitter is no part of the window.
        window.top.contentsRecursively.toList().forEach { content ->
            val manager = content.manager!!
            content.putUserData(Content.TEMPORARY_REMOVED_KEY, true)
            manager.removeContent(content, false)
            window.top.addContent(content)
            content.putUserData(Content.TEMPORARY_REMOVED_KEY, null)
        }
        window.root.removeAll()
        window.root.add(window.top.component)

        panes.read()

        assertEquals(before - 1, splitter.propertyChangeListeners.size)
    }
}
