#!/bin/sh
# Hook of the AI Agent Dashboard plugin for Claude Code. It is the one hook of a small Claude Code plugin that the IDE loads into its own
# terminals for the session (the environment variable CLAUDE_CODE_PLUGIN_DIRS); no setting of the user is changed. It reports one thing, that a
# turn of Claude Code ended with an error (StopFailure: an API error, a usage limit, no network, after the retries), to the IDE that runs the
# terminal.
#
# The IDE sets AI_AGENT_DASHBOARD_CLAUDE_STATE for its terminals only. Without it this script does nothing and exits at once, so Claude Code
# outside the IDE terminal is not affected.
#
# What it writes: one line for each failed turn, "<parent pid> StopFailure". The payload also holds the text of the error and the paths of the
# session; none of that is read, kept or written. A failure of a subagent (the payload has "agent_id") is not written: it does not end the
# turn of the main agent. The script prints nothing and always exits with 0, so it never blocks or changes anything in Claude Code.
[ -n "$AI_AGENT_DASHBOARD_CLAUDE_STATE" ] || exit 0
payload=$(cat)

# A quotation mark inside a text of the payload is escaped with a backslash, so a key in quotation marks cannot come from a text.
case $payload in
  *\"agent_id\":*) exit 0 ;;
esac
case $payload in
  *\"hook_event_name\":\"StopFailure\"*) ;;
  *) exit 0 ;;
esac

printf '%s StopFailure\n' "$PPID" 2>/dev/null >>"$AI_AGENT_DASHBOARD_CLAUDE_STATE"
exit 0
