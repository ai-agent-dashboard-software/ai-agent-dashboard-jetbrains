package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.terminal.TestTerminalService

/**
 * The order of the projects: what the model publishes, what it keeps for the next window and the next start, and what
 * happens to the projects that open, close, hide and show. The models of the tests list only the projects that the tests
 * open themselves: the real project of the test is closed in each model at once.
 */
class AiAgentDashboardProjectOrderTest : BasePlatformTestCase() {
    private val alpha = "/order/alpha"
    private val beta = "/order/beta"
    private val gamma = "/order/gamma"
    private val delta = "/order/delta"

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
    }

    private fun newModel(): AiAgentDashboardModel = newTestModel(testRootDisposable).also { it.projectClosed(project) }

    private fun open(
        model: AiAgentDashboardModel,
        vararg ids: String,
    ) = ids.forEach { model.projectOpened(NamedProject(project, it)) }

    private fun orderOf(model: AiAgentDashboardModel): List<String> = model.projects.value.map { it.id }

    private fun visibleOrderOf(model: AiAgentDashboardModel): List<String> =
        model.projects.value
            .filterNot { it.hidden }
            .map { it.id }

    private fun hide(
        model: AiAgentDashboardModel,
        id: String,
    ) {
        val hiddenProjects = service<AiAgentDashboardHiddenProjects>()
        Disposer.register(testRootDisposable) { hiddenProjects.setHidden(id, false) }
        model.setHidden(id, true)
    }

    fun testWithoutAChosenOrderTheProjectsAreInTheOrderOfTheirNames() {
        val model = newModel()

        open(model, gamma, alpha, beta)

        assertEquals(listOf(alpha, beta, gamma), orderOf(model))
    }

    fun testAProjectIsMovedBeforeAnotherAndToTheEnd() {
        val model = newModel()
        open(model, alpha, beta, gamma)

        model.moveProject(gamma, alpha)
        assertEquals(listOf(gamma, alpha, beta), orderOf(model))

        model.moveProject(gamma, null)
        assertEquals(listOf(alpha, beta, gamma), orderOf(model))

        model.moveProject(alpha, gamma)
        assertEquals(listOf(beta, alpha, gamma), orderOf(model))
    }

    fun testTheOrderIsPublishedToEveryObserverOfTheModel() {
        val model = newModel()
        open(model, alpha, beta, gamma)
        val flow = model.projects

        model.moveProject(beta, null)

        assertEquals(listOf(alpha, gamma, beta), flow.value.map { it.id })
    }

    fun testTheOrderIsStoredAndAWindowOrAStartLaterShowsIt() {
        val model = newModel()
        open(model, alpha, beta, gamma)
        model.moveProject(gamma, alpha)

        val expansionState = service<AiAgentDashboardExpansionState>()
        assertEquals(listOf(gamma, alpha, beta), expansionState.projectOrder)

        val laterModel = newModel()
        open(laterModel, beta, alpha, gamma)

        assertEquals(listOf(gamma, alpha, beta), orderOf(laterModel))
    }

    fun testAProjectThatWasNotInTheOrderIsLastAndKeepsItsPlaceAfterTheNextMove() {
        val model = newModel()
        open(model, alpha, beta)
        model.moveProject(beta, alpha)

        open(model, gamma)
        assertEquals(listOf(beta, alpha, gamma), orderOf(model))

        // Delta has no place either, so it follows the order of the names among the projects that have none.
        open(model, delta)
        assertEquals(listOf(beta, alpha, delta, gamma), orderOf(model))

        model.moveProject(delta, beta)
        assertEquals(listOf(delta, beta, alpha, gamma), orderOf(model))
    }

    fun testAClosedProjectKeepsItsPlaceWhileTheOthersAreMovedAndReturnsToIt() {
        val model = newModel()
        open(model, alpha, beta, gamma)
        model.moveProject(gamma, alpha)
        model.projectClosed(NamedProject(project, beta))
        assertEquals(listOf(gamma, alpha), orderOf(model))

        model.moveProject(alpha, gamma)
        assertEquals(listOf(alpha, gamma), orderOf(model))
        open(model, beta)

        assertEquals(listOf(alpha, gamma, beta), orderOf(model))
    }

    fun testAClosedProjectReturnsBetweenTheProjectsThatItWasBetween() {
        val model = newModel()
        open(model, alpha, beta, gamma, delta)
        model.moveProject(delta, alpha)
        model.moveProject(gamma, alpha)
        assertEquals(listOf(delta, gamma, alpha, beta), orderOf(model))
        model.projectClosed(NamedProject(project, gamma))

        model.moveProject(beta, delta)
        open(model, gamma)

        assertEquals(listOf(beta, delta, gamma, alpha), orderOf(model))
    }

    fun testAHiddenProjectKeepsItsPlaceWhileTheOthersAreMovedAndWhenItIsShownAgain() {
        val model = newModel()
        open(model, alpha, beta, gamma)
        hide(model, beta)

        model.moveProject(gamma, alpha)
        assertEquals(listOf(gamma, alpha), visibleOrderOf(model))

        model.setHidden(beta, false)
        assertEquals(listOf(gamma, alpha, beta), orderOf(model))
    }

    fun testAHiddenProjectInTheMiddleStaysBetweenItsNeighboursAfterItIsShown() {
        val model = newModel()
        open(model, alpha, beta, gamma, delta)
        model.moveProject(gamma, alpha)
        assertEquals(listOf(gamma, alpha, beta, delta), orderOf(model))
        hide(model, beta)

        model.moveProject(gamma, null)
        model.setHidden(beta, false)

        assertEquals(listOf(alpha, beta, delta, gamma), orderOf(model))
    }

    fun testAHiddenProjectIsNotMovedAndNothingIsMovedBeforeAHiddenProject() {
        val model = newModel()
        open(model, alpha, beta, gamma)
        hide(model, beta)
        val expansionState = service<AiAgentDashboardExpansionState>()
        val count = expansionState.stateModificationCount

        model.moveProject(beta, alpha)
        model.moveProject(gamma, beta)

        assertEquals(listOf(alpha, beta, gamma), orderOf(model))
        assertEquals(count, expansionState.stateModificationCount)
    }

    fun testAMoveThatLeavesTheOrderAsItIsChangesNothing() {
        val model = newModel()
        open(model, alpha, beta, gamma)
        val expansionState = service<AiAgentDashboardExpansionState>()
        val count = expansionState.stateModificationCount

        model.moveProject(alpha, alpha)
        model.moveProject(alpha, beta)
        model.moveProject(gamma, null)

        assertEquals(listOf(alpha, beta, gamma), orderOf(model))
        assertEquals(count, expansionState.stateModificationCount)
        assertEquals(emptyList<String>(), expansionState.projectOrder)
    }

    fun testAMoveBeforeTheProjectThatFollowsItAmongTheVisibleProjectsChangesNothingAlthoughAHiddenProjectStandsBetween() {
        val model = newModel()
        open(model, alpha, beta, gamma)
        hide(model, beta)
        val expansionState = service<AiAgentDashboardExpansionState>()
        val count = expansionState.stateModificationCount

        // The visible projects are alpha and gamma: gamma follows alpha, and alpha is first.
        model.moveProject(alpha, gamma)
        assertEquals(count, expansionState.stateModificationCount)
        assertEquals(listOf(alpha, beta, gamma), orderOf(model))

        model.moveProject(gamma, alpha)
        assertEquals(listOf(gamma, alpha, beta), orderOf(model))
        assertEquals(listOf(gamma, alpha, beta), expansionState.projectOrder)
    }

    fun testALastProjectGoesLastWithoutAChangeAndAProjectThatIsNotLastGoesLastAsAChange() {
        val model = newModel()
        open(model, alpha, beta, gamma)
        val expansionState = service<AiAgentDashboardExpansionState>()
        val count = expansionState.stateModificationCount

        model.moveProject(gamma, null)
        assertEquals(count, expansionState.stateModificationCount)

        model.moveProject(beta, null)
        assertEquals(listOf(alpha, gamma, beta), orderOf(model))
        assertEquals(listOf(alpha, gamma, beta), expansionState.projectOrder)
    }

    fun testAMoveOfAProjectThatIsNotListedOrBeforeOneThatIsNotListedChangesNothing() {
        val model = newModel()
        open(model, alpha, beta)
        val expansionState = service<AiAgentDashboardExpansionState>()
        val count = expansionState.stateModificationCount

        model.moveProject("/order/unknown", alpha)
        model.moveProject(beta, "/order/unknown")

        assertEquals(listOf(alpha, beta), orderOf(model))
        assertEquals(count, expansionState.stateModificationCount)
    }
}
