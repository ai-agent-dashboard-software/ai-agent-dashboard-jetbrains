package tools.automatis.aiagentdashboard.agy

import tools.automatis.aiagentdashboard.agent.AgyTitles
import java.nio.file.Path

/** The text of the scripts that the plugin gives to Antigravity CLI and to the shell of an IDE terminal. */
internal object AgyScripts {
    /**
     * The title script. Antigravity CLI runs it as the title command of its settings, at most every 300 ms, and gives it a JSON object
     * of the state on the standard input; the one line that it prints is the title of the terminal. It needs only `sh`, `tr`, `grep`,
     * `head` and `sed`, which every system has, and nothing else must be installed. It reads two values and nothing more
     * (`agent_state` and `tool_confirmation_pending`), and it writes no file and logs nothing, because the input also has the working
     * directory and, after the sign-in, more personal values.
     */
    val TITLE: String =
        """
        |#!/bin/sh
        |# Written by the AI Agent Dashboard plugin: it turns the state of Antigravity CLI into the title of the terminal.
        |# It reads the agent state and the confirmation flag from the JSON on the standard input, prints one line, and keeps nothing.
        |LC_ALL=C
        |export LC_ALL
        |input=${'$'}(cat 2>/dev/null | tr -d '\000' | tr '\n' ' ')
        |state=${'$'}(printf '%s' "${'$'}input" | grep -o '"agent_state"[[:space:]]*:[[:space:]]*"[a-z_]*"' | head -n 1 | sed 's/.*"\([a-z_]*\)"${'$'}/\1/')
        |case "${'$'}state" in
        |  working)
        |    title='${AgyTitles.WORKING}'
        |    ;;
        |  tool_use)
        |    if printf '%s' "${'$'}input" | grep -q '"tool_confirmation_pending"[[:space:]]*:[[:space:]]*true'; then
        |      title='${AgyTitles.ASKS}'
        |    else
        |      title='${AgyTitles.WORKING}'
        |    fi
        |    ;;
        |  ''|authenticating|initializing)
        |    title='${AgyTitles.STARTING}'
        |    ;;
        |  *)
        |    title='${AgyTitles.IDLE}'
        |    ;;
        |esac
        |printf '%s\n' "${'$'}title"
        |
        """.trimMargin()

    /**
     * The script that zsh and bash source at the start of an IDE terminal, after the files of the user. It defines the function `agy`,
     * which starts the program with the settings file of the plugin ([settings]) unless the user gave `--settings`, and only when
     * `agy` is a program on the path: a system without it, and a name that the user already made an alias or a function, stay as they
     * are. The definition is in `eval` because zsh rejects, while it reads the script, a function that has the name of an alias.
     */
    fun posixWrapper(settings: Path): String =
        """
        |# Written by the AI Agent Dashboard plugin for the terminals of the IDE. It runs Antigravity CLI with a settings file that makes
        |# the CLI report its state in the terminal title. Give your own --settings, or define your own agy, to opt out.
        |case "${'$'}(command -v agy 2>/dev/null)" in
        |  /*)
        |    __aad_agy_settings=${posixQuote(settings.toString())}
        |    eval 'agy() {
        |      local __aad_arg
        |      for __aad_arg in "${'$'}@"; do
        |        case "${'$'}__aad_arg" in
        |          --settings|--settings=*)
        |            command agy "${'$'}@"
        |            return
        |            ;;
        |        esac
        |      done
        |      command agy --settings "${'$'}__aad_agy_settings" "${'$'}@"
        |    }'
        |    ;;
        |esac
        |
        """.trimMargin()

    /** The script that fish sources: the same function as [posixWrapper]. */
    fun fishWrapper(settings: Path): String =
        """
        |# Written by the AI Agent Dashboard plugin for the terminals of the IDE. It runs Antigravity CLI with a settings file that makes
        |# the CLI report its state in the terminal title. Give your own --settings, or define your own agy, to opt out.
        |if command -sq agy; and not functions -q agy
        |    set -g __aad_agy_settings ${fishQuote(settings.toString())}
        |    function agy
        |        if string match -qr -- '^--settings(=|${'$'})' ${'$'}argv
        |            command agy ${'$'}argv
        |        else
        |            command agy --settings ${'$'}__aad_agy_settings ${'$'}argv
        |        end
        |    end
        |end
        |
        """.trimMargin()

    /** [text] as one word of a POSIX shell: in single quotes, with each single quote written as `'\''`. */
    private fun posixQuote(text: String): String = "'" + text.replace("'", "'\\''") + "'"

    /** [text] as one word of fish: in single quotes, where fish reads only `\\` and `\'` as escapes. */
    private fun fishQuote(text: String): String = "'" + text.replace("\\", "\\\\").replace("'", "\\'") + "'"
}
