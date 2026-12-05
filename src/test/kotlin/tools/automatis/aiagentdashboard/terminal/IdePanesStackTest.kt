package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentManagerEvent
import com.intellij.ui.content.ContentManagerListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import tools.automatis.aiagentdashboard.model.SavedPane
import tools.automatis.aiagentdashboard.model.SavedSplit
import tools.automatis.aiagentdashboard.model.TabPlace
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.runPumped
import tools.automatis.aiagentdashboard.unload.PluginFrames
import tools.automatis.aiagentdashboard.waitFor

/**
 * The calls of the layout of the panes that can make the platform build a terminal, on the real content managers of a split tool window: none has
 * a class of the plugin on its stack, because the platform keeps the stack of such a call for as long as the tab lives (see [PlatformCall]), and
 * the steps are made in the order of the layout, each after the one before it. The action that splits a pane is a double that does what the action of
 * the platform does to the structure, and records the stack of its own call.
 */
class IdePanesStackTest : BasePlatformTestCase() {
    private lateinit var window: SimulatedToolWindow
    private val handles = LinkedHashMap<Content, FakeTerminal>()

    // What the platform saw, in order, with the stack of each event.
    private val journal = mutableListOf<String>()
    private val stacks = mutableListOf<Pair<String, Array<StackTraceElement>>>()
    private var lastSelected: Content? = null

    private val recordingDoor =
        object : BuildingCalls {
            override suspend fun call(
                what: String,
                call: PlatformCall,
            ): Any? {
                journal += "begin $what"
                try {
                    return call.await()
                } finally {
                    journal += "end $what"
                }
            }
        }

    private fun record(event: String) {
        journal += event
        stacks += event to Throwable(event).stackTrace
    }

    private inner class TestSplit(
        private val vertical: Boolean,
    ) : AnAction() {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT

        override fun actionPerformed(e: AnActionEvent) {
            // The data of a component that is not shown name no context component, so the double splits the pane of the tab that was selected last.
            val content = checkNotNull(lastSelected) { "the action ran before a tab was selected" }
            record("action ${if (vertical) "down" else "right"}")
            window.splitOff(content, vertical)
        }
    }

    override fun setUp() {
        super.setUp()
        window = SimulatedToolWindow(project, testRootDisposable)
        window.watch(
            object : ContentManagerListener {
                override fun selectionChanged(event: ContentManagerEvent) {
                    if (event.operation == ContentManagerEvent.ContentOperation.add) {
                        lastSelected = event.content
                        record("selected ${event.content.displayName}")
                    }
                }

                override fun contentRemoved(event: ContentManagerEvent) = record("removed ${event.content.displayName}")

                override fun contentAdded(event: ContentManagerEvent) = record("added ${event.content.displayName}")
            },
        )
        val actions = ActionManager.getInstance()
        actions.registerAction(RIGHT, TestSplit(vertical = false))
        actions.registerAction(DOWN, TestSplit(vertical = true))
        Disposer.register(testRootDisposable) {
            actions.unregisterAction(RIGHT)
            actions.unregisterAction(DOWN)
        }
    }

    private fun tab(name: String): FakeTerminal {
        val content = window.add(name)
        return FakeTerminal(name, TerminalState.NOT_STARTED).also {
            it.tabPosition = handles.size
            handles[content] = it
        }
    }

    private fun panes(): IdePanes =
        IdePanes(
            topManager = { window.top },
            canSplit = { true },
            handleOf = { handles[it] },
            contentOf = { handle -> handles.entries.firstOrNull { it.value === handle }?.key },
            split = ActionSplit(recordingDoor, RIGHT, DOWN),
            building = recordingDoor,
        ).also { panes -> Disposer.register(testRootDisposable) { panes.close() } }

    private fun layout() =
        SavedSplit(
            false,
            0.4f,
            SavedPane(listOf(TabPlace("a", 0), TabPlace("b", 0)), TabPlace("b", 0)),
            SavedPane(listOf(TabPlace("c", 0), TabPlace("d", 0)), TabPlace("c", 0)),
        )

    fun testTheCheckSeesTheFramesOfThePluginWhenThePluginCallsFromItsOwnCode() {
        tab("a")
        val b = tab("b")
        window.top.setSelectedContent(handles.entries.first().key, false)
        stacks.clear()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }

        // The timer of the plugin runs its task on the event queue from its own coroutine: the class of the plugin is on the stack of the call.
        ScopeLayoutTimer(scope).after(0) { window.top.setSelectedContent(handles.entries.first { it.value === b }.key, false) }
        waitFor("the call") { stacks.isNotEmpty() }

        assertTrue(
            PluginFrames.of(stacks.first().second).any { it.startsWith("tools.automatis.aiagentdashboard.terminal.ScopeLayoutTimer") },
        )
    }

    fun testTheCallsOfTheLayoutAreMadeWithNoFrameOfThePluginAndInTheOrderOfTheLayout() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))
        window.top.setSelectedContent(handles.entries.first().key, false)
        journal.clear()
        stacks.clear()
        val panes = panes()
        val target = checkNotNull(TerminalLayouts.resolve(layout(), flat).target)

        val application = runPumped { TerminalLayouts.apply(target, panes) }

        assertNull(application.failure)
        assertTrue("the panes are as the layout says", TerminalLayouts.matches(panes.read(), target))
        assertTrue("the platform was called", stacks.isNotEmpty())
        stacks.forEach { (event, stack) ->
            assertEquals("frames of the plugin on the stack of $event", emptyList<String>(), PluginFrames.of(stack))
            assertTrue("$event comes from the event queue through the call", stack.any { it.className.contains("AsyncSupply") })
        }
        // Each step is made after the step before it has ended, and the events of the platform are inside the step that made them.
        val steps = journal.filter { it.startsWith("begin") || it.startsWith("end") }
        assertEquals(
            listOf(
                "begin select the tab to split off and run the action $RIGHT",
                "end select the tab to split off and run the action $RIGHT",
                "begin move a tab to another pane",
                "end move a tab to another pane",
                "begin select the tab of a pane",
                "end select the tab of a pane",
                "begin select the tab of a pane",
                "end select the tab of a pane",
            ),
            steps,
        )
        var open: String? = null
        for (entry in journal) {
            when {
                entry.startsWith("begin") -> {
                    assertNull("a step began inside another: $journal", open)
                    open = entry
                }

                entry.startsWith("end") -> {
                    assertNotNull("a step ended that did not begin: $journal", open)
                    open = null
                }

                else -> {
                    assertNotNull("the platform acted outside a step: $entry in $journal", open)
                }
            }
        }
        assertTrue("the tab c was split off by the action", journal.contains("action right"))
    }

    fun testAMoveOfATabIsOneCallThatRemovesAndAddsWithNoFrameOfThePlugin() {
        val flat = listOf(tab("a"), tab("b"), tab("c"), tab("d"))
        val panes = panes()
        runPumped { panes.splitOff(flat[2], vertical = false) }
        journal.clear()
        stacks.clear()

        assertTrue(runPumped { panes.move(flat[3], flat[2], 1) })

        assertEquals(
            listOf("begin move a tab to another pane", "removed d", "added d", "end move a tab to another pane"),
            journal,
        )
        stacks.forEach { (event, stack) -> assertEquals(event, emptyList<String>(), PluginFrames.of(stack)) }
    }

    private companion object {
        const val RIGHT = "Test.SplitAndMoveRight"
        const val DOWN = "Test.SplitAndMoveDown"
    }
}
