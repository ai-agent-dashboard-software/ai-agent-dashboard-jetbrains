package tools.automatis.aiagentdashboard

import com.intellij.ide.DataManager
import com.intellij.ide.ui.LafManager
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.actionSystem.CustomizedDataContext
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DataSnapshotProvider
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.ex.AnActionListener
import com.intellij.openapi.actionSystem.impl.PresentationFactory
import com.intellij.openapi.actionSystem.impl.Utils
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.TestActionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.actions.ChangeProjectColourGroup
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.awt.Toolkit
import javax.swing.JPanel

/**
 * The submenu "Change Project Color" of the IDE in the menu of a project row: where it shows and where it does not, which project it is given, the option
 * that turns it off, the IDE without the group, and the refresh after a choice.
 */
internal class ChangeProjectColourGroupTest : ColumnsTestCase() {
    private val settings get() = service<AiAgentDashboardSettings>()
    private val treePopup get() = ActionManager.getInstance().getAction("AiAgentDashboard.TreePopup") as ActionGroup
    private val own get() = ProjectEntry(AiAgentDashboardModel.idOf(project), "this", AiAgentDashboardModel.idOf(project))

    override fun tearDown() {
        try {
            settings.currentProjectColour = true
        } finally {
            super.tearDown()
        }
    }

    private fun contextOf(
        entry: ProjectEntry?,
        terminal: Boolean = false,
    ): DataContext =
        CustomizedDataContext.withSnapshot(
            DataManager.getInstance().getDataContext(JPanel()),
            DataSnapshotProvider { sink ->
                entry?.let { sink[AiAgentDashboardPanel.TARGET_PROJECT] = it }
                if (terminal) sink[AiAgentDashboardPanel.TARGET_TERMINAL] = TerminalTarget("p", "t")
                sink[CommonDataKeys.PROJECT] = project
            },
        )

    private fun itemsOf(context: DataContext): List<AnAction> =
        Utils.expandActionGroup(treePopup, PresentationFactory(), context, ActionPlaces.POPUP, ActionUiKind.NONE)

    private fun colourSubmenu(context: DataContext): ActionGroup? =
        itemsOf(context).filterIsInstance<ActionGroup>().firstOrNull {
            ActionManager.getInstance().getId(it) == ChangeProjectColourGroup.PLATFORM_GROUP
        }

    fun testAProjectRowHasTheSubmenuOfTheIdeWithItsOwnItems() {
        val context = contextOf(own)
        val submenu = colourSubmenu(context)!!
        val factory = PresentationFactory()
        val children = Utils.expandActionGroup(submenu, factory, context, ActionPlaces.POPUP, ActionUiKind.NONE)

        assertEquals("Change Project Color", factory.getPresentation(submenu).text)
        assertEquals(11, children.size)
        assertTrue(
            factory
                .getPresentation(children.first())
                .text
                .orEmpty()
                .startsWith("Amber"),
        )
        assertTrue("a separator, then Custom Color…", children[9] is Separator)
        assertEquals("Custom Color…", factory.getPresentation(children.last()).text)
        assertEquals(
            1,
            children.count {
                factory
                    .getPresentation(it)
                    .text
                    .orEmpty()
                    .endsWith("(Current)")
            },
        )
        // The group of the plugin gives the group of the IDE alone: the heading "Project" of the menu stands above it, with Hide Project.
        val own = ChangeProjectColourGroup().getChildren(TestActionEvent.createTestEvent(ChangeProjectColourGroup(), context))
        assertEquals(listOf(ChangeProjectColourGroup.PLATFORM_GROUP), own.map { ActionManager.getInstance().getId(it) })
    }

    fun testATerminalRowAndAMenuWithoutAProjectRowHaveNoSubmenu() {
        assertNull(colourSubmenu(contextOf(null, terminal = true)))
        assertNull(colourSubmenu(contextOf(null)))
    }

    fun testTheProjectOfTheRowAndNotTheProjectOfTheWindowIsTheOneThatIsChanged() {
        // The row of a project that is not open in any window: the context still has the project of the window, which must not be changed.
        val closed = ProjectEntry("/work/closed", "closed", "/work/closed")
        assertNull(colourSubmenu(contextOf(closed)))
        assertSame(
            "the popup of a row gives the open project of the row",
            project,
            pointerOf(own).popupDataContextOf(own).getData(CommonDataKeys.PROJECT),
        )
        assertEquals(own, pointerOf(own).popupDataContextOf(own).getData(AiAgentDashboardPanel.TARGET_PROJECT))
    }

    fun testAnIdeWithoutTheGroupShowsNothingAndNoError() {
        val missing = ChangeProjectColourGroup("NoSuchGroupOfTheIde")

        assertEquals(0, missing.getChildren(TestActionEvent.createTestEvent(missing, contextOf(own))).size)
        assertEquals(0, missing.getChildren(null).size)
    }

    fun testTheItemShowsWithTheOptionOffToo() {
        val context = contextOf(own)
        settings.currentProjectColour = false

        assertNotNull("the icon of the project keeps its colour with the option off", colourSubmenu(context))
        settings.currentProjectColour = true
        settings.highlight = false
        assertNotNull(colourSubmenu(context))
        settings.highlight = true
    }

    private fun pointerOf(entry: ProjectEntry): RowPointerBehaviour {
        val columns = columnsOn(MutableStateFlow(listOf(entry)))
        return columns.pointer
    }

    // A colour of the palette is done at once: one notice and no watch. The action that opens the picker, and an action of the package that is not known to finish
    // at once, tell the panels and watch the mouse and the keys, in notices that are coalesced; a palette action ends the watch.
    fun testThePaletteIsToldOnceAndWatchesNothingAndThePickerIsWatchedWithCoalescedNotices() {
        val watcher = service<ProjectColourWatcher>()
        watcher.dispose()
        val parent = Disposer.newDisposable(testRootDisposable, "told")
        var told = 0
        watcher.onChanged(parent) { told++ }
        val publisher = ApplicationManager.getApplication().messageBus.syncPublisher(AnActionListener.TOPIC)
        val context = contextOf(own)
        val children =
            Utils.expandActionGroup(
                colourSubmenu(context)!!,
                PresentationFactory(),
                context,
                ActionPlaces.POPUP,
                ActionUiKind.NONE,
            )
        val palette = children.first { it !is Separator }
        val picker = children.last()
        val other = ActionManager.getInstance().getAction("AiAgentDashboard.HideProject")
        val listenersBefore = Toolkit.getDefaultToolkit().awtEventListeners.size

        fun performed(action: AnAction) =
            publisher.afterActionPerformed(
                action,
                TestActionEvent.createTestEvent(action),
                com.intellij.openapi.actionSystem.AnActionResult.PERFORMED,
            )

        performed(other)
        assertEquals("an action of another package", 0, told)
        performed(palette)
        assertEquals("one notice", 1, told)
        assertFalse("a colour of the palette arms nothing", watcher.isWatching)
        assertEquals(listenersBefore, Toolkit.getDefaultToolkit().awtEventListeners.size)

        performed(picker)
        assertEquals(2, told)
        assertTrue("the picker is watched", watcher.isWatching)
        assertEquals(listenersBefore + 1, Toolkit.getDefaultToolkit().awtEventListeners.size)
        performed(picker)
        assertEquals("once, however many actions", listenersBefore + 1, Toolkit.getDefaultToolkit().awtEventListeners.size)

        val before = told
        repeat(50) { watcher.onAwtEvent(java.awt.event.MouseEvent.MOUSE_DRAGGED) }
        watcher.onAwtEvent(java.awt.event.MouseEvent.MOUSE_MOVED)
        com.intellij.testFramework.PlatformTestUtil
            .waitWithEventsDispatching("one notice for the events", { told > before }, 5)
        Thread.sleep(300)
        com.intellij.testFramework.PlatformTestUtil
            .dispatchAllEventsInIdeEventQueue()
        assertEquals("one notice for any number of events", before + 1, told)

        performed(palette)
        assertFalse("a colour of the palette ends the watch", watcher.isWatching)
        assertEquals(listenersBefore, Toolkit.getDefaultToolkit().awtEventListeners.size)
        // An action of the package that is not known to finish at once counts as a picker.
        val icon = ActionManager.getInstance().getAction("WelcomeScreen.ChangeProjectIcon")
        if (icon != null && icon.javaClass.name.startsWith(ProjectColourWatcher.PROJECT_ACTIONS)) {
            performed(icon)
            assertTrue(watcher.isWatching)
        }
        watcher.dispose()
        assertFalse(watcher.isWatching)
        assertEquals("and no more after the watcher ends", listenersBefore, Toolkit.getDefaultToolkit().awtEventListeners.size)
    }

    // The choice of a colour in the menu: the card of the panel and its rows look at the colour at once, with no change of the focus.
    fun testAColourChosenInTheMenuIsTakenByTheCardOfThePanelAtOnce() {
        val parent = Disposer.newDisposable(testRootDisposable, "panel")
        val panel =
            AiAgentDashboardPanel(model, own.id, parent, MutableStateFlow(listOf(own)), projectColour = { ProjectIconColour.of(project) })
        val context = contextOf(own)
        val items =
            Utils
                .expandActionGroup(
                    colourSubmenu(context)!!,
                    PresentationFactory(),
                    context,
                    ActionPlaces.POPUP,
                    ActionUiKind.NONE,
                ).filter {
                    it !is Separator
                }

        fun waitForCard(): java.awt.Color? {
            var card: java.awt.Color? = null
            repeat(100) {
                if (card == null) {
                    com.intellij.testFramework.PlatformTestUtil
                        .dispatchAllEventsInIdeEventQueue()
                    card = panel.columns.cardTint
                    if (card == null) Thread.sleep(50)
                }
            }
            return card
        }
        val first = waitForCard()
        assertNotNull(first)
        val choose =
            items.first {
                it !== items.last() &&
                    !TestActionEvent.createTestEvent(it, context).let { e ->
                        it.update(e)
                        e.presentation.text
                            .orEmpty()
                            .endsWith("(Current)")
                    } &&
                    it.templatePresentation.text != null
            }

        ActionUtil.performAction(choose, TestActionEvent.createTestEvent(choose, context))
        com.intellij.testFramework.PlatformTestUtil
            .dispatchAllEventsInIdeEventQueue()
        LafManager.getInstance()

        assertNotSame("the card has the new colour", first, panel.columns.cardTint)
        assertTrue(panel.columns.cardTint != first)
    }

    // With the option off a choice of a colour changes the icon of the row at once and gives no card.
    fun testAColourChosenWithTheOptionOffChangesTheIconOfTheRowAndGivesNoCard() {
        settings.currentProjectColour = false
        val parent = Disposer.newDisposable(testRootDisposable, "panel")
        val panel =
            AiAgentDashboardPanel(model, own.id, parent, MutableStateFlow(listOf(own)), projectColour = { ProjectIconColour.of(project) })
        val context = contextOf(own)
        val items =
            Utils
                .expandActionGroup(
                    colourSubmenu(context)!!,
                    PresentationFactory(),
                    context,
                    ActionPlaces.POPUP,
                    ActionUiKind.NONE,
                ).filter {
                    it !is Separator
                }
        val row =
            panel.columns.blocks
                .first { it.key == own.id }
                .header

        fun iconColour(): java.awt.Color? {
            var colour: java.awt.Color? = null
            repeat(100) {
                if (colour == null) {
                    com.intellij.testFramework.PlatformTestUtil
                        .dispatchAllEventsInIdeEventQueue()
                    colour = ProjectIconColour.fromIcon(row.icon)
                    if (colour == null) Thread.sleep(50)
                }
            }
            return colour
        }
        val before = iconColour()
        assertNotNull(before)
        val choose =
            items.first {
                it !== items.last() &&
                    !it.templatePresentation.text
                        .orEmpty()
                        .endsWith("(Current)") &&
                    it.templatePresentation.text != null
            }
        ActionUtil.performAction(choose, TestActionEvent.createTestEvent(choose, context))
        com.intellij.testFramework.PlatformTestUtil
            .dispatchAllEventsInIdeEventQueue()

        assertTrue("the icon of the row paints the new colour", ProjectIconColour.fromIcon(row.icon) != before)
        assertNull("no card with the option off", panel.columns.cardTint)
        assertNull(panel.columns.currentCard())
    }
}
