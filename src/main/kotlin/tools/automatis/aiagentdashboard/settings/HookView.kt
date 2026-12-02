package tools.automatis.aiagentdashboard.settings

import tools.automatis.aiagentdashboard.hooks.HookStatus

/** What the row of an agent in the hooks section of the settings page shows for a [status]: the keys of the bundle for the status and for the button, or no button. */
internal data class HookView(
    val statusKey: String,
    val buttonKey: String?,
)

internal fun hookView(status: HookStatus): HookView =
    when (status) {
        HookStatus.ADDED -> HookView("settings.hooks.status.ADDED", "settings.hooks.remove")
        HookStatus.NOT_ADDED -> HookView("settings.hooks.status.NOT_ADDED", "settings.hooks.add")
        HookStatus.NOT_INSTALLED -> HookView("settings.hooks.status.NOT_INSTALLED", null)
        HookStatus.UNKNOWN -> HookView("settings.hooks.status.UNKNOWN", null)
    }
