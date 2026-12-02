package tools.automatis.aiagentdashboard.kimi

/** The hook script of the plugin, a POSIX shell script that is a resource of the plugin. */
internal object KimiHookScript {
    /** The name of the environment variable with the path of the state file, which the IDE sets for its terminals. */
    const val STATE_VARIABLE = "AI_AGENT_DASHBOARD_KIMI_STATE"

    /** The text of the script. */
    val text: String by lazy {
        checkNotNull(KimiHookScript::class.java.getResourceAsStream("/kimi/state-hook.sh")) { "The hook script is missing from the plugin" }
            .use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
