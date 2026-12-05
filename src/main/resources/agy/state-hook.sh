#!/bin/sh
# hook-format: @HOOK_FORMAT@
# This number tells which hook files are newer: a plugin never replaces hook files that have a higher number than its own.
# Hook of the AI Agent Dashboard plugin for Antigravity CLI. The plugin installed it as an Antigravity plugin on the request of the
# user, and it can remove it again (Settings | Tools | AI Agent Dashboard). It reports two things to the IDE that runs the terminal: when
# Antigravity asks a question with its question tool and when that question is answered, and when a turn ended with an error. The first
# argument says which event it is: pre (before the tool), post (after the tool) or stop (the end of the execution loop). The hooks.json of
# the plugin runs it for the question tool and for the end of a turn.
#
# The IDE sets AI_AGENT_DASHBOARD_AGY_STATE for its terminals only. Without it this script writes nothing, and Antigravity outside the
# IDE terminal is not affected.
#
# What it writes: one line for each event, "<process ids> <event> <tool call id> <time>", a dash for a value that is not there. The
# process ids are those of the parent of the script and of the processes above it, up to seven, which tells the IDE which Antigravity
# runs the hook. The event of the end of a turn is written only when the turn ended with an error (terminationReason ERROR: a failed API
# call after the retries, a usage limit, an expired sign-in) and the conversation is the one of the user, not of a subagent, and its line is
# "<process ids> StopFailure - <time>". A turn that was completed, interrupted or stopped by a limit of invocations or tokens writes
# nothing. The payload of an event also holds the question, the prompt, the error text and the arguments of the tool; none of that is
# read, kept or written, and nothing is logged. What it prints is the answer that Antigravity requires, which changes nothing: "allow"
# of a tool call hands the decision to the other hooks and to the policy of the user, "allow" at the end of a turn lets the agent stop
# (only "continue" would keep it going, and this script never says it), and the script always exits with 0.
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
  stop)
    name=StopFailure
    answer='{"decision":"allow"}'
    ;;
  *)
    printf '%s\n' '{}'
    exit 0
    ;;
esac

# Whether the event is to be written. A tool event is; the end of a turn only when it is a failure of the conversation of the user. The
# payload is read without its spaces, and only when something is to be written.
write=1
compact=
if [ -n "$AI_AGENT_DASHBOARD_AGY_STATE" ]; then
  compact=$(printf '%s' "$payload" | tr -d ' \t\r\n')
else
  write=0
fi
if [ "$write" = 1 ] && [ "$name" = StopFailure ]; then
  write=0
  # The quotation marks of a text of the payload are escaped with a backslash, so a key or a value in quotation marks cannot come from a text.
  case $compact in
    *\"terminationReason\":\"ERROR\"*) write=1 ;;
  esac
  # A subagent has a conversation of its own: its id is not the id of the root conversation, and its error does not end the turn of the user.
  # When the payload has no id of the conversation or none of the root, nothing tells them apart, and the end counts.
  conversation=
  root=
  case $compact in
    *\"conversationId\":\"*)
      conversation=${compact#*\"conversationId\":\"}
      conversation=${conversation%%\"*}
      ;;
  esac
  case $compact in
    *\"rootConversationId\":\"*)
      root=${compact#*\"rootConversationId\":\"}
      root=${root%%\"*}
      ;;
  esac
  if [ -n "$conversation" ] && [ -n "$root" ] && [ "$conversation" != "$root" ]; then
    write=0
  fi
fi

if [ "$write" = 1 ]; then
  # The id of the tool call: the first value after "toolCall":{ , if the payload has it there. A quotation mark inside a text of the
  # payload is escaped with a backslash, so the key in quotation marks cannot come from a text.
  id=-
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
