package tools.automatis.aiagentdashboard.hooks

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import kotlinx.coroutines.CoroutineScope
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.agy.AgyHookInstaller
import tools.automatis.aiagentdashboard.kimi.KimiHookInstaller
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.notification.PluginAction
import tools.automatis.aiagentdashboard.notification.forPlugin

/** The id of the notification group of the hooks in `plugin.xml`. */
internal const val HOOK_NOTIFICATION_GROUP_ID = "AiAgentDashboard.AgentHooks"

/** The names as a phrase: `A`, `A and B`, `A, B and C`. */
internal fun joinNames(names: List<String>): String =
    when (names.size) {
        0 -> ""
        1 -> names[0]
        else -> names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

/** The balloons of the IDE for the hooks. The actions of a balloon run on a background thread, because they read and write files. */
internal class IdeHookAlerts : HookAlerts {
    override fun showOffer(
        agents: List<HookAgent>,
        onAdd: () -> Unit,
        onNever: () -> Unit,
    ) {
        val many = agents.size > 1
        val text =
            AiAgentDashboardBundle
                .message(
                    if (many) "notification.hooks.offer.many" else "notification.hooks.offer.one",
                    joinNames(
                        agents.map {
                            it.name
                        },
                    ),
                )
        val add = AiAgentDashboardBundle.message(if (many) "notification.hooks.offer.addMany" else "notification.hooks.offer.add")
        group()
            .createNotification(TITLE, text, NotificationType.INFORMATION)
            .forPlugin(
                pluginActions =
                    listOf(
                        PluginAction(add, expiring = true) { ApplicationManager.getApplication().executeOnPooledThread(onAdd) },
                        PluginAction(AiAgentDashboardBundle.message("notification.hooks.offer.never"), expiring = true, onClick = onNever),
                    ),
            ).notify(null)
    }

    override fun showAdded(agents: List<HookAgent>) {
        val notes = agents.mapNotNull(::noteOf).joinToString("")
        info(AiAgentDashboardBundle.message("notification.hooks.added", joinNames(agents.map { it.name }), notes))
    }

    override fun showRemoved(agent: HookAgent) = info(AiAgentDashboardBundle.message("notification.hooks.removed", agent.name))

    override fun showRefused(
        agent: HookAgent,
        reason: HookRefusal,
    ) {
        val why = AiAgentDashboardBundle.message("notification.hooks.refused.${reason.name}")
        group()
            .createNotification(
                TITLE,
                AiAgentDashboardBundle.message("notification.hooks.refused", agent.name, why),
                NotificationType.WARNING,
            ).forPlugin()
            .notify(null)
    }

    private fun info(content: String) {
        group()
            .createNotification(TITLE, content, NotificationType.INFORMATION)
            .forPlugin()
            .notify(null)
    }

    private fun group() = NotificationGroupManager.getInstance().getNotificationGroup(HOOK_NOTIFICATION_GROUP_ID)

    private companion object {
        const val TITLE = "AI Agent Dashboard"

        // A sentence that follows "It applies to new sessions." for an agent that needs more.
        fun noteOf(agent: HookAgent): String? =
            if (agent == HookAgent.KIMI_CODE) AiAgentDashboardBundle.message("notification.hooks.added.note.kimi-code") else null
    }
}

/**
 * The hooks of this IDE: one installer for each agent that has one, the commands that tell the user the result, and the keeper of the hooks
 * through an update. The platform disposes it with the plugin.
 */
@Service(Service.Level.APP)
internal class AgentHooks {
    val installers: List<HookInstalling> = listOf(KimiHookInstaller(), AgyHookInstaller())
    val consent: HookConsent = IdeHookConsent()
    val commands = HookCommands(IdeHookAlerts(), consent)
    val keeper = HookKeeper(installers, IdeHookMemory())
}

/** Starts the offer of the hooks, which follows the model from the first project on. */
@Service(Service.Level.APP)
internal class HookOfferService(
    scope: CoroutineScope,
) {
    init {
        val hooks = service<AgentHooks>()
        HookOffer(
            projects = service<AiAgentDashboardModel>().projects,
            installers = hooks.installers,
            alerts = IdeHookAlerts(),
            consent = hooks.consent,
            commands = hooks.commands,
        ).start(scope, before = hooks.keeper::onLoad)
    }
}
