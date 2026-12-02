package tools.automatis.aiagentdashboard.hooks

import com.intellij.ide.util.PropertiesComponent

/**
 * What the user decided about the hooks of the agents, one decision for all of them: the plugin asks once, and the answer covers the agents
 * that are installed later too. It is kept for the IDE.
 */
internal interface HookConsent {
    /** The user agreed to the offer: an agent that is installed later gets its hook without a new question. */
    var agreed: Boolean

    /** The user chose Don't ask again: no offer is made. */
    var declined: Boolean

    /** The user removed the hook of the agent with this id on the settings page: it stays removed, whatever else was agreed. */
    fun isRemovedByUser(agentId: String): Boolean

    fun setRemovedByUser(
        agentId: String,
        removed: Boolean,
    )
}

internal class IdeHookConsent : HookConsent {
    private val properties get() = PropertiesComponent.getInstance()

    override var agreed: Boolean
        get() = properties.getBoolean(AGREED_KEY, false)
        set(value) = properties.setValue(AGREED_KEY, value, false)

    // The question of the first versions was about Kimi Code only; Don't ask again there is Don't ask again here.
    override var declined: Boolean
        get() = properties.getBoolean(DECLINED_KEY, false) || properties.getBoolean(KIMI_DECLINED_KEY, false)
        set(value) = properties.setValue(DECLINED_KEY, value, false)

    override fun isRemovedByUser(agentId: String): Boolean = agentId in removed()

    override fun setRemovedByUser(
        agentId: String,
        removed: Boolean,
    ) {
        val now = removed()
        val next = if (removed) now + agentId else now - agentId
        if (next != now) properties.setValue(REMOVED_KEY, next.sorted().joinToString(","), "")
    }

    private fun removed(): Set<String> =
        properties
            .getValue(REMOVED_KEY)
            .orEmpty()
            .split(',')
            .filter { it.isNotBlank() }
            .toSet()

    private companion object {
        const val AGREED_KEY = "aiAgentDashboard.agentHooks.agreed"
        const val DECLINED_KEY = "aiAgentDashboard.agentHooks.declined"
        const val REMOVED_KEY = "aiAgentDashboard.agentHooks.removedByUser"
        const val KIMI_DECLINED_KEY = "aiAgentDashboard.kimiHook.declined"
    }
}
