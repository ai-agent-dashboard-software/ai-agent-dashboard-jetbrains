package tools.automatis.aiagentdashboard.kimi

import tools.automatis.aiagentdashboard.hooks.HookFormat

/** The hook script of the plugin, a POSIX shell script that is a resource of the plugin. */
internal object KimiHookScript {
    /** The name of the environment variable with the path of the state file, which the IDE sets for its terminals. */
    const val STATE_VARIABLE = "AI_AGENT_DASHBOARD_KIMI_STATE"

    /**
     * The number of the format of the hook files (the script and the entries of the events that it reports), see [HookFormat]. It rises by one
     * whenever the script or the list of events changes; the test of the files fails until it does.
     */
    const val FORMAT = 2

    /** The text of the script. */
    val text: String by lazy {
        HookFormat.stamp(
            checkNotNull(
                KimiHookScript::class.java.getResourceAsStream("/kimi/state-hook.sh"),
            ) { "The hook script is missing from the plugin" }
                .use { it.readBytes().toString(Charsets.UTF_8) },
            FORMAT,
        )
    }
}
