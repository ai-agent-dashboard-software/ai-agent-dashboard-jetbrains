package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.AiAgentDashboardPanel
import tools.automatis.aiagentdashboard.RenameSite
import tools.automatis.aiagentdashboard.RowRenaming
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextField

class RenameTerminalActionTest : BasePlatformTestCase() {
    // The registered action has its text from the plugin descriptor, a new instance has none.
    private val action get() = ActionManager.getInstance().getAction("AiAgentDashboard.RenameTerminal")

    private val running = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    private val restored = TerminalEntry("t2", "restored", TerminalState.NOT_STARTED)
    private val alpha = ProjectEntry("/work/alpha", "alpha", "/work/alpha", terminals = listOf(running, restored))
    private val attached = mutableListOf<TerminalTarget>()

    private val renaming by lazy {
        RowRenaming(
            MutableStateFlow(listOf(alpha)),
            {
                object : RenameSite {
                    override fun attach(
                        target: TerminalTarget,
                        field: JTextField,
                    ): Boolean = attached.add(target)

                    override fun detach(field: JTextField) = Unit
                }
            },
            { it.terminalId },
            { _, _ -> },
            Disposer.newDisposable(testRootDisposable, "rename"),
        ).also {
            it.focusOwner = { null }
            it.requestFocus = {}
        }
    }

    private fun updated(context: DataContext): Presentation {
        val event = TestActionEvent.createTestEvent(action, context)
        ActionUtil.updateAction(action, event)
        return event.presentation
    }

    private fun contextOf(
        target: TerminalTarget?,
        renamingToo: Boolean = true,
    ) = SimpleDataContext
        .builder()
        .add(AiAgentDashboardPanel.TARGET_TERMINAL, target)
        .add(AiAgentDashboardPanel.RENAMING, renaming.takeIf { renamingToo })
        .build()

    fun testActionIsRegisteredWithTheTextOfTheIdeRenameItemsAndHasNoShortcut() {
        assertInstanceOf(action, RenameTerminalAction::class.java)
        assertEquals("Rename", action.templatePresentation.text)
        assertTrue("no shortcut: no row is ever selected by the keyboard", action.shortcutSet.shortcuts.isEmpty())
        assertEquals(
            "the keymaps give the action none either",
            emptyList<String>(),
            com.intellij.openapi.keymap.KeymapManager
                .getInstance()
                .activeKeymap
                .getShortcuts("AiAgentDashboard.RenameTerminal")
                .map { it.toString() },
        )
    }

    fun testActionUpdatesInTheBackgroundAndWorksWhileIndexing() {
        assertEquals(ActionUpdateThread.BGT, action.actionUpdateThread)
        assertInstanceOf(action, DumbAware::class.java)
    }

    fun testActionIsEnabledAndVisibleForARunningTerminalOfThePanel() {
        val presentation = updated(contextOf(TerminalTarget(alpha.id, "t1")))

        assertTrue(presentation.isVisible)
        assertTrue(presentation.isEnabled)
    }

    fun testActionIsVisibleAndDisabledForARestoredTerminalThatIsNotStarted() {
        val presentation = updated(contextOf(TerminalTarget(alpha.id, "t2")))

        assertTrue(presentation.isVisible)
        assertFalse(presentation.isEnabled)
    }

    fun testActionIsNotAvailableWithoutATerminalTargetForAProjectOrOutsideThePanel() {
        assertFalse(updated(contextOf(null)).isVisible)
        assertFalse(
            updated(
                SimpleDataContext
                    .builder()
                    .add(
                        AiAgentDashboardPanel.TARGET_PROJECT,
                        alpha,
                    ).add(AiAgentDashboardPanel.RENAMING, renaming)
                    .build(),
            ).isVisible,
        )
        val outside = updated(contextOf(TerminalTarget(alpha.id, "t1"), renamingToo = false))
        assertFalse(outside.isVisible)
        assertFalse(outside.isEnabled)
    }

    fun testPerformingTheActionStartsTheRenameOfTheTargetInThePanelAndNothingWithoutIt() {
        val target = TerminalTarget(alpha.id, "t1")

        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, contextOf(target, renamingToo = false)))
        assertEquals(emptyList<TerminalTarget>(), attached)

        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, contextOf(target)))

        assertEquals(listOf(target), attached)
        assertEquals(target, renaming.target.value)
    }
}
