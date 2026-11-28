package tools.automatis.aiagentdashboard

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.Disposer
import com.intellij.ui.SimpleTextAttributes
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.image.BufferedImage

/**
 * What the panel shows for the projects of its flow, through the columns that it holds: which rows there are and in which order,
 * how they follow the flow and the state of the model, and what the rows of a project, a terminal and the Hidden group look like.
 */
internal class AiAgentDashboardPanelTest : ColumnsTestCase() {
    private val one = ProjectEntry("/work/one", "one", "/work/one")
    private val two = ProjectEntry("/work/two", "two", "/work/two")
    private val three = ProjectEntry("/work/three", "three", "/work/three")
    private val bash = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val claudeTab = TerminalEntry("t2", "claude", TerminalState.RUNNING)

    private fun panelOn(
        flow: MutableStateFlow<List<ProjectEntry>>,
        currentProjectId: String = one.id,
    ): AiAgentDashboardPanel {
        val parent = Disposer.newDisposable(testRootDisposable, "panel parent")
        val panel = AiAgentDashboardPanel(model, currentProjectId, parent, flow)
        // A headless test has no pointer, and asking Swing for it throws. The view asks when it is resized.
        panel.columns.pointerLocation = { null }
        settle()
        return panel
    }

    private fun rowsOf(panel: AiAgentDashboardPanel): List<ColumnRow> = panel.columns.blocks.flatMap { it.rows }

    private fun textsOf(panel: AiAgentDashboardPanel): List<String> = rowsOf(panel).map(::textOf)

    private fun itemsOf(panel: AiAgentDashboardPanel): List<Any> = rowsOf(panel).map { it.item }

    private fun nameAttributesOf(row: ColumnRow): SimpleTextAttributes = fragmentsOf(row).first().second

    // ---- the entries

    fun testThePanelShowsOneBlockForEachEntryInOrder() {
        val panel = panelOn(MutableStateFlow(listOf(one, two)))

        assertEquals(listOf(one.id, two.id), panel.columns.blocks.map { it.key })
        assertEquals(listOf<Any>(one, two), itemsOf(panel))
    }

    fun testThePanelFollowsTheFlowWhateverTheChange() {
        val flow = MutableStateFlow<List<ProjectEntry>>(emptyList())
        val panel = panelOn(flow)
        assertEquals(emptyList<String>(), textsOf(panel))

        flow.value = listOf(one, two)
        settle()
        assertEquals(listOf("one", "two"), textsOf(panel))

        flow.value = listOf(three)
        settle()
        assertEquals(listOf("three"), textsOf(panel))

        flow.value = listOf(one, two, three)
        settle()
        assertEquals(listOf("one", "two", "three"), textsOf(panel))

        flow.value = emptyList()
        settle()
        assertEquals(emptyList<String>(), textsOf(panel))

        flow.value = listOf(three)
        settle()
        assertEquals(listOf("three"), textsOf(panel))
    }

    fun testTwoPanelsOnOneFlowShowTheSameRows() {
        val flow = MutableStateFlow(listOf(one, two))
        val first = panelOn(flow, currentProjectId = one.id)
        val second = panelOn(flow, currentProjectId = two.id)

        flow.value = listOf(two, three)
        settle()

        assertEquals(listOf<Any>(two, three), itemsOf(first))
        assertEquals(itemsOf(first), itemsOf(second))
    }

    fun testCollectionStopsWhenTheParentIsDisposed() {
        val flow = MutableStateFlow(listOf(one))
        val parent = Disposer.newDisposable(testRootDisposable, "panel parent")
        val panel = AiAgentDashboardPanel(model, one.id, parent, flow)
        settle()

        Disposer.dispose(parent)
        flow.value = listOf(one, two)
        settle()

        assertEquals(listOf<Any>(one), itemsOf(panel))
    }

    // ---- nothing to list

    fun testWithoutProjectsThePanelShowsTheTextThatNoProjectIsOpen() {
        val panel = panelOn(MutableStateFlow(emptyList()))

        assertEquals("No open projects", panel.columns.emptyText.text)
        assertEquals(emptyList<ProjectBlock>(), panel.columns.blocks)
        assertTrue(paintsTextInTheMiddleOf(panel))
    }

    fun testTheTextThatNoProjectIsOpenIsPaintedOnlyWhileThereIsNothingToList() {
        val flow = MutableStateFlow<List<ProjectEntry>>(emptyList())
        val panel = panelOn(flow)
        assertTrue(paintsTextInTheMiddleOf(panel))

        flow.value = listOf(one.copy(hidden = true))
        settle()
        // The Hidden block is something to list, so the text goes.
        assertEquals(listOf("Hidden  1"), textsOf(panel))
        assertFalse(paintsTextInTheMiddleOf(panel))

        flow.value = emptyList()
        settle()
        assertTrue(paintsTextInTheMiddleOf(panel))
    }

    // The view is painted off the screen, and the text is there when some pixel in the middle half of the view is not the background that the
    // view paints: the text stands about the middle of the viewport, and the rows of the blocks stand at the top.
    private fun paintsTextInTheMiddleOf(panel: AiAgentDashboardPanel): Boolean {
        layOutPanel(panel)
        val columns = panel.columns
        val image = BufferedImage(columns.width, columns.height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            columns.paint(graphics)
        } finally {
            graphics.dispose()
        }
        val background = image.getRGB(0, 0)
        return (image.height / 4 until image.height * 3 / 4).any { y ->
            (0 until image.width).any { x -> image.getRGB(x, y) != background }
        }
    }

    // ---- the rows of a project

    fun testTheProjectOfTheWindowIsBoldAndTheOthersAreNot() {
        val panel = panelOn(MutableStateFlow(listOf(one, two)), currentProjectId = two.id)
        val rows = rowsOf(panel)

        assertEquals(SimpleTextAttributes.REGULAR_ATTRIBUTES.fontStyle, nameAttributesOf(rows[0]).fontStyle)
        assertEquals(SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES.fontStyle, nameAttributesOf(rows[1]).fontStyle)
        assertEquals(listOf("one", "two"), textsOf(panel))
    }

    fun testClashingNamesGetAGreyLocationHint() {
        val first = ProjectEntry("/work/a/shop", "shop", "/work/a/shop")
        val second = ProjectEntry("/work/b/shop", "shop", "/work/b/shop")
        val panel = panelOn(MutableStateFlow(listOf(first, second)), currentProjectId = first.id)

        assertEquals(listOf("shop /work/a/shop", "shop /work/b/shop"), textsOf(panel))
        assertEquals(SimpleTextAttributes.GRAYED_ATTRIBUTES, fragmentsOf(rowsOf(panel)[0])[1].second)
    }

    fun testAClashingNameChangesTheHintOfAKeptRowWithoutReplacingIt() {
        val first = ProjectEntry("/work/a/shop", "shop", "/work/a/shop")
        val second = ProjectEntry("/work/b/shop", "shop", "/work/b/shop")
        val flow = MutableStateFlow(listOf(first))
        val panel = panelOn(flow)
        val row = rowsOf(panel).single()
        assertEquals("shop", textOf(row))

        flow.value = listOf(first, second)
        settle()

        assertSame(row, rowsOf(panel)[0])
        assertEquals("shop /work/a/shop", textOf(row))
    }

    fun testAnEntryWithoutAnOpenProjectGetsTheDefaultProjectIcon() {
        val panel = panelOn(MutableStateFlow(listOf(one)))

        assertSame(AllIcons.Nodes.IdeaProject, rowsOf(panel)[0].icon)
    }

    // The icon of an open project comes from the platform and is built lazily in a headless test, so the test can
    // assert only that the project-icon path yields an icon. It does not assert that the icon differs from the
    // default one: that depends on the project colour setting of the IDE and is not stable.
    fun testAnEntryOfAnOpenProjectGetsAnIconFromTheProjectIconPath() {
        val entry = AiAgentDashboardModel.entryOf(project)
        val panel = panelOn(MutableStateFlow(listOf(entry)), currentProjectId = entry.id)

        assertNotNull(rowsOf(panel)[0].icon)
    }

    fun testARenamedProjectKeepsItsRowAndShowsTheNewName() {
        val flow = MutableStateFlow(listOf(one, two))
        val panel = panelOn(flow)
        val row = rowsOf(panel)[0]

        flow.value = listOf(two, one.copy(name = "zeta"))
        settle()

        assertSame(row, rowsOf(panel)[1])
        assertEquals(listOf("two", "zeta"), textsOf(panel))
    }

    // ---- the rows of the terminals

    fun testAProjectWithTwoTerminalsShowsThreeRowsInOrderAndOneWithoutShowsOne() {
        val withTerminals = one.copy(terminals = listOf(bash, claudeTab))
        val panel = panelOn(MutableStateFlow(listOf(withTerminals, two)))

        assertEquals(listOf<Any>(withTerminals, bash, claudeTab, two), itemsOf(panel))
        assertEquals(listOf("one", "bash", "claude", "two"), textsOf(panel))
    }

    fun testAddingATerminalAddsOnlyItsRowAndKeepsTheOtherRows() {
        val oneWithTerminal = one.copy(terminals = listOf(bash))
        val twoWithTerminal = two.copy(terminals = listOf(claudeTab))
        val flow = MutableStateFlow(listOf(oneWithTerminal, twoWithTerminal, three))
        val panel = panelOn(flow)
        val before = rowsOf(panel)
        val added = TerminalEntry("t3", "zsh", TerminalState.RUNNING)

        flow.value = listOf(one.copy(terminals = listOf(bash, added)), twoWithTerminal, three)
        settle()

        assertEquals(listOf("one", "bash", "zsh", "two", "claude", "three"), textsOf(panel))
        val after = rowsOf(panel)
        assertSame(before[0], after[0])
        assertSame(before[1], after[1])
        assertEquals(before.drop(2), after.drop(3))
    }

    fun testRemovingATerminalRemovesOnlyItsRow() {
        val other = TerminalEntry("t9", "zsh", TerminalState.RUNNING)
        val twoWithTerminal = two.copy(terminals = listOf(other))
        val flow = MutableStateFlow(listOf(one.copy(terminals = listOf(bash, claudeTab)), twoWithTerminal))
        val panel = panelOn(flow)
        val twoRows = rowsOf(panel).drop(3)

        flow.value = listOf(one.copy(terminals = listOf(claudeTab)), twoWithTerminal)
        settle()

        assertEquals(listOf("one", "claude", "two", "zsh"), textsOf(panel))
        assertEquals(twoRows, rowsOf(panel).drop(2))
    }

    fun testARenamedTerminalKeepsItsRow() {
        val flow = MutableStateFlow(listOf(one.copy(terminals = listOf(bash, claudeTab))))
        val panel = panelOn(flow)
        val row = rowsOf(panel)[2]

        flow.value = listOf(one.copy(terminals = listOf(bash, claudeTab.copy(title = "claude - build"))))
        settle()

        assertSame(row, rowsOf(panel)[2])
        assertEquals(listOf("one", "bash", "claude - build"), textsOf(panel))
    }

    fun testClosingAProjectRemovesItsTerminalRows() {
        val twoWithTerminal = two.copy(terminals = listOf(claudeTab))
        val flow = MutableStateFlow(listOf(one.copy(terminals = listOf(bash)), twoWithTerminal))
        val panel = panelOn(flow)
        assertEquals(4, rowsOf(panel).size)

        flow.value = listOf(twoWithTerminal)
        settle()

        assertEquals(listOf<Any>(twoWithTerminal, claudeTab), itemsOf(panel))
    }

    fun testARunningTerminalIsInRegularTextWithTheIconOfNoHarnessAndNoTooltip() {
        val panel = panelOn(MutableStateFlow(listOf(one.copy(terminals = listOf(bash)))))
        val row = rowsOf(panel)[1]

        assertEquals("bash", textOf(row))
        assertEquals(SimpleTextAttributes.REGULAR_ATTRIBUTES, nameAttributesOf(row))
        assertEquals(AgentState.NONE, row.agentIcon.state)
        assertNull(row.toolTip)
    }

    fun testAnExitedTerminalIsGreyWithATooltip() {
        val exited = TerminalEntry("t3", "bash", TerminalState.EXITED)
        val panel = panelOn(MutableStateFlow(listOf(one.copy(terminals = listOf(exited)))))
        val row = rowsOf(panel)[1]

        assertEquals("bash", textOf(row))
        assertEquals(SimpleTextAttributes.GRAYED_ATTRIBUTES, nameAttributesOf(row))
        assertEquals("Exited", row.toolTip)
    }

    fun testATerminalThatIsNotStartedIsGreyWithATooltip() {
        val pending = TerminalEntry("t3", "build", TerminalState.NOT_STARTED)
        val panel = panelOn(MutableStateFlow(listOf(one.copy(terminals = listOf(pending)))))
        val row = rowsOf(panel)[1]

        assertEquals("build", textOf(row))
        assertEquals(SimpleTextAttributes.GRAYED_ATTRIBUTES, nameAttributesOf(row))
        assertEquals("Not started", row.toolTip)
    }

    fun testATerminalRowThatStopsBeingGreyLosesItsTooltip() {
        val exited = TerminalEntry("t3", "bash", TerminalState.EXITED)
        val flow = MutableStateFlow(listOf(one.copy(terminals = listOf(exited))))
        val panel = panelOn(flow)
        assertEquals("Exited", rowsOf(panel)[1].toolTip)

        flow.value = listOf(one.copy(terminals = listOf(exited.copy(state = TerminalState.RUNNING))))
        settle()

        assertNull(rowsOf(panel)[1].toolTip)
        assertEquals(SimpleTextAttributes.REGULAR_ATTRIBUTES, nameAttributesOf(rowsOf(panel)[1]))
    }

    // ---- the collapsed state, which the model keeps

    fun testAProjectThatTheUserCollapsedStaysCollapsedWhenItsTerminalsChange() {
        model.setProjectCollapsed(one.id, true)
        val twoWithTerminal = two.copy(terminals = listOf(claudeTab))
        val flow = MutableStateFlow(listOf(one.copy(terminals = listOf(bash)), twoWithTerminal))
        val panel = panelOn(flow)
        assertEquals(listOf("one 1", "two", "claude"), textsOf(panel))

        flow.value = listOf(one.copy(terminals = listOf(bash, claudeTab)), twoWithTerminal)
        settle()
        assertEquals(listOf("one 2", "two", "claude"), textsOf(panel))

        flow.value = listOf(one, twoWithTerminal)
        settle()
        flow.value = listOf(one.copy(terminals = listOf(bash)), twoWithTerminal)
        settle()
        assertEquals("it stays collapsed when it gets a first terminal again", listOf("one 1", "two", "claude"), textsOf(panel))
    }

    fun testAProjectThatTheUserExpandedAgainIsExpandedWhenItGetsATerminal() {
        model.setProjectCollapsed(one.id, true)
        model.setProjectCollapsed(one.id, false)
        val flow = MutableStateFlow(listOf(one.copy(terminals = listOf(bash))))
        val panel = panelOn(flow)

        flow.value = listOf(one)
        settle()
        flow.value = listOf(one.copy(terminals = listOf(claudeTab)))
        settle()

        assertEquals(listOf("one", "claude"), textsOf(panel))
    }

    fun testAProjectThatGetsItsFirstTerminalIsExpanded() {
        val flow = MutableStateFlow(listOf(one, two))
        val panel = panelOn(flow)

        flow.value = listOf(one.copy(terminals = listOf(bash)), two)
        settle()

        assertEquals(listOf("one", "bash", "two"), textsOf(panel))
    }

    fun testTheTerminalsOfAProjectThatIsAddedAreShown() {
        val flow = MutableStateFlow(listOf(one))
        val panel = panelOn(flow)

        flow.value = listOf(one, two.copy(terminals = listOf(bash, claudeTab)))
        settle()

        assertEquals(listOf("one", "two", "bash", "claude"), textsOf(panel))
    }

    // A project without terminals has no arrow. The collapsed state of the model applies when its first terminal appears.
    fun testAProjectWithoutTerminalsThatIsCollapsedInTheModelIsCollapsedWhenItGetsItsFirstTerminal() {
        model.setProjectCollapsed(one.id, true)
        val flow = MutableStateFlow(listOf(one, two))
        val panel = panelOn(flow)

        flow.value = listOf(one.copy(terminals = listOf(bash)), two.copy(terminals = listOf(claudeTab)))
        settle()

        assertEquals(listOf("one 1", "two", "claude"), textsOf(panel))
        assertEquals(listOf(Arrow.COLLAPSED, Arrow.EXPANDED), panel.columns.blocks.map { it.header.arrow })
    }

    fun testAProjectThatIsOpenedAgainStaysCollapsedIfTheUserCollapsedItBefore() {
        val flow = MutableStateFlow(listOf(one.copy(terminals = listOf(bash))))
        val panel = panelOn(flow)
        model.setProjectCollapsed(one.id, true)
        settle()

        flow.value = emptyList()
        settle()
        flow.value = listOf(one.copy(terminals = listOf(bash)))
        settle()

        assertEquals(listOf("one 1"), textsOf(panel))
    }

    // ---- the Hidden group

    fun testThereIsNoHiddenGroupWhenNothingIsHidden() {
        val panel = panelOn(MutableStateFlow(listOf(one.copy(terminals = listOf(bash)), two)))

        assertEquals(listOf("one", "bash", "two"), textsOf(panel))
        assertTrue(panel.columns.blocks.none { it.key == HiddenGroup })
    }

    fun testAHiddenProjectIsListedUnderACollapsedHiddenGroupThatIsTheLastBlock() {
        val panel = panelOn(MutableStateFlow(listOf(one.copy(hidden = true), two, three)))

        assertEquals(listOf("two", "three", "Hidden  1"), textsOf(panel))
        assertEquals(
            Arrow.COLLAPSED,
            panel.columns.blocks
                .last()
                .header.arrow,
        )
        assertEquals(
            listOf("Hidden" to SimpleTextAttributes.REGULAR_ATTRIBUTES, "  1" to SimpleTextAttributes.GRAYED_ATTRIBUTES),
            fragmentsOf(
                panel.columns.blocks
                    .last()
                    .header,
            ),
        )
    }

    fun testHiddenProjectsAreRowsOfTheGroupInTheOrderOfTheList() {
        model.setHiddenGroupExpanded(true)
        val hiddenOne = one.copy(hidden = true)
        val hiddenThree = three.copy(hidden = true)
        val panel = panelOn(MutableStateFlow(listOf(hiddenOne, two, hiddenThree)))

        assertEquals(listOf("two", "Hidden  2", "one", "three"), textsOf(panel))
        assertEquals(
            listOf<Any>(HiddenGroup, hiddenOne, hiddenThree),
            panel.columns.blocks
                .last()
                .rows
                .map { it.item },
        )
    }

    fun testHidingAProjectMovesItUnderTheHiddenGroup() {
        val flow = MutableStateFlow(listOf(one, two, three))
        val panel = panelOn(flow)
        assertEquals(listOf("one", "two", "three"), textsOf(panel))

        flow.value = listOf(one, two.copy(hidden = true), three)
        settle()

        assertEquals(listOf("one", "three", "Hidden  1"), textsOf(panel))
        assertEquals(
            Arrow.COLLAPSED,
            panel.columns.blocks
                .last()
                .header.arrow,
        )
    }

    fun testHiddenProjectsHaveNoTerminalRows() {
        model.setHiddenGroupExpanded(true)
        val withTerminals = one.copy(terminals = listOf(bash, claudeTab), hidden = true)
        val panel = panelOn(MutableStateFlow(listOf(withTerminals, two)))

        assertEquals(listOf("two", "Hidden  1", "one"), textsOf(panel))
    }

    fun testHidingAProjectWithTerminalsRemovesItsTerminalRowsAndShowingItPutsThemBack() {
        model.setHiddenGroupExpanded(true)
        val withTerminals = one.copy(terminals = listOf(bash, claudeTab))
        val flow = MutableStateFlow(listOf(withTerminals, two))
        val panel = panelOn(flow)
        assertEquals(listOf("one", "bash", "claude", "two"), textsOf(panel))

        flow.value = listOf(withTerminals.copy(hidden = true), two)
        settle()
        assertEquals(listOf("two", "Hidden  1", "one"), textsOf(panel))

        flow.value = listOf(withTerminals, two, three.copy(hidden = true))
        settle()
        assertEquals(listOf("one", "bash", "claude", "two", "Hidden  1", "three"), textsOf(panel))
    }

    fun testShowingTheLastHiddenProjectRemovesTheGroup() {
        val flow = MutableStateFlow(listOf(one.copy(hidden = true), two))
        val panel = panelOn(flow)
        assertEquals(listOf("two", "Hidden  1"), textsOf(panel))

        flow.value = listOf(one, two)
        settle()

        assertEquals(listOf("one", "two"), textsOf(panel))
        assertEquals(2, panel.columns.blocks.size)
    }

    fun testEveryProjectHiddenLeavesOnlyTheGroupRow() {
        val panel = panelOn(MutableStateFlow(listOf(one.copy(hidden = true), two.copy(hidden = true))))

        assertEquals(listOf("Hidden  2"), textsOf(panel))
        assertEquals(1, panel.columns.blocks.size)
    }

    fun testTheCountOfTheGroupFollowsTheHiddenProjectsAndItsBlockStays() {
        val flow = MutableStateFlow(listOf(one.copy(hidden = true), two, three))
        val panel = panelOn(flow)
        val group = panel.columns.blocks.last()

        flow.value = listOf(one.copy(hidden = true), two.copy(hidden = true), three)
        settle()
        assertEquals(listOf("three", "Hidden  2"), textsOf(panel))

        flow.value = listOf(one, two.copy(hidden = true), three)
        settle()
        assertEquals(listOf("one", "three", "Hidden  1"), textsOf(panel))
        assertSame(group, panel.columns.blocks.last())
    }

    fun testTheGroupIsGoneWhenTheLastHiddenProjectCloses() {
        val flow = MutableStateFlow(listOf(one.copy(hidden = true), two))
        val panel = panelOn(flow)

        flow.value = listOf(two)
        settle()

        assertEquals(listOf("two"), textsOf(panel))
        assertEquals(1, panel.columns.blocks.size)
    }

    fun testTwoPanelsOnOneFlowAgreeOnTheHiddenGroup() {
        val flow = MutableStateFlow(listOf(one, two, three))
        val first = panelOn(flow, currentProjectId = one.id)
        val second = panelOn(flow, currentProjectId = two.id)

        flow.value = listOf(one, two.copy(hidden = true), three.copy(hidden = true))
        settle()
        assertEquals(listOf("one", "Hidden  2"), textsOf(first))
        assertEquals(textsOf(first), textsOf(second))

        flow.value = listOf(one, two, three.copy(hidden = true))
        settle()
        assertEquals(listOf("one", "two", "Hidden  1"), textsOf(first))
        assertEquals(textsOf(first), textsOf(second))
    }

    fun testHidingAProjectKeepsTheRowsOfTheOtherProjects() {
        val oneWithTerminal = one.copy(terminals = listOf(bash))
        val flow = MutableStateFlow(listOf(oneWithTerminal, two, three))
        val panel = panelOn(flow)
        val before = rowsOf(panel)

        flow.value = listOf(oneWithTerminal, two.copy(hidden = true), three)
        settle()

        assertEquals(listOf(before[0], before[1], before[3]), rowsOf(panel).take(3))
    }

    fun testTerminalChangesOfAHiddenProjectChangeNothingTheGroupShows() {
        model.setHiddenGroupExpanded(true)
        val flow = MutableStateFlow(listOf(one.copy(hidden = true), two))
        val panel = panelOn(flow)
        val before = rowsOf(panel)

        flow.value = listOf(one.copy(hidden = true, terminals = listOf(bash)), two)
        settle()
        flow.value = listOf(one.copy(hidden = true, terminals = listOf(bash, claudeTab)), two)
        settle()

        assertEquals(before, rowsOf(panel))
        assertEquals(listOf("two", "Hidden  1", "one"), textsOf(panel))
    }

    fun testAHiddenProjectHasNoLocationHintUnlessNamesClashAmongHiddenProjects() {
        model.setHiddenGroupExpanded(true)
        val first = ProjectEntry("/work/a/shop", "shop", "/work/a/shop")
        val second = ProjectEntry("/work/b/shop", "shop", "/work/b/shop")
        val flow = MutableStateFlow(listOf(first, second.copy(hidden = true)))
        val panel = panelOn(flow, currentProjectId = one.id)

        assertEquals(listOf("shop", "Hidden  1", "shop"), textsOf(panel))

        flow.value = listOf(first.copy(hidden = true), second.copy(hidden = true))
        settle()

        assertEquals(listOf("Hidden  2", "shop /work/a/shop", "shop /work/b/shop"), textsOf(panel))
    }

    fun testTheProjectOfTheWindowStaysBoldWhenItIsHidden() {
        model.setHiddenGroupExpanded(true)
        val panel = panelOn(MutableStateFlow(listOf(one.copy(hidden = true), two)), currentProjectId = one.id)
        val hiddenRow = rowsOf(panel).last()

        assertEquals(SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES.fontStyle, nameAttributesOf(hiddenRow).fontStyle)
        assertEquals("one", textOf(hiddenRow))
    }

    fun testHiddenProjectsShowTheirIconAndTheGroupHasNoTooltip() {
        model.setHiddenGroupExpanded(true)
        val panel = panelOn(MutableStateFlow(listOf(one.copy(hidden = true))))
        val rows = rowsOf(panel)

        assertSame(AllIcons.Nodes.IdeaProject, rows[1].icon)
        assertNull(rows[0].toolTip)
        assertNull(rows[0].toolTipText)
    }
}
