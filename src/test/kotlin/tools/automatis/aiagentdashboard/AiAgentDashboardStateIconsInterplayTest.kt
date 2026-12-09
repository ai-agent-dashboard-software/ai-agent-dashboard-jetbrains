package tools.automatis.aiagentdashboard

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.SessionStatus
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.NamedProject
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.terminal.FakeTerminal
import tools.automatis.aiagentdashboard.terminal.FakeTerminalSource
import tools.automatis.aiagentdashboard.terminal.TerminalTracker
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import java.awt.image.BufferedImage
import java.time.Instant
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * How the icon of the state of an agent lives together with the order of the terminals that the user chose and with the cut of
 * a long name, in both views. The terminals come from a real tracker over a fake source, whose titles and flushes the tests
 * drive by hand, into a real model; the rows are those of the panel. The tests call the handlers directly, nothing runs on a
 * thread, and the only painting is that of a row into an image in memory.
 */
internal class AiAgentDashboardStateIconsInterplayTest : ColumnsTestCase() {
    private val projectId = "/order/alpha"
    private val codex = Harness("codex", "Codex")
    private val claudeCode = Harness("claude-code", "Claude Code")
    private val spinner = "⠋"
    private val source = FakeTerminalSource()
    private val harnessOfShell = mutableMapOf<Long, Harness?>(100L to null, 101L to codex, 102L to codex)

    // What the session file of each process says, and the processes that were replaced by another one.
    private val fileSays = mutableMapOf<Long, SessionStatus>()
    private val processVersion = mutableMapOf<Long, Long>()
    private val flushes = mutableListOf<Task>()
    private val detections = mutableListOf<Task>()
    private val bash = FakeTerminal("bash", shellPid = 100)
    private val one = FakeTerminal("codex one", shellPid = 101)
    private val two = FakeTerminal("codex two", shellPid = 102)
    private val agentView = JPanel()
    private var heldId: String? = null
    private lateinit var alphaProject: NamedProject
    private lateinit var tracker: TerminalTracker
    private lateinit var bashId: String
    private lateinit var oneId: String
    private lateinit var twoId: String

    // The terminals are bash, which runs no harness, and two terminals that run Codex, in the order of the IDE.
    override fun setUp() {
        super.setUp()
        model.projectClosed(project)
        alphaProject = NamedProject(project, projectId)
        model.projectOpened(alphaProject)
        settle()
        tracker =
            TerminalTracker(
                source = source,
                publish = { model.setTerminals(alphaProject, it) },
                schedule = { task -> Task(task).also { flushes += it } },
                poll = { task -> Task(task).also { detections += it } },
                harnessesOf = { pids ->
                    pids.associateWith { shell ->
                        HarnessReading(
                            harnessOfShell[shell]?.let {
                                HarnessMatch(it, ProcessId(shell + 1, Instant.ofEpochSecond(shell + 1 + (processVersion[shell] ?: 0))))
                            },
                        )
                    }
                },
                sessionStatus = { processes -> processes.map { ReadResult(ReadMarkers.next(), fileSays[it.pid]) } },
            )
        Disposer.register(testRootDisposable) { tracker.dispose() }
        source.existing(bash, one, two)
        tracker.start()
        detections.filterNot { it.cancelled }.single().task()
        val ids = order()
        bashId = ids[0]
        oneId = ids[1]
        twoId = ids[2]
        model.terminalHeldBy = { if (it === agentView) heldId?.let { id -> TerminalTarget(projectId, id) } else null }
    }

    private class Task(
        body: suspend () -> Unit,
    ) : AutoCloseable {
        val task: () -> Unit = { InlineTasks.run(body) }

        var cancelled = false
            private set

        override fun close() {
            cancelled = true
        }
    }

    private fun runFlush() {
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    private fun title(
        terminal: FakeTerminal,
        title: String,
    ) {
        terminal.applicationTitle = title
        runFlush()
        settle()
    }

    private fun work(terminal: FakeTerminal) = title(terminal, "$spinner thread | project")

    private fun asks(terminal: FakeTerminal) = title(terminal, "[ ! ] Action Required | thread | project")

    private fun finish(terminal: FakeTerminal) = title(terminal, "thread | project")

    // What the service does: the tracker gets the focused terminal of the project from the model.
    private fun tellTheTrackerTheFocus() =
        tracker.focusedTerminalChanged(
            model.focusedTerminal.value
                ?.takeIf { it.projectId == projectId }
                ?.terminalId,
        )

    private fun entries(): List<TerminalEntry> =
        model.projects.value
            .first { it.id == projectId }
            .terminals

    private fun order(): List<String> = entries().map { it.id }

    private fun entry(id: String): TerminalEntry = entries().first { it.id == id }

    private fun stored(): List<String> = service<AiAgentDashboardExpansionState>().terminalOrder(projectId)

    private fun panelOn(): AiAgentDashboardPanel {
        val panel =
            AiAgentDashboardPanel(
                model,
                projectId,
                Disposer.newDisposable(testRootDisposable, "panel parent"),
                navigateToTerminal = { project, terminal -> navigated.add(project to terminal) },
                navigateToProject = { raised.add(it) },
            )
        settle()
        // A headless test has no pointer, and the columns ask for it when the panel is resized.
        panel.columns.pointerLocation = { null }
        panel.size = Dimension(1000, 600)

        fun layOutAll(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layOutAll)
        }
        layOutAll(panel)
        return panel
    }

    private fun upperPartOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ) = SwingUtilities.convertPoint(row, row.width / 2, 1, columns)

    private fun lowerPartOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ) = SwingUtilities.convertPoint(row, row.width / 2, row.height - 1, columns)

    private fun columnRowOf(
        columns: AiAgentDashboardColumns,
        id: String,
    ): ColumnRow = columns.blocks[0].rows.first { (it.item as? TerminalEntry)?.id == id }

    private fun assertRowsShow(
        panel: AiAgentDashboardPanel,
        states: Map<String, AgentState>,
    ) {
        val columns = panel.columns
        for ((id, state) in states) {
            assertEquals(id, state, entry(id).agentState)
            assertEquals(id, state, (columnRowOf(columns, id).icon as ColumnRow.AgentIcon).state)
        }
    }

    // (a) A state belongs to the terminal and not to its place.

    fun testATerminalThatWorksKeepsItsStateAndItsIconWhenItIsDraggedAndWhenAnotherTerminalIsDraggedAroundIt() {
        work(one)
        val panel = panelOn()
        val columns = panel.columns
        val row = columnRowOf(columns, oneId)
        val icon = row.icon
        val states = mapOf(bashId to AgentState.NONE, oneId to AgentState.WORKING, twoId to AgentState.IDLE)
        assertRowsShow(panel, states)

        // It is dragged to the last place, and then to the first.
        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(projectId, oneId), lowerPartOf(columns, rowOf(columns, 0, 3))).event)
        settle()
        assertEquals(listOf(bashId, twoId, oneId), order())
        assertRowsShow(panel, states)
        assertSame("the row keeps its icon object", icon, columnRowOf(columns, oneId).icon)
        assertSame("the row moves, it is not made again", row, columnRowOf(columns, oneId))

        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(projectId, oneId), upperPartOf(columns, rowOf(columns, 0, 1))).event)
        settle()
        assertEquals(listOf(oneId, bashId, twoId), order())
        assertRowsShow(panel, states)

        // Another terminal is dragged around it: in front of it, behind it, and between the others.
        for ((moved, before) in listOf(twoId to oneId, bashId to oneId, twoId to null, bashId to twoId)) {
            model.moveTerminal(projectId, moved, before)
            settle()
            assertRowsShow(panel, states)
            assertSame(icon, columnRowOf(columns, oneId).icon)
        }
        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(projectId, bashId), upperPartOf(columns, columnRowOf(columns, oneId))).event)
        settle()
        assertEquals(order().indexOf(bashId) + 1, order().indexOf(oneId))
        assertRowsShow(panel, states)

        // The state goes on after the moves: the terminal that moved shows what its agent does now, in the place where it is.
        finish(one)
        assertRowsShow(panel, states + (oneId to AgentState.FINISHED))
        assertSame(row, columnRowOf(columns, oneId))
    }

    fun testTheStateOfATerminalDoesNotPassToItsNeighbourWhenTheirPlacesChange() {
        work(one)
        asks(two)
        val panel = panelOn()
        val states = mapOf(bashId to AgentState.NONE, oneId to AgentState.WORKING, twoId to AgentState.YOUR_TURN)

        model.moveTerminal(projectId, twoId, bashId)
        settle()
        assertEquals(listOf(twoId, bashId, oneId), order())
        assertRowsShow(panel, states)

        model.moveTerminal(projectId, oneId, twoId)
        settle()
        assertEquals(listOf(oneId, twoId, bashId), order())
        assertRowsShow(panel, states)
    }

    // A Claude Code in the second terminal ends a turn while a background shell runs: it is finished first, and the clock comes
    // when the user has looked. Both go with the terminal and not with its place.
    fun testATerminalWithABackgroundShellKeepsItsStateAndItsIconWhenItIsDragged() {
        harnessOfShell[102] = claudeCode
        processVersion[102] = 1
        detections.filterNot { it.cancelled }.single().task()
        title(two, "◐ Claude Code")
        fileSays[103] = SessionStatus.SHELL
        title(two, "✳ Claude Code")
        runFlush()
        settle()
        val panel = panelOn()
        val columns = panel.columns
        val row = columnRowOf(columns, twoId)
        val icon = row.icon
        val states = mapOf(bashId to AgentState.NONE, oneId to AgentState.IDLE, twoId to AgentState.FINISHED)
        assertRowsShow(panel, states)

        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(projectId, twoId), upperPartOf(columns, rowOf(columns, 0, 1))).event)
        settle()
        assertEquals(listOf(twoId, bashId, oneId), order())
        assertRowsShow(panel, states)
        assertSame("the row keeps its icon object", icon, columnRowOf(columns, twoId).icon)

        columns.dragAndDrop.drop(FakeDragEvent(DraggedTerminal(projectId, twoId), lowerPartOf(columns, rowOf(columns, 0, 3))).event)
        settle()
        assertEquals(listOf(bashId, oneId, twoId), order())
        assertRowsShow(panel, states)

        // The user looks at it, and the clock takes the place of the plain agent icon while the shell runs, wherever it stands.
        heldId = twoId
        model.focusOwnerChanged(agentView)
        tellTheTrackerTheFocus()
        settle()
        val withClock = states + (twoId to AgentState.EXTERNAL_WAIT)
        assertRowsShow(panel, withClock)

        model.moveTerminal(projectId, twoId, bashId)
        settle()
        assertRowsShow(panel, withClock)

        // The state goes on from the place where the terminal is.
        title(two, "◐ Claude Code")
        assertRowsShow(panel, withClock + (twoId to AgentState.WORKING))
    }

    // The summary on the row of a collapsed project.

    private fun blockOf(
        columns: AiAgentDashboardColumns,
        id: String,
    ): ProjectBlock = columns.blocks.first { it.key == id }

    fun testTheSummaryOfACollapsedProjectIsTheSameAfterItsTerminalsWereReordered() {
        work(one)
        finish(one)
        asks(two)
        model.setProjectCollapsed(projectId, true)
        val panel = panelOn()
        val columns = panel.columns
        val moves = listOf(twoId to oneId, bashId to oneId, oneId to null, twoId to bashId)
        assertEquals(AgentState.YOUR_TURN, blockOf(columns, projectId).header.summary)
        for ((moved, before) in moves) {
            model.moveTerminal(projectId, moved, before)
            settle()
            assertEquals(AgentState.YOUR_TURN, blockOf(columns, projectId).header.summary)
        }

        // When the question is answered the next state in the order is Finished, and it follows its terminal too.
        work(two)
        finish(two)
        assertEquals(AgentState.FINISHED, entry(twoId).agentState)
        assertEquals(AgentState.FINISHED, blockOf(columns, projectId).header.summary)
        model.moveTerminal(projectId, oneId, twoId)
        settle()
        assertEquals(AgentState.FINISHED, blockOf(columns, projectId).header.summary)
    }

    private fun openSecondProject(): String {
        val beta = "/order/beta"
        model.projectOpened(NamedProject(project, beta))
        settle()
        return beta
    }

    fun testACollapsedProjectThatIsDraggedKeepsItsSummaryAndItsRow() {
        work(one)
        val betaId = openSecondProject()
        model.setProjectCollapsed(projectId, true)
        val panel = panelOn()
        val columns = panel.columns
        val block = blockOf(columns, projectId)
        val header = block.header
        assertEquals(AgentState.WORKING, header.summary)

        val beta = blockOf(columns, betaId)
        columns.dragAndDrop.drop(
            FakeDragEvent(DraggedProject(projectId), Point(beta.x + beta.width * 3 / 4, beta.y + beta.height / 2)).event,
        )
        settle()

        assertEquals(listOf(betaId, projectId), model.projects.value.map { it.id })
        assertSame("the block moves, it is not made again", block, blockOf(columns, projectId))
        assertSame(header, blockOf(columns, projectId).header)
        assertEquals(AgentState.WORKING, header.summary)
    }

    // A press on the icon is a press on the project row, as a click on it is a click on the row: it starts the drag of the project.
    // The arrow starts none, as before.
    fun testAPressOnTheIconOfACollapsedProjectStartsTheDragOfTheProjectAsAPressOnTheNameDoes() {
        asks(one)
        openSecondProject()
        model.setProjectCollapsed(projectId, true)
        val panel = panelOn()
        val columns = panel.columns
        val header = blockOf(columns, projectId).header
        assertEquals(AgentState.YOUR_TURN, header.summary)

        fun at(x: Int) = SwingUtilities.convertPoint(header, x, header.height / 2, columns)
        val onIcon = at(header.summaryLeft() + header.summaryWidth() / 2)
        val onName = at(header.textLeft() + 2)
        val onArrow = at(header.arrowArea().first + 1)

        assertEquals(projectId, (columns.dragAndDrop.startOf(onIcon)!!.attachedObject as DraggedProject).id)
        assertEquals(projectId, (columns.dragAndDrop.startOf(onName)!!.attachedObject as DraggedProject).id)
        assertNull("the arrow is not a drag source", columns.dragAndDrop.startOf(onArrow))
    }

    // (b) A rename.

    fun testARenamedTerminalRenamesItsStoredPlaceAndKeepsItsStateAndTheStateMachineStillFollowsIt() {
        work(one)
        model.moveTerminal(projectId, twoId, bashId)
        assertEquals(listOf("codex two", "bash", "codex one"), stored())
        val panel = panelOn()

        one.title = "renamed"
        runFlush()
        settle()

        assertEquals(listOf("codex two", "bash", "renamed"), stored())
        assertEquals(listOf(twoId, bashId, oneId), order())
        assertEquals("renamed", entry(oneId).title)
        assertRowsShow(panel, mapOf(bashId to AgentState.NONE, oneId to AgentState.WORKING, twoId to AgentState.IDLE))

        // The state machine is still fed, with the new name and the same terminal.
        finish(one)
        assertRowsShow(panel, mapOf(bashId to AgentState.NONE, oneId to AgentState.FINISHED, twoId to AgentState.IDLE))
        assertEquals(listOf(twoId, bashId, oneId), order())
        assertEquals(listOf("codex two", "bash", "renamed"), stored())
    }

    fun testARenameAndAChangeOfTheStateInOneFlushChangeBothAndMoveNothing() {
        work(one)
        model.moveTerminal(projectId, oneId, bashId)
        one.title = "renamed"
        one.applicationTitle = "thread | project"
        runFlush()
        settle()

        assertEquals(listOf(oneId, bashId, twoId), order())
        assertEquals(listOf("renamed", "bash", "codex two"), stored())
        assertEquals(AgentState.FINISHED, entry(oneId).agentState)
        assertEquals("renamed", entry(oneId).title)
    }

    // (c) A long name of a terminal and the name of its harness.

    // Long enough not to fit the widest column at any UI scale: the text of a test is not scaled with the UI scale as the widths are.
    private val longTitle = "pinecone-gallery-the-game-with-a-very-long-terminal-name-".repeat(6)

    private fun longTerminal(state: AgentState) =
        TerminalEntry("t9", longTitle, TerminalState.RUNNING, if (state == AgentState.NONE) null else claude, state)

    private fun widthOf(
        row: ColumnRow,
        texts: List<String>,
    ): Int {
        val attributes = fragmentsOf(row).map { it.second }
        return texts.indices.sumOf { index ->
            row.getFontMetrics((row.font ?: UIUtil.getLabelFont()).deriveFont(attributes[index].fontStyle)).stringWidth(texts[index])
        }
    }

    private fun longTerminalRows(
        state: AgentState,
        width: Int,
    ): Pair<ColumnRow, ColumnRow> {
        val columns = columnsOn(MutableStateFlow(listOf(alpha.copy(terminals = listOf(longTerminal(state))))))
        // The widths are in unscaled pixels, as the room of the mark and of the icons is scaled with the IDE.
        layOut(columns, JBUI.scale(width))
        return columns.blocks[0].header to columns.blocks[0].rows[1]
    }

    fun testALongTerminalNameIsCutBeforeTheRightPaddingAndStartsAfterTheStateIconInEveryState() {
        val iconWidth = AiAgentDashboardIcons.terminal(AgentState.NONE).iconWidth
        for (state in AgentState.entries) {
            assertEquals("the icon of $state has the width of the others", iconWidth, AiAgentDashboardIcons.terminal(state).iconWidth)
        }
        for (width in listOf(330, 220, 130)) {
            for (state in AgentState.entries) {
                val (header, row) = longTerminalRows(state, width)
                val what = "$state at $width"

                assertEquals(what, state, (row.icon as ColumnRow.AgentIcon).state)
                assertEquals(what, iconWidth, row.icon.iconWidth)
                assertEquals(what, row.ipad.left + iconWidth + row.iconTextGap, row.textStart())
                assertEquals("the icon stands under the first letter of the project name: $what", header.textStart(), row.ipad.left)
                assertTrue(what, row.textLeft() >= row.textStart())
                val shown = row.shownText()
                assertTrue("$what: ${shown[0]}", shown[0].endsWith("…"))
                assertTrue("$what: ${shown[0]}", longTitle.startsWith(shown[0].dropLast(1)))
                // The harness is a mark and not text, so the row has the name only, whatever the state.
                assertEquals("$what: $shown", 1, shown.size)
                val end = row.textLeft() + widthOf(row, shown)
                assertTrue(
                    "$what: the text ends at $end, the padding starts at ${row.width - row.ipad.right}",
                    end <= row.width - row.ipad.right,
                )
            }
        }
    }

    fun testTheTextOfALongTerminalNameThatWorksIsPaintedAfterTheIconAndLeavesTheRightPaddingFree() {
        val (_, row) = longTerminalRows(AgentState.WORKING, 220)
        val image = BufferedImage(row.width, row.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = image.createGraphics()
        try {
            row.paint(graphics)
        } finally {
            graphics.dispose()
        }

        // The right padding holds the mark of the harness and nothing else.
        val markColumns = row.markLeft() - 1 until row.markLeft() + HarnessMarks.width() + 1
        val padding =
            (row.width - row.ipad.right until row.width).filter { it !in markColumns }.flatMap { x ->
                (0 until row.height).map { y -> image.getRGB(x, y) }
            }
        assertTrue("the padding is free of ink", padding.all { it ushr 24 == 0 })
        val gap =
            (row.ipad.left + row.icon.iconWidth until row.textLeft()).flatMap { x ->
                (0 until row.height).map { y -> image.getRGB(x, y) }
            }
        assertTrue("the gap between the icon and the text is free of ink", gap.all { it ushr 24 == 0 })
        val text = (row.textLeft() until row.width - row.ipad.right).flatMap { x -> (0 until row.height).map { y -> image.getRGB(x, y) } }
        assertTrue("the text is painted", text.any { it ushr 24 != 0 })
    }

    // (d) A long name of a project.

    fun testARowOfAProjectWithALongNameIsTheSameWhateverTheStatesOfItsTerminals() {
        // Cut in a column of the minimum width, which is JBUI.scale(220): the name grows until it is wider than that at any UI scale.
        val longName = textWiderThan("pinecone-gallery-the-game-with-a-very-long-name", JBUI.scale(220), "-and-more")

        fun project(vararg states: AgentState) =
            ProjectEntry(
                "/work/long",
                longName,
                "/work/long",
                terminals =
                    states.mapIndexed {
                        index,
                        state,
                        ->
                        TerminalEntry("l$index", "tab $index", TerminalState.RUNNING, claude, state)
                    },
            )

        val plain = columnsOn(MutableStateFlow(listOf(project(AgentState.IDLE, AgentState.IDLE))))
        layOut(plain, JBUI.scale(220))
        val flow = MutableStateFlow(listOf(project(AgentState.IDLE, AgentState.IDLE)))
        val columns = columnsOn(flow)
        layOut(columns, JBUI.scale(220))
        val header = columns.blocks[0].header
        val shown = header.shownText()
        val start = header.textStart()
        val arrow = header.arrowArea()
        val preferred = header.preferredSize

        assertTrue(shown[0], shown[0].endsWith("…"))
        for (states in listOf(
            arrayOf(AgentState.WORKING, AgentState.YOUR_TURN),
            arrayOf(AgentState.FINISHED, AgentState.WORKING),
            arrayOf(AgentState.NONE, AgentState.NONE),
        )) {
            flow.value = listOf(project(*states))
            settle()
            layOut(columns, JBUI.scale(220))

            assertSame(header, columns.blocks[0].header)
            assertFalse("the project row has no state icon", header.icon is ColumnRow.AgentIcon)
            assertEquals(shown, header.shownText())
            assertEquals(start, header.textStart())
            assertEquals(arrow, header.arrowArea())
            assertEquals(preferred, header.preferredSize)
            assertEquals(plain.blocks[0].header.shownText(), header.shownText())
        }

        // A collapsed project shows the count after the cut name, and the states do not change it.
        model.setProjectCollapsed("/work/long", true)
        flow.value = listOf(project(AgentState.WORKING, AgentState.FINISHED))
        settle()
        layOut(columns, JBUI.scale(220))
        val collapsed = columns.blocks[0].header.shownText()
        assertTrue(collapsed[0], collapsed[0].endsWith("…"))
        assertEquals(" 2", collapsed[1])
    }

    // (e) The mark of the focus and the end of Finished.

    fun testTheMarkOfTheFocusAndTheEndOfFinishedWorkForATerminalThatWasReordered() {
        work(one)
        finish(one)
        val panel = panelOn()
        val columns = panel.columns
        assertEquals(AgentState.FINISHED, entry(oneId).agentState)

        model.moveTerminal(projectId, oneId, bashId)
        settle()
        assertEquals(listOf(oneId, bashId, twoId), order())
        assertRowsShow(panel, mapOf(bashId to AgentState.NONE, oneId to AgentState.FINISHED, twoId to AgentState.IDLE))

        heldId = oneId
        model.focusOwnerChanged(agentView)
        tellTheTrackerTheFocus()
        settle()

        assertEquals(TerminalTarget(projectId, oneId), model.focusedTerminal.value)
        assertEquals(
            listOf(oneId),
            columns.blocks[0]
                .rows
                .filter { it.marked }
                .map { (it.item as TerminalEntry).id },
        )
        assertEquals("Finished goes away on the focus", AgentState.IDLE, entry(oneId).agentState)
        assertRowsShow(panel, mapOf(bashId to AgentState.NONE, oneId to AgentState.IDLE, twoId to AgentState.IDLE))

        // The terminal is moved again with the focus on it: the mark follows it, and work that ends while it is focused is idle.
        model.moveTerminal(projectId, oneId, null)
        settle()
        assertEquals(listOf(bashId, twoId, oneId), order())
        assertEquals(
            listOf(oneId),
            columns.blocks[0]
                .rows
                .filter { it.marked }
                .map { (it.item as TerminalEntry).id },
        )
        work(one)
        assertRowsShow(panel, mapOf(oneId to AgentState.WORKING))
        finish(one)
        assertRowsShow(panel, mapOf(bashId to AgentState.NONE, oneId to AgentState.IDLE, twoId to AgentState.IDLE))

        // The focus leaves: the mark goes, and the end of work after that is Finished again.
        heldId = null
        model.focusOwnerChanged(null)
        tellTheTrackerTheFocus()
        settle()
        assertEquals(emptyList<ColumnRow>(), columns.blocks[0].rows.filter { it.marked })
        work(one)
        finish(one)
        assertRowsShow(panel, mapOf(oneId to AgentState.FINISHED))
    }

    // (f) A click on a project row.

    private fun assertClicksOnTheProjectRowGoToTheFirstTerminal(panel: AiAgentDashboardPanel) {
        for (id in listOf(oneId, twoId, bashId, oneId)) {
            model.moveTerminal(projectId, id, order().first())
            settle()
            val firstState = entry(order().first()).agentState
            assertEquals(id, order().first())

            navigated.clear()
            val columns = panel.columns
            columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.blocks[0].header)), 1)
            assertEquals("the first terminal is $firstState", listOf(projectId to id), navigated)
        }
    }

    fun testAClickOnAProjectRowGoesToTheFirstTerminalInTheOrderOfTheUserWhenNoAgentWaitsWhateverItsState() {
        val panel = panelOn()
        assertEquals(setOf(AgentState.NONE, AgentState.IDLE), entries().map { it.agentState }.toSet())
        assertClicksOnTheProjectRowGoToTheFirstTerminal(panel)

        work(one)
        assertEquals(setOf(AgentState.NONE, AgentState.IDLE, AgentState.WORKING), entries().map { it.agentState }.toSet())
        assertClicksOnTheProjectRowGoToTheFirstTerminal(panel)
    }

    fun testAClickOnAProjectRowGoesToTheTerminalThatWaitsWhateverItsPlaceInTheOrderOfTheUser() {
        val panel = panelOn()
        work(one)
        asks(two)
        assertEquals(setOf(AgentState.NONE, AgentState.WORKING, AgentState.YOUR_TURN), entries().map { it.agentState }.toSet())
        for (id in listOf(oneId, twoId, bashId, oneId)) {
            model.moveTerminal(projectId, id, order().first())
            settle()
            assertEquals(id, order().first())

            navigated.clear()
            val columns = panel.columns
            columns.pointer.pressAndRelease(released(columns, centerOf(columns, columns.blocks[0].header)), 1)
            assertEquals("the terminal that asks", listOf(projectId to twoId), navigated)
        }
    }
}
