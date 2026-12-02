package tools.automatis.aiagentdashboard.agy

/** The hook script of the plugin for Antigravity CLI, a POSIX shell script that is a resource of the plugin. */
internal object AgyHookScript {
    /** The name of the environment variable with the path of the state file, which the IDE sets for its terminals. */
    const val STATE_VARIABLE = "AI_AGENT_DASHBOARD_AGY_STATE"

    /** The text of the script. */
    val text: String by lazy {
        checkNotNull(AgyHookScript::class.java.getResourceAsStream("/agy/state-hook.sh")) { "The hook script is missing from the plugin" }
            .use { it.readBytes().toString(Charsets.UTF_8) }
    }
}

/**
 * The files of the Antigravity plugin that carries the hook: what `agy plugin install` takes from a directory. Nothing else is installed:
 * no skill, no rule, no agent.
 */
internal object AgyHookPlugin {
    /** The name of the plugin in Antigravity, and the name of its directory in `config/plugins` of the home of Antigravity. */
    const val NAME = "ai-agent-dashboard"

    /** The text that every manifest of the plugin has, which tells the plugin from one of the user that has the same name. */
    const val MARKER = "Added by the AI Agent Dashboard plugin"

    /** The question tool of Antigravity, the only tool that the hooks are for. */
    const val QUESTION_TOOL = "ask_question"

    private const val MANIFEST =
        "{\n" +
            "  \"\$schema\": \"https://antigravity.google/schemas/v1/plugin.json\",\n" +
            "  \"name\": \"$NAME\",\n" +
            "  \"displayName\": \"AI Agent Dashboard\",\n" +
            "  \"version\": \"1.0.0\",\n" +
            "  \"description\": \"$MARKER of the IDE. It tells the IDE when Antigravity asks a question. " +
            "Remove it in the settings of the IDE.\"\n" +
            "}\n"

    // The matcher is a regular expression: anchored, so that no other tool matches. The hook runs with the plugin directory as its working
    // directory, so the path of the script is relative to it. `sh` runs the script, so that it needs no permission to execute.
    private fun command(event: String) = "/bin/sh ./scripts/state-hook.sh $event"

    private fun entry(event: String) =
        "[{\"matcher\":\"^$QUESTION_TOOL\$\",\"hooks\":[{\"type\":\"command\",\"command\":\"${command(event)}\",\"timeout\":5}]}]"

    private val HOOKS = "{\"$NAME\":{\"PreToolUse\":${entry("pre")},\"PostToolUse\":${entry("post")}}}\n"

    /** The files, by their path in the plugin directory, with their text. */
    val files: Map<String, String> by lazy {
        mapOf(
            "plugin.json" to MANIFEST,
            "hooks.json" to HOOKS,
            "scripts/state-hook.sh" to AgyHookScript.text,
        )
    }
}
