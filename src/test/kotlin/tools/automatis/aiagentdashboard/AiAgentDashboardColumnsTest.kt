package tools.automatis.aiagentdashboard

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.Disposer
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Dimension
import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JScrollPane
import javax.swing.JViewport
import javax.swing.SwingUtilities

/**
 * The columns of the panel: what they build from the entries of the model, how they follow it, and what the pointer does on
 * their rows. The tests lay the component out and call the handlers; they never paint it.
 */
internal class AiAgentDashboardColumnsTest : ColumnsTestCase() {
    fun testThereIsOneColumnForEachProjectInOrderWithItsTerminalsBelowTheProject() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))

        assertEquals(listOf(listOf(alpha, shell, agent), listOf(beta)), itemsOf(columns))
        assertEquals(listOf(alpha.id, beta.id), columns.blocks.map { it.key })
    }

    // A hidden project has no block and no row: the button in the title of the tool window lists it.
    fun testAHiddenProjectHasNoBlockAndNoRowWhateverItsTerminals() {
        val hiddenWithTerminal = gamma.copy(terminals = listOf(shell))
        val columns = columnsOn(MutableStateFlow(listOf(hiddenWithTerminal, alpha, delta, beta)))

        assertEquals(listOf(listOf(alpha, shell, agent), listOf(beta)), itemsOf(columns))
        assertEquals(listOf(alpha.id, beta.id), columns.blocks.map { it.key })
        assertEquals(
            "only hidden projects: nothing to show",
            emptyList<ProjectBlock>(),
            columnsOn(MutableStateFlow(listOf(gamma, delta))).blocks,
        )
    }

    // A hidden project that the user visits stands in the columns as an ordinary project in its place, with its terminals, and goes when the visit ends.
    fun testAHiddenProjectThatTheUserVisitsHasItsBlockInItsPlaceWhileTheVisitLasts() {
        val id = AiAgentDashboardModel.idOf(project)
        val hiddenOne = ProjectEntry(id, "visited", id, terminals = listOf(shell), hidden = true)
        model.setHidden(id, true)
        Disposer.register(testRootDisposable) { model.setHidden(id, false) }
        val flow = MutableStateFlow(listOf(alpha, hiddenOne, beta))
        val columns = columnsOn(flow)
        assertEquals(listOf(listOf(alpha, shell, agent), listOf(beta)), itemsOf(columns))

        model.raiseWindow = {}
        model.visitHiddenProject(id)
        settle()

        assertEquals(listOf(listOf(alpha, shell, agent), listOf(hiddenOne, shell), listOf(beta)), itemsOf(columns))
        assertEquals("in its place by the order of the projects", listOf(alpha.id, id, beta.id), columns.blocks.map { it.key })
        // It looks as an ordinary project, and its row knows that it is hidden, so that its menu offers Unhide Project.
        assertEquals("visited", textOf(columns.blocks[1].header))
        assertTrue((columns.blocks[1].header.item as ProjectEntry).hidden)
        assertTrue(
            "it is not dragged",
            columns.dragAndDrop.startOf(centerOf(columns.also { layOut(it) }, columns.blocks[1].header)) == null,
        )

        // It says that it is hidden: the name in grey, the eye of the Hidden button at the right end, and the tooltip. The rows of the terminals are as they were.
        val header = columns.blocks[1].header
        val name = header.iterator()
        name.next()
        assertEquals("the name is in the grey text", com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES, name.textAttributes)
        assertTrue("the eye stands at the right end", header.hiddenVisit && header.summaryWidth() > 0)
        assertEquals("Hidden project \u2014 shown while you are in it", header.currentToolTip())
        assertFalse("a terminal row is as it was", columns.blocks[1].rows[1].hiddenVisit)
        assertNull(columns.blocks[0].header.currentToolTip())
        assertFalse(columns.blocks[0].header.hiddenVisit)

        model.projectWindowActivated(alpha.id)
        settle()

        assertEquals(listOf(listOf(alpha, shell, agent), listOf(beta)), itemsOf(columns))
    }

    fun testAClickOnTheRowOfAVisitedHiddenProjectSwitchesToItsFirstTerminal() {
        val id = AiAgentDashboardModel.idOf(project)
        val hiddenOne = ProjectEntry(id, "visited", id, terminals = listOf(shell), hidden = true)
        model.setHidden(id, true)
        Disposer.register(testRootDisposable) { model.setHidden(id, false) }
        model.raiseWindow = {}
        model.visitHiddenProject(id)
        val columns = columnsOn(MutableStateFlow(listOf(hiddenOne)))
        layOut(columns)

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.blocks[0].header)), 1)

        assertEquals(listOf(id to shell.id), navigated)
    }

    // The eye of a visited hidden project is a click area of its header row, as the arrow and the "more" button are.
    private fun visitedColumns(): Pair<String, AiAgentDashboardColumns> {
        val id = AiAgentDashboardModel.idOf(project)
        val hiddenOne = ProjectEntry(id, "visited", id, terminals = listOf(shell), hidden = true)
        model.setHidden(id, true)
        Disposer.register(testRootDisposable) { model.setHidden(id, false) }
        model.raiseWindow = {}
        model.visitHiddenProject(id)
        val columns = columnsOn(MutableStateFlow(listOf(hiddenOne)))
        layOut(columns)
        return id to columns
    }

    private fun eyePoint(
        columns: AiAgentDashboardColumns,
        dx: Int = 0,
    ): Point {
        val header = columns.blocks[0].header
        val area = header.eyeArea()
        return SwingUtilities.convertPoint(header, (area.first + area.last) / 2 + dx, header.height / 2, columns)
    }

    private fun pointerAt(
        columns: AiAgentDashboardColumns,
        point: Point,
    ) = java.awt.event.MouseEvent(columns, java.awt.event.MouseEvent.MOUSE_MOVED, 0, 0, point.x, point.y, 0, false)

    fun testTheEyeOfTheHeaderOfAVisitedHiddenProjectIsAClickAreaAtTheRightEndAndNoOtherRowHasOne() {
        val (_, columns) = visitedColumns()
        val header = columns.blocks[0].header
        val area = header.eyeArea()

        assertTrue(header.hiddenVisit)
        assertFalse("the area has a width", area.isEmpty())
        assertTrue("it is at the right end of the row, after the text", area.first > header.textStart() && area.last <= header.width)
        assertTrue(header.eyeContains(area.first))
        assertTrue(header.eyeContains(area.last))
        assertFalse(header.eyeContains(area.first - 1))
        assertFalse(header.eyeContains(area.last + 1))
        assertTrue(
            "the rows of terminals have none",
            columns.blocks[0]
                .rows
                .drop(1)
                .all { it.eyeArea().isEmpty() },
        )
        val ordinary = columnsOn(MutableStateFlow(listOf(alpha)))
        layOut(ordinary)
        assertTrue(
            "a project that is not hidden has none",
            ordinary.blocks[0]
                .header
                .eyeArea()
                .isEmpty(),
        )
    }

    fun testAClickOnTheEyeUnhidesTheProjectForGoodAndEndsTheVisitAndSwitchesNowhere() {
        val (id, columns) = visitedColumns()

        columns.pointer.pressAndRelease(released(columns, eyePoint(columns)), 1)

        assertEquals("nothing is switched to", emptyList<Pair<String, String>>(), navigated)
        assertFalse(
            "the project is shown for good",
            model.projects.value
                .single { it.id == id }
                .hidden,
        )
        assertNull("the visit is over", model.temporarilyShown.value)
    }

    fun testAClickOnTheRestOfTheHeaderOfAVisitedHiddenProjectSwitchesAsBeforeAndKeepsItHidden() {
        val (id, columns) = visitedColumns()
        val header = columns.blocks[0].header
        val onText = SwingUtilities.convertPoint(header, header.textStart() + 2, header.height / 2, columns)

        columns.pointer.pressAndRelease(released(columns, onText), 1)

        assertEquals(listOf(id to shell.id), navigated)
        assertTrue(
            model.projects.value
                .single { it.id == id }
                .hidden,
        )
    }

    fun testTheTooltipOfTheHeaderOfAVisitedHiddenProjectIsTheOneOfTheEyeOverTheEyeAndTheRowOtherwise() {
        val (_, columns) = visitedColumns()
        val header = columns.blocks[0].header
        val onText = SwingUtilities.convertPoint(header, header.textStart() + 2, header.height / 2, columns)

        assertEquals("Unhide project", columns.getToolTipText(pointerAt(columns, eyePoint(columns))))
        assertEquals("Hidden project \u2014 shown while you are in it", columns.getToolTipText(pointerAt(columns, onText)))
    }

    // A click on the row of a project goes to the terminal that asks before one that finished earlier, the rule of the visit of a hidden project too.
    fun testAClickOnTheRowOfAProjectSwitchesToTheTerminalThatAsksBeforeOneThatFinishedEarlier() {
        val waitingAgent = agent.copy(id = "late", agentState = AgentState.YOUR_TURN, waitingSince = 200)
        val finished = agent.copy(id = "early", agentState = AgentState.FINISHED, waitingSince = 100)
        val withWaits = alpha.copy(terminals = listOf(shell, finished, waitingAgent))
        val columns = columnsOn(MutableStateFlow(listOf(withWaits, beta)))
        layOut(columns)

        columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.blocks[0].header)), 1)

        assertEquals("the question", listOf(alpha.id to "late"), navigated)
    }

    fun testWithoutProjectsThereAreNoColumns() {
        val columns = columnsOn(MutableStateFlow(emptyList()))

        assertEquals(emptyList<ProjectBlock>(), columns.blocks)
    }

    fun testTheColumnsFollowTheFlow() {
        val flow = MutableStateFlow(listOf(alpha))
        val columns = columnsOn(flow)

        flow.value = listOf(beta, alpha, gamma)
        settle()
        assertEquals(listOf(listOf(beta), listOf(alpha, shell, agent)), itemsOf(columns))

        flow.value = listOf(alpha.copy(terminals = listOf(agent)), beta, gamma, delta)
        settle()
        assertEquals(
            listOf(listOf(alpha.copy(terminals = listOf(agent)), agent), listOf(beta)),
            itemsOf(columns),
        )

        flow.value = listOf(alpha.copy(terminals = listOf(agent, shell)), beta.copy(hidden = true), gamma.copy(hidden = false))
        settle()
        assertEquals(
            listOf(
                listOf(alpha.copy(terminals = listOf(agent, shell)), agent, shell),
                listOf(gamma.copy(hidden = false)),
            ),
            itemsOf(columns),
        )

        flow.value = emptyList()
        settle()
        assertEquals(emptyList<ProjectBlock>(), columns.blocks)
    }

    fun testAnUpdateKeepsTheComponentsOfTheColumnsAndRowsThatStayAndFillsOnlyTheRowThatChanged() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsOn(flow)
        val before = columns.blocks.flatMap { it.rows }
        val columnsBefore = columns.blocks
        val untouched = before.associateWith { fragmentsOf(it) }

        // The title of one terminal changes. Nothing else does.
        val renamed = shell.copy(title = "zsh")
        flow.value = listOf(alpha.copy(terminals = listOf(renamed, agent)), beta)
        settle()

        assertEquals(columnsBefore.map(System::identityHashCode), columns.blocks.map(System::identityHashCode))
        val after = columns.blocks.flatMap { it.rows }
        assertEquals(before.map(System::identityHashCode), after.map(System::identityHashCode))
        assertEquals(listOf("zsh" to SimpleTextAttributes.REGULAR_ATTRIBUTES), fragmentsOf(after[1]))
        for (row in after - after[1]) assertEquals(untouched.getValue(row), fragmentsOf(row))
        assertEquals(renamed, after[1].item)
    }

    // The header of a collapsed project shows the number of all its terminals, which a second agent does not change. The row
    // is filled again only when what it shows changes.
    fun testAnUpdateThatChangesNothingTheHeaderShowsDoesNotFillItAgainForACollapsedProject() {
        model.setProjectCollapsed(alpha.id, true)
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsInScrollPaneOn(flow)
        val header = rowOf(columns, 0, 0)
        assertEquals("alpha 2", textOf(header))
        val requests = recordRepaintRequests()

        flow.value = listOf(alpha.copy(terminals = listOf(shell.copy(harness = claude), agent)), beta)
        settle()

        assertEquals("alpha 2", textOf(header))
        assertEquals(emptyList<JComponent>(), requests.invalid)
        assertEquals(emptyList<JComponent>(), requests.dirty)

        flow.value = listOf(alpha.copy(terminals = listOf(shell.copy(harness = claude), agent, shell.copy(id = "t3"))), beta)
        settle()

        assertEquals("a third terminal changes the number", "alpha 3", textOf(header))
        assertEquals(setOf<JComponent>(header), requests.dirty.toSet())
    }

    fun testTheColumnOfAProjectThatLeavesIsRemoved() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsOn(flow)
        val betaColumn = columns.blocks[1]

        flow.value = listOf(alpha)
        settle()

        assertEquals(1, columns.blocks.size)
        assertFalse(columns.blocks.contains(betaColumn))
    }

    fun testAProjectThatIsHiddenLosesItsColumnAndComesBackAsAColumn() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsOn(flow)

        flow.value = listOf(alpha, beta.copy(hidden = true))
        settle()
        assertEquals(listOf(listOf(alpha, shell, agent)), itemsOf(columns))

        flow.value = listOf(alpha, beta)
        settle()
        assertEquals(listOf(listOf(alpha, shell, agent), listOf(beta)), itemsOf(columns))
    }

    // What the rows show: the name of the project of the window in bold, the grey word after a minimized project, the icons, and the tooltip.
    fun testTheRowsShowTheNamesTheIconsAndTheTooltips() {
        val minimizedBeta = beta.copy(minimized = true)
        val notStarted = TerminalEntry("t3", "build", TerminalState.NOT_STARTED)
        val entries = listOf(alpha.copy(terminals = listOf(shell, agent, notStarted)), minimizedBeta, gamma)
        val columns = columnsOn(MutableStateFlow(entries))

        // The blocks have the rows alpha, three terminals and beta; gamma is hidden and has none.
        val columnRows = columns.blocks.flatMap { it.rows }

        assertEquals(5, columnRows.size)
        assertEquals(listOf("alpha"), fragmentsOf(columnRows[0]).map { it.first })
        assertEquals(SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES, fragmentsOf(columnRows[0]).single().second)
        assertEquals(listOf("bash", "claude", "build"), columnRows.subList(1, 4).map(::textOf))
        assertEquals(
            listOf(AgentState.NONE, AgentState.NONE, AgentState.NONE),
            columnRows.subList(1, 4).map { (it.icon as ColumnRow.AgentIcon).state },
        )
        assertEquals(listOf("beta", " minimized"), fragmentsOf(columnRows[4]).map { it.first })
        assertEquals(listOf(null, null, "Claude Code", "Not started"), columnRows.subList(0, 4).map { it.toolTip })
    }

    fun testTwoProjectsWithTheSameNameAreToldApartByTheirLocation() {
        val first = ProjectEntry("/work/a/app", "app", "/work/a/app")
        val second = ProjectEntry("/work/b/app", "app", "/work/b/app")
        val flow = MutableStateFlow(listOf(first))
        val columns = columnsOn(flow)
        assertEquals(listOf("app"), fragmentsOf(rowOf(columns, 0, 0)).map { it.first })

        flow.value = listOf(first, second)
        settle()

        assertEquals(listOf("app", " /work/a/app"), fragmentsOf(rowOf(columns, 0, 0)).map { it.first })
        assertEquals(listOf("app", " /work/b/app"), fragmentsOf(rowOf(columns, 1, 0)).map { it.first })
    }

    fun testTheRowsAreOnlyTheRowsOfTheColumnsAndHaveNoListenerAndNoToolTipOfTheirOwn() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, gamma)))

        for (row in columns.blocks.flatMap { it.rows }) {
            assertEquals(0, row.mouseListeners.size)
            assertEquals(0, row.mouseMotionListeners.size)
            assertNull(row.toolTipText)
        }
    }

    // The tooltip of a terminal that has no shell says why the row is grey, as the tooltip of the tree does.
    fun testTheToolTipIsTheOneOfTheRowUnderThePointer() {
        val notStarted = TerminalEntry("t3", "build", TerminalState.NOT_STARTED)
        val exited = TerminalEntry("t4", "old", TerminalState.EXITED)
        val columns = columnsOn(MutableStateFlow(listOf(alpha.copy(terminals = listOf(shell, notStarted, exited)))))
        layOut(columns)

        fun toolTipAt(row: Int) = centerOf(columns, rowOf(columns, 0, row)).let { columns.getToolTipText(moved(columns, it)) }

        assertNull("the project", toolTipAt(0))
        assertNull("a running terminal", toolTipAt(1))
        assertEquals("Not started", toolTipAt(2))
        assertEquals("Exited", toolTipAt(3))
        assertNull("empty space", columns.getToolTipText(moved(columns, Point(5, 590))))
    }

    fun testTheRowUnderThePointerIsHighlightedAndTheHighlightLeavesWithThePointer() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        val terminalRow = rowOf(columns, 0, 1)
        val projectRow = rowOf(columns, 1, 0)

        pointerMovesTo(columns, centerOf(columns, terminalRow))
        assertTrue(terminalRow.hovered)
        pointerMovesTo(columns, centerOf(columns, projectRow))
        assertFalse(terminalRow.hovered)
        assertTrue(projectRow.hovered)
        pointerMovesTo(columns, Point(5, 590))
        assertFalse("empty space has no highlight", projectRow.hovered)

        pointerMovesTo(columns, centerOf(columns, projectRow))
        pointerLeaves(columns)
        assertFalse(projectRow.hovered)
    }

    fun testTheHighlightSurvivesAnUpdateThatKeepsTheRowAndEvenOneThatChangesIt() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsOn(flow)
        layOut(columns)
        val terminalRow = rowOf(columns, 0, 1)
        pointerMovesTo(columns, centerOf(columns, terminalRow))

        flow.value = listOf(alpha, beta.copy(name = "beta2"))
        settle()
        assertSame(terminalRow, rowOf(columns, 0, 1))
        assertTrue("another row changed", terminalRow.hovered)

        flow.value = listOf(alpha.copy(terminals = listOf(shell.copy(title = "zsh"), agent)), beta)
        settle()
        assertSame(terminalRow, rowOf(columns, 0, 1))
        assertTrue("the row itself changed", terminalRow.hovered)
    }

    fun testARowThatLeavesDoesNotKeepTheHighlightAndTheNextRowCanGetIt() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsOn(flow)
        layOut(columns)
        val betaRow = rowOf(columns, 1, 0)
        pointerMovesTo(columns, centerOf(columns, betaRow))

        flow.value = listOf(alpha)
        settle()
        layOut(columns)
        val agentRow = rowOf(columns, 0, 2)
        pointerMovesTo(columns, centerOf(columns, agentRow))

        assertTrue(agentRow.hovered)
        assertEquals(1, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    fun testALeftClickOnATerminalRowNavigatesToItAndEveryClickOfADoubleClickDoes() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        val point = centerOf(columns, rowOf(columns, 0, 2))

        columns.pointer.pressAndRelease(released(columns, point), 1)
        columns.pointer.pressAndRelease(released(columns, point), 2)

        assertEquals(listOf(alpha.id to "t2", alpha.id to "t2"), navigated)
    }

    fun testAClickOnEmptySpaceOrWithAModifierKeyOrAnotherButtonOrAfterADragNavigatesNowhere() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta, gamma)))
        layOut(columns)
        val terminal = centerOf(columns, rowOf(columns, 0, 1))
        val click = columns.pointer.clickListener
        val gesture = columns.pointer.gestureListener

        click.onClick(released(columns, Point(5, 590)), 1)
        for (modifier in listOf(
            InputEvent.SHIFT_DOWN_MASK,
            InputEvent.CTRL_DOWN_MASK,
            InputEvent.META_DOWN_MASK,
            InputEvent.ALT_DOWN_MASK,
        )) {
            click.onClick(released(columns, terminal, modifiers = modifier), 1)
        }
        click.onClick(released(columns, terminal, MouseEvent.BUTTON3), 1)
        click.onClick(released(columns, terminal, MouseEvent.BUTTON2), 1)
        assertEquals(emptyList<Pair<String, String>>(), navigated)

        // A drag that goes farther than the click tolerance is not a click, also when the pointer returns to its start.
        gesture.mousePressed(pressed(columns, terminal))
        gesture.mouseDragged(dragged(columns, Point(terminal.x + 30, terminal.y)))
        click.onClick(released(columns, terminal), 1)
        assertEquals(emptyList<Pair<String, String>>(), navigated)

        // A new press starts a new gesture.
        gesture.mousePressed(pressed(columns, terminal))
        click.onClick(released(columns, terminal), 1)
        assertEquals(listOf(alpha.id to "t1"), navigated)
    }

    fun testAClickWithAHandTremorBetweenThePressAndTheReleaseNavigates() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        val start = centerOf(columns, rowOf(columns, 0, 1))

        columns.pointer.gestureListener.mousePressed(pressed(columns, start))
        columns.pointer.gestureListener.mouseDragged(dragged(columns, Point(start.x + 2, start.y)))
        columns.pointer.gestureListener.mouseDragged(dragged(columns, Point(start.x - 3, start.y)))
        columns.pointer.clickListener.onClick(released(columns, Point(start.x + 3, start.y)), 1)

        assertEquals(listOf(alpha.id to "t1"), navigated)
    }

    fun testAClickOnTheWholeWidthOfATerminalRowNavigates() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        val row = rowOf(columns, 0, 1)

        for (x in listOf(1, row.width - 2)) {
            columns.pointer.pressAndRelease(released(columns, SwingUtilities.convertPoint(row, x, row.height / 2, columns)), 1)
        }

        assertEquals(listOf(alpha.id to "t1", alpha.id to "t1"), navigated)
    }

    // The listener that the platform's click listener adds to the component is its anonymous class, so the test counts the listeners of
    // that kind that the end of the view takes away.
    fun testTheClickListenerOfTheViewEndsWithTheView() {
        val parent = Disposer.newDisposable(testRootDisposable, "columns parent")
        val columns = columnsOn(MutableStateFlow(listOf(alpha)), parent)

        fun clickListeners() = columns.mouseListeners.count { it.javaClass.name.startsWith("com.intellij.ui.ClickListener") }
        val installed = clickListeners()
        assertTrue(installed >= 1)

        Disposer.dispose(parent)

        assertEquals(installed - 1, clickListeners())
    }

    fun testTheContextMenuTargetsAreTheProjectOfAProjectRowAndTheTerminalOfATerminalRow() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta, gamma)))
        layOut(columns)

        fun at(
            column: Int,
            row: Int,
        ) = centerOf(columns, rowOf(columns, column, row))

        assertEquals(alpha, columns.projectAt(at(0, 0).x, at(0, 0).y))
        assertNull("a terminal", columns.projectAt(at(0, 1).x, at(0, 1).y))
        assertEquals(beta, columns.projectAt(at(1, 0).x, at(1, 0).y))
        assertEquals("a hidden project has no row", 2, columns.blocks.size)
        assertNull("empty space", columns.projectAt(5, 590))

        assertEquals(TerminalTarget(alpha.id, "t1"), columns.terminalAt(at(0, 1).x, at(0, 1).y))
        assertEquals(TerminalTarget(alpha.id, "t2"), columns.terminalAt(at(0, 2).x, at(0, 2).y))
        assertNull("a project", columns.terminalAt(at(0, 0).x, at(0, 0).y))
        assertNull("empty space", columns.terminalAt(5, 590))
    }

    fun testTheWholeWidthOfARowIsTheRowThatTheContextMenuActsOn() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        val row = rowOf(columns, 0, 0)
        val y = centerOf(columns, row).y
        val left = SwingUtilities.convertPoint(row, 1, 0, columns).x
        val right = SwingUtilities.convertPoint(row, row.width - 2, 0, columns).x

        assertEquals(alpha, columns.projectAt(left, y))
        assertEquals(alpha, columns.projectAt(right, y))
    }

    fun testThePopupDataContextHasTheTargetOfTheRow() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))
        val target = TerminalTarget(alpha.id, "t1")

        assertEquals(alpha, columns.pointer.popupDataContextOf(alpha).getData(AiAgentDashboardPanel.TARGET_PROJECT))
        assertNull(columns.pointer.popupDataContextOf(alpha).getData(AiAgentDashboardPanel.TARGET_TERMINAL))
        assertEquals(target, columns.pointer.popupDataContextOf(target).getData(AiAgentDashboardPanel.TARGET_TERMINAL))
        assertNull(columns.pointer.popupDataContextOf(target).getData(AiAgentDashboardPanel.TARGET_PROJECT))
    }

    // A headless component is not showing, and a popup menu refuses to show on it with this message: the refusal is the
    // proof that the view asked for a popup. Where no action applies, the view asks for none, and nothing is thrown.
    fun testARightClickAsksForAPopupOnAProjectRowAndOnATerminalRowOnly() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, gamma)))
        layOut(columns)

        fun requested(point: Point): Boolean {
            val handler = columns.mouseListeners.filterIsInstance<PopupHandler>().single()
            val event =
                MouseEvent(columns, MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), 0, point.x, point.y, 1, true, MouseEvent.BUTTON3)
            val refusal = runCatching { handler.mousePressed(event) }.exceptionOrNull() ?: return false
            assertEquals("component must be shown on the screen", refusal.message!!.substringBefore(" ("))
            return true
        }

        assertTrue("project row", requested(centerOf(columns, rowOf(columns, 0, 0))))
        assertTrue("terminal row", requested(centerOf(columns, rowOf(columns, 0, 1))))
        assertFalse("empty space", requested(Point(5, 590)))
    }

    fun testNothingOfTheViewKeepsListeningAfterItsDisposableIsDisposed() {
        val parent = Disposer.newDisposable(testRootDisposable, "columns parent")
        val flow = MutableStateFlow(listOf(alpha))
        val columns = columnsOn(flow, parent)
        assertTrue(columns.hoverListener in columns.mouseMotionListeners)
        assertTrue(columns.pointer.gestureListener in columns.mouseMotionListeners)

        Disposer.dispose(parent)
        flow.value = listOf(alpha, beta)
        settle()

        assertEquals("the coroutine is cancelled", 1, columns.blocks.size)
        assertFalse(columns.hoverListener in columns.mouseListeners)
        assertFalse(columns.hoverListener in columns.mouseMotionListeners)
        assertFalse(columns.pointer.gestureListener in columns.mouseListeners)
        assertFalse(columns.pointer.gestureListener in columns.mouseMotionListeners)
        assertEquals(emptyList<Any>(), columns.componentListeners.toList())
        assertEquals(emptyList<Any>(), columns.hierarchyBoundsListeners.toList())
    }

    fun testAnUpdateThatAddsAComponentAsksForALayoutAndAPaintOfTheView() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsInScrollPaneOn(flow)
        val requests = recordRepaintRequests()

        flow.value = listOf(alpha.copy(terminals = listOf(shell, agent, TerminalEntry("t9", "new", TerminalState.RUNNING))), beta)
        settle()
        assertTrue("a new row", columns in requests.invalid)
        assertTrue("a new row", columns in requests.dirty)

        requests.invalid.clear()
        requests.dirty.clear()
        flow.value = flow.value + ProjectEntry("/work/new", "new", "/work/new")
        settle()
        assertTrue("a new column", columns in requests.invalid)
        assertTrue("a new column", columns in requests.dirty)
    }

    fun testAnUpdateThatRemovesOrMovesAComponentAsksForALayoutAndAPaintOfTheView() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsInScrollPaneOn(flow)
        val requests = recordRepaintRequests()

        flow.value = listOf(alpha.copy(terminals = listOf(agent, shell)), beta)
        settle()
        assertTrue("a moved row", columns in requests.invalid)
        assertTrue("a moved row", columns in requests.dirty)

        requests.invalid.clear()
        requests.dirty.clear()
        flow.value = listOf(alpha.copy(terminals = listOf(agent)), beta)
        settle()
        assertTrue("a removed row", columns in requests.invalid)
        assertTrue("a removed row", columns in requests.dirty)

        requests.invalid.clear()
        requests.dirty.clear()
        flow.value = listOf(alpha.copy(terminals = listOf(agent)))
        settle()
        assertTrue("a removed column", columns in requests.invalid)
        assertTrue("a removed column", columns in requests.dirty)
    }

    // The highlight of the pointer lives in the components of the rows, so an update that does not add, remove or move a
    // component must touch nothing but the row that it fills again.
    fun testAnUpdateThatKeepsEveryComponentAsksForNothingButTheRowThatChanged() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsInScrollPaneOn(flow)
        val renamedRow = rowOf(columns, 0, 1)
        val requests = recordRepaintRequests()

        flow.value = listOf(alpha.copy(terminals = listOf(shell.copy(title = "zsh"), agent)), beta)
        settle()

        assertEquals(setOf<JComponent>(renamedRow), requests.invalid.toSet())
        assertEquals(setOf<JComponent>(renamedRow), requests.dirty.toSet())
    }

    // The harness poll publishes often, and a change of the model that the view does not show must cost nothing. The changes
    // here all reach the view: the flows emit, and the view finds that no row looks different.
    fun testAChangeOfTheModelThatNoRowShowsAsksForNothing() {
        val agentOnly = alpha.copy(terminals = listOf(agent))
        val flow = MutableStateFlow(listOf(agentOnly, beta, gamma))
        val columns = columnsInScrollPaneOn(flow)
        val requests = recordRepaintRequests()

        // A hidden project is not listed.
        model.setProjectCollapsed(gamma.id, true)
        settle()
        // A project of this view that has nothing to expand.
        model.setProjectCollapsed(beta.id, true)
        settle()

        assertEquals(emptyList<JComponent>(), requests.invalid)
        assertEquals(emptyList<JComponent>(), requests.dirty)
    }

    // The rows move under a pointer that does not move, when the structure changes or the panel is resized.
    fun testTheHighlightFollowsThePointerWhenARowMovesUnderIt() {
        val flow = MutableStateFlow(listOf(alpha, beta))
        val columns = columnsOn(flow)
        layOut(columns)
        val shellRow = rowOf(columns, 0, 1)
        val point = centerOf(columns, shellRow)
        pointerMovesTo(columns, point)
        assertTrue(shellRow.hovered)

        val first = TerminalEntry("t9", "first", TerminalState.RUNNING)
        flow.value = listOf(alpha.copy(terminals = listOf(first, shell, agent)), beta)
        settle()
        layOut(columns)

        val underThePointer = columns.rowAt(point.x, point.y)
        assertEquals(first, underThePointer!!.item)
        assertTrue(underThePointer.hovered)
        assertFalse("the row that moved away is not highlighted", shellRow.hovered)
        assertEquals(1, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    // A block that goes to another column, because another project got more terminals, leaves the place under the pointer.
    fun testTheHighlightFollowsThePointerWhenABlockMovesToAnotherColumnUnderIt() {
        val flow = MutableStateFlow(projectsWithTerminals(4, 1, 1, 1, 1))
        val columns = columnsOn(flow)
        layOut(columns, width = 4 * JBUI.scale(220))
        val movingHeader = rowOf(columns, 4, 0)
        val point = centerOf(columns, movingHeader)
        pointerMovesTo(columns, point)
        assertTrue(movingHeader.hovered)

        flow.value = projectsWithTerminals(4, 6, 1, 1, 1)
        settle()
        layOut(columns, width = 4 * JBUI.scale(220))

        val underThePointer = columns.rowAt(point.x, point.y)!!
        assertNotSame(movingHeader, underThePointer)
        assertTrue(underThePointer.hovered)
        assertFalse("the row that moved away is not highlighted", movingHeader.hovered)
        assertEquals(1, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    // The wheel scrolls the view under a pointer that does not move: no mouse event comes, only the view moves in its viewport.
    fun testTheHighlightFollowsAStillPointerWhenTheViewIsScrolledUnderIt() {
        val columns = columnsInSizedScrollPane()
        val viewport = columns.parent as JViewport
        val header = rowOf(columns, 0, 0)
        val shellRow = rowOf(columns, 0, 1)
        val point = centerOf(columns, header)
        pointerMovesTo(columns, point)
        assertTrue(header.hovered)

        viewport.viewPosition = Point(0, centerOf(columns, shellRow).y - point.y)
        settle()

        assertEquals(shellRow, columns.rowAt(point.x, point.y + viewport.viewPosition.y)!!)
        assertTrue("the row now under the pointer", shellRow.hovered)
        assertFalse("the row that moved away", header.hovered)
        assertEquals(1, columns.blocks.flatMap { it.rows }.count { it.hovered })

        viewport.viewPosition = Point(0, 0)
        settle()
        assertTrue(header.hovered)
        assertFalse(shellRow.hovered)
    }

    // A drag is reported to the view after the pointer left it. The button is released outside, the pointer goes elsewhere
    // and the viewport grows over the last position of the drag: nothing is under the pointer.
    fun testNoRowIsHighlightedWhenTheViewportGrowsOverTheLastDragPositionOfAPointerThatIsElsewhere() {
        val columns = columnsInSizedScrollPane()
        val viewport = columns.parent as JViewport
        val header = rowOf(columns, 0, 0)
        val shellRow = rowOf(columns, 0, 1)
        viewport.size = Dimension(1000, SwingUtilities.convertPoint(shellRow, 0, 0, columns).y)
        pointerMovesTo(columns, centerOf(columns, header))
        assertTrue(header.hovered)

        val drag = centerOf(columns, shellRow)
        columns.pointerLocation = stillAt(columns, onScreen(columns, drag))
        columns.hoverListener.mouseDragged(hoverEvent(MouseEvent.MOUSE_DRAGGED, columns, drag))
        assertFalse("the drag is below the viewport", shellRow.hovered)
        assertFalse(header.hovered)
        columns.pointerLocation = { null }

        viewport.size = Dimension(1000, 600)
        settle()

        assertEquals(0, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    // The pointer is still where the last mouse event put it, but another window covers the place now, or it left the view
    // without an event: the view is not under it, and the next viewport change clears the highlight.
    fun testTheHighlightLeavesWhenThePointerIsNotOverTheViewAnyMoreAtTheNextViewportChange() {
        val columns = columnsInSizedScrollPane()
        val viewport = columns.parent as JViewport
        pointerMovesTo(columns, centerOf(columns, rowOf(columns, 0, 0)))
        assertTrue(rowOf(columns, 0, 0).hovered)

        columns.pointerLocation = { null }
        viewport.viewPosition = Point(0, 1)
        settle()

        assertEquals(0, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    // The pointer stays where it is on the screen while the tool window is shrunk from its top edge: the viewport moves and
    // gets shorter, and the pointer, still inside it, is over another row.
    fun testTheHighlightFollowsAStillPointerWhenTheViewportMovesAndShrinksButStillHoldsThePointer() {
        val columns = columnsInSizedScrollPane()
        val viewport = columns.parent as JViewport
        val pane = viewport.parent as JScrollPane
        pane.setBounds(0, 500, 1000, 300)
        viewport.size = Dimension(1000, 300)
        layOut(columns)
        val header = rowOf(columns, 0, 0)
        val shellRow = rowOf(columns, 0, 1)
        val point = centerOf(columns, shellRow)
        pointerMovesTo(columns, point)
        assertTrue(shellRow.hovered)

        val shift = point.y - centerOf(columns, header).y
        pane.setLocation(0, 500 + shift)
        settle()
        assertTrue("moved without a resize, the pointer is over the project row now", header.hovered)
        assertFalse(shellRow.hovered)

        pane.setBounds(0, 500 + shift, 1000, 300 - shift)
        viewport.size = Dimension(1000, 300 - shift)
        settle()

        assertTrue("shrunk as well, the pointer is still inside the viewport", header.hovered)
        assertEquals(1, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    fun testNoRowIsHighlightedWhenTheViewLeavesItsWindow() {
        val columns = columnsInSizedScrollPane()
        pointerMovesTo(columns, centerOf(columns, rowOf(columns, 0, 1)))
        assertTrue(rowOf(columns, 0, 1).hovered)

        columns.removeNotify()

        assertEquals(0, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    // The tool window can shrink under a pointer that does not move and sends no mouse event: the pointer is outside the
    // viewport then, though a part of its row is still visible.
    fun testNoRowIsHighlightedWhenTheViewportShrinksPastTheStillPointerButShowsAPartOfItsRow() {
        val columns = columnsInSizedScrollPane()
        val viewport = columns.parent as JViewport
        val row = rowOf(columns, 0, 1)
        val point = centerOf(columns, row)
        pointerMovesTo(columns, point)
        assertTrue(row.hovered)

        val rowTop = SwingUtilities.convertPoint(row, 0, 0, columns).y
        viewport.size = Dimension(1000, rowTop + 2)
        settle()

        assertTrue("a part of the row is visible", columns.visibleRect.height in (rowTop + 1) until point.y)
        assertFalse("the pointer is outside the viewport", row.hovered)

        viewport.size = Dimension(1000, 600)
        settle()
        assertTrue("the pointer is over the row again, with no mouse event", row.hovered)
    }

    fun testNoRowIsHighlightedWhenTheViewIsScrolledSoThatTheStillPointerIsOnEmptySpaceOrHasLeft() {
        val columns = columnsInSizedScrollPane()
        val viewport = columns.parent as JViewport
        val header = rowOf(columns, 0, 0)
        pointerMovesTo(columns, centerOf(columns, header))

        viewport.viewPosition = Point(0, 500)
        settle()
        assertEquals("empty space", 0, columns.blocks.flatMap { it.rows }.count { it.hovered })

        viewport.viewPosition = Point(0, 0)
        settle()
        assertTrue(header.hovered)
        pointerLeaves(columns)
        viewport.viewPosition = Point(0, 1)
        viewport.viewPosition = Point(0, 0)
        settle()
        assertEquals("the pointer left the view", 0, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    fun testAPointerThatLeftTheViewHighlightsNothingAfterTheLayout() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha, beta)))
        layOut(columns)
        pointerMovesTo(columns, centerOf(columns, rowOf(columns, 0, 1)))
        pointerLeaves(columns)

        layOut(columns, width = 2 * JBUI.scale(220))

        assertEquals(0, columns.blocks.flatMap { it.rows }.count { it.hovered })
    }

    fun testTheViewCanTakeTheFocusButNoRowCan() {
        val columns = columnsOn(MutableStateFlow(listOf(alpha)))

        assertTrue(columns.isFocusable)
        assertTrue(columns.blocks.flatMap { it.rows }.none { it.isFocusable })
    }

    fun testTheToolTipManagerLetsGoOfTheViewWhenItsDisposableIsDisposed() {
        val parent = Disposer.newDisposable(testRootDisposable, "columns parent")
        val columns = columnsOn(MutableStateFlow(listOf(alpha)), parent)

        fun toolTipListeners() =
            (columns.mouseListeners.toList() + columns.mouseMotionListeners).filter {
                it.javaClass.name.startsWith("javax.swing.ToolTipManager")
            }
        assertTrue(toolTipListeners().isNotEmpty())

        Disposer.dispose(parent)

        assertEquals(emptyList<Any>(), toolTipListeners())
    }

    // The visible part of the view is clipped by the viewport and by the scroll pane, so both need a size.
    private fun columnsInSizedScrollPane(): AiAgentDashboardColumns {
        val columns = columnsInScrollPaneOn(MutableStateFlow(listOf(alpha, beta)))
        val viewport = columns.parent as JViewport
        (viewport.parent as JScrollPane).size = Dimension(1000, 600)
        viewport.size = Dimension(1000, 600)
        layOut(columns)
        return columns
    }

    // The position on the screen of a point of the view. A headless test has no window, so the screen is the frame of the top
    // of the hierarchy of the view, and it changes when an ancestor of the view is moved.
    private fun onScreen(
        columns: AiAgentDashboardColumns,
        point: Point,
    ) = Point(point).also { SwingUtilities.convertPointToScreen(it, columns) }

    // Where a pointer that stays at a place of the screen is over the view now, as `getMousePosition` tells.
    private fun stillAt(
        columns: AiAgentDashboardColumns,
        screen: Point,
    ): () -> Point? = { Point(screen).also { SwingUtilities.convertPointFromScreen(it, columns) } }

    private fun hoverEvent(
        id: Int,
        columns: AiAgentDashboardColumns,
        point: Point,
    ) = MouseEvent(columns, id, System.currentTimeMillis(), 0, point.x, point.y, 0, false)

    private fun moved(
        columns: AiAgentDashboardColumns,
        point: Point,
    ) = hoverEvent(MouseEvent.MOUSE_MOVED, columns, point)

    // The pointer moves to the point of the view: the events say so, and the screen says where the pointer stays after that.
    private fun pointerMovesTo(
        columns: AiAgentDashboardColumns,
        point: Point,
    ) {
        columns.pointerLocation = stillAt(columns, onScreen(columns, point))
        columns.hoverListener.mouseMoved(moved(columns, point))
    }

    private fun pointerLeaves(columns: AiAgentDashboardColumns) {
        columns.pointerLocation = { null }
        columns.hoverListener.mouseExited(hoverEvent(MouseEvent.MOUSE_EXITED, columns, Point(0, 0)))
    }
}
