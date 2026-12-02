package tools.automatis.aiagentdashboard.hooks

import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.openapi.components.service

/**
 * Takes the hooks out of the agents when the plugin is disabled or uninstalled in a running IDE, so that nothing of the plugin is left in
 * Kimi Code or Antigravity, and puts them back when the plugin is loaded again at once, which is an update; see [HookKeeper]. An update that is
 * installed at the next restart of the IDE does not touch them. A plugin that is removed at the next restart of the IDE cannot take them out, and
 * leaves what it added, which does nothing without the IDE; the README says how to remove it by hand.
 * The agents are shared by all IDEs of the user, so this takes the hooks out for them too; an IDE where an agent runs puts its hook back, see [HookOffer].
 */
class HookPluginListener : DynamicPluginListener {
    override fun beforePluginUnload(
        pluginDescriptor: IdeaPluginDescriptor,
        isUpdate: Boolean,
    ) {
        if (pluginDescriptor.pluginId.idString != PLUGIN_ID) return
        service<AgentHooks>().keeper.onUnload(isUpdate)
    }

    private companion object {
        const val PLUGIN_ID = "ai-agent-dashboard"
    }
}
