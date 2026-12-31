package tools.automatis.aiagentdashboard.terminal

import kotlinx.coroutines.CompletableDeferred
import tools.automatis.aiagentdashboard.agent.AgentTitle
import tools.automatis.aiagentdashboard.harness.ShellKind
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Color
import java.awt.Component
import java.nio.file.Path
import javax.swing.JComponent
import javax.swing.SwingUtilities
import kotlin.time.Duration

/**
 * A [TerminalSource] that the test drives by hand. It counts the registrations that are open, so a test can check
 * that the tracker released all of them.
 */
class FakeTerminalSource : TerminalSource {
    private val terminals = mutableListOf<FakeTerminal>()
    private val appearListeners = mutableListOf<(TerminalHandle) -> Unit>()
    private val tabsListedListeners = mutableListOf<(TerminalHandle?) -> Unit>()
    private val registrations = RegistrationCounter()

    /** The panes of the tool window that the source gives, or null for a source that has none. */
    override var panes: ToolWindowPanes? = null

    /** What the restore did to the source, in order: the shown tool window and the kept selection are the source's work. */
    val restoreEvents = mutableListOf<String>()

    /** The number of registrations on the source and on its terminals that nobody has closed yet. */
    val openRegistrations: Int get() = registrations.open + terminals.sumOf { it.openRegistrations }

    override fun terminals(): List<TerminalHandle> = terminals.toList()

    override fun onTerminalAppeared(listener: (TerminalHandle) -> Unit): AutoCloseable = registrations.add(appearListeners, listener)

    override fun onTabsListed(listener: (TerminalHandle?) -> Unit): AutoCloseable = registrations.add(tabsListedListeners, listener)

    override suspend fun <T> restoring(block: suspend () -> T): T {
        restoreEvents += "shown"
        try {
            return block()
        } finally {
            restoreEvents += "selection kept"
        }
    }

    /** The tabs that were opened by [openTab], as the directory and the name that were asked for, in order. */
    val openedTabs = mutableListOf<Pair<Path, String>>()

    /** What [openTab] gives: the terminal of the new tab, or null for a source that has none. */
    var tabToOpen: (Path, String) -> FakeTerminal? = { _, name -> FakeTerminal(name) }

    override suspend fun openTab(
        directory: Path,
        name: String,
    ): TerminalHandle? {
        openedTabs += directory to name
        return tabToOpen(directory, name)?.also { appear(it) }
    }

    /** The IDE restored the tabs of the Terminal tool window: the listeners are told, with the terminal that the IDE selected and started. */
    fun listTabs(selected: FakeTerminal? = null) {
        tabsListedListeners.toList().forEach { it(selected) }
    }

    /** Terminals that exist before the tracker starts. */
    fun existing(vararg existing: FakeTerminal) {
        terminals += existing
    }

    /** A terminal is created while the tracker follows the source. */
    fun appear(terminal: FakeTerminal) {
        if (terminal !in terminals) terminals += terminal
        appearListeners.toList().forEach { it(terminal) }
    }
}

class FakeTerminal(
    title: String,
    state: TerminalState = TerminalState.RUNNING,
    shellPid: Long? = null,
) : TerminalHandle {
    private val changedListeners = mutableListOf<() -> Unit>()
    private val titleListeners = mutableListOf<() -> Unit>()
    private val closedListeners = mutableListOf<() -> Unit>()
    private val registrations = RegistrationCounter()
    private var closed = false

    /** The registrations on the terminal and on its tab that nobody has closed yet. */
    val openRegistrations: Int get() = registrations.open + (ownTab?.openRegistrations ?: 0)

    /** How many times the tracker asked the terminal to take the focus. */
    var focusCount = 0
        private set

    override var title: String = title
        set(value) {
            field = value
            changed()
        }

    override var state: TerminalState = state
        private set

    /** The name that the IDE stores for the tab, or null while it is the label, which is what most tests mean. */
    var storedName: String? = null
        set(value) {
            field = value
            changed()
        }

    override val tabName: String get() = storedName ?: title

    /** The place among the tabs of the Terminal tool window, in the order of its tabs; -1 for a terminal of the editor area. */
    override var tabPosition: Int = 0
        set(value) {
            field = value
            changed()
        }

    /** Whether a command ran in the shell of the terminal, as the shell integration reports: it is set once and never cleared. */
    override var commandRan: Boolean = false
        set(value) {
            field = value
            changed()
        }

    /** The kind of the shell of the terminal, which decides how a path is quoted in the line that is sent. */
    override var shellKind: ShellKind = ShellKind.UNKNOWN

    /** When set, the shell kind becomes known only when the shell reports its prompt, as the start options of the real terminal do. */
    var shellKindWhenPromptReported: ShellKind? = null

    /** Whether the tab starts its shell when the restore selects it. A tab that does not start is waited for to the limit. */
    var startsWhenSelected = true

    /** Whether the shell integration tells that the shell waits for a command when the restore asks. */
    var promptReady = true

    /** Whether something runs in the shell, so that nothing is sent to it. */
    var busy = false

    /** Set to make the IDE fail when a command line is sent. */
    var sendFails: RuntimeException? = null

    /** The limits that the restore passed, in order: the start, and the wait for the prompt. */
    val limitsAsked = mutableListOf<Duration>()

    /** The command lines that were sent to the shell, in order. */
    val sent = mutableListOf<String>()

    /** When set, the start of the terminal waits for it, which is a tab that does not come up. */
    var startGate: CompletableDeferred<Unit>? = null

    /** When the restore asked for the prompt and when it sent, as the time of the test, to see the delay between them. */
    var askedForPromptAt = 0L
    var sentAt = 0L

    /** The order in which the restore started terminals and sent to them, over all fakes of a test, as `start title` and `send title`. */
    var journal: MutableList<String>? = null

    /** The process id that the shell gets when the restore starts the tab, so that a detection pass can find an agent under it. */
    var shellPidWhenStarted: Long? = null

    override suspend fun start(limit: Duration): StartResult {
        limitsAsked += limit
        journal?.add("start $title")
        startGate?.await()
        return when {
            state == TerminalState.RUNNING -> {
                StartResult.WAS_RUNNING
            }

            state == TerminalState.NOT_STARTED && startsWhenSelected -> {
                start(title)
                shellPidWhenStarted?.let { shellPid = it }
                StartResult.STARTED
            }

            else -> {
                StartResult.FAILED
            }
        }
    }

    /** What happens while the restore waits for the prompt, as a change that the user makes meanwhile. */
    var whileWaitingForPrompt: () -> Unit = {}

    override suspend fun awaitPrompt(limit: Duration): Boolean {
        limitsAsked += limit
        whileWaitingForPrompt()
        askedForPromptAt = System.nanoTime()
        if (promptReady) shellKindWhenPromptReported?.let { shellKind = it }
        return promptReady
    }

    /** What happens while the shell is asked whether something runs in it: a change that the user makes meanwhile. */
    var duringChildQuery: () -> Unit = {}

    override suspend fun send(
        commandLine: String,
        stillAllowed: () -> Boolean,
    ): Boolean = sendChecked(commandLine, stillAllowed, emptyPromptOnly = false)

    override suspend fun sendToEmptyPrompt(
        commandLine: String,
        stillAllowed: () -> Boolean,
    ): Boolean = sendChecked(commandLine, stillAllowed, emptyPromptOnly = true)

    /** Whether the user typed something at the prompt, which a line that goes to an empty prompt must not be added to. */
    var typedAtPrompt = false

    /** The directory that the shell integration reports, or null while it reports none. */
    override var currentDirectory: String? = null

    override val atPrompt: Boolean get() = ready { true } && promptReady

    private fun sendChecked(
        commandLine: String,
        stillAllowed: () -> Boolean,
        emptyPromptOnly: Boolean,
    ): Boolean {
        sendFails?.let { throw it }
        if (!ready(stillAllowed)) return false
        duringChildQuery()
        // As the real terminal does: everything is asked again after the question that suspends, and the line goes in the same turn.
        if (!ready(stillAllowed)) return false
        if (emptyPromptOnly && (typedAtPrompt || !promptReady)) return false
        journal?.add("send $title")
        sentAt = System.nanoTime()
        sent += commandLine
        return true
    }

    private fun ready(stillAllowed: () -> Boolean) = stillAllowed() && state == TerminalState.RUNNING && !busy && inToolWindow

    // The title that the program set: any change of it is announced to the title listeners as the real terminal does, by the same
    // fingerprint, and a change of the tab name (title) is not.
    override var applicationTitle: String = ""
        set(value) {
            val before = AgentTitle.fingerprintOf(field)
            field = value
            if (AgentTitle.fingerprintOf(value) != before) titleListeners.toList().forEach { it() }
            changed()
        }

    override var shellPid: Long? = shellPid
        set(value) {
            field = value
            changed()
        }

    override fun onChanged(listener: () -> Unit): AutoCloseable = registrations.add(changedListeners, listener)

    override fun onTitleChanged(listener: () -> Unit): AutoCloseable = registrations.add(titleListeners, listener)

    override fun onClosed(listener: () -> Unit): AutoCloseable {
        if (closed) {
            listener()
            return AutoCloseable {}
        }
        return registrations.add(closedListeners, listener)
    }

    override fun focus() {
        focusCount++
    }

    /** The names that were given to the terminal, in order. A rename sets the title, as the platform does through the listener of the title. */
    val renamedTo = mutableListOf<String>()

    /** The name that the terminal offers for editing, or null while it has no view. A terminal that was not started has none. */
    override fun nameToEdit(): String? = title.takeIf { state != TerminalState.NOT_STARTED }

    override fun rename(name: String) {
        renamedTo += name
        title = name
    }

    /** The view of the terminal, or null while it has none. */
    var view: JComponent? = null

    override val viewComponent: Component? get() = view

    /** The tab of the terminal, which the source gives while the terminal is in the tool window; null for one that has no tab yet. */
    var ownTab: FakeTab? = null

    override val tab: TerminalTab? get() = ownTab?.takeIf { inToolWindow }

    override fun holds(component: Component): Boolean = view?.let { SwingUtilities.isDescendingFrom(component, it) } == true

    /** A pending tab gets its terminal view: the same handle now runs a shell. */
    fun start(title: String) {
        state = TerminalState.RUNNING
        this.title = title
    }

    /** The shell exited while the tab stays open. A terminal that exited has no shell process. */
    fun exit() {
        state = TerminalState.EXITED
        shellPid = null
    }

    /** The terminal is closed for good. */
    fun close() {
        closed = true
        closedListeners.toList().forEach { it() }
    }

    private fun changed() {
        changedListeners.toList().forEach { it() }
    }
}

/** A tab that remembers what was set in it: every setting lays the tab row of the IDE out again, so a test counts them. */
class FakeTab(
    look: TabLook = TabLook(null, null, null),
) : TerminalTab {
    override var isSelected = false
    override var isGone = false

    private val iconListeners = mutableListOf<() -> Unit>()
    private val registrations = RegistrationCounter()

    /** The number of listeners of the icon that nobody has closed yet. */
    val openRegistrations: Int get() = registrations.open

    var looksSet = 0
        private set
    val coloursSet = mutableListOf<Color?>()

    override var look: TabLook = look
        set(value) {
            val before = field
            field = value
            looksSet++
            if (value.icon != before.icon) iconListeners.toList().forEach { it() }
        }

    override var colour: Color? = null
        set(value) {
            field = value
            coloursSet += value
        }

    override fun onIconChanged(listener: () -> Unit): AutoCloseable = registrations.add(iconListeners, listener)
}

private class RegistrationCounter {
    var open = 0
        private set

    fun <T> add(
        into: MutableList<T>,
        item: T,
    ): AutoCloseable {
        into += item
        open++
        var released = false
        return AutoCloseable {
            if (!released) {
                released = true
                into -= item
                open--
            }
        }
    }
}
