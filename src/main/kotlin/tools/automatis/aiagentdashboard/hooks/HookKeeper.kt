package tools.automatis.aiagentdashboard.hooks

import com.intellij.ide.util.PropertiesComponent

/** The hooks that an unload took out, and when. */
internal data class HookRemoval(
    val time: Long,
    val agentIds: Set<String>,
) {
    /** The removal as one text, `<time>:<id>,<id>`, which [decode] reads. */
    fun encode(): String = "$time:${agentIds.sorted().joinToString(",")}"

    companion object {
        /** The removal that [text] says, or null for no text and for a text that is not in the form of [encode]. */
        fun decode(text: String?): HookRemoval? {
            val parts = text?.split(':', limit = 2)?.takeIf { it.size == 2 } ?: return null
            return HookRemoval(parts[0].toLongOrNull() ?: return null, parts[1].split(',').filter { it.isNotBlank() }.toSet())
        }
    }
}

/** Where the keeper remembers that the plugin took the hooks out when it was unloaded. It must outlive the plugin: the platform keeps it. */
internal interface HookMemory {
    fun removal(): HookRemoval?

    fun remember(removal: HookRemoval?)
}

internal class IdeHookMemory : HookMemory {
    private val properties get() = PropertiesComponent.getInstance()

    override fun removal(): HookRemoval? = HookRemoval.decode(properties.getValue(KEY))

    override fun remember(removal: HookRemoval?) = properties.setValue(KEY, removal?.encode())

    private companion object {
        const val KEY = "aiAgentDashboard.agentHooks.removedOnUnloadAt"
    }
}

/**
 * Keeps the hooks of the agents through an update of the plugin in a running IDE, and still takes them out when the plugin is disabled or
 * uninstalled there. It treats all agents alike.
 *
 * The platform tells a plugin that it is unloaded for an update only when the old and the new version are exchanged in one step. The
 * Plugins page (the Marketplace and a custom repository alike) unloads the old version, and loads the new one a moment later, so the plugin
 * is told `isUpdate = false`, the same as for a disable or an uninstall, and nothing at the time of the unload says which of them it is.
 * So an unload that is not marked as an update takes the hooks out, as it always did, and writes down which and when. The plugin that is
 * loaded within [WINDOW_MS] of that puts them back: it is the new version of an update, and it is the same plugin that the user turned on
 * again at once. A plugin that is not loaded again, or not soon, leaves nothing behind in any agent.
 *
 * Both calls block on files and processes: call them off the event dispatch thread when the caller has the choice.
 */
internal class HookKeeper(
    private val installers: List<HookInstalling>,
    private val memory: HookMemory,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** The plugin is unloaded: [isUpdate] is the platform saying that the new version comes in the same step. */
    fun onUnload(isUpdate: Boolean) {
        if (isUpdate) return
        val removed = mutableSetOf<String>()
        for (installer in installers) {
            val had = installer.status() == HookStatus.ADDED
            val outcome = runCatching { installer.remove() }.getOrNull()
            if (had && outcome == HookOutcome.Done) removed += installer.agent.id
        }
        memory.remember(if (removed.isEmpty()) null else HookRemoval(clock(), removed))
    }

    /** The plugin is loaded: puts the hooks back that an unload took out a moment ago. */
    fun onLoad() {
        val removal = memory.removal() ?: return
        memory.remember(null)
        val age = clock() - removal.time
        if (age < 0 || age > WINDOW_MS) return
        installers
            .filter { it.agent.id in removal.agentIds && it.status() == HookStatus.NOT_ADDED }
            .forEach { runCatching { it.add() } }
    }

    internal companion object {
        /** An update takes seconds. The time is long enough for a slow one, and short enough that a plugin turned on later is not touched. */
        const val WINDOW_MS = 10 * 60 * 1000L
    }
}
