package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.ProjectManagerListener
import com.intellij.openapi.project.VetoableProjectManagerListener
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.registerOrReplaceServiceInstance
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.awt.KeyboardFocusManager

/**
 * A model whose construction fails has no instance, so the platform never disposes it. The JDK keeps what the model registered
 * with it, and the class loader of the plugin with that, for the life of the IDE.
 */
class AiAgentDashboardModelCreationTest : BasePlatformTestCase() {
    fun testAModelThatFailsToBeCreatedLeavesNoListenerOnTheFocusManager() {
        TestTerminalService.install(project, testRootDisposable)
        val manager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
        val before = manager.getPropertyChangeListeners("focusOwner").toSet()
        val failing = Disposer.newDisposable(testRootDisposable, "failing project manager")
        val application = ApplicationManager.getApplication()
        application.registerOrReplaceServiceInstance(ProjectManager::class.java, FailingProjectManager(project), failing)

        try {
            assertThrows(IllegalStateException::class.java) { newTestModel(testRootDisposable) }
        } finally {
            Disposer.dispose(failing)
        }

        assertEquals(before, manager.getPropertyChangeListeners("focusOwner").toSet())
    }
}

/**
 * A project manager that lists one open project, which fails when the model asks whether it is the default project. The listener
 * methods are deprecated in the platform, and an implementation has to override them.
 */
@Suppress("OVERRIDE_DEPRECATION")
private class FailingProjectManager(
    private val delegate: Project,
) : ProjectManager() {
    private val broken =
        object : Project by delegate {
            override fun isDefault(): Boolean = throw IllegalStateException("broken project")
        }

    override fun getOpenProjects(): Array<Project> = arrayOf(broken)

    override fun addProjectManagerListener(listener: ProjectManagerListener) = Unit

    override fun addProjectManagerListener(listener: VetoableProjectManagerListener) = Unit

    override fun removeProjectManagerListener(listener: ProjectManagerListener) = Unit

    override fun removeProjectManagerListener(listener: VetoableProjectManagerListener) = Unit

    override fun addProjectManagerListener(
        project: Project,
        listener: ProjectManagerListener,
    ) = Unit

    override fun removeProjectManagerListener(
        project: Project,
        listener: ProjectManagerListener,
    ) = Unit

    override fun getDefaultProject(): Project = throw UnsupportedOperationException()

    override fun loadAndOpenProject(filePath: String): Project = throw UnsupportedOperationException()

    override fun closeAndDispose(project: Project): Boolean = throw UnsupportedOperationException()

    override fun closeProject(project: Project): Boolean = throw UnsupportedOperationException()

    override fun reloadProject(project: Project) = throw UnsupportedOperationException()

    override fun createProject(
        name: String?,
        path: String,
    ): Project = throw UnsupportedOperationException()
}
