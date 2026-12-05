#!/bin/sh
# hook-format: @HOOK_FORMAT@
# This number tells which hook files are newer: a plugin never replaces hook files that have a higher number than its own.
# Hook of the AI Agent Dashboard plugin for Kimi Code. The plugin added it to the settings of Kimi Code, and it can remove it again
# (Settings | Tools | AI Agent Dashboard). It reports when Kimi Code works, asks and finishes, to the IDE that runs the terminal.
#
# The IDE sets AI_AGENT_DASHBOARD_KIMI_STATE for its terminals only. Without it this script does nothing and exits at once, so
# Kimi Code outside the IDE terminal is not affected.
#
# What it writes: one line for each event, "<parent pid> <event> <turn number> <tool name>", a dash for a value that the event
# has not. The payload of an event also holds the prompt, the commands and the output of the tools; none of that is read, kept or
# written. The script prints nothing and always exits with 0, so it never blocks or changes anything in Kimi Code.
[ -n "$AI_AGENT_DASHBOARD_KIMI_STATE" ] || exit 0
payload=$(cat)

# The first value of a string field or of a number field of the payload, or nothing. A quotation mark inside a text of the payload is
# escaped with a backslash, so the key in quotation marks cannot come from a text.
string_field() {
  value=
  case $payload in
    *\"$1\":\"*)
      value=${payload#*\"$1\":\"}
      value=${value%%\"*}
      ;;
  esac
}
number_field() {
  value=
  case $payload in
    *\"$1\":[0-9]*)
      value=${payload#*\"$1\":}
      value=${value%%[!0-9]*}
      ;;
  esac
}

string_field hook_event_name
event=$value
case $event in
  TurnStarted | Stop | StopFailure | Interrupt | PermissionRequest | PermissionResult | PreToolUse | PostToolUse | PostToolUseFailure | SubagentStart | SubagentStop | SessionEnd) ;;
  *) exit 0 ;;
esac

turn=-
tool=-
case $event in
  TurnStarted | Stop | StopFailure | Interrupt | PermissionRequest | PermissionResult)
    number_field turn_id
    [ -n "$value" ] && turn=$value
    ;;
  PreToolUse | PostToolUse | PostToolUseFailure)
    string_field tool_name
    case $value in
      '' | *[!A-Za-z0-9_.:-]*) ;;
      *) tool=$value ;;
    esac
    ;;
esac

printf '%s %s %s %s\n' "$PPID" "$event" "$turn" "$tool" 2>/dev/null >>"$AI_AGENT_DASHBOARD_KIMI_STATE"
exit 0
