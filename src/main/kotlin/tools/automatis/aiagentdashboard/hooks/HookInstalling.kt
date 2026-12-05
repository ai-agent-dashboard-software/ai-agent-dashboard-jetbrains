package tools.automatis.aiagentdashboard.hooks

/**
 * An agent whose state the plugin learns from a hook, which the plugin adds to the agent only when the user agrees.
 *
 * @property id the id of the harness of the agent, see `Harness`
 * @property name the name that the user is shown
 */
internal data class HookAgent(
    val id: String,
    val name: String,
) {
    companion object {
        val KIMI_CODE = HookAgent("kimi-code", "Kimi Code")
        val ANTIGRAVITY = HookAgent("antigravity-cli", "Antigravity")
    }
}

internal enum class HookStatus {
    /** The agent is not installed (or not supported here): there is nothing to add, and nothing is ever written for it. */
    NOT_INSTALLED,

    /** The hook is not in the agent, and it can be added. */
    NOT_ADDED,

    /** The hook is in the agent. */
    ADDED,

    /** The agent cannot be read, or is not as the plugin can handle. */
    UNKNOWN,
}

/** Why the plugin did not change an agent. */
internal enum class HookRefusal {
    /** The agent is not installed. */
    NOT_INSTALLED,
    UNREADABLE,
    OTHER_HOOKS,
    NOT_TEXT,
    BAD_PATH,
    READ_ONLY,
    TOO_LARGE,
    CHANGED_MEANWHILE,
    IO_ERROR,

    /** A plugin of the user has the name of the plugin that is installed into Antigravity. */
    NAME_TAKEN,

    /** The command of the agent that installs or removes the hook failed or did not finish. */
    COMMAND_FAILED,
}

internal sealed interface HookOutcome {
    /** The agent was changed. */
    data object Done : HookOutcome

    /** The agent already was as asked. */
    data object Nothing : HookOutcome

    data object NotInstalled : HookOutcome

    data class Refused(
        val reason: HookRefusal,
    ) : HookOutcome
}

/** What the offer, the commands, the keeper and the settings page need from the way a hook is added to one agent, which a test replaces. */
internal interface HookInstalling {
    val agent: HookAgent

    fun status(): HookStatus

    fun add(): HookOutcome

    fun remove(): HookOutcome

    /**
     * Whether the hook files that are installed are older than the files of this plugin, see [HookFormat]: another IDE with an older version of the
     * plugin wrote them. False when nothing is installed, and for equal or newer files, which [add] leaves as they are.
     */
    fun isOutdated(): Boolean = false
}
