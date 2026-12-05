package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.CoroutineScope
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel

/**
 * The holder of the notifications of the plugin, one for the IDE: it connects the model to the real outputs, the notification of
 * the IDE, the notification of the system and the badge of the Dock icon, and ends them all with the plugin. The platform disposes
 * it when the plugin is unloaded, and then no notification, no listener and no badge of the plugin is left.
 *
 * @param scope the platform's scope of this service, cancelled when the plugin is unloaded
 */
@Service(Service.Level.APP)
class WaitingTerminalNotifications(
    scope: CoroutineScope,
) : Disposable {
    init {
        StickyBalloonDefaults.migrate()
        val model = service<AiAgentDashboardModel>()
        // The notifier follows the terminal that the focus rests on, not every terminal that the focus passes through, see [SeenFocus].
        val notifier =
            WaitingTerminalNotifier(
                projects = model.projects,
                focused = model.seenTerminal,
                alerts = IdeWaitAlerts(),
                badge = TaskbarDockBadge(),
                activity = ApplicationIdeActivity(),
                switchTo = model::focusTerminal,
                flasher = model.callFlashers,
                frameFlasher = model.frameFlashes,
            )
        // The notifier is a child of this service, so that the disposal of the service also removes the listener that the notifier
        // connected to the message bus: the connection is disposed with its parent, and the notifier is that parent.
        Disposer.register(this, notifier)
        notifier.start(scope)
    }

    override fun dispose() = Unit
}
