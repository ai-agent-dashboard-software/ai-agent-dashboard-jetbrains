package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.CoroutineScope
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * The holder of the notifications of the restore of agents, one for the IDE: it connects the model to the notification group of the restore,
 * and ends them with the plugin. The platform disposes it when the plugin is unloaded, and then no notification and no job of the plugin is
 * left.
 *
 * @param scope the platform's scope of this service, cancelled when the plugin is unloaded
 */
@Service(Service.Level.APP)
class RestoreAgentsNotifications(
    scope: CoroutineScope,
) : Disposable {
    init {
        val model = service<AiAgentDashboardModel>()
        StickyBalloonDefaults.migrate()
        val alerts = IdeRestoreAlerts()
        val notifier =
            RestoreOfferNotifier(
                restorable = model.restorable,
                reports = model.restoreReports,
                projects = model.projects,
                alerts = alerts,
                restore = model::restoreAgents,
            )
        // The alerts are a child of this service, so that their timer for the result ends with it.
        Disposer.register(this, alerts)
        Disposer.register(this, notifier)
        notifier.start(scope)
    }

    override fun dispose() = Unit
}
