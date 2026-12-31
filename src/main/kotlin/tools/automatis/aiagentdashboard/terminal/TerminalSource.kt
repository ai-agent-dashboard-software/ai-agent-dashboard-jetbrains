package tools.automatis.aiagentdashboard.terminal

import tools.automatis.aiagentdashboard.harness.ShellKind
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Color
import java.awt.Component
import java.nio.file.Path
import javax.swing.Icon
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The terminals of one project as the IDE has them, free of IDE types.
 *
 * Every callback can run on any thread. A source and its handles call their listeners without holding a lock, so
 * a listener can call back into the source. Every registration returns an [AutoCloseable] that removes it; closing
 * it twice does nothing.
 */
interface TerminalSource {
    /** The terminals that exist now, in the order in which they were created. */
    fun terminals(): List<TerminalHandle>

    /**
     * Calls [listener] for each terminal that appears from now on. It can report a terminal that the source
     * reported before, for example one that returns to the tool window from the editor area; the listener tells
     * the terminals apart by handle identity.
     */
    fun onTerminalAppeared(listener: (TerminalHandle) -> Unit): AutoCloseable

    /**
     * Calls [listener] once, on the event dispatch thread, when the tabs of the Terminal tool window that the IDE restored are all
     * listed, so that a tab that is not among the terminals of the source is not coming any more. The IDE restores the tabs of a project
     * when the Terminal tool window is first shown, and not before, so until then the source lists no restored tab and this does not
     * call. It is called one turn of the event queue after the tool window was shown, after the IDE has added the tabs, and on a
     * later turn when the tool window is shown already when the source starts. It is never called for a project that is not trusted,
     * where the IDE restores no tab, and not when the source has ended. The tabs that the IDE restores in the editor area are not among
     * the tabs of this call, they appear one by one when their editor tab is shown.
     *
     * The listener gets the terminal of the tab that the IDE started itself, or null. When the IDE restores the tabs of a tool window that had
     * none, it selects the first tab, and that starts its session without the user; the first tab is that one, whatever is selected later. A
     * source that saw the restoration says so only when that tab is still the selected one, and a source that attached later says the first tab
     * and leaves it to the caller to take it only if it runs an idle shell. The selection at the time of the call is never the answer.
     */
    fun onTabsListed(listener: (selected: TerminalHandle?) -> Unit): AutoCloseable

    /**
     * Runs [block], the restore of agents, with the Terminal tool window shown and the tab that is selected now kept: the tool window is
     * shown first when it is hidden, without moving the keyboard focus into it, because the IDE starts the session of a tab only while
     * the tab is shown; and when [block] ends, also when it is cancelled or fails, the tab that was selected before is selected again,
     * once, without moving the keyboard focus. Call it on the event dispatch thread.
     */
    suspend fun <T> restoring(block: suspend () -> T): T

    /**
     * Opens a new tab of the Terminal tool window of the project, whose shell starts in [directory], names the tab [name], shows the tool
     * window and selects the tab, with the keyboard focus: the user asked for the tab. The name is the user-defined name of the tab, which the
     * user can change as usual, and it is never part of a command line. Returns the terminal of the tab, or null when the IDE gives none, for
     * example after the source ended. Call it on the event dispatch thread. The IDE builds the terminal in a later turn of the event queue, see
     * [PlatformCall], and this suspends until it did.
     */
    suspend fun openTab(
        directory: Path,
        name: String,
    ): TerminalHandle?

    /**
     * The panes of the Terminal tool window, or null for a source that has none or cannot read and change them on this IDE. A source
     * that answers null leaves the layout of the tool window as the IDE made it.
     */
    val panes: ToolWindowPanes? get() = null
}

/**
 * The panes of the Terminal tool window as a tree: a pane with its tabs, or a split of two such trees. A tab is the handle of its terminal.
 * Only the terminals of the source are in it, so a tab of another plugin in the tool window is not.
 */
sealed interface PaneNode

/** A pane: its [tabs] in the order of its tab row, and the [selected] one, which is one of them, or null. */
class PaneTabs(
    val tabs: List<TerminalHandle>,
    val selected: TerminalHandle?,
) : PaneNode

/** A split: [vertical] says that [first] is above [second], otherwise it is on the left. [proportion] is the share of [first]. */
class PaneSplit(
    val vertical: Boolean,
    val proportion: Float,
    val first: PaneNode,
    val second: PaneNode,
) : PaneNode

/**
 * What the plugin reads and does with the panes of the Terminal tool window. Every call is made on the event dispatch thread. The calls that can
 * make the platform build a terminal, which are the ones that suspend, are made by the event queue and not by the plugin (see [PlatformCall]), each
 * after the one before it, and they return when the call was made. A call that
 * cannot do what it was asked says so with false or null and changes nothing more than it did; none throws for that.
 */
interface ToolWindowPanes {
    /** The panes as they are now, or null when the tool window has no content or the panes cannot be read. A tool window of one pane is a [PaneTabs]. */
    fun read(): PaneNode?

    /**
     * Why the last [read] gave null for a window that has panes, in one line: the step at which it gave up and the shape of the components of the panes,
     * with class names and counts and no name of a tab, a path or a text; or null when the last read gave a result or the window has no content.
     */
    fun unreadableBecause(): String? = null

    /**
     * Makes a new pane for [tab] beside the pane that holds it: below it when [vertical], at its right otherwise. [tab] leaves the pane
     * with its shell running, and the other tabs of the pane stay where they are. False when the pane has no other tab or the IDE does not split.
     * The IDE selects the tab, which starts the shell of a tab that is not started, and may move the keyboard focus to it.
     */
    suspend fun splitOff(
        tab: TerminalHandle,
        vertical: Boolean,
    ): Boolean

    /**
     * Moves [tab] into the pane that holds [into], to the place [index] of its tab row, with its shell running. The tab is not selected. False
     * when the move would leave the pane of [tab] without a tab, or when a tab is not in the tool window.
     */
    suspend fun move(
        tab: TerminalHandle,
        into: TerminalHandle,
        index: Int,
    ): Boolean

    /** Sets the share of the split in which the panes of [a] and of [b] are on different sides, the innermost one that has them both. */
    fun setProportion(
        a: TerminalHandle,
        b: TerminalHandle,
        proportion: Float,
    ): Boolean

    /** Selects [tab] in its pane, without moving the keyboard focus. */
    suspend fun select(tab: TerminalHandle): Boolean

    /**
     * Calls [listener] after the panes may have changed: a tab came, went or moved, another tab was selected, or a split moved its divider. It can
     * call more often than that, also for a change that a call of this interface made, and the caller reads the panes again.
     */
    fun onChanged(listener: () -> Unit): AutoCloseable
}

/**
 * How a tab looks before its name: its [icon], whether the tab shows it ([shown]) and whether a tab that is not selected shows it faded
 * ([faded]). Null for one of the two says that nobody decided it, and the IDE then shows no icon, and fades the one that it shows.
 */
data class TabLook(
    val icon: Icon?,
    val shown: Boolean?,
    val faded: Boolean?,
)

/**
 * A tab of the Terminal tool window, as far as the plugin changes its look. Every call is made on the event dispatch thread. What the plugin
 * sets stays in the tab when the plugin is unloaded, so whoever sets it puts back what was there.
 */
interface TerminalTab {
    /** Whether it is the tab that its pane shows. */
    val isSelected: Boolean

    /** Whether the IDE let go of the tab, or lets go of it with its project: nothing is set in it any more. */
    val isGone: Boolean

    var look: TabLook

    /** The colour over the background of the tab, or null for none. */
    var colour: Color?

    /**
     * Calls [listener] at once after the icon of the tab changed, whoever set it, so also for a change that the caller made. One setting of
     * [look] can call it more than once. The tab holds the listener until the result is closed, also when the tab is gone.
     */
    fun onIconChanged(listener: () -> Unit): AutoCloseable
}

/**
 * One terminal. The source returns the same handle object for the same terminal for its whole life. A restored
 * tab keeps its handle when it starts its shell, and a tab that moves to the editor area and back keeps it too.
 */
interface TerminalHandle {
    /** The label of the terminal tab. */
    val title: String

    /**
     * The name that the IDE stores for the tab and gives it again when it restores the tab after a restart: the name that the user gave
     * the tab, or else the default name of the tab. It is not the label: the label shows the title that the program in the terminal set
     * while a command runs (the setting Show application title is on by default), and a tag, and the IDE stores neither. For a restored
     * tab that is not started it is the name of the tab. Empty for a closed terminal.
     */
    val tabName: String

    /**
     * Whether the terminal is a tab of the Terminal tool window, as against a terminal in the editor area. A terminal that moves to the editor
     * area and back changes it, and the change is reported to [onChanged]. The IDE restores the tabs of the tool window only: the places
     * of the agents are counted among them, see [tabName].
     */
    val inToolWindow: Boolean get() = tabPosition >= 0

    /**
     * The place of the terminal among the tabs of the Terminal tool window, from 0 in the order of its content manager, which is the order
     * of the tabs that the user sees and that the IDE stores and restores; -1 for a terminal that is no tab of the tool window. It is not the
     * order in which the source found the terminals. It is read where the content manager is read, on the event dispatch thread, at each
     * event of the tool window (a tab added, removed or selected) and when the tabs are listed, so a tab that the user dragged to another
     * place is seen at the next such event, as the IDE stores it then. A change is reported to [onChanged].
     */
    val tabPosition: Int

    /**
     * The tab of the terminal in the Terminal tool window, or null for a terminal that has none: one in the editor area and a closed one. It is
     * null too where the IDE can copy the look of a tab to a place in which the plugin cannot put back what was there. It is
     * the same tab, by equality, as long as the terminal keeps it, also in another pane. Must be called on the event dispatch thread.
     */
    val tab: TerminalTab? get() = null

    val state: TerminalState

    /**
     * Whether a command ran in the shell of the terminal and ended, as the shell integration of the IDE reports it. It is set once and not
     * cleared while the terminal lives; false for a terminal without a shell integration, for which nothing is known. A change is reported
     * to [onChanged].
     */
    val commandRan: Boolean

    /**
     * The title that the program in the terminal set, apart from the title that the user gave the tab; empty when the program
     * set none, and for a terminal without a view. The text is controlled by the program: it is read each time and never kept,
     * and a reader looks at its first characters only.
     */
    val applicationTitle: String

    /**
     * The process id of the shell that runs in the terminal, or null while the terminal is not started, after the
     * shell exited, and when the shell runs elsewhere, for example in a container.
     */
    val shellPid: Long?

    /**
     * The kind of the shell that runs in the terminal, which decides how the path of a program is quoted in a line that is typed there; unknown
     * for a terminal that is not started, whose shell the IDE did not report, and for a shell that the plugin does not know how to quote for.
     */
    val shellKind: ShellKind get() = ShellKind.UNKNOWN

    /**
     * Whether the terminal is a plain shell of the IDE, a tab of the Terminal tool window, whose session runs and whose shell integration says
     * that it waits for a command now. False for a terminal that is not started, that runs an agent or another program, that has no shell
     * integration, and for one whose state is not known. It reads what the terminal has now and waits for nothing, so it can be called on any
     * thread, and the answer can be old when the caller acts on it: [sendToEmptyPrompt] asks again.
     */
    val atPrompt: Boolean get() = false

    /**
     * The directory in which the shell of the terminal is now, as its shell integration reports it, or null when that is not known, as for a
     * shell without the integration. It is the text that the shell reported, in the notation of the machine where the shell runs, which
     * need not be a path of this machine.
     */
    val currentDirectory: String? get() = null

    /**
     * The component of the view of the terminal, or null for a terminal without a view. The component is in the hierarchy of the window
     * only while the terminal is shown: the tab of a terminal that is not the selected one of its tab row is not. Must be called on the
     * event dispatch thread.
     */
    val viewComponent: Component?

    /**
     * Whether [component] is the view of the terminal or inside it, so that the terminal has the keyboard focus when the
     * component has it. False for a terminal without a view. Must be called on the event dispatch thread.
     */
    fun holds(component: Component): Boolean

    /** Calls [listener] after [title], [applicationTitle], [state] or [shellPid] changed. */
    fun onChanged(listener: () -> Unit): AutoCloseable

    /**
     * Calls [listener] after the title that the program set, [applicationTitle], changed. It is not called for a change of the name of the
     * tab, of [state] or of [shellPid], and it is called before the listeners of [onChanged] are called for the same change. It keeps no
     * text of the title, only two numbers that stand for it (its length and its hash), so any change of the title is announced, and a
     * hash collision of two titles of the same length is not.
     */
    fun onTitleChanged(listener: () -> Unit): AutoCloseable

    /**
     * Calls [listener] once when the terminal is closed for good. A move to the editor area is not a close. When
     * the terminal is already closed, calls it at once.
     */
    fun onClosed(listener: () -> Unit): AutoCloseable

    /**
     * The name that the Rename action of the terminal tab offers for editing: the name that the user gave the tab, or else the title that
     * the program set, or else the default name, without the tag that the tab adds to it. It can differ from [title], which is the label
     * the tab shows. Null for a terminal without a view, a restored tab that is not started, which has no title to change, and for a closed
     * terminal. The text can be set by a program: it is read each time and never kept. Call it on the event dispatch thread.
     */
    fun nameToEdit(): String?

    /**
     * Gives the terminal tab the user-defined name [name], which is what the Rename action of the tab does: the platform shows the
     * name in the tab, in the editor tab of a terminal that was moved to the editor area, and reports it to [onChanged], so the handle
     * keeps no copy of it. A name that the user set wins over the title that the program sets, until it is changed again. The caller
     * gives a name that it checked: this does not trim or bound it. Does nothing for a terminal without a view and for a closed
     * terminal. Call it on the event dispatch thread.
     */
    fun rename(name: String)

    /**
     * Brings the terminal to the user: selects its tab where it is and moves the keyboard focus into it. Must be
     * called on the event dispatch thread. The selection happens in a later turn of the event queue, see [PlatformCall], and does nothing
     * then when the terminal is closed by that time.
     *
     * Known limit: a restored terminal that is not started and sits in the editor area has neither a tab in the
     * tool window nor a view, so there is nothing to select and focus, and this does nothing for it.
     */
    fun focus()

    /**
     * Starts the shell of a restored tab that is not started: selects its tab without moving the keyboard focus, so that the IDE starts
     * the session, and waits until the shell runs, for at most [limit]. The answer tells who started it: [StartResult.STARTED] when it was not
     * started and now runs, [StartResult.WAS_RUNNING] when it ran already (the restore does not take such a tab, unless it is the one that
     * the IDE started itself), and [StartResult.FAILED] for a terminal that is closed or exited, and when the shell did not start in time. Call it
     * on the event dispatch thread, in [TerminalSource.restoring].
     */
    suspend fun start(limit: Duration): StartResult

    /**
     * Waits until the shell of the running terminal reports that it waits for a command (the shell integration of the IDE says so), for at
     * most [limit]. True only with that report. False when the shell integration told nothing in that time, as for a shell that has none, or
     * told that a command runs or that the prompt is not ready yet: the prompt is then not verified, and nothing may be sent.
     */
    suspend fun awaitPrompt(limit: Duration): Boolean

    /**
     * Types [commandLine] at the prompt of the shell and runs it. Sends nothing, and returns false, unless [stillAllowed] says so and the
     * terminal is a tab of the Terminal tool window and a plain shell of the IDE whose session runs, whose shell integration says now that the
     * prompt is ready, and in which nothing runs: the session is not running, the process is not a shell, the shell integration is missing or
     * says that a command runs or that the prompt is not ready, or the shell has a child process. A line is never sent on a guess.
     *
     * The invariant: there is no suspension point between the last check and the send. The question whether the shell has a child process is
     * the one check that suspends, and after it returns every other check, [stillAllowed] included, is made again, and the line is sent in the
     * same turn of the event dispatch thread. Call it on that thread.
     *
     * @param stillAllowed whether the caller still wants the line typed into this terminal, for example that its record is bound to it
     */
    suspend fun send(
        commandLine: String,
        stillAllowed: () -> Boolean,
    ): Boolean

    /**
     * Types [commandLine] at the prompt as [send] does, and sends nothing, and returns false, also when something is typed at the prompt
     * already, or when that cannot be told: the text that the user typed must be neither run nor lost, and the line would be added to it.
     * The text is read in the same turn of the event dispatch thread in which the line is sent. Call it on that thread.
     */
    suspend fun sendToEmptyPrompt(
        commandLine: String,
        stillAllowed: () -> Boolean,
    ): Boolean = false
}

/** Who started the shell of a restored tab, see [TerminalHandle.start]. */
enum class StartResult { STARTED, WAS_RUNNING, FAILED }

/**
 * The limits of the restore.
 *
 * @param sessionStart how long to wait for the session of a restored tab to run after its tab was selected
 * @param shellIntegration how long to wait for the shell integration of the IDE to tell that the shell waits for a command; the shell
 * is not given a line without that report
 * @param harnessFound how long to wait, after a line was sent, for the tracker to find the agent in that terminal: the processes under
 * the shells are read every 3 seconds, so this is three passes and a margin for the agent to start
 */
internal data class RestoreTimings(
    val sessionStart: Duration = 15.seconds,
    val shellIntegration: Duration = 5.seconds,
    val harnessFound: Duration = 10.seconds,
)
