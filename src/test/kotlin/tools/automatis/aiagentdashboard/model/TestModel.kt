package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.registerOrReplaceServiceInstance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import tools.automatis.aiagentdashboard.window.ProjectWindows
import tools.automatis.aiagentdashboard.window.TestProjectWindows

/**
 * A model of its own for a test, because the model of the application is shared by every test. Its scope ends with
 * [disposable]. The windows service of the application is [windows] until [disposable] is disposed, so that no test
 * depends on a real window. The model lists the open projects when it is created and starts the terminal service of
 * each, so a test that creates one first installs a `TestTerminalService`. The expansion state is stored by an
 * application service, so it is reset when [disposable] is disposed; a test that needs a stored state loads it before
 * it creates the model. The model stops listening to the focus owner when [disposable] is disposed.
 */
fun newTestModel(
    disposable: Disposable,
    windows: TestProjectWindows = TestProjectWindows(),
): AiAgentDashboardModel {
    ApplicationManager.getApplication().registerOrReplaceServiceInstance(ProjectWindows::class.java, windows, disposable)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    Disposer.register(disposable) {
        scope.cancel()
        service<AiAgentDashboardExpansionState>().loadState(AiAgentDashboardExpansionState.State())
    }
    return AiAgentDashboardModel(scope).also { Disposer.register(disposable, it) }
}

/** The real project of the test under the base path and the name of another project, open and not disposed. */
class NamedProject(
    private val delegate: Project,
    private val path: String,
) : Project by delegate {
    override fun getBasePath(): String = path

    override fun getName(): String = path.substringAfterLast('/')

    override fun isOpen(): Boolean = true

    override fun isDisposed(): Boolean = false
}
