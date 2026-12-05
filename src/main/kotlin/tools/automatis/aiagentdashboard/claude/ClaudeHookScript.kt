package tools.automatis.aiagentdashboard.claude

/** The files of the Claude Code plugin of the plugin: a manifest, the registration of one hook, and the hook script, a POSIX shell script. They are resources. */
internal object ClaudeHookScript {
    /** The name of the environment variable with the path of the state file, which the IDE sets for its terminals. */
    const val STATE_VARIABLE = "AI_AGENT_DASHBOARD_CLAUDE_STATE"

    /** The environment variable of Claude Code that lists the plugin directories to load for the session, separated like a path. */
    const val PLUGIN_DIRS_VARIABLE = "CLAUDE_CODE_PLUGIN_DIRS"

    /** The text of the script. */
    val text: String by lazy { resource("state-hook.sh") }

    /** The text of `.claude-plugin/plugin.json`. */
    val pluginManifest: String by lazy { resource("plugin.json") }

    /** The text of `hooks/hooks.json`, which registers `StopFailure` only. */
    val hooks: String by lazy { resource("hooks.json") }

    private fun resource(name: String): String =
        checkNotNull(ClaudeHookScript::class.java.getResourceAsStream("/claude/$name")) { "$name is missing from the plugin" }
            .use { it.readBytes().toString(Charsets.UTF_8) }
}
