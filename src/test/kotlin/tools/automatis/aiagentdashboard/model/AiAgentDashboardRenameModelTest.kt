package tools.automatis.aiagentdashboard.model

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.terminal.TestTerminalService

/** What the model gives the panel for a rename: nothing for a terminal that is not there, and no change of the model by itself. */
class AiAgentDashboardRenameModelTest : BasePlatformTestCase() {
    fun testAProjectThatIsNotListedOrATerminalThatIsNotThereHasNoNameToEditAndTheRenameDoesNothing() {
        TestTerminalService.install(project, testRootDisposable)
        val model = newTestModel(testRootDisposable)
        val before = model.projects.value

        assertNull(model.nameToEdit(TerminalTarget("/not/listed", "t1")))
        model.renameTerminal(TerminalTarget("/not/listed", "t1"), "Deploy")

        model.projectOpened(project)
        val target = TerminalTarget(AiAgentDashboardModel.idOf(project), "missing")
        assertNull(model.nameToEdit(target))
        model.renameTerminal(target, "Deploy")

        assertEquals(
            "the model changes only when a terminal reports a title",
            before.map {
                it.terminals
            },
            model.projects.value.map { it.terminals },
        )
    }
}
