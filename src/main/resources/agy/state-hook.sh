#!/bin/sh
# Hook of the AI Agent Dashboard plugin for Antigravity CLI. The plugin installed it as an Antigravity plugin on the request of the
# user, and it can remove it again (Settings | Tools | AI Agent Dashboard). It reports when Antigravity asks a question with its question
# tool, and when that question is answered, to the IDE that runs the terminal. The first argument says which event it is: pre (before
# the tool) or post (after the tool). The hooks.json of the plugin runs it for the question tool only.
#
# The IDE sets AI_AGENT_DASHBOARD_AGY_STATE for its terminals only. Without it this script writes nothing, and Antigravity outside the
# IDE terminal is not affected.
#
# What it writes: one line for each event, "<process ids> <event> <tool call id> <time>", a dash for a value that is not there. The
# process ids are those of the parent of the script and of the processes above it, up to seven, which tells the IDE which Antigravity
# runs the hook. The payload of an event also holds the question, the prompt and the arguments of the tool; none of that is read, kept
# or written, and nothing is logged. What it prints is the answer that Antigravity requires, which changes nothing: "allow" of a tool
# call hands the decision to the other hooks and to the policy of the user, and the script always exits with 0.
event=$1
payload=$(cat 2>/dev/null)

case $event in
  pre)
    name=PreToolUse
    answer='{"decision":"allow"}'
    ;;
  post)
    name=PostToolUse
    answer='{}'
    ;;
  *)
    printf '%s\n' '{}'
    exit 0
    ;;
esac

if [ -n "$AI_AGENT_DASHBOARD_AGY_STATE" ]; then
  # The id of the tool call: the first value after "toolCall":{ , if the payload has it there. The payload is read without its spaces. A
  # quotation mark inside a text of the payload is escaped with a backslash, so the key in quotation marks cannot come from a text.
  id=-
  compact=$(printf '%s' "$payload" | tr -d ' \t\r\n')
  case $compact in
    *\"toolCall\":\{\"id\":\"*)
      id=${compact#*\"toolCall\":\{\"id\":\"}
      id=${id%%\"*}
      ;;
  esac
  case $id in
    '' | *[!A-Za-z0-9_.:-]*) id=- ;;
  esac
  [ ${#id} -le 64 ] || id=-

  # The process ids above the script: Antigravity can start the hook through a shell or a helper process of its own.
  pids=$PPID
  parent=$PPID
  depth=0
  while [ "$depth" -lt 6 ]; do
    parent=$(ps -o ppid= -p "$parent" 2>/dev/null)
    set -- $parent
    parent=${1:-}
    case $parent in
      '' | *[!0-9]* | 0 | 1) break ;;
    esac
    pids=$pids,$parent
    depth=$((depth + 1))
  done

  now=$(date +%s 2>/dev/null)
  case $now in
    '' | *[!0-9]*) now=- ;;
  esac

  printf '%s %s %s %s\n' "$pids" "$name" "$id" "$now" 2>/dev/null >>"$AI_AGENT_DASHBOARD_AGY_STATE"
fi

printf '%s\n' "$answer"
exit 0
