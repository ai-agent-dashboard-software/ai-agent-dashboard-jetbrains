package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.registerOrReplaceServiceInstance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * The terminal service of the shared light test project, replaced for the length of a test.
 *
 * The registered service lives as long as the project, which the tests of several classes share, and it starts once
 * and stays subscribed to the project for good. A test that lists the project in the model makes the model start
 * the registered service, and that service would then publish the terminals of every later test. A replacement
 * that the test owns ends with the test.
 */
object TestTerminalService {
    /**
     * Registers a new service for [project] until [disposable] is disposed, and returns it. The model starts it on
     * the event dispatch thread, so the events that the test left queued run, and the service ends, before the
     * original service is registered again.
     *
     * The registered service can have started already, while the project opened, before the first test replaced it, and it would publish into the
     * model after the test disposed its own service. The replacement disposes a service that was created and is not disposed yet.
     */
    fun install(
        project: Project,
        disposable: Disposable,
    ): AiAgentDashboardTerminalService {
        project.getServiceIfCreated(AiAgentDashboardTerminalService::class.java)?.let { registered ->
            if (!Disposer.isDisposed(registered)) Disposer.dispose(registered)
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val service = AiAgentDashboardTerminalService(project, scope)
        project.registerOrReplaceServiceInstance(AiAgentDashboardTerminalService::class.java, service, disposable)
        Disposer.register(disposable) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Disposer.dispose(service)
            scope.cancel()
        }
        return service
    }
}
