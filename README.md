# AI Agent Dashboard

[![See which agent needs you](tools/listing-images/output/1-see.png)](https://getacc.dev/tools/ai-agent-dashboard/#add-demo)

Stop hunting terminal tabs for the AI coding agents that need you. Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity.

- Queue of sessions needing attention, longest wait first
- Focus Mode shows only the agents that wait for you
- Terminal tabs of all projects in one panel
- A notification when an agent asks, finishes or fails
- Restore Previous Sessions after an IDE restart
- One click to the right terminal across projects

![Focus Mode hides busy agents](tools/listing-images/output/2-focus.png)

## Install

Get AI Agent Dashboard from [JetBrains Marketplace](https://plugins.jetbrains.com/plugin/36559-ai-agent-dashboard) or search for it under Settings → Plugins → Marketplace. You can also download the plugin zip from [GitHub Releases](https://github.com/ai-agent-dashboard-software/ai-agent-dashboard-jetbrains/releases).

Works in IntelliJ IDEA, WebStorm, PyCharm, PhpStorm and GoLand 2026.1 or newer. See [Requirements](#requirements).

[Watch the Queue demo](https://getacc.dev/tools/ai-agent-dashboard/).

By [Mykola Maksymenko](https://www.linkedin.com/in/nick-maximenko/). Apache-2.0. [Source](https://github.com/ai-agent-dashboard-software/ai-agent-dashboard-jetbrains) · [Releases](https://github.com/ai-agent-dashboard-software/ai-agent-dashboard-jetbrains/releases) · [Issues](https://github.com/ai-agent-dashboard-software/ai-agent-dashboard-jetbrains/issues)

## Reference

- [The panel](#the-panel)
- [The Queue](#the-queue)
- [The title of the panel](#the-title-of-the-panel)
- [Sessions and agents in the menu of a project](#sessions-and-agents-in-the-menu-of-a-project)
- [Agents and their states](#agents-and-their-states)
- [Agent hooks](#agent-hooks)
- [Layout](#layout)
- [Focus Mode](#focus-mode)
- [Order of projects and terminals](#order-of-projects-and-terminals)
- [Notifications](#notifications)
- [Settings and storage](#settings-and-storage)
- [Requirements](#requirements)
- [Restore agents after a restart](#restore-agents-after-a-restart)
- [Build](#build)
- [Install and update without an IDE restart](#install-and-update-without-an-ide-restart)
- [Continuous integration and releases](#continuous-integration-and-releases)

## The panel

The AI Agent Dashboard tool window is available in every project window.
The tool window has a list of open projects. The list is the same in every project window and is
updated as projects open and close; while no project is open, the panel says so. Under each project are the terminals of the project, with the
name of the tab. Terminals that were moved to the editor area are listed too. A terminal without a
running shell is grey. Two limits: a terminal that the IDE restored in the editor area after a restart
appears when its editor tab is first shown, and a click on a restored terminal in the editor area that is
not started yet does nothing.

The block of the project of this window, the one whose name is bold, stands on a rounded card in a light tint of the color of its project icon (the color of the project in the IDE): its header row and its terminal rows as one shape, or the header alone while the project is collapsed. A project that is not listed (hidden, or left out by Focus Mode) has no card, and neither has a project whose icon has no color. The fills of the selected and of the hovered row are made for the card, and the Queue and the other blocks are as without it. The card follows a change of the theme and of the color of the project, and the option "Highlight the current project with its color" turns it off (see Settings and storage).

A click on a terminal row switches to that terminal: the window of its project comes to the front, its
tab is selected where it is (in the Terminal tool window, in a split pane of it or in the editor area),
and the keyboard focus moves into the terminal. A click with the left mouse button and without Shift,
Ctrl, Cmd or Alt counts. Each click of a double click switches. A click on a project row does the same for
the terminal whose agent needs you the most: one that asks, else one that failed, else one that finished, and among several of them the one that has waited the longest. This is the state that the icon of a collapsed project shows. When no agent waits, it is the first terminal that the project lists (with Focus Mode on, the first listed one). The click does this also when the project
is collapsed; a project without a terminal comes to the front as a window. A click with a modifier key, a
click with another mouse button and a drag do not
switch. A click on the header of the Queue switches to the top row of the Queue, as a click on that row does. A double click does not collapse or expand a row; the arrow does. The command Switch to Terminal is in the
context menu of a terminal row, and it is in Find Action and in Keymap.

Rename in the context menu of a terminal row renames the terminal in place: a text field appears over
the name of the row, with the name that the tab offers, selected. Enter saves, Escape cancels, and clicking elsewhere
or leaving the window cancels too. The name goes to the terminal tab, which shows it: the panel sets the same name that
the Rename action of the tab sets, so the tab and the row show one name in every project window, and a rename made on
the tab shows in the panel. The name is trimmed; an empty name is not saved, and the field then shows an error and stays
open; a name is at most 256 characters. The keyboard focus moves into the field and returns to where it was when the
edit ends with Enter or Escape. With Focus Mode on, the terminal that is renamed stays listed until the edit ends. A
restored terminal that is not started cannot be renamed. The command has no shortcut, because no row of the panel is
selected by the keyboard.

Hide Project in the context menu of a project row hides that project: its block leaves the columns, and the
project is listed by the Hidden button in the title of the tool window (see The title of the panel). The context
menu acts on the row under the pointer, which the panel highlights. Change Project Color in the same menu is the submenu that the IDE has in the menu of the project in its main toolbar (the colors of the palette with "(Current)", and Custom Color…), with the IDE's own texts: it changes the color of the project of the row, also one that is open in another window, and the icon of the row and the card follow at once. The menu of a terminal row and of the Queue has no such item. The context
menu of a terminal row has Switch to Terminal and Rename, and Restore Previous Session where the restore of an agent is offered, and, for a terminal that
runs no agent and waits at its shell prompt, the sessions and agents of its project (see Sessions and agents in the menu of a project); the menu of a project row
restores through its first part, Recently Closed (see Restore agents after a restart). The header of the Queue and empty space have no context menu.
The panel selects no rows. A hidden project has no block and no terminals in the columns, and it is silent (no
notification, no Queue row, no sound, no number in the Dock, no frames). Its icon and name are in the list of the
Hidden button, with a location hint when two hidden projects have the same name. Unhide Project in the context menu of a
project that you visit (see The title of the panel), and Unhide All in the list of the Hidden button, show a project in the
columns for good. The choice is the same in every project window and is kept across IDE restarts. It is stored
on this machine and is not synchronised by Settings Sync. A project that is not open is not listed, and
its choice takes effect when the project is opened again.
The panel stores the choices (hidden, collapsed, place in the order, order of the terminals, agents that run in the terminals) of at most 200
projects; when more projects have choices, the choices of the closed projects that were opened least recently are
forgotten together, and the choices of an open project are never forgotten.

A project whose IDE window is minimized in the operating system is marked: its name is in italic and the
grey text `minimized` follows the name, and the location hint when there is one. The mark appears when the
window is minimized and goes away when the window is restored.

The terminal that has the keyboard focus is marked: its row has a grey background, the one of a selected row in a
tree that has no focus, in every project window. Only one row is marked. The
mark is shown while the terminal has the keyboard focus, also a terminal of another project window or in the editor
area. It goes away when the focus goes to the editor, to this panel, to another tool window or to another
application, and it comes back when a terminal gets the focus. It goes away when that terminal closes or its
project closes, and it is not kept across IDE restarts. A terminal that is not listed, for example in a collapsed project, shows no
mark, and the panel does not expand, scroll or reorder to show it. The mark wins over the highlight of the row
under the pointer. The colours of the text and of the icon of the row do not change.

Frames mark the terminals of the Terminal tool window that you can see. A terminal whose agent asks has a yellow frame, one whose
agent stopped with an error has a red frame, and one whose agent finished has a grey frame, the colours of their marks in the panel; a terminal whose agent works has none. A
state frame shows also when only one terminal is shown, while you work in the editor, and while the IDE is not the active application. When
the tool window is split, the terminal that has the keyboard focus has a blue frame (the colour of the selected tab underline) in place of
its state frame, and the state frame comes back when the focus leaves it and the agent still waits; a single terminal that has the focus has
no frame. While no window of the IDE has the focus, there is no blue frame, and the terminal that you left, also a single one, has its state frame
like the others. The frames are thin strips over the window: nothing is laid
out, and they follow a move, a resize, a tab change and hiding the tool
window. A hidden project has no state frames. The checkbox "Highlight terminals that need you" in Settings | Tools | AI Agent Dashboard turns all frames and flashes off. When you go to a
terminal with a click on a notification of the IDE, on its Switch to Terminal action or on a system notification, and its blue frame shows,
the frame flashes once with a soft glow that fades inwards (about 1.7 seconds, the character of the flash of a row), when the window is in
front and the terminal has the focus. The same flash plays when you switch to the window of another project, by any way (a click on the
window, a shortcut, the window or project tabs of macOS, a click on a terminal of another project in the list, a notification), on the blue frame of
the terminal that has the focus there; coming back to the same project from another application, a switch between terminals of one project, a dialog
or a floating tool window of the project, and the first window after the start of the IDE do not flash, and neither does a focus that lands in the
editor. One switch is one flash, also when it came from a notification, and every switch, also a quick one back and forth, flashes the frame of the new terminal from its start while the frame that you left stops flashing. An ordinary change of the focus and a click on a row of the panel do not flash. A frame of a state, yellow, red or grey,
appears with the same soft flash in its own colour, together with the flash of the row, when the plugin notifies you that an agent asks,
failed or finished: once for each call, and not again when the frame is only drawn again or comes back after you left the terminal, changed the tab or the
layout; a frame that cannot be seen yet (another tab, the IDE in the background) flashes when it shows, as the row does, except that a click of the plugin on a terminal drops the waiting frame flashes of the other terminals of its window. The checkbox "Highlight terminals that need you" in Settings | Tools | AI Agent Dashboard (and in the quick settings of the panel) turns all these flashes and all the frames off at once; the marks stay.

The tabs of the Terminal tool window show the same states, also for the terminals that are not in view. The tab of a terminal that runs an agent has
one icon before its name: the state icon of its row in the panel, or, where the row shows the robot (Idle), the mark of the agent (`CC`, `CX`, `GK` and
so on). The icon has one width, so a change of the state moves no tab. When the plugin notifies you that an agent asks, failed or finished, a tab that is
not the selected one of its pane flashes once in the colour of the state, together with the row. The checkbox "Highlight terminals that need you" turns this
flash off too; the icons stay. A hidden project has neither. An icon or a colour that the tab had before, such as the logo of an agent that the IDE
itself started, comes back when the agent ends, when the terminal moves to the editor area and when the plugin is unloaded.

## The Queue

The Queue lists the terminals whose agent waits for you, so that the answer to an agent is one click inside the panel and not a search among the
tabs or in the corner of the screen where the balloons of the IDE appear. It is on at first, in every project window; the button Hide Queue in the title
turns it off and on (see The title of the panel).

- **Rows.** One row for each terminal whose agent is in Asks, Finished or Failed, in the projects that are not hidden: the terminals that notify and that the Dock
  number counts. A row has the state icon, the name of the terminal, the icon and the name of its project, the time that the agent has waited, and the mark of the
  agent. A narrow row cuts the name of the project first, then drops it and keeps its icon, then drops the icon too; the name of the terminal is cut last. A terminal stays in its own
  project block as well. A terminal of a project that is hidden has no row.
- **Order.** The agent that has waited the longest is first; a terminal that starts to wait goes to the end, and no row jumps over another. A wait that the plugin did not see start
  counts as the oldest.
- **Header.** The header row has the name Queue in bold and, while terminals wait, their number in a blue pill. It has no arrow and cannot be collapsed. While no
  terminal waits, the block shows its header only, and it shows no text in its place. A click on the header switches to the top row of the Queue, the terminal that has waited
  the longest, as a click on that row does (the same switch, with the blue frame); with no row in the Queue the click does nothing. A drag of the header moves the block and is no click.
- **Unread.** The name of a terminal whose wait you have not looked at is bold, in the Queue and in the project blocks; it turns normal when the keyboard focus is in the terminal. A terminal that has the
  keyboard focus when its wait starts is read at once.
- **When a row leaves.** A row leaves the Queue when its terminal stops waiting. Finished and Failed end when you look at the terminal, so the row leaves after you have seen it. Asks stays
  until the agent works again or does not ask any more: the bold goes when you look, but the yellow icon, the waiting time and the row stay in their place, and the time is not reset by a
  click or by the focus.
- **Click.** A click on a row switches to the terminal, as a click on a terminal row does, and the context menu is the one of a terminal row. The row of the terminal in its project block flashes
  once in the blue of the focus frame, and the blue frame of the terminal flashes when it shows, so that you see where the terminal is. A terminal that waits flashes in the Queue only: while
  the Queue lists it, the flash of a new wait plays on its Queue row and not on its row in the project block. Both flashes follow the option "Highlight terminals that need you". A row of the Queue is not dragged.
- **Place.** When two or more columns fit and there is a project that is not hidden, the Queue has a column of its own, the first one (left) or the last one (right), at the outer edge of its
  side, on a card with a lighter background than the panel and a thin border. The project columns share all the rest of the width equally, with no maximum width, so they touch the Queue and the other edge. Drag the header of the Queue to the left or to the right edge
  of the panel to change its side; a line shows the place. The side is the same in every project window and is kept across IDE restarts; it is left at first. A project is not dropped into the Queue column. With
  one column (a narrow panel) the Queue is the first block at the top of the list, on the same card, whatever side is chosen, and there is nothing to drag.
- **Width.** The edge of the card that faces the project columns is a handle: the pointer there is the resize cursor, and a drag changes the width of the Queue column. The width is kept across IDE restarts and is the same in
  every project window. The Queue is never narrower than a project column and leaves room for one; when the panel is too narrow for the chosen width, the column is shown narrower, and the stored width is not changed. Without a chosen width the Queue is as wide as a project column.
- **Lines.** The thin lines between the project columns run over the whole height of the panel, also when the content is shorter; there is none next to the Queue, whose card has its own border.
- **Notifications.** While the Queue is shown and the panel is open in the IDE window that was in front last, a terminal that starts to wait gives no balloon of the IDE, because it would cover the panel.
  The row flash and the Dock number stay. With the IDE the active application, the plugin shows no system notification either, and plays a sound once (see Notifications). With another application active,
  the system shows its notification, with the same click, and the sound plays with it. When the panel is closed or the Queue is hidden, the notifications work as without the Queue.

## The title of the panel

The title of the tool window has, from the left, after the buttons of the platform: Hidden, Hide Queue, Show All Terminals, Mute, and the gear. The buttons stay visible also while the pointer is not over the title. No button looks pressed in the default state.

- **Hidden** is a button with an eye icon and the text "Hidden". It is shown only while a project is hidden. While at least one terminal of a hidden project waits for you, a blue pill with their number is after the text; there is no pill while nobody waits.
  A click opens a list under the button: the caption "Hidden projects · click to open", one row for each hidden project that is open (with its icon, its name, and the pill with the number of its terminals that wait), a separator, and Unhide All. A project whose window is closed is not listed, and its choice to be hidden is kept.
  - A click on a project **visits** it: the project stays hidden, its window comes to the front (it is restored when it was minimized), and the terminal that a click on a project row goes to gets the keyboard focus; a project without a terminal only gets its window.
  - While you are in the visited project, the panels list it as an ordinary block in its place, with its terminals. Its header row has the name in the grey of an inactive row and an eye at the right end, with the tooltip "Hidden project — shown while you are in it" (the tooltip of the eye is "Unhide project"). Its context menu has Unhide Project in place of Hide Project. The visit ends,
    and the project is hidden again, when the window of another project becomes active (also the window of a project that has just opened), when you go to a terminal or a window of another project through the panel, and when the project closes. Another application or a dialog becoming active ends nothing. The visit is not kept across IDE restarts.
  - A click on the eye of the header row, Unhide Project in the menu of the row, or Unhide All in the list show the project in the columns for good.
  - A hidden project is silent also while it is visited: no notification.
- **Hide Queue** (the list icon, crossed out) hides the Queue, and it is pressed while the Queue is hidden. Its tooltip is "Hide the queue" or "Show the queue".
- **Show All Terminals** is Focus Mode (see Focus Mode): the console icon, pressed while the mode is off and all terminals are listed.
- **Mute** (the bell, crossed out) is pressed while the sound of the notifications of the agents is off. It is the choice "Play sound" of the IDE for the notification group AI Agent Dashboard: agents that ask, finish or fail (Settings | Appearance & Behavior | Notifications), which the page of the IDE shows too, so the two agree. Its tooltip is "Mute agent notifications" or "Unmute agent notifications". It is hidden when the IDE has no such choice that the plugin can read.
- **The gear** opens Quick Settings: the check items "Restore the terminal layout after a restart" and "Highlight the current project and waiting terminals" (its text is not the one of the page, see Settings and storage), and All Settings…, which opens the page. A click on a check item changes the option at once, and the menu stays open (see Settings and storage).

## Sessions and agents in the menu of a project

The menu of a project row reopens a past session of an agent and starts a new one, in a new terminal tab. A button with three dots appears at
the right end of the project row while the pointer is over the row, before its arrow; a click on it opens the menu under the button, the same
menu that a click with the right mouse button on the row opens. A row of a terminal shows no button. Its menu lists the sessions only when the
terminal runs no agent and waits at its shell prompt, see In an empty terminal below.

At the top of the menu of a project, each part under its own title:

- **Recently Closed.** While the project has agents that can be restored after an IDE restart (see Restore agents after a restart), this part
  lists first the sessions whose tab you closed in this run of the IDE (at most three, the one that you closed last first), then a plain
  separator, and then Restore All, when there are two or more, and one item for each agent that can be restored, without a limit. An item of
  an agent shows the title of the session when the history has it, or else the name of the tab, and the short name of the agent; a click
  restores that agent in its own tab. A session that is also an agent to restore is listed once, there. Otherwise the part lists the three
  newest sessions of all agents together that were started and then closed, the ones whose tab you closed in this run of the IDE first, the
  last closed one at the top, and then the others by their last activity: a session that runs now, here or outside this IDE, is not among
  them. Each shows its title, the short name of the agent and how long ago it was active (`now`, `12m`, `2h`, `1d`, `3w`); in Recently Closed, a session that was closed in this run counts from its closing.
- **Agents.** One submenu for each agent that is installed (see Program of an agent), in the order Claude Code, Codex, Gemini CLI, Grok,
  Kimi Code, Antigravity, and for an agent that has sessions in the folder but was not found. The first item of the submenu of an installed
  agent is New Session, which opens a new tab in the folder of the project and starts the agent there. After a separator come its twenty
  newest sessions, which also shows the sessions that run now. An agent without a session has only New Session; an agent that was not found has
  its sessions and no New Session.

Then come the other items of the menu, such as Change Project Color and Hide Project. A project without an installed agent, without a session and without something to
restore has only them, and no title. A project whose terminals run on another machine (WSL, a remote host, a container) has no Agents part:
a session started here would not run where the project is.

While the sessions are read for the first time, the menu opens at once: the grey item `Loading…` stands under Recently Closed where the closed
sessions would be, and after New Session in the submenu of each agent. Restore All, the restore items and New Session do not wait for the
sessions. A menu that opens before the search for the agents ended has the title Agents with `Loading…` only. The menu is opened again at the same
place when the reading and the search end, unless you have chosen an item of it.

A click on a session opens a new tab of the Terminal tool window of the project, in the directory of the session and named after its title, and
types the resume command of the agent there, once the shell reports a prompt, as Restore Previous Sessions does. The window of the project comes to the front,
also when the project is open in another window. The commands are fixed, and only the id of the session, which has the shape of the agent's own
id, goes into them:

| Agent | Command |
|---|---|
| Claude Code | `claude --resume <session id>` |
| Codex | `codex resume <session id>` |
| Grok | `grok -r <session id>` |
| Kimi Code | `kimi -S <session id>` |
| Antigravity | `agy --conversation <session id>` |

The state of a session is checked again at the moment of the click, because the menu shows the state of the last look. A session that a terminal of
this IDE runs, or that is being opened, is not opened a second time: the click goes to that terminal, and choosing the same session twice opens
one tab. A session that has started outside this IDE since the menu was opened is not opened, and a notification says so.

**In an empty terminal.** The menu of a terminal row that runs no agent and waits at its shell prompt has the same parts above its other items:
the newest closed sessions under Recently Closed, and one submenu for each agent under Agents, with New Session and the past sessions. The
items that restore other terminals (Restore All and the agents to restore) are not in it, and Restore Previous Session stays as it is. The title
above the other items is Terminal. A choice runs in that terminal and not in a new tab, and the terminal takes the keyboard focus. A terminal
that runs an agent or another program, or whose state is not known, has the menu without these parts. Whether the terminal waits at its prompt is
read when the menu opens, and again at the click: a terminal that does not wait at its prompt any more, or has a command typed at it, gets a
new tab as in the menu of a project, and nothing is ever typed into a running program or after the text that you typed. A new session starts in the
directory where the shell is. A past session is resumed in the terminal only when the shell reports the folder of the session as its directory,
because an agent finds its sessions from its folder only; with another or an unknown directory (as in a shell that reports none, or in WSL or a
container) it opens in a new tab. A session that runs in a terminal of this IDE, or outside it, is handled as in the menu of a project. A prompt
that shows a suggestion or a right-hand prompt after the cursor counts as text, and sends the choice to a new tab.

**Which sessions.** A session belongs to the project when its working directory is the folder of the project, with symbolic links resolved. The
sessions of a subfolder or a git worktree of the project are not listed, because an agent resumes a session only from its own directory. The
lists leave out the sessions of subagents, guardian reviews, automations and one-off runs (`codex exec`, headless runs), archived sessions and
sessions without a message of the user. The title is the one the agent gave the session, or the start of the first message. Gemini CLI has no
list. An agent that is not installed, or whose store the plugin cannot read, is left out, and the others stay. Codex and Antigravity keep their
sessions in a database that the plugin reads with the `sqlite3` program of the system; a system without it lists no session of these two. A
project whose terminals run on another machine (WSL, a remote host, a container) has no list.

**Sessions that run now.** A session that runs in a terminal of this IDE is listed, and a click on it goes to that terminal instead of opening a
second copy. The plugin knows it for Claude Code, Kimi Code and Grok, whose live markers name the process of a session, and for a session that this
menu opened. A session that these three agents run outside this IDE, in another terminal or another IDE, is greyed out with the hint
`Running outside this IDE`, and cannot be opened. Codex and Antigravity keep no live marker that the plugin can rely on, so their sessions always
open; a click on a session that is open in another terminal then opens a second copy. A session whose tab you closed in this IDE counts as closed
at once, although its process may live on for a while (the shell of a closed tab can wait for its output to drain, and the agent stays its
child): the plugin remembers the process that the tab had, in memory only, and lets go only that process. The same session started later by
another process, in another IDE or another terminal, is outside again. The session that runs here or outside is not among the three
that were closed. Because of that, a session that you started by hand in a terminal of Codex or Antigravity (whose state is not known) would
be listed as closed while it runs: for each terminal of the project that runs such an agent and whose session the plugin did not resume itself, the
newest session of that agent with an unknown state is left out of that list. It is a guess: a session that you resumed by hand there, an older
one, is still listed as closed, and the newest one is missing there although it is closed. The submenu of the agent has them all.

**What is read.** Only the stores of the agents in the home folder of the user, read-only, and only what the list needs. The plugin writes
nothing into them and keeps no copy of a conversation. The list is read in the background while the pointer comes to the row, so the menu opens at
once with what was read last; the first look starts when the project is listed, so the first menu usually has it already, and one that opens before it ends shows `Loading…` and is opened again.

## Agents and their states

A terminal row shows the AI coding harness that runs in the terminal as a small mark: two letters drawn with separate square dots,
like a dot-matrix print, in a grey that has a contrast of at least 4.5 to 1 against the background of the row, and otherwise in the colour of the name of
the row if that has the better contrast, all of them the colours as they are painted. The harnesses and their letters
are Claude Code `CC`, Codex `CX`, Gemini CLI `GM`, Grok `GK`, Kimi Code `KM` and Antigravity `AG`; the tooltip of the
row gives the full name of the harness. The mark stands at the right edge of the row, centred under the arrows of
the project rows, so that the marks of a column form one line; the name of the terminal takes all the room up to the mark, so it
stays readable in a narrow column. A terminal without a harness has no mark, and its name ends at the same place as the names of
the other terminals. In Focus Mode the row of a project shows no arrow and keeps no room for one: its name may use that room, and the state icon
of the project stands where the arrow would stand, in the line of the marks of the terminal rows below it; the whole row is the row of the project, and a click at the right edge acts as a click on the row. The dots are put on the pixels of the
screen, and the size of the mark follows the scale of the screen that the window is on: with the interface at 100%, on a screen with a
scale of 2 each dot is 2 by 2 pixels and the mark is 16 by 10, and on a screen with a scale of 1 each dot is one pixel and the mark
is 21 by 13, a little larger and paler, because a dot that is not a whole number of pixels would blur. In a column that is narrower
than the minimum, the mark is not painted where it would not stand wholly to the right of the icon of the row; the tooltip still
gives the name of the harness. The plugin looks at
the processes under the shell of each terminal again and again, so a harness that starts or exits in the terminal
appears or disappears from the row without any action. A terminal that is not started, one that exited, and one
without a harness shows the icon of the Terminal tool window, drawn at half its opacity, and no harness mark. The
plugin reads the path and the arguments of these processes only to recognise a product; it does not log or store
them. The process id of the shell comes from the terminal plugin of the IDE. The plugin is not affiliated with the
vendors of these products. Four limits: a harness that runs over ssh, inside tmux or in a container is not shown,
a node script whose path starts with `/`, that has the
launcher name of Gemini CLI and a directory named `bin` or `.bin` is reported as that product even when it
is another script, on Windows a product that runs as a script of node is recognised only when the script path holds
its package directory (npm starts it through its shim with that path), and the Java runtime of the IDE may not
report the arguments of a process, so it is not recognised there at all, and a terminal that shows no harness may
still run one that the plugin does not recognise.

The icon of a terminal row that runs a harness shows what the agent does:

- three dots that move, while the agent works (eight pictures of 125 ms);
- an attention mark, Asks, while the agent asks a question or a permission;
- a solid disc with a check mark, Finished, when the agent completed its work and the user has not looked at the terminal
  since; it goes away when the keyboard focus rests in the terminal, and work that ends while the terminal has the focus
  is not shown as finished;
- a solid red disc with a cross, Failed, when the harness stopped because of an error (an API error, a usage limit, no network) and
  the user has not looked at the terminal since. It behaves like Finished: it goes away when the keyboard focus rests in the terminal,
  an error that ends work while the terminal has the focus is not shown, it stays while the terminal has no focus and the agent
  rests, and work or a question replaces it. Kimi Code and Antigravity with their hook added, Claude Code, Grok and Codex show it, see
  [Antigravity hook](#antigravity-hook), [Claude Code: failed turns](#claude-code-failed-turns) and [Grok and Codex: failed turns](#grok-and-codex-failed-turns); the other agents show a failed
  turn as Finished or idle, as before;
- a ring with a clock, for Claude Code only: a background shell of the agent still runs (the line of Claude Code says, for
  example, "2 shells still running"). The clock is the look of a terminal that does not work and does not ask while such a shell
  runs, so it takes the place of the idle icon, whether the focus is in the terminal or not; the agent does not necessarily wait
  for the shell, which can be a development server that runs for hours across many turns. A turn that ends is shown as
  Finished first, with or without a background shell, as long as the terminal has no focus; after the user looked, the clock
  stays while the shell runs. A turn that ends while the terminal has the focus shows the clock at once, and so does a
  Claude Code that the plugin sees for the first time with such a shell and does not work. When the shell ends and nothing
  follows, the clock goes back to the idle icon, quietly; a Finished that the user has not seen stays Finished whatever the
  shell does. It goes to the three dots when the agent works and to the attention mark, Asks, when it asks;
- the idle icon, when the agent neither works nor asks, and for a harness that gives the plugin no signal.

The icons follow one rule: a solid disc asks for the user, Asks in the attention colour, Failed in red and Finished in the normal colour of
icons, and a ring or moving dots ask for nothing. The check mark of Finished and the cross of Failed are cut out of the disc, so that the background of the
row shows through them, also the grey background of the focused terminal and the hover.

Asks stays until the agent works again or does not ask any more; the focus does not clear it. When the question goes without
new work, the user has answered and the row is idle (or shows the clock while a background shell runs). A harness that the plugin sees for the first time and that neither
works nor asks is idle, because nothing finished while the plugin watched. When
the harness exits, or the terminal closes, the row has no state, and a harness that replaces another in the same
terminal starts as idle. The state is the same in every project window, and it does
not reorder, expand or scroll anything. Nothing runs for the animation while no row works.

A row in Asks, Failed or Finished also shows how long the agent has waited for you, in grey at the right, before the mark of the agent:
the seconds during the first minute, then `1m`, `12m`, `2h` and so on. A narrow row keeps its name readable and leaves the time
out; the tooltip of the row always has it, after the state (`Kimi Code · Asked 12m ago`, `Kimi Code · Stopped with an error 12m ago` or
`Kimi Code · Finished 12m ago`, and `Asks`, `Stopped with an error` or `Finished` alone when there is no time). A wait that began before the plugin saw the agent has no time. In Asks the time counts from the start of the wait until the agent works again or leaves Asks, and a click or the keyboard focus does not reset or hide it; in Finished and Failed it goes when you look at the terminal, because the state turns idle then.

The row of a project that is collapsed shows one more icon, the most important state among the terminals of the project, so
that an agent that waits for the user can be seen without expanding the project. The order is Asks, then Failed, then Finished, then
Working, then the clock of a background shell, so that a session with a development server, which shows the clock all the time,
does not hide that another agent of the project works; when every terminal is idle or runs no harness nothing is shown. The icon is
the one of the terminal rows, the animated one for Working. It stands at the right of the name and of the grey
number of terminals, a gap before the arrow, and the row takes its room out of the room of its text when it paints it: a long
name is cut with an ellipsis and the grey number stays, and the icon that appears, changes or goes causes no layout and no
change of the preferred size, only a repaint of that row. Only the row that shows the icon of work is painted again for the next picture of
it. An expanded project shows no summary, because its terminals are visible; a hidden project is silent. With
Focus Mode on, the row shows the summary of the terminals that the mode does not list instead, see Focus Mode below. A click on the icon is a click on the
project row: it switches to the terminal in the state that the icon shows, the longest wait first, or to the first terminal when no agent waits, as a click on the name does. A change of the state of one terminal recomputes
the summary of its project only, a summary that did not change causes no repaint, and nothing is reordered, expanded or scrolled.

Claude Code, Codex, Grok and Antigravity show their state in the title that they set for the terminal, and the plugin compares
the first characters of that title with fixed patterns. The states of Codex, Grok and Antigravity come from the title alone, and any program
in that terminal can set the title, so such a state is a hint and not a verified fact, and the plugin takes no action on it: Claude Code starts the title with `◐` or `◑` while it works;
Codex starts it with a braille spinner while it works and with `[ ! ] Action Required` or `[ . ] Action Required` when
it asks (it shows the same spinner for a second or two while it starts, also after `codex resume`, when no turn runs: the first spinner of a Codex that has just started is not taken for work
unless it lasts longer than eight seconds, so it gives no Working row, no Finished row and no notification); Grok starts it with a braille spinner while it works, and with the spinner and ` - Waiting for answers:`
when it asks. Antigravity sets no such title of its own; its title comes from the plugin, see Antigravity below. Kimi Code reports its state through a hook that the plugin adds on request, see
[Agent hooks](#agent-hooks); without the hook its row shows the idle icon and the mark of the harness. Gemini CLI gives no signal that the plugin can observe, so its row
shows the idle icon and the mark of the harness. The title of Claude Code does not say that it asks for a permission.
For that the plugin reads two fields of the session file that Claude Code keeps for each of its processes,
`~/.claude/sessions/<pid>.json`: the field `status`, and only whether its value is `waiting` (a question or a permission),
`shell` (a background shell runs) or another string, which is taken as a harness that does not ask, so that `busy`, `idle` and
every value that the plugin does not know yet are the same; and the field `sessionId`, which the restore of the agents
after a restart uses (see Restore agents after a restart below). No other field is read: the file has others, such as a working
directory and names, and they are never looked at, stored or logged. The name of the file is built
from the process id of the process that the plugin recognised as Claude Code, the file is read only when it is a
regular file (not a symbolic link) of at most 64 KiB that is not older than its process, and the plugin does not store or log
the status or anything else of the file; the session id is the one value that it stores, and only when it is a canonical
lower-case UUID, anything else counting as no id. The id can change inside one process, after `/clear` or `/resume`, and the last
value that a read gave wins. The file is read at the detection pass that runs every 3 seconds, and once more after the
title of Claude Code has left its mark of work, a moment later than the title because the file is written a moment
after it. The end of work is not decided at the first look that sees it, because the title and the file can lead or lag one
another by a fraction of a second, and a permission prompt must not flash as Finished: the first look notes it, and the flush that follows after the full delay reads the file and
decides. Whether the file says `shell` does not change that decision (both give Finished when the terminal has no focus) and
only decides what is shown after the user looked. The file must be valid UTF-8 and one JSON
object with nothing after it, nested at most 255 levels deep; of its fields only the strings `status` and `sessionId` are taken, the last
one of each when it occurs more than once, and every other value is skipped. The clock needs a status `shell` that a read confirmed lately: after
two reads in a row without a usable result it goes, quietly, back to the plain agent icon. A user who looked at a terminal during
the delay, or whose terminal had the focus when the turn ended, is never shown Finished for that turn. A file that is replaced by
a named pipe would make its open wait without end, and neither the JDK nor the platform has an open that cannot, so the read runs
on a background thread of the plugin, the files that a detection pass or a flush needs are read together, and the pass waits at most
a second for all of them, without holding a thread, and goes on without a result for the ones that are not done, and no second
read of a file is started while one has not returned. What does not need a session file, the harnesses and the states from the titles
of the other harnesses, is shown before the reads end, and a Claude Code terminal keeps its state until its file is read. A blocked
file costs one background thread and one of the four reads that a project can run at a time, in that project only, and the IDE as a
whole lets at most twelve such threads be alive, also after a project is closed and opened again (an update of the plugin without a
restart starts the count again). While blocked reads use up that limit, the Claude Code terminals of every project lose only the
state that comes from the session file (a turn that ends shows Asks, and the clock is not shown); titles, the detection of
harnesses and the other harnesses are not affected, and a unit comes back when its blocked read returns. The thread returns only when a
writer opens the pipe or the IDE ends (it takes write access to the user's own session folder, which already lets that writer put
any `status` in the files). Until it returns, it also keeps the classes of the plugin in memory after an update without a restart. When
the file is missing,
cannot be read, is not usable as above or has no `status` that is a string, the state comes from the title alone, and the end of work of
Claude Code is then shown as Asks, because nothing tells a question from a finished task; it stays until the
harness works again or a usable file says that it does not wait. The format of the file is not documented by its
maker and can change.

### Antigravity

Antigravity CLI (`agy`) does not set a title that tells its state, so the plugin asks it to. Only the terminals of the IDE are
changed, and no file of the user is. When the IDE starts a terminal with zsh, bash or fish on this machine, the terminal sources a
small script of the plugin after the start files of the user. If `agy` is installed (a program on the path, and not an alias or a
function of the user), the script defines a shell function `agy` that runs the program as `agy --settings <file of the plugin> ...`.
The flag `--settings` is for one session and is never saved; Antigravity CLI merges it with the settings of the user, key by key (checked
with version 1.5.20), so a setting of the user stays unless it is the key `title`. The file of the plugin holds one key, `title`, a
command that is a script of the plugin. The CLI runs it when its state changes and gives it the state as JSON on the standard
input; it prints one line, `Antigravity · working`, `Antigravity · asks` or `Antigravity · idle`, which becomes the title of the terminal, and the
plugin reads that title. The script needs only `sh`, `grep`, `sed`, `tr`, `head`, `tail`, `ps` and `date`, reads only the agent state, whether a tool
waits for a confirmation and the id of the conversation, and logs nothing. The one file that it writes is the state file of the terminal that the IDE gives the shell (in `ai-agent-dashboard/agy-state` of the system directory of the IDE):
when the conversation of the agent is a new one, one line with the process ids, the word `Conversation`, the id and the time, which tells the restore of agents which conversation the terminal runs. The row shows Working while the agent works or runs a tool, Asks while a tool waits for
the confirmation of the user, and Finished (with a notification) when a turn ends and the user has not looked; the sign-in and the load of the CLI give no state.

The files are in the directory `ai-agent-dashboard/agy` in the system directory of the IDE, and the plugin keeps them current.
The function stays out of the way: with no `agy` on the path, with your own alias or function named `agy`, with another shell
(PowerShell, `sh`, Nushell), in a terminal on a remote machine, in WSL or in a container, and on Windows, nothing is defined and the
terminal starts as before, and the row of Antigravity shows the idle icon. The IDE sources one script for a terminal, so when another plugin has
asked for one (a virtual environment, for example), the terminal is left to that plugin. To opt out, run `agy` with your own `--settings`
(the function then passes the arguments untouched), run the program by its path or as `command agy`, or define your own `agy` in
your start file, which the script does not replace. A setting of your own `title` is replaced by the plugin's in these terminals only. An `agy`
that runs outside the IDE terminal is not affected. The plugin has no setting for this.

Antigravity shows Working while it waits for the answer to a question of its question tool, because its state says only that it works. For that
case the plugin has a hook, which it installs only when you agree, see [Agent hooks](#agent-hooks): while a question is open in that terminal the row shows Asks (with
the usual notification), and when it is answered, or the turn ends, the state of the title applies again. Without the hook that case shows Working. The same hook tells
that a turn ended with an error, which the title does not say, and the row then shows Failed, see [Antigravity hook](#antigravity-hook).

## Agent hooks

Kimi Code and Antigravity do not show everything about their state in the title of the terminal. Each can run a command when an event happens, a hook, and
only its own files can add one. So the dashboard asks first. When it sees one of these agents run in an IDE terminal, and an installed agent has no hook yet,
**one** notification asks for all of them: "AI Agent Dashboard can show when Kimi Code and Antigravity work, ask, finish or fail. For this, it adds a hook to each of
them." It names only the agents that are installed and have no hook, and has the actions Add hook (Add hooks for several) and Don't ask again. It comes once for
each run of the IDE, and closing it is "not now". Nothing is changed without Add hook. An agent that is not installed is never named, never offered and never touched,
and nothing is asked when no such agent is installed or all have their hook. Windows has no hooks (the scripts are POSIX shell).

Add hook is the agreement for all of them, also for an agent that you install later: such an agent gets its hook without a new question, when the IDE starts or when it
runs in a terminal, and a notification tells so. A hook that you removed on the settings page stays removed. After Don't ask again nothing is asked, and the settings
page still adds a hook.

**Settings | Tools | AI Agent Dashboard** has the section Agents with one row for each agent: its name, the path of its program (see [Program of an agent](#program-of-an-agent)),
and for an agent that has a hook the status (Added, Not added or Not installed) and one
button, Add or Remove (no button when the agent is not installed). The button acts at once and the result is told in a notification. The hooks of the IDE are brought up to date
when the IDE starts (an update of the plugin can bring a newer script). Disabling or uninstalling the plugin in a running IDE removes the hooks of all agents; an update of the
plugin keeps them, with or without a restart (a plugin that is loaded again within ten minutes of such a removal puts back the hooks that the removal took out, so a plugin that you
turn off and on again at once keeps them too). A removal that waits for a restart of the IDE cannot take them out; see the sections of the agents for what to delete by hand.

How the state gets to the IDE is the same for both: the IDE gives each terminal it starts a variable with the path of a file of its own in the system directory of the IDE
(readable by the user only, deleted when the IDE starts), `AI_AGENT_DASHBOARD_KIMI_STATE` or `AI_AGENT_DASHBOARD_AGY_STATE`. The hook script appends one short line for an
event to that file and copies nothing else of the event: the event also holds the prompt, commands, questions and tool output, and none of that is read, kept or written. An
agent that runs outside an IDE terminal has no variable, and the script then writes nothing.

### Kimi Code hook

What Add hook changes, and nothing else:

- In the directory of Kimi Code (`~/.kimi-code`, or the directory that the variable `KIMI_CODE_HOME` names in the environment of the IDE):
  the file `config.toml` gets one block of `[[hooks]]` entries at its end, between the line `# BEGIN AI Agent Dashboard ...` and the line
  `# END AI Agent Dashboard`. The entries of the user are not touched. The entries of the plugin are known by their command (the script below),
  not by the two comment lines, so they are found also when another program rewrote the file and dropped the comments or changed the layout.
  Adding the hook again leaves one copy of them, and removing it leaves none; a file that is right already is not written. The file is written
  as a whole and moved into place, with its mode, so a crash leaves no half file; a link to the file stays a link. The plugin does not write
  when it is unsure: a file that is not UTF-8 text or not readable as TOML, one that defines `hooks` in another form than `[[hooks]]` where an
  entry would have to be added, a read-only file and a file that changed while it was edited are left as they are, and the notification says why.
- In the same directory: the script `ai-agent-dashboard/state-hook.sh`, which is the same text as the resource `kimi/state-hook.sh` of the plugin.
- The directory of Kimi Code is never created: Kimi Code is installed when the directory exists, and with no Kimi Code nothing is written.

What the hook does: for the events that start and end a turn, a permission request and its answer, the question and plan tools, subagents and the
end of a session, the script appends one line to the file of the IDE: the process id of Kimi Code, the name of the event, the number of the turn and,
for the question and plan tools, the name of the tool. The script prints nothing and always exits
with 0, so it cannot block or change anything in Kimi Code. The cost is one short process for each of these events (the hook of a tool call is limited to the two tools that ask the user,
so ordinary tool calls start none). The files are deleted a minute after their Kimi Code process ends.

How the state is decided: the turn works from its start until it ends; it asks from a permission request until its answer, and from the start to the end of a call of the
question tool or of the plan tool; it ends with the end of the turn or with an interrupt (Escape), and then it is Finished unless the user was looking at the terminal; a turn that ends with a model error (an API error, a usage limit, no network) is Failed in the same way, and it stays failed until the next turn starts, an interrupt or the end of the session. The hooks run
as separate processes, so their lines can come out of order: a turn that has ended is final, and a late line of it is ignored. A subagent has a
turn and an end of its own: they are ignored between its start and its end. The state counts only for the Kimi Code process that the terminal runs, so a
Kimi Code that was killed in the middle of a turn leaves no stale state, and a Kimi Code that exits shows no state. Limits: a subagent that fails and never reports its end
keeps the turn Working until the interrupt or the end of the process; a Kimi Code that runs in a terminal tab that was open before the plugin loaded has no variable, so it
shows no state (open a new tab); the plan tool was not exercised.

The hook applies to new Kimi Code sessions, and to a running one after `/reload`. Remove on the settings page deletes exactly the entries of the plugin, its two comment lines and the script, and no other line of
`config.toml`. A removal that waits for a restart of the IDE leaves the block and a script that does nothing outside the IDE: delete the block, and the directory
`ai-agent-dashboard`, by hand. Several IDEs can share one Kimi Code: the block is the same for all, so adding it twice changes nothing, and removing it in one
IDE removes it for the others. An unload of the plugin in one IDE (disable, uninstall, an update on the Plugins page) may remove the hook, and an IDE where Kimi
Code runs in a terminal puts it back within seconds, unless you removed it on the settings page or chose Don't ask again.

### Antigravity hook

Antigravity reads hooks from a workspace file (`.agents/hooks.json`), from `~/.gemini/config/hooks.json` and from an installed plugin of its own, and not from its
settings, and the flag `--settings` that the title route uses does not carry them. So the hook is an Antigravity plugin, and the plugin of the dashboard installs it with the
command that Antigravity documents, `agy plugin install <directory>`, and removes it with `agy plugin uninstall ai-agent-dashboard`. Antigravity is installed when the program `agy`
is found: on the path that the IDE took from your login shell (so a program in `~/.local/bin` is found also when the IDE was started from the desktop on macOS), and in `~/.local/bin`,
`~/bin`, `/opt/homebrew/bin` and `/usr/local/bin`.

What Add hook changes, and nothing else: Antigravity puts one plugin, `ai-agent-dashboard`, into `~/.gemini/config/plugins/ai-agent-dashboard`. It has no skill, rule or agent: a
manifest, a `hooks.json` and the script `scripts/state-hook.sh`, which is the resource `agy/state-hook.sh` of the plugin. The files of the plugin are written to a temporary
directory, which is deleted when the command ends, and no file of Antigravity is written by the dashboard itself. A plugin of yours that has the same name is never replaced or removed.
`agy plugin list` shows the plugin, and `agy plugin uninstall ai-agent-dashboard` removes it by hand.

What the hook does: `hooks.json` has three hooks. Two are for the question tool only (the matcher is `^ask_question$`, so no other tool starts them): the one before the tool and the one
after it. The third is `Stop`, at the end of a turn of the agent, and it has no matcher. The script reads the payload, prints the answer that Antigravity requires (`{"decision":"allow"}`
before the tool, which hands the decision to the other hooks and to your policy, `{}` after it, and `{"decision":"allow"}` at the end of a turn, which lets the agent stop: the script
never says `continue`), and appends one line to the file of the IDE: the process ids of its parent and of the processes above it (up to seven, which tells the IDE which Antigravity runs it),
the name of the event, the id of the tool call and the time. At the end of a turn it writes a line only when the turn ended with an error (`terminationReason` is `ERROR`: an API
error after the retries, a usage limit, an expired sign-in), and only for the conversation of the user, not for a subagent when the payload tells them apart; a turn that was completed,
stopped by a limit of invocations or tokens, or interrupted with Escape writes nothing. The question, the prompt, the text of the error and the paths are never copied, and nothing is logged. The script always
exits with 0 and never keeps the agent going. The cost is one short process before and one after each question, and one at the end of each turn.

How the state is decided: a question is open from the event before the tool until the event after it of the same call. While it is open, and the title of the terminal says Working,
the row shows Asks, with the usual notification. A title that says the agent rests ends the question, so a turn that was stopped without the second event leaves nothing behind, and
a question counts only for the Antigravity process that the terminal runs. The approval of a tool still comes from the title, as before.

A turn that ended with an error is Failed, with the look and the notification described above: the title of Antigravity says the same for a failed, a completed and an interrupted turn,
so the plugin takes this one fact from the line of `Stop`, which comes a moment before the title says that the agent rests. A turn that ends while the title says rest and has a new line of
the Antigravity process of the terminal is Failed and the line is spent; a turn that you stop with Escape has no line and is not Failed, and a failure is never carried over to a later turn.
A line that is read late turns the Finished into Failed within a few seconds. Without the hook, in a terminal tab that has no variable, or with an Antigravity that the plugin did not start,
a failed turn is Finished as before. An older version of the plugin in another IDE never replaces the hook files of a newer one, and a newer one puts its files back while an agent runs. Limits: a failure of an `agy` that an agent runs inside the terminal may count for the outer Antigravity; when a queued prompt starts at once after a failed
turn, so that the title never rests between them, the failure is shown at the end of the second turn. A turn that fails before the model starts (Antigravity started without a network or signed out, so that it has no model) runs no hook, the title never says that the agent works, and the row shows no failure.

Limits: hooks do not run before the sign-in of Antigravity; a running Antigravity may need a restart to load a plugin that was installed meanwhile (new sessions have it); the hook
needs the variable of the IDE terminal, which a hook of Antigravity must inherit from the terminal (if it does not, the script writes nothing and the row shows Working during a
question, as without the hook); a terminal tab that was open before the plugin loaded has no variable. At the end of a turn the hook takes part in the decision of Antigravity to stop only
as the documentation allows: its answer lets the agent stop, and it is never `continue`; if you have a `Stop` hook of your own that says `continue`, it decides, as before.

### Claude Code: failed turns

The title and the session file of Claude Code say the same for a turn that failed (an API error, a usage limit, no network, after the retries of Claude Code) as for
one that completed, so the plugin takes this one fact from a hook, `StopFailure`, which Claude Code runs once, in place of `Stop`, when a turn ends with such an error. This hook
needs no question and no change of your settings: nothing is written to `~/.claude`, and the Add and Remove buttons of the settings page do not apply to it.

What it does, and nothing else:

- The plugin writes a small Claude Code plugin into its own folder in the system directory of the IDE (`ai-agent-dashboard/claude-plugin`, readable by the user only): a manifest,
  a `hooks.json` that registers `StopFailure` and nothing else, and the script `hooks/state-hook.sh`, which is the resource `claude/state-hook.sh` of the plugin. The files are
  kept current by the plugin.
- Each terminal that the IDE starts on this machine gets two variables: `AI_AGENT_DASHBOARD_CLAUDE_STATE`, the path of a state file of its own, and
  `CLAUDE_CODE_PLUGIN_DIRS` with that plugin folder. A value of `CLAUDE_CODE_PLUGIN_DIRS` that you already have is kept and the folder of the plugin is added after it (separator
  `:`). Claude Code loads the folder for the session of that terminal only: it shows no question, no warning and no other text because of it, and a Claude Code that runs outside an
  IDE terminal does not know it. Windows and remote terminals get nothing.
- The script appends one line, the process id of Claude Code and the word `StopFailure`, to the state file. It does not read, keep or write the text of the error, the prompt, the
  paths or anything else of the payload. A failure of a subagent (its payload has `agent_id`) writes nothing, because the turn of the main agent goes on. The script prints
  nothing and always exits with 0.

A turn that ends with a line of the Claude Code process of the terminal is Failed, with the look and the notification described above, and it stays Failed until the agent works
again (and, as Finished, it goes away when the keyboard focus rests in the terminal). The plugin reads the state files in the same flush that decides the end of a turn, so the row goes
from Working to Failed and shows no Finished first. When the line is missing (a terminal tab that was open before the plugin loaded has no variable, a policy that disables the hooks,
a line that comes late) the turn is Finished as before; a line that comes late turns that into Failed within a few seconds. A turn that you stop with Escape gives no line and is not
Failed. A retry that succeeds gives no line either.

### Grok and Codex: failed turns

The title of Grok and of Codex says the same for a turn that failed (an API error, a usage limit, an expired login, no network, after the retries of the agent) as for one
that completed, but each of them writes how a turn ended to a file of its own. The plugin only reads that file, once for each turn, in the flush that decides the end of a turn
(about 0.3 s after the title leaves the mark of work), so the row goes from Working to Failed and shows no Finished first. It needs no hook, no question and no change of
the settings or files of the agents, and it writes nothing.

- Grok: `active_sessions.json` in `~/.grok` names the session of each Grok process, and the plugin reads the end of the `events.jsonl` of that session. A turn that ended with an
  error has a record `turn_ended` with the `outcome` `error`; a normal end (`completed`) and an interrupt (`cancelled`, or no record) do not. Only the type, the `outcome` and the
  time of the records `turn_started` and `turn_ended` are looked at.
- Codex: a turn that ended with an error has a record `task_complete` with an `error` in the rollout file of its thread; a normal end has none, and an interrupt writes
  `turn_aborted`. Only the type of the records `task_started`, `task_complete` and `turn_aborted`, whether `error` is there, and their time are looked at. A Codex that runs its own app
  server (one started with `-c` options) logs each line of its thread under its own process id in `logs_<n>.sqlite`, and the thread of the user that it logged in the last seconds is the one.
  A plain `codex`, a client of the managed app server (`codex app-server --managed-daemon`), leaves no thread under its own process id: its turn is found by the folder of the process
  (read from the system, with `lsof` on macOS) and by the two moments at which the title went to work and back to rest, which a thread of the user in that folder must match to within
  a second or two at its end (the agent writes the records a few milliseconds before the title changes) and not before the work began at its start (Codex shows the spinner while it starts, so a turn can begin seconds after the work was seen to begin). Exactly one such turn decides; none, or several that
  disagree, leave the turn as it was. The databases are read with the `sqlite3` program, as the session history is. The same read gives the thread of the turn, which is the session id of the terminal
  for the restore of agents (see Several Codex or Antigravity agents in one folder), and only when exactly one thread matches; the threads of `codex exec` are left out.

The record counts only when it is the last turn of the file, it is dated not before the work began, and the process of the terminal is tied to exactly one session or turn. When one of these is not certain (no file, a file of another shape, a read that is not done
within four seconds), the turn is shown as before, and a failure that a slow read finds later turns Finished into Failed while nobody has looked at the terminal and no new turn began; an older failure never marks a later turn. Failed then behaves as described above. Windows is not covered.

## Layout

The projects stand in columns, which are the only layout of the tool window: a tool window that is narrow has one column, which is
then a list of the projects, and a tool window that is wide, for example above the Terminal tool window, has several. Each project
that is not hidden is a block: the project is the first row of its block, and its terminals are the rows below it. The number of
the columns is the number of columns of the minimum width that fit in the width of the tool window. Each next project goes to the
shortest column, below the project that is there, and the leftmost column wins when columns are equally short, so the order of the
projects is never changed by the layout; a project can move to another column when the number of the terminals of another project
changes. A tool window that is narrower than two columns of the minimum width has a single column, and it takes all the width of
the tool window. From two columns of the minimum width the columns share the width of the tool window up to a maximum width, and the
rest stays empty on the right; so does a single project in a wide tool window. The view scrolls only vertically. Thin lines separate
the columns, over the whole height of the panel; in the new UI a line also separates the title of the tool window from the panel. The icon of every row below a project
row stands under the first letter of the name of that row. A hidden project has no block (the Hidden button of the title lists it), except while you visit it. The Queue is the first block, and it has a column of its own when it can, see The Queue. A project
collapses and expands with the arrow at the right of the project row; a collapsed project is one row with the grey
number of its terminals. The state is shared by all project windows and is kept across IDE restarts. No row is selected, the row under
the pointer is highlighted, a click on a terminal row or on a project row switches as described above, and the context menu of a row
is the same; the arrow has no context menu.

## Focus Mode

Focus Mode is on at first, in every project window. It has a button in the title of the tool window, and an action in Find Action, both named "Show All Terminals": the button is the console icon of the platform and is pressed while the mode is off and all terminals are listed, so that no button of the title looks pressed in the default state. A user who switches it off finds it off after an IDE restart. With it on, a terminal is not listed while its agent works, and a terminal without an
agent is not listed. Every other terminal is listed: where an agent asks a question or a permission (Asks), where it
has finished (Finished) or stopped with an error (Failed), where it waits for a background shell, and where it is idle. The harnesses that give the plugin
no signal about their work (Gemini CLI, and Kimi Code while its hook is not added) are idle for the plugin, so their terminals are
listed. The terminal that has the keyboard focus is listed too, also while its agent works and also when it has no agent,
and its row stays while the keyboard focus is in the panel itself, in any project window, so that a click, a drag or the context menu on the row works (a press on a row moves the focus from the terminal into the panel), while a menu that the panel opened is open, and while the IDE is not the active application, until a component gets the focus; it goes when the focus goes to another terminal, to the editor or to another tool window; a click on a project row
then goes to the first listed terminal, which can be that one. A terminal that the user looked at after it finished stays
listed, as idle. The listed terminals keep the order of the user. Every project that is not hidden stays as a row in its place, also when none of its terminals is listed. The
row shows the name of the project and no grey number, and no arrow. While an agent of the project works, the row also
shows the icon of work after the name, at the right edge of the row, in the line of the marks of the terminal rows, animated as
in the row of a collapsed project, so that the user sees that something works in the project although no row of it is listed; the icon goes when no
agent of the project works. It is the summary of the terminals that the usual rule does not list, by the rule of the
summary of a collapsed project, so it counts also the agent that works in the terminal that is listed because it has the
focus, and a move of the focus changes the list of the project and not its icon. The collapsed state of the projects is not used and is not changed while the mode is on: a project
that the user collapsed lists its terminals, and is collapsed again when the mode is switched off. Hidden projects are as without the mode. The panel keeps the order of the projects and of the terminals, and it scrolls
nothing, selects nothing, takes no keyboard focus and raises no window. But rows appear and go by themselves when the
states change, so the rows below them shift, and a block changes its height when its rows change, so it can
stand in another column after the rows of another project change. A click acts on what the press was on,
and a row and its arrow are two things: when the rows change between the press and the release, so that another row, or
the arrow instead of the body or the body instead of the arrow, is under the pointer, the click does nothing, and a
release without a press does nothing. A click on a terminal row switches to it. A click on a project row switches to the terminal whose agent needs you the most (asks, then failed, then finished, the longest wait first), else to the first terminal that it lists,
or to its first terminal when it lists none, or brings the window of the project to the front when it has no terminal.
A project row is dragged as before, and a listed terminal row is dragged among the listed rows of its project: it goes
directly before the terminal under the line in the order of all the terminals of the project. The choice is the same in
every project window and is kept across IDE restarts.

A message above the list says which terminals the panel shows now and how to switch Focus Mode: with the mode on, `Only agents that wait for you are shown. Turn Focus Mode off to see all terminals.`, with the mode off, `All terminals are shown. Turn Focus Mode on to see only agents that wait for you.` The text follows the mode while the message is visible. It is short, and it appears once. The user closes it with its close button, in any project window, and it goes from all of them and does not come back after an IDE restart or an update. It takes no keyboard focus; the Tab key reaches the close button, and Enter and Space close the message. It never covers the list: in a panel too short or too narrow for it, it waits until the panel is bigger.

The tooltip of the Focus Mode button says what the list shows in the current state, with the same two texts as the message above. The buttons in the title of the tool window stay visible also while the pointer is not over the title, so the state of Focus Mode is always shown. 

## Order of projects and terminals

The user changes the order of the projects by dragging a project row to another place. While the pointer is over a place where the
project can go, a thin line shows it. With several columns the place depends on where the pointer is. While the pointer is inside a
project block, the left half of the block is the place before it, the right half is the place after it, which is before the next
project in the order, and the line stands at the left or the right edge of the block over its height; the gap between two blocks of a
column belongs to the block above it and follows the same halves (its left half is the place before the block above, its right half the place before the next project). Everywhere else, which is the blank area below a column, the space between two columns, the area
right of the last column, the place is after the last project, and the line stands at the right edge of the last
project block; the layout then places that project, as the last one, in the shortest column. With one column, which is what a narrow
tool window has, the place depends on the vertical position of the pointer only: it is the nearest of the boundaries between two
blocks, or the boundary below the last project block, and the line is a horizontal line across the blocks in the middle of the gap
between them. A pointer below the last project block, or in the blank area below, is the place after the last
project; blank space beside the blocks or between them follows the nearest boundary by its vertical position. The place is a place in the order of the projects, not in a column: after a drop the layout places all the blocks again, each
in the shortest column, so the dropped block can stand in another column than the one where it was dropped. A line is cut to the
visible part of the view. When its place is scrolled out of the view, the line is a horizontal line along the top or the bottom edge
of the visible part, at most half as high as it, which a line of a place in view never is (with several columns it spans the half of
the block on the side of the place), so the place can always be seen; a view that has no visible part offers no place. A hidden
project, the Queue column (no project is dropped into it; the user drags its header, see The Queue) and the arrow of a project row are not dragged. A click on a project row and a click on its arrow work as
described above, and a drag toggles nothing, switches to no terminal and opens no menu; a drag that ends outside the panel, is
cancelled with Escape, or ends on the place of the project changes nothing. The order is the same in every project window and is kept across
IDE restarts, on this machine, in the same file as the choices above. A project that has no place in the order
is after the projects that have one, sorted by name, and a project that is closed keeps its place and returns
to it when it opens again. A hidden project keeps its place for when it is
shown again. Before the user drags a project, the projects are sorted by name. There is no keyboard
command and no menu command for moving a project.

The user changes the order of the terminals of a project by dragging a terminal row to another place among the terminals of the same
project. A thin line shows the place: the line runs across the block on the edge between two terminal rows, and the pointer in the
upper half of a row means before that terminal and in the lower half before the next one, or after the last one. A drop on another
project, on a project row, on the Queue, on a terminal of another project or on empty
space changes nothing and shows no line, and so does a drop on the place of the terminal. A click on a terminal row
switches to it, and a drag switches to nothing and opens no menu. The order is the same in every project window. With Focus Mode on, the listed terminals keep the order of the user, and a terminal that is dropped
goes directly before the terminal under the line in the order of all the terminals of the project, or last. A click
on a project row switches to the first terminal in this order. There is no keyboard command and no menu command for
moving a terminal.

After an IDE restart the terminals find their places again by the name that the IDE stores for each tab (the name that the user gave it, or the
default name), not by the label that the tab shows while a program runs, so the order also holds for a terminal that ran an agent. A list
that an earlier version stored with labels loads without an error and keeps the order for the terminals whose names match.

The order of the terminals of a project is: first the terminals that are placed, in the order that the user gave them, then
the others, in the order that the IDE gives them now. A terminal is placed by a drop, which places every terminal that is
there, or by taking a stored name when it appears. A placed terminal stays placed until it closes, whatever its name or
how many terminals there are, and a terminal that is not placed has no position of its own, so with no stored order and no
drop the order is the order of the IDE, and a new terminal goes after the placed ones. Only a restart uses the stored names. The order is kept across IDE restarts by the name of the terminal, in the same file as the choices
above, because the IDE gives a terminal no identity that lasts: the plugin knows a terminal by an id that is new at
every start of the IDE. The file keeps, for each project, the names of its terminals in the order of the user. After a
restart the n-th terminal with a name takes the n-th stored place of that name, in the order of the IDE, and a
terminal without a stored place follows the others in the order of the IDE, so a new terminal is last. The stored list
changes only when the user drops a terminal, and when a terminal is renamed, when its stored name is renamed with it, so
a renamed terminal keeps its place. A drop makes the list the names of the live terminals of the project in the new order,
followed by the stored names that no terminal has taken since the project was listed, in their order, because the terminal
of such a name may be a tab that the IDE has not shown yet and takes its place when it appears. The name of a terminal that
was live and is closed is removed by the next drop. A list has at most 100 names of at most 256 characters each (a longer name is stored cut, and
a terminal is found again by the cut name), and the names of terminals that have not appeared, which come last, are
dropped first; the terminals beyond the 100th keep their places while the IDE runs, and after a restart they follow the
others in the order of the IDE. A title is text that a program sets, and the file cannot hold some characters (the
control characters except tab and line break, U+FFFE and U+FFFF, and a half of a surrogate pair): each of them is stored as
U+FFFD, so two titles that differ only in such characters are the same name. A terminal that closes leaves its name in the list until the next drop, and
the terminals that appear one by one after a restart, or that go away when a project or the IDE closes, do not change the list. Two terminals of a project
that have the same name can swap places after a restart, because only their order among the equal names is known, and a
new terminal that has the name of a stored entry of a terminal that was closed takes the place of that entry until the next drop. A
name that a command changes while it runs is the name that is stored when the terminal is renamed.

## Notifications

The plugin tells the user when an agent waits for them, which is when the state of a terminal is Asks (the agent asks a
question or a permission), Finished (the agent has finished and the user has not looked at the terminal) or Failed (the agent stopped with an error and the user has not looked at the terminal). Only Claude Code, Codex, Grok, Antigravity and Kimi Code with its hook added have these states, so only they notify; Gemini CLI, and Kimi Code without the hook, are listed with their mark and never notify. Each such terminal
gets one notification of the IDE (except while the Queue holds it back, see The Queue). It names the project, as its title, and the agent and the terminal (`<agent> asks: <terminal>` or
`<agent> finished: <terminal>` or `<agent> stopped with an error: <terminal>`, for example `Claude Code asks: fix tests`; when the name of the terminal already holds the name of the
agent, only `<agent> asks`, `<agent> finished` or `<agent> stopped with an error`), has the mark of the agent (the two letters of its row) as its icon, has the action Switch to terminal, which runs the same code as the command of that name,
and is shown in the IDE window that the user is in, not in the window of the project of the terminal. When a dialog such as
Settings is in front, or another application is active, the notification waits in the window that the user was in last. It goes
away when the agent works or rests again, when the keyboard focus rests in the terminal, when the action is used, when the terminal
or its project closes and when the project is hidden. A terminal that has the keyboard focus does not notify, and it does not
notify when the focus leaves it either, because the user has seen it. The focus rests in a terminal when it stays there for 0.2 seconds: a terminal
that the focus only passes through, for example on the way of Switch to terminal to another terminal, keeps its notification and its Finished or Failed, and the mark of the row
and Focus Mode still follow the focus at once. A hidden project is silent: no notification, and its
terminals are not counted. A terminal that already waits when the plugin starts, when a project opens or when a hidden project is
shown does not notify, and neither does an agent that is found already waiting, because the plugin did not see it get there; such
terminals are counted. A terminal that changes from one of these states to another while it waits gets a new notification in place
of the old one. While the IDE is not the active application, the system also shows a notification for the same event, if
Enable system notifications is on in the notification settings of the IDE. A click on it does what the action of the balloon does
(in IDE 2026.1 a click on it does not switch to the terminal, because that platform has no click callback for system
notifications; the action of the balloon and the panel work there): the window of the terminal comes to the front and the terminal gets the keyboard focus, and its notification of the IDE goes (while a
modal dialog such as Settings is open, this happens when the dialog closes; the notifications and the Dock count are shown at once). It
does so also when the terminal does not wait any more, because the click asks to go there, and it does nothing when the terminal is
closed. The system keeps a notification until it is removed, and the plugin cannot withdraw it, so a click on an old one is such a
click. On macOS the platform keeps the callback of a system notification (at most 32, until a notification of the IDE is clicked,
32 more come, or the IDE closes). So that it cannot keep the plugin loaded after an update without a restart, the callback that the
plugin gives it is a `FutureTask` of the Java runtime that drops the code of the plugin when it has run or when the plugin ends. A
click on a notification of an older version of the plugin does nothing. The IDE notifications are one group, AI Agent Dashboard: agents that ask, finish or fail,
in Settings | Appearance & Behavior | Notifications. The balloon stays on the screen until the user uses its action or closes it with the cross, and
until the terminal stops waiting or the keyboard focus rests in it; it does not fade out after 10 seconds. The platform still closes a sticky balloon after
300 seconds of use of the IDE, counted from the first input after the balloon appeared (a balloon is not timed while the IDE is in the background or
the pointer is over it), and it stays in the log then. When the user closes it with the cross, the platform also removes its entry from the log.
When agents finish one after another, the platform merges the balloons of the group into one, the newest, with a link to the others; at most two
balloons are on the screen. In that settings page the user switches the balloon off, chooses the ordinary balloon that fades out
after 10 seconds, and turns on a sound, which plays once for each notification. The plugin has no sound of its own, except for the Queue: when the Queue holds back the balloon of a terminal (see The Queue), the plugin plays, once for that terminal, the sound that the running IDE plays for its information balloon (the system beep where the IDE has none, and also when the sound cannot be played), if the choice "Play sound" of the group is on; the Mute button of the title turns that choice off and on. A group
that the user saved with an ordinary balloon before this behaviour (for example to turn on a sound) is changed to the sticky balloon once, and the
sound and the log choices stay. The notifications are also kept in the log of the IDE until the terminal stops waiting. On macOS the icon of the IDE in the Dock shows the number of the terminals in Asks, Failed or
Finished in the projects that are not hidden, whether the terminal has the focus or not, so that the number is what the panel
shows; it shows also while the IDE is the active application, and it goes when no terminal waits or when the plugin is removed.
The IDE clears the badge when it becomes active, so the plugin sets it again. Only macOS has this badge; on Windows and Linux
the plugin does nothing for the count. There is no bounce of the Dock icon, no counter in the status bar and no item in the menu
bar, because the platform has no public way to make a menu bar item.

When the plugin notifies the user about a terminal, its row in the panel also flashes once, in the panel of every project window that
is showing: the background takes the colour of the mark of the state (yellow for Asks, red for Failed, grey for Finished) at a low
opacity, rises in about 0.15 seconds and fades out in about 1.5 seconds, under the text, so the name stays readable also on a hovered or
a selected row. A collapsed project flashes its own row in place of the hidden row of the terminal, and with Focus Mode on a terminal that
the mode does not list does the same. A terminal that only counts does not flash. While the IDE is not the active application the flash
waits and plays when the user returns, if the agent still waits for the user then; several waiting flashes play together, once each. When the user returns
by a click of the plugin (a click on a row, on the header of the Queue, on a notification or its action), only the terminal that he asked for flashes, in its row and in its frame: the flashes of
the other terminals that wait for the return are dropped, because the user asked for one terminal and not for the others; a return by himself (the window, a key of the system) plays all of them as before, and a flash that becomes due after the click plays as always. It ends at once when
the terminal stops waiting or gets the keyboard focus, and a new notification of the same terminal starts it again. It does not depend on
the notification of the IDE: a user who turned the notifications of the group off still gets it. A flash only paints: nothing is laid
out, no row changes its size, place or order, only the flashing rows are repainted, and nothing runs while no row flashes. The frames that are described above
mark the terminals themselves; the flash marks the row.

## Settings and storage

The settings page is Settings | Tools | AI Agent Dashboard. The gear in the title of the panel, the last button, opens Quick Settings, a short menu with the
on/off options that you may want to change at work as check items: "Restore the terminal layout after a restart" and "Highlight the current project and waiting terminals", in this order. A click
changes the option at once and the menu stays open. The second item switches the two highlight options of the page, "Highlight terminals that need you" and "Highlight the current project with its color": it is checked while at least one of them is on, a click on it when it is checked turns both off and remembers which were on, and a click when it is not checked brings back what was on, or turns both on when nothing is remembered (for example both were turned off on the page). A change of either option on the page forgets the choice, which is kept across IDE restarts. The last item, All Settings…, opens the page. "Highlight terminals that need you" is on by default; it turns off all the frames (the state frames and the blue frame of the focus) and all the flashes (of rows and of frames) at once; the marks of the states stay. "Highlight the current project with its color" is on by default; it turns off the card of the current project in the panel (see The panel), and nothing else: the icons keep their colors, and Change Project Color stays in the menu of a project row. A file of an earlier version that had the two options of the frames and of the flashes is read once: the highlight is on unless both were off. The Queue and the sound have no option of the plugin: the Queue is turned off by the button Hide Queue, whose choice is stored, and the sound is the button Mute, see The title of the panel. "Restore the terminal layout after a restart" is on by default; when it is off, the plugin does not change the layout of the Terminal tool window at the start of the IDE and does not store it. The option to open and close the panel in all
project windows, the programs of the agents and the hooks, which need your consent, are only on the page.

Collapsing or expanding a project applies to all project windows and is kept across
IDE restarts. A project that is opened again appears as the user left it: a collapsed project stays
collapsed. The state is stored on this machine, in the file of the hidden projects, and is not
synchronised by Settings Sync.

A project is stored by its location. A location can hold a character that the file cannot hold (the control
characters except tab and line break, U+FFFE and U+FFFF, and a half of a surrogate pair): such a location is written to the
file in a second, escaped form that gives the location back exactly, so the file stays readable and everything that is stored for the
project (hidden, collapsed, place, terminal places) is kept, for each project on its own. A location without such a
character is written as it is. 

### Program of an agent

The plugin starts an agent by typing its plain name (`claude`, `codex`, `gemini`, `grok`, `kimi`, `agy`) into the shell of a terminal, so the aliases and the path of that
shell count. To find out which agents are installed, it looks in the path of your login shell (an IDE that was started from the desktop has a shorter path than your shell) and
in the usual install folders, in the background; the result is kept in memory, and a new installation is noticed by the next search, which the menu of a project and the
settings page start.

**Settings | Tools | AI Agent Dashboard | Agents** can give an agent another program: the absolute path of an executable file, which the plugin then types instead of the
name, in every command it sends (a new session, a resume by id, the latest session). An empty field means automatic, and the grey text of the empty field is the program
that the search found, or "Not found". Only an absolute path of an existing executable file without a control character is accepted. The path is typed in quotes for the
shell of the terminal (sh, bash, zsh and the like, fish, PowerShell, cmd). When the shell of the terminal is not known and the path needs quotes, or when the file is gone,
nothing is typed and the plugin says so. An agent that was started through such a program is recognised in the panel also when its file has another name. The paths belong to
this computer: they are stored in their own file, `aiAgentDashboardPrograms.xml`, and are not shared by Settings Sync.

## Requirements

The plugin works in IntelliJ IDEA, WebStorm, PyCharm, PhpStorm and GoLand, version 2026.1 (build 261) or
newer. It needs the Terminal plugin, which these IDEs bundle. The plugin lists the terminals of the Reworked
terminal engine, which is the default engine; a terminal of the Classic engine is not listed. One thing differs
in 2026.1: a click on the system notification does not switch to the terminal there (see [Notifications](#notifications)).

## Restore agents after a restart

A restart or a crash of the IDE ends every terminal session. The IDE brings the tabs of the Terminal tool window back, with
their names, but it does not start them, so each AI coding agent has to be started again by hand. The plugin remembers which agent
ran in which terminal and, after the restart, offers one action that starts each of them again with the resume mechanism of the agent.
It restores nothing without that action.

**What is remembered, and where.** While an agent runs in a terminal of the Terminal tool window, the plugin keeps a record with the
project, the stored name of the tab, the place of the tab among the tabs of that name (the same name and place that find a terminal again
for its order, counted in the order of the tabs of the Terminal tool window as you see them), the id of the harness and the session id when the plugin knows it: for Claude Code it comes from the field
`sessionId` of its session file (see above); for another agent it is the session that the plugin itself opened from the menu of a project, or that it found by the process
of the agent (Kimi Code, Grok), and that follows the live marker of the agent when its session changes with `/new`. For Codex it is the thread of its last turn and for Antigravity
the conversation that the agent reports, see Several Codex or Antigravity agents in one folder below; until one is known, the session that the plugin opened in that tab stays. A session that runs in another terminal is not offered for a second restore. The name is the one that the IDE stores for the tab, the name that you gave it or its default
name, and not the title that the agent sets while it runs. The plugin keeps no working directory (the IDE restores that for the tab), no
command line, no argument, no title of a conversation and no text of a conversation. Only the tabs of the Terminal tool window are
counted and recorded: the IDE restores no terminal of the editor area, so the agent of such a terminal is not recorded, and a terminal
that moves to the editor area loses its record. The records are in the settings file of the plugin,
`aiAgentDashboard.xml` in the options folder of the IDE, on this machine only and not synchronised by Settings Sync: at most 100 records
for each project, and they are one more choice of a project for the limit of 200 projects, so a project that is forgotten loses its records
too. The IDE saves that file when the IDE window loses the focus, after a period without input, and when the IDE closes; after a crash the
plugin has what the IDE saved last, and a change that was made after that is lost.

**A session without a conversation has no record.** Claude Code names its session when it starts, but it keeps no transcript before the first
message, and `claude --resume` of such a session says that it found no conversation. So the plugin records the session of a Claude Code only
after the agent worked in that session (the title of the terminal showed the mark of work), as the tracker saw it, and a session that you
replaced with `/clear` or `/resume` has no record until the agent works in it again. An agent that a restore resumed keeps its record before
its first turn, because the session that was stored had a conversation. A terminal that runs Claude Code with no turn yet therefore is not offered
after a restart: there is nothing in it to restore.

**When a record goes.** A record is removed when the agent of that terminal ends while the IDE runs, because you quit it or closed the tab.
The records stay when the project or the IDE closes: the plugin stops changing a project's records when its closing starts, before the end
of the processes that follows is seen, so that the end of the processes is not taken for the end of the agents.

**When a record meets its tab.** The IDE restores the tabs only when the Terminal tool window is first shown, so until then every record
stays and nothing is offered, whatever the terminals look like. When the plugin has listed the restored tabs, each record is matched
with the tab that has its name and place, one time, and from then on it belongs to that terminal and not to a name or a number: when you
close another tab of the same name, the others keep their own sessions. A record that finds no tab is dropped. A record goes when its tab
is closed, when you start the tab yourself, and when an agent runs in that tab, which then has its own record. The tab that the IDE
starts itself when it restores the tabs is the first tab of the tool window, whatever is selected later, and it does not count as started by
you while only an idle shell runs in it; another tab that runs a shell when the plugin looks at the tabs was started by you. The order of the
tabs is read at the events of the tool window (a tab added, closed or selected), so a tab that you drag to another place is seen at the next
of them, as the IDE stores it then. An update of the plugin without a restart is not a restart: the
terminals keep running, nothing is offered, and the records are made again from the agents that run.

**The offer.** When the tabs that the IDE restored and did not start match the records, the plugin shows one notification
for the project, such as `3 agents can be restored`, with the action Restore Previous Sessions, once for each run of the project; it goes away when the
restore ran, when fewer agents can be restored than it says (it does not come back with another number), or when nothing is left to
restore. The same is in the first part of the context menu of a project row, Recently Closed (Restore All and one item for each agent, only while the
project has something to restore), and in the context menu of a terminal row, Restore Previous Session, visible only for a terminal that is not
started and has a record. A project that is not trusted has no restored tabs, so nothing is offered. Every project window has its own records
and its own offer, and the action of one project never touches another.

**What is restored, and with which command.** Only terminals of the Terminal tool window. The plugin shows the Terminal tool window if it
is hidden (without the keyboard focus), and takes the terminals one after another in the order of the tabs. For each terminal it checks
again that the offer still has it, selects its tab without the keyboard focus so that the IDE starts its shell, waits until the shell
integration of the IDE reports that the shell waits for a command, and then types the command line and runs it. The checks (the record still belongs to that tab, the tab is in the tool window, the shell
waits at a prompt and runs nothing) are made again after the last wait and in the same moment as the typing. A tab that you started
meanwhile is skipped, and so is a tab whose shell runs already, except the tab that the IDE started itself; a tab that you move to the editor
area meanwhile gets nothing. The record of a terminal is kept only for the turn in which the restore starts its tab, and it is let go when the
turn is skipped or its agent was waited for. A line is typed only when the
shell reports a prompt: a shell that reports none within five seconds, as a shell without the integration of the IDE or one that waits in a
startup script, is left alone, and the result tells so. It never types into a terminal whose shell does not run, that is not a plain shell,
or in which something runs already. When it is done it selects the tab that was selected before. The commands come from a fixed table, and no
other text is typed:

| Agent | With a session id | Without an id, when the plugin cannot tell |
|---|---|---|
| Claude Code | `claude --resume <session id>` | `claude --continue` |
| Codex | `codex resume <session id>` | `codex resume --last` |
| Gemini CLI | none | `gemini --resume` |
| Antigravity | `agy --conversation <session id>` | `agy --continue` |
| Kimi Code | `kimi -S <session id>` | `kimi --continue` |
| Grok | `grok -r <session id>` | `grok -c` |

An agent that had no session of its own before the restart is started anew, with the plain command of the agent (`claude`, `codex`, `gemini`, `agy`, `kimi`,
`grok`, or the program that you chose), and never as the latest session of the folder, which is not its session. The plugin tells it from the stores of the
agents: a stored session needs a message of the user, so an agent that showed its prompt only (Codex), had no conversation yet (Antigravity) or had no session
yet (Kimi Code) has no session in its folder that was active after the agent began. When the stores show one session of that agent that was active after it
began, the plugin takes it for the session of the agent, and the restore resumes it by its id, as for a session that the live marker of Kimi Code or Grok names.
This is read, off the event dispatch thread and read-only, for an agent whose working directory is the folder of the project and whose start time is known; the
directory is asked from the system once for each process. When several terminals run the same agent in the folder and a session was active after they began, the
plugin cannot tell which has it, and the restore continues the latest session of the folder only for one terminal of that agent, as below. The same holds for an
agent whose store the plugin does not read (Gemini CLI) and for an agent that runs in a folder other than the one of the project: nothing is known, and the log
names the agents that are continued by guess. A record that the plugin made when it saw the agent at work in its terminal is never a fresh start.
**Several Codex or Antigravity agents in one folder.** Codex and Antigravity keep no live marker, so the stores alone cannot tell which of several agents in one folder runs which
session. The plugin takes each terminal's own session from the agent's own files, as soon as the agent has worked in it, and the restore then resumes it by its id (the table below)
whatever else works in the folder:

- Codex: the read that decides the end of a turn (see [Grok and Codex: failed turns](#grok-and-codex-failed-turns)) also tells which thread the turn belongs to. A Codex that holds its own thread
  (one started with `-c` options) is tied to it by its process id. A plain `codex`, a client of the managed app server, is tied to the one thread of the folder whose turn began and ended at the moments at
  which the title of that terminal went to work and back to rest. Two or three Codex terminals in one folder with overlapping turns are told apart by when their turns end. The id is taken only when exactly
  one thread matches: terminals whose turns end together (within about two seconds) get no id from that turn, and neither does a terminal whose title was seen late. They keep what they had, and the next turn tries again.
- Antigravity: the title script of the plugin (see Antigravity above) gets the id of the conversation from the agent, and when the conversation of a terminal is a new one (after the first message, after `/new`,
  or when the user switches) it appends one line to the state file of that terminal's shell, which only the plugin reads. The line holds the process ids, the id and the time, and no text of the conversation. The
  plugin takes the conversation of the agent process of that terminal. A conversation that another terminal holds is never taken for a second one.

An id that is found this way is the session of the terminal for certain, and the guess from the stores (above) never replaces it. A terminal whose session cannot be found for certain gets no id and is restored as before.
Nothing is polled for this: it is one read for each turn (Codex), and a line that the script writes (Antigravity). A Codex that has had no turn yet, and an Antigravity that has had no message yet, have no id of their own.

An agent that was resumed by an id keeps that id in its record until it shows another session of its own, also when nothing was typed in it between two
restarts. The id is the one that the plugin resumed, or the one that stands in the arguments of the agent process (`claude --resume <id>`, `codex resume <id>`,
`agy --conversation <id>`, `kimi -S <id>`, `grok -r <id>`) when the user resumed it by hand; the arguments are read once for each process, and only an id of
the shape of that agent counts.

The commands without a session id continue the latest session of the directory of the tab, and they are used only when the terminal is the
only one of that agent in the project, because two terminals would open the same session. A terminal without a session id is not restored when another terminal of the project runs the same agent. It is not restored either, and nothing is started, while an agent of that kind runs in the project or is being opened there (for example, after New Session): the latest session of the folder can be the one that runs, and a session is never resumed twice. The result says so, and the agent can be restored when the other one has ended. A restore that is asked for while another one runs is queued and runs after it, with what is still on offer. An agent that was
started through a wrapper, an alias or with extra flags is restored with the plain command of the table. The session id is typed only when it has the shape of the agent's own id: a lower-case UUID, and `session_` and a UUID for Kimi Code. The command is typed into the shell of the terminal as you would type it, so the shell finds the program as it
finds it when you start the agent by hand in that terminal, in the same directory and with the same `PATH`, aliases and functions: a project
that changes `PATH` or defines an alias for `claude` changes what runs, exactly as for a manual start. The plugin stores no path of a program.
The action of the notification or of the menu is your consent for that project.

**The result.** One notification tells how many agents were restored and names each terminal that was not, with the reason. An agent counts as
restored only when the plugin found it running in that terminal, which it waits for up to ten seconds right after the line was typed, while
it takes the next tabs:
`Restored 3 agents`, or `Restored 2 of 3 agents`, with a line for each terminal that was not. The reasons are: several terminals run the same agent, the agent
cannot be restored, the tab did not start, the prompt was not verified (nothing was typed), the tab was used meanwhile, the terminal was
busy, an agent of that kind already runs in the project, the program chosen for the agent cannot be used, an IDE error, and `command sent, no agent found`. Where nothing was typed, the notification
shows the command line, `Run by hand: claude --resume <session id>`, for you to run in that terminal (with the program that you chose for the agent, when the shell of the tab is known). The record of a restored terminal stays,
and it is made again from the agent that the plugin finds in that terminal. The notifications are in the group AI Agent Dashboard: session restore
in Settings | Appearance & Behavior | Notifications. The offer is a sticky balloon: it stays until the user uses its action or closes it, as the notification of a
waiting agent does (the same limit of 300 seconds of use of the IDE applies, and the log keeps the offer then). The result closes its balloon after 10 seconds. If the project closes while a restore runs, the restore is cancelled and
nothing more is typed.

**Panes of the Terminal tool window.** The IDE brings back the tabs of a split Terminal tool window in one pane. The plugin remembers the panes (their
direction, their share, the tabs of each in order and the selected tab) and, in IDE 2026.2 and newer, builds them again once when the IDE has
restored the tabs, unless you arranged the tabs before that. No tab is closed, renamed or restarted for it, and the offer to restore agents is not affected.

## Build

Gradle runs on the JDK found on `PATH` or `JAVA_HOME`; Gradle 9.9.2 requires JDK 17 or newer. The
compile toolchain (JDK 25) is downloaded automatically.

```sh
./gradlew buildPlugin
```

The plugin zip is written to `build/distributions/ai-agent-dashboard-<version>.zip`.
Run `./gradlew check` to run the linter (ktlint) and the tests.

Before a release, run the release check:

```sh
./gradlew verifyPlugin
```

The plugin declares `since-build` 261 (IDE 2026.1) and no upper limit. It is compiled against the lowest
release that it supports, IntelliJ IDEA 2026.1.5.2 (build 261.27258.169), and it depends only on the platform and the
Terminal plugin. A plugin that is compiled against a newer platform can call members that an older one lacks, so the
build never compiles against a newer one. Where a member exists only in 2026.2 or later (the click of a system
notification, the lookup of the tab of a content, the recursive content listener), the plugin looks it up when it
runs and does without it in 2026.1; the code is in `TerminalPlatformCompat.kt` and `WaitAlerts.kt`.

`./gradlew test -PplatformVersion=2026.3.0.1` compiles the same sources against another IntelliJ IDEA and runs
the tests in it; the release workflow does this for the newest release. The plugin zip of a release is built without the property.

`verifyPlugin` runs the Plugin Verifier against IntelliJ IDEA 2026.1.5.2, 2026.2.5.1 and 2026.3.0.1, and against
WebStorm, PyCharm, PhpStorm and GoLand 2026.1.5.2 and 2026.3 (the builds are in `build.gradle.kts`). It lists compatibility problems and
reports whether the plugin can be enabled or disabled without an IDE restart. The task fails if
the plugin has compatibility problems or would need an IDE restart. The first run downloads the
IDEs and their bundled plugins, several GB of disk for each product. The pre-push hook does not run it.

The property `verifyIdes` limits the run to the named IDEs, separated by commas: `./gradlew verifyPlugin
-PverifyIdes=GO,WS:263,IU:262`. A name is a product code, which selects every release of the product, or a
product code and a release (261, 262 or 263), which selects one. The codes are IU (IntelliJ IDEA), WS (WebStorm),
PY (PyCharm), PS (PhpStorm) and GO (GoLand); the case does not matter. A name that is not in the list fails the
build. Without the property, all eleven IDEs are verified. The list is in `build.gradle.kts`.

## Install and update without an IDE restart

An IDE restart ends every terminal session, so AI Agent Dashboard is installed and updated
without one. This depends on how the plugin reaches the IDE.

### First install

Two ways load the plugin at once, without a restart, when no version of the plugin is installed:

- From disk: open Settings > Plugins, click the gear icon, choose Install Plugin from
  Disk, and select the zip file.
- From the plugin repository: add the repository as described in the next section and
  install the plugin from it.

### Update through the plugin repository

The build writes a local repository for this:

```sh
./gradlew buildPluginRepository
```

It builds the plugin and writes two files to `build/repository/`: the plugin zip and an
`updatePlugins.xml` that describes that zip. The id, version and `since-build` in the descriptor
are read from the plugin zip itself. The zip URL in the descriptor is relative to the descriptor.

A build made this way shows its version in the header of the tool window, next to the name
(`AI Agent Dashboard @ v1.3.7`), so that you can see which build is installed. The build that is
released to JetBrains Marketplace shows the name alone.

`./gradlew clean` deletes `build/repository/`, also when it is part of a longer command such as
`./gradlew clean check buildPlugin buildPluginRepository verifyPlugin`. Run
`buildPluginRepository` after `clean`, as in that command, or run it again afterwards. Without the
folder the IDE reports an error for the repository.

Add the repository to the IDE once:

1. Open Settings > Plugins, click the gear icon, choose Manage Plugin Repositories, and click the plus.
2. Paste the URL of the descriptor, for example
   `file:///path/to/ai-agent-dashboard/build/repository/updatePlugins.xml`. Use the absolute path of
   your checkout, with three slashes after `file:`. If the path has spaces or non-ASCII characters,
   percent-encode them (a space is `%20`). The dialog reads the repository at once and marks the row
   with an error if the IDE cannot read plugins from it. The IDE records this URL as the update source
   of the plugin, so if the checkout is moved, enter the new URL again.
3. Click OK.

To update:

1. Raise `version` in `build.gradle.kts`, then run `./gradlew buildPluginRepository` again.
2. Open Settings > Plugins > Installed. The plugin row has an Update button when the repository has a
   higher version. Click it, then OK. The IDE unloads the old version and loads the
   new one with no restart. The IDE log can show one warning, a few seconds after the update, that the
   class loader of the old version is still referenced; the IDE shows no Restart advised notification.
   The cause of the warning is not known.
   Help > Check for Updates is a second way; it first contacts the update service of
   the IDE and stops there if that fails.

Rules for the update:

- An update is applied at the next restart, not at once, when the IDE already has changes that wait
  for a restart, for example when another plugin was disabled in the same IDE session.
- The version must be strictly higher than the installed one. A rebuilt zip with the same version is
  never offered.
- The task `checkVersionIsNew`, which `buildPluginRepository` depends on, fails when the git tag
  `v<version>` already exists, so a released version cannot be rebuilt under the same number.
  The guard fails the build before the plugin zip and the repository are written; compile tasks that
  run earlier may already have run. It checks only local tags, so a tag that exists only on the remote
  is not seen. It needs a git checkout and `git` on `PATH`; without them it fails and says so.
- The IDE reads `updatePlugins.xml` again at each check, so there is nothing to refresh.
- If an IDE does not accept the `file:` URL, serve the folder over HTTP, for example with
  `python3 -m http.server --directory build/repository 8000`, and add
  `http://localhost:8000/updatePlugins.xml` instead.

### Update without the repository

Uninstall the plugin in Settings > Plugins, click Apply, and then use Install Plugin from Disk with the
new zip. Neither step needs a restart. This works only while the plugin row has no Restart
IDE button (see the next section).

### Never install from disk over an installed version

Do not use Install Plugin from Disk while any version of the plugin is installed, even a lower or the
same one. The IDE asks for a restart, and the plugin row shows only Restart IDE until the
restart. The IDE does not try to unload the old version, and it asks for a restart
whatever the version is. It also shows neither Update nor Uninstall on that row, and it
refuses a repository update until the restart. The IDE writes commands for its next
start, which delete the installed plugin folder and then unpack the chosen zip from its original
location. Keep the chosen zip in place
until the restart. If that zip is no longer at that location at the next start, the delete has already
run and the unpack fails, so the plugin can be missing after the restart. After such a restart, check the installed version in Settings >
Plugins. If the plugin is missing, there is no Update button, so install it again as in the first
install. If it is an old version, update it from the repository.

## Continuous integration and releases

On every pull request and on every push to `main`, GitHub Actions runs `./gradlew check buildPlugin`
(the linter, the tests and the plugin zip) in the job "Check and build", and the Plugin Verifier in
eleven more jobs, one per IDE: "Verify the plugin (IU:261)", "(IU:262)", "(IU:263)", "(WS:261)", "(WS:263)", and the
same two releases for PY, PS and GO. Each runs `./gradlew verifyPlugin -PverifyIdes=<product>:<release>`, so that a
runner holds the distribution of one IDE and not of eleven. These eleven jobs and the job "Tests in the newest IDE" run only in a public
repository; the release workflow runs the same checks in any case. The job "Tests in the newest IDE" runs the tests
against IDE 2026.3 (`-PplatformVersion`), because the job "Check and build" runs them in IDE 2026.1, and the plugin
takes another path in some places there. The plugin zip and the Plugin Verifier reports are kept as artifacts of the run. A newer run
of the same branch cancels the older one.

A release is the tag `v<version>` on a commit of the default branch (`main`), where `<version>` is the
`version` in `build.gradle.kts` (for example `v1.0.0`). To make one, raise `version` and get the change onto
`main`, then tag that commit and push the tag. The tag starts the release workflow, which checks the tag,
verifies the plugin against the supported IDEs, builds it, publishes a GitHub Release with the plugin zip
and `updatePlugins.xml`, and uploads the plugin to JetBrains Marketplace.

The release workflow starts with the job "Check the tag". It asks the GitHub API, without a checkout, whether the
tagged commit is on the default branch (`main`), and fails with a message if it is not, so that nothing of the
tagged commit runs before that. Then it checks the files out, and runs
`./gradlew checkVersionIsNew -PreleaseTag=v<version>`, so that a tag that does not match the version of the build
fails before any IDE is downloaded. Next the ten jobs "Verify the plugin (IU:262)", "(IU:263)", "(WS:261)" and so on verify the other
IDEs, and only the job "Build and publish the release" has a token that can write. It starts when all of
these have passed, and runs
`./gradlew checkVersionIsNew check buildPlugin verifyPlugin buildPluginRepository -PverifyIdes=IU:261`, so that its own
verifier checks IntelliJ IDEA 2026.1 only. It creates a GitHub Release
for the tag with two files: the plugin zip and `updatePlugins.xml`, the same two files that
`./gradlew buildPluginRepository` writes to `build/repository/` (see the plugin repository section above). On the
release run the tag exists already, so the workflow passes `-PreleaseTag=v<version>` to Gradle. The task
`checkVersionIsNew` then accepts the tag instead of rejecting it, but only if it equals `v<version>` of the build
and points at the checked-out commit; otherwise the run fails with a message that names the expected tag. Without
that property the guard works as described above.

When the release job has passed, the job "Publish to JetBrains Marketplace" uploads the same plugin zip to the
default (stable) channel of the Marketplace with the Gradle task `publishPlugin`. It does not build the plugin again.
It reads the token from the Actions secret `PUBLISH_TOKEN` of the repository and fails with a message if the secret is
empty. JetBrains reviews every update before it is public. If the upload fails, run the job again, or upload the zip of
the GitHub Release on the plugin page of the Marketplace by hand.

The descriptor refers to the zip by a relative URL, so to use a release as a plugin repository, download
both files into one folder and add the `file:` URL of that `updatePlugins.xml` as described above.

### Protect release tags

The `v*` tags of this repository are protected by a tag ruleset: only the release maintainers may create, update or
delete them, and a force push cannot move them. Without it, anyone who can push tags could tag their own commit with
a matching version in `build.gradle.kts` and change the workflow in that commit to skip the check that the commit is
on `main`, and the release would publish their plugin build. The default branch has a ruleset of its own: only the
release maintainers may push to it, and it cannot be deleted or rewritten by a force push.

A fork that publishes its own releases needs the same protection: in the repository settings under Rules, create a
tag ruleset that targets `v*`, enable the rules that restrict creations, updates and deletions and block force
pushes, and add the release maintainers as the only bypass actors.

## Git hook

The repository has a pre-push hook in `.githooks/pre-push` that runs the linter and the
tests. After a fresh clone, enable it once:

```sh
git config core.hooksPath .githooks
```

## Author

Created and maintained by [Mykola Maksymenko](https://www.linkedin.com/in/nick-maximenko/).

## License

The plugin is licensed under the Apache License 2.0. See the [LICENSE](LICENSE) file.

Copyright 2026 Mykola Maksymenko
