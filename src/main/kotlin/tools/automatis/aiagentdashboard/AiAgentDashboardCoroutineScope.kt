package tools.automatis.aiagentdashboard

import com.intellij.openapi.components.Service
import kotlinx.coroutines.CoroutineScope

/**
 * The parent of the coroutine scopes of the plugin's user interface. The platform creates the scope for the
 * service and cancels it when the plugin is unloaded, so no coroutine of the plugin outlives it.
 */
@Service(Service.Level.APP)
class AiAgentDashboardCoroutineScope(
    val scope: CoroutineScope,
)
