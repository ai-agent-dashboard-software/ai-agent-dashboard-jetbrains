package tools.automatis.aiagentdashboard.model

import com.intellij.ide.ActivityTracker
import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tools.automatis.aiagentdashboard.RowPresentation
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.history.AgentSession
import tools.automatis.aiagentdashboard.history.ProjectSessionHistory
import tools.automatis.aiagentdashboard.history.SessionHistory
import tools.automatis.aiagentdashboard.notification.FrameFlashes
import tools.automatis.aiagentdashboard.notification.RowFlasher
import tools.automatis.aiagentdashboard.notification.RowFlashers
import tools.automatis.aiagentdashboard.notification.RowFlashes
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import tools.automatis.aiagentdashboard.terminal.AiAgentDashboardTerminalService
import tools.automatis.aiagentdashboard.terminal.RestoreGuard
import tools.automatis.aiagentdashboard.terminal.SessionPlace
import tools.automatis.aiagentdashboard.terminal.TerminalHandle
import tools.automatis.aiagentdashboard.window.ProjectWindows
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.beans.PropertyChangeListener
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JComponent
import javax.swing.JPopupMenu
import javax.swing.JRootPane
import javax.swing.MenuSelectionManager
import javax.swing.SwingUtilities
import kotlin.time.Duration

/**
 * The open projects of this IDE, shared by every project window.
 *
 * The service lists the projects that are already open when it is created, so a plugin loaded into a running
 * IDE shows them without a restart. Later the project activity and the close listener keep the list current.
 * Whenever the service lists a project, it also starts the terminal tracking of that project, so the terminals of
 * every open project appear whichever project window creates the service. Starting is idempotent: the scan and the
 * activity can both list the same project.
 * The service also keeps what the user collapsed or expanded, so that every project window shows the same:
 * the ids of the collapsed projects. It starts from the state that is stored
 * across IDE restarts and writes every change to it. A project that closes keeps its collapsed id, because an IDE
 * restart closes and opens every project, and a project that opens again appears as the user left it.
 * Focus Mode is kept in the same way.
 * The service keeps the order of the projects in the same way, so that every project window shows the same order: the
 * projects that the user ordered come first, in that order, and the others follow, sorted by name. The stored order lists
 * every project that was open when the user changed the order, also those that are closed now, so that a project that
 * opens again returns to its place; a project that was not in the list when the user changed the order is after the
 * others. A hidden project keeps its place in the order.
 * The service keeps the order of the terminals of each project in the same way, so that every project window
 * shows the same order. The order of the session is kept by the terminals themselves, see [TerminalOrder]. The IDE gives a
 * terminal no identity that survives a restart, so what is stored for the next start is a list of terminal names, which only
 * seeds the order when a terminal first appears. The list that a session works with is owned by [TerminalOrder] in memory, read
 * once from the state; the state is a copy of it, made after the live list is published. The service stores the list only when the user moves a terminal, when it
 * becomes the names of the live terminals of the project in their new order followed by the entries that no terminal has
 * taken in this session, and when a terminal is renamed, when its entry is renamed with it. It never stores a list that it
 * made from the terminals that are known at some moment otherwise, so the terminals that appear one by one after an IDE
 * restart, and the terminals that go away when a project or the IDE closes, leave the stored list as it is. A move keeps the
 * entries of the terminals that have not appeared yet, which may be tabs that the IDE has not shown, and removes the entries
 * of the terminals that were live in this session and are closed. The list has at most [MAX_STORED_TERMINAL_NAMES] names of at most [MAX_STORED_TERMINAL_NAME_LENGTH] units.
 * The service keeps the minimized flag of every listed project current. It asks the windows of the IDE for it on the
 * event dispatch thread, after it listed a project and whenever a window changes its state. A project without a window
 * is not minimized.
 * The service keeps which terminal has the keyboard focus, as the id of its project and its own id: the terminal whose
 * component holds the focus owner of the IDE, in any project window, in the Terminal tool window or in the editor area. No
 * terminal is marked while the focus owner is something else or none, for example when another application is active; the
 * mark comes back when a terminal gets the focus again. A terminal that already holds the focus when its project's terminals
 * are first listed is marked at once. It is not stored across IDE restarts. It goes away when the terminal closes or its
 * project closes. The service listens to the focus owner of the keyboard focus manager until the platform disposes it.
 * The service keeps a second terminal for Focus Mode in the same way, [listedForFocus]: the terminal that has the focus, and the
 * same terminal while the focus is inside a AI Agent Dashboard panel, in any project window, which the panel tells by [PANEL_MARK].
 * The service keeps the agents that run in the terminals of each project and offers their restore after an IDE restart, see
 * [ProjectAgents]: it stores the records in the state, with the other choices of the project and under the same limit, it freezes them
 * when the project starts to close, so that the end of the processes is not taken for the end of the agents, and it publishes what can be
 * restored in [restorable]. The restore itself runs in the terminal service of the project, and the model passes it the steps.
 * The service holds only plain entries, never a [Project], so the platform can unload it with the plugin.
 *
 * @param scope the platform's scope of this service, cancelled when the plugin is unloaded
 */
@Service(Service.Level.APP)
class AiAgentDashboardModel(
    private val scope: CoroutineScope,
) : Disposable {
    private val registry = ProjectRegistry()

    /** The flashes of the rows of the panels, which the notifier starts and every panel paints, see [RowFlashes]. A test replaces it, to make the IDE inactive. */
    internal var flashes = RowFlashes()

    /** The flashes of the blue frames of the terminals that a notification opens, which the notifier asks for and the frames of the projects play, see [FrameFlashes]. */
    internal val frameFlashes = FrameFlashes()

    /** What the notifier tells for a terminal that it announces: its row and its frame flash by one rule. */
    internal val callFlashers: RowFlasher = RowFlashers(listOf(flashes, frameFlashes))
    private val hiddenProjects = service<AiAgentDashboardHiddenProjects>()
    private val windows = service<ProjectWindows>()

    // Opening and closing run on different threads: the startup activity on a background coroutine, the close
    // listener inside the platform's close sequence. That sequence removes the project from the open projects
    // (so isOpen turns false), then fires projectClosed, then disposes the project. Without a lock, a put could
    // land after the remove for the same project and the closed project would stay listed. Both methods take this
    // lock, and projectOpened lists a project only while isOpen is true. Whichever method runs first, the project
    // is listed exactly when it is open once both have returned: if the open step runs first, the close step
    // removes the entry; if the close step runs first, isOpen is already false for the open step. This is simpler
    // than a re-check after the put, which could also remove the entry of a new project with the same location.
    // setHidden takes the same lock, so that the stored flag and the listed entry change together. moveProject reads the
    // hidden flags of the listed projects and sets the order under it, and setTerminals and moveTerminal change the places of
    // the live terminals, the stored names and the listed terminals together under it. The entry is built before the lock.
    // Every step that reads a stored list, changes it, applies the limit of the stored projects and publishes the snapshot that
    // the limit can change (the collapsed ids, the order of the projects) is one step under this lock, on whichever thread it
    // runs: setProjectCollapsed on the event dispatch thread, projectOpened on the thread of the project activity, setTerminals on
    // the thread of the tracker. A project whose projectOpened runs is counted as open for the limit from the start of the call.
    // Inside the lock the code does only these short, non-blocking steps: isOpen (a short platform lock, never held while
    // platform code calls us), the put, and reading or updating the state service of the hidden projects and of the orders.
    // That service is fetched once, in the constructor, so that its file is loaded before the first projectOpened and never
    // inside the lock. A disposed project is always closed first, so isOpen covers it.
    private val lock = Any()

    // The ids of the projects whose [projectOpened] runs now, from its start to its end. The project may be in no list that the
    // limit reads yet, while its choices are stored, so the limit counts it as open.
    private val opening: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val expansionState = service<AiAgentDashboardExpansionState>()

    // A file with more projects than the limit is cut to it here, before anything reads the lists. The object is not shared yet,
    // so no other thread can hold or need the lock.
    init {
        forgetSurplusProjects()
    }

    private val collapsedIds = MutableStateFlow(expansionState.collapsedProjects)
    private val focusModeOn = MutableStateFlow(expansionState.focusMode)
    private val shownHiddenState = MutableStateFlow<String?>(null)
    private val queueSideState = MutableStateFlow(if (expansionState.queueOnRight) QueueSide.RIGHT else QueueSide.LEFT)
    private val queueWidthState = MutableStateFlow(expansionState.queueWidth)
    private val queueShownState = MutableStateFlow(service<AiAgentDashboardSettings>().showQueue)
    private val onboardingClosed = MutableStateFlow(expansionState.onboardingDismissed)
    private val focusedTerminalState = MutableStateFlow<TerminalTarget?>(null)
    private val listedForFocusState = MutableStateFlow<TerminalTarget?>(null)

    // The order of the terminals of every listed project, with its hint list for the next start. Changed under the lock.
    private val terminalOrders = HashMap<String, TerminalOrder>()

    private fun terminalOrderOf(projectId: String): TerminalOrder =
        terminalOrders.getOrPut(projectId) { TerminalOrder(expansionState.terminalOrder(projectId)) }

    /** Copies the hint list of a project to the state, for the next start. The tests replace it. */
    internal var storeTerminalOrder: (projectId: String, names: List<String>) -> Unit = { projectId, names ->
        expansionState.setTerminalOrder(projectId, names)
    }

    // The records and the offer of the restore of every listed project. Changed under the lock; a project is listed from the first snapshot
    // of its terminals or from the first call that names it, and is removed when it closes. The records are read from the state when a
    // project first needs them, and the state is a copy that is written after every change.
    private val projectAgents = HashMap<String, ProjectAgents>()
    private val restorableState = MutableStateFlow<Map<String, List<RestoreStep>>>(emptyMap())
    private val reports =
        MutableSharedFlow<RestoreReport>(extraBufferCapacity = MAX_PENDING_REPORTS, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private fun agentsOf(projectId: String): ProjectAgents =
        projectAgents.getOrPut(projectId) {
            ProjectAgents(expansionState.agentRecords(projectId))
        }

    val projects: StateFlow<List<ProjectEntry>> get() = registry.entries

    /**
     * The terminals that the restore of the agents can act on, for each project that has any: the steps of the restore in the order of the
     * IDE, see [RestoreStep], each for a terminal that has a record of an agent and is not started. A project that has no such terminal is
     * not a key. Nothing is offered before the tabs of the Terminal tool window are listed, for a project that is closing, and for the
     * terminals that a restore is working on after they started. A step that has no command line says that the terminal is not restored
     * and why.
     */
    val restorable: StateFlow<Map<String, List<RestoreStep>>> get() = restorableState

    /** What a restore of the agents of a project made, after each restore that was not cancelled. */
    val restoreReports: SharedFlow<RestoreReport> get() = reports

    /** The ids of the projects that the user collapsed. A project is expanded unless its id is in the set. */
    val collapsedProjects: StateFlow<Set<String>> get() = collapsedIds

    /**
     * Whether the panels hide the terminals where an agent works and the terminals without an agent, see
     * [TerminalEntry.listedByAgentState], except the terminal that the focus keeps listed, see [listedForFocus]. Every project stays as a row, with the icon of work after its name while an agent of the
     * project works, and no number and no arrow; the collapsed state of the projects is not used. With no stored choice the mode is
     * on, in every project window; every terminal is listed only after the user switched it off.
     */
    val focusMode: StateFlow<Boolean> get() = focusModeOn

    /**
     * The id of the hidden project that the user visits now, or null. A project that the user opens from the list of the hidden projects, or whose window he brings to the front by
     * other means (the window switcher of the OS, a click on the window), stays hidden, and the panels list it as an ordinary project block while the user is in it: until the window of another project becomes active, or the user goes to a terminal or to the window of
     * another project through the panel, or the project closes, or it is shown for good. It is kept for the session only, and it is the same in every window.
     */
    val temporarilyShown: StateFlow<String?> get() = shownHiddenState

    /**
     * The side of the Queue block of the panels: its column is the first one or the last one, see [QueueSide]. It is stored, so it is the same in
     * every project window and after an IDE restart; the first column until the user moves it.
     */
    val queueSide: StateFlow<QueueSide> get() = queueSideState

    /**
     * The width of the Queue column that the user chose by dragging its edge, in unscaled pixels, or 0 while the user chose none, which is the
     * width of a project column. It is stored, so it is the same in every project window and after an IDE restart.
     */
    val queueWidth: StateFlow<Int> get() = queueWidthState

    /** Whether the panels show the Queue block, the option "Show Queue" of the settings: on unless the user turned it off. */
    val queueShown: StateFlow<Boolean> get() = queueShownState

    /** Whether the user closed the one-time message of the panels, in any project window, now or in an earlier session. */
    val onboardingDismissed: StateFlow<Boolean> get() = onboardingClosed

    /**
     * The terminal that has the keyboard focus now, or null when the focus is on something else or nowhere. At most one row
     * of the panels is marked.
     */
    val focusedTerminal: StateFlow<TerminalTarget?> get() = focusedTerminalState

    /** How long the focus must stay in a terminal for [seenTerminal]. The tests shorten it. */
    @Volatile
    internal var seenSettle: Duration = SEEN_SETTLE

    /**
     * The terminal that the keyboard focus rests on, which is the one that the user has seen, see [SeenFocus]: [focusedTerminal] when the
     * focus has stayed in it for [seenSettle], and null at once when the focus is in no terminal. The notifications and the states Finished
     * and Failed go by it, so that a terminal that the focus only passes through on the way to another one keeps them. The mark of the focused
     * row and the frame go by [focusedTerminal], which is not delayed.
     */
    val seenTerminal: StateFlow<TerminalTarget?> = SeenFocus.of(focusedTerminalState, scope) { seenSettle }

    /**
     * The terminal that Focus Mode lists for the keyboard focus, which is not the same as [focusedTerminal]: the terminal that has the
     * keyboard focus, and then, when the focus goes into a AI Agent Dashboard panel, the same terminal, as long as the focus stays
     * in a panel, in any project window, or in a menu that a panel opened. A press on a row of the panel moves the focus from the
     * terminal into the panel, and the row that the user came from must not vanish under the pointer, before the menu or the click can
     * act on it. It becomes null when the focus goes to a component that is not a terminal, not in a panel and not in such a menu:
     * the editor, another tool window or another terminal (which is then the one). While the IDE is not the active application nobody
     * has the focus, and the terminal stays until a component gets it. The focus mark and the notifications look at
     * [focusedTerminal], which is null while the focus is in a panel.
     */
    val listedForFocus: StateFlow<TerminalTarget?> get() = listedForFocusState

    /** Finds the terminal of an open project that holds a component, in the terminal services that were started. The tests replace it. */
    internal var terminalHeldBy: (Component) -> TerminalTarget? = { component ->
        ProjectManager.getInstance().openProjects.firstNotNullOfOrNull { project ->
            project
                .getServiceIfCreated(AiAgentDashboardTerminalService::class.java)
                ?.terminalHolding(component)
                ?.let { TerminalTarget(idOf(project), it) }
        }
    }

    /** The component that has the keyboard focus now, or null. The tests replace it, because no focus is requested there. */
    internal var currentFocusOwner: () -> Component? = { KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner }

    // The manager that gets the listener, so that the disposal removes it from the same one.
    private val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()

    private val focusOwnerListener = PropertyChangeListener { focusOwnerChanged(it.newValue as? Component) }

    // The initializers run in declaration order, and the focus listener and the project tracking read the properties above
    // while the constructor still runs. So this block stays below them.
    init {
        registry.setOrder(expansionState.projectOrder)
        windows.onChanged(::refreshMinimized)
        // Turning the flashes off stops the ones that play, at once; the listener ends with the model, so with the plugin.
        service<AiAgentDashboardSettings>().onChanged(this) {
            queueShownState.value = service<AiAgentDashboardSettings>().showQueue
            flashes.settingsChanged()
            frameFlashes.settingsChanged()
        }
        focusManager.addPropertyChangeListener(FOCUS_OWNER, focusOwnerListener)
        try {
            ProjectManager.getInstance().openProjects.forEach(::projectOpened)
        } catch (e: Throwable) {
            // A constructor that fails leaves no instance, so the platform never calls dispose(), and the focus manager of the JDK
            // would keep the listener, and the class loader of the plugin with it, for the life of the IDE.
            dispose()
            throw e
        }
    }

    override fun dispose() {
        focusManager.removePropertyChangeListener(FOCUS_OWNER, focusOwnerListener)
    }

    /**
     * Marks the terminal that holds [owner], the component that has the keyboard focus now, and no terminal when none holds
     * it or when [owner] is null. [listedForFocus] is the same terminal, and it stays when no terminal holds [owner] and the focus is
     * still in the user's interaction with a panel, see [PANEL_MARK]: [owner] is inside a panel, or a menu that a panel opened is the
     * active menu (Swing moves the focus of an open menu to the root pane of its window, which is outside the panel, and only that root pane decides nothing), or [owner] is null.
     * When the menu closes, Swing gives the focus back to the component that had it, and that is a focus event. If it cannot, because that component is
     * not there any more, no event comes and the root pane keeps the focus: nothing is decided then, as for a null owner, and the next
     * real owner decides. The model does not look at the end of the menu: its listener of the menu selection runs before the one that
     * gives the focus back (the manager notifies the last registered listener first), so it would see the root pane and remove a row that
     * the focus is about to return to. A null owner decides nothing for [listedForFocus], wherever it comes from: the focus manager reports a move of the focus from one
     * component to another as the old owner, null, the new owner, and it reports null while the IDE is not the active application. The
     * owner that follows decides, and so does the closing of the terminal or of its project. Only the plain write below puts a terminal
     * in, and a terminal that closes between the moment that [held] was found and the write is inert, although the clean-up of its
     * closing may have run before the write: the ids of the terminals are never used again (they are random), so no row has that id,
     * and the next owner replaces it. Call it on the event dispatch thread, as the focus manager does.
     */
    internal fun focusOwnerChanged(owner: Component?) {
        val held = owner?.let(terminalHeldBy)
        // The class of the focus holder and whether a terminal holds it, and nothing else: no title, no text of a terminal. With the next lines of the log
        // ("The focus passed through a terminal", SeenFocus) it shows which components the focus stood in during a switch.
        if (LOG.isDebugEnabled) LOG.debug("Focus owner: ${owner?.javaClass?.name}, terminal=${held != null}")
        focusedTerminalState.value = held
        val stays = held == null && (owner == null || isInPanel(owner) || isRootPaneOfActiveMenu(owner))
        if (!stays) listedForFocusState.value = held
    }

    // Whether the component is a AI Agent Dashboard panel or inside one, or inside a menu that was opened from one.
    private fun isInPanel(component: Component): Boolean {
        var current: Component? = component
        while (current != null) {
            if ((current as? JComponent)?.getClientProperty(PANEL_MARK) == true) return true
            current = if (current is JPopupMenu) current.invoker else current.parent
        }
        return false
    }

    // Whether the focus owner is the root pane that Swing moves the focus to while a popup that a panel opened is the active menu. The first
    // element of the selected path is the popup that was opened, also when a sub-menu is open, and its invoker chain leads to the panel;
    // the main menu bar and the popups of other components are not. The root pane is the one of the window of the invoker, the one that
    // BasicPopupMenuUI.MenuKeyboardHelper asks for the focus. Any other owner is a real place of the focus and decides at once, also while
    // the menu is open.
    private fun isRootPaneOfActiveMenu(owner: Component): Boolean {
        if (owner !is JRootPane) return false
        val popup = MenuSelectionManager.defaultManager().selectedPath.firstOrNull() as? JPopupMenu ?: return false
        return isInPanel(popup) && SwingUtilities.getRootPane(popup.invoker) === owner
    }

    /**
     * Lists the project and starts following its terminals. Ignores the default project, a disposed project and a
     * project that is not open.
     */
    fun projectOpened(project: Project) {
        if (project.isDefault || project.isDisposed) return
        val id = idOf(project)
        opening.add(id)
        try {
            val entry = entryOf(project)
            synchronized(lock) {
                if (!project.isOpen) return
                registry.put(entry.copy(hidden = hiddenProjects.isHidden(entry.id)))
                rememberProject(entry.id)
            }
        } finally {
            opening.remove(id)
        }
        // The tracking starts on the event dispatch thread, after the project is listed: the model ignores the
        // terminals of an unlisted project. A project that closed meanwhile is not started; the project disposes
        // the terminal service together with itself. The window of the project is asked on this thread as well, once
        // the project is listed, so that a window that is minimized when the project opens is marked: a state event
        // reports only a change.
        scope.launch(Dispatchers.EDT) {
            if (project.isOpen) {
                registry.setMinimized(idOf(project), windows.isMinimized(project))
                project.service<AiAgentDashboardTerminalService>().start()
                // The first look at the sessions starts now, in the background, so that it is done long before the first menu of the project
                // opens: a menu that opens before it shows the sessions as loading.
                refreshSessionHistory(idOf(project))
            }
        }
    }

    /** Sets the minimized flag of every listed project from its window. Call it on the event dispatch thread. */
    private fun refreshMinimized() {
        for (project in ProjectManager.getInstance().openProjects) {
            registry.setMinimized(idOf(project), windows.isMinimized(project))
        }
    }

    /**
     * Sets the terminals of the project, in the order that the user chose, and the order of the IDE for those that have no
     * place in it. A terminal that is renamed keeps its place and its stored entry is renamed. Does nothing when the project
     * is not listed. While no terminal is marked, it also evaluates the current focus owner on the event dispatch thread,
     * because a terminal can already hold the focus when the plugin loads or when its terminals become known, and the focus
     * manager reports no change then.
     *
     * @param terminals the terminals in the order of the IDE
     */
    fun setTerminals(
        project: Project,
        terminals: List<TerminalEntry>,
    ) {
        val id = idOf(project)
        synchronized(lock) {
            if (registry.entries.value.none { it.id == id }) return@synchronized
            val order = terminalOrderOf(id)
            val hintsBefore = order.hints
            // The live list is published first, so that a failure of the copy to the state cannot keep it from the panels.
            registry.setTerminals(id, order.update(terminals))
            if (order.hints !== hintsBefore) {
                storeTerminalOrder(id, order.hints)
                limitStoredChoices()
            }
            // The terminals in the order of the IDE, which is the order that the place of a terminal counts in.
            agentsOf(id).let { agents -> if (agents.update(terminals)) agentsChanged(id, agents) }
        }
        val gone = { it: TerminalTarget? ->
            if (it?.projectId == id &&
                terminals.none { terminal -> terminal.id == it.terminalId }
            ) {
                null
            } else {
                it
            }
        }
        focusedTerminalState.update(gone)
        listedForFocusState.update(gone)
        if (focusedTerminalState.value == null) {
            // Only a terminal that holds the focus is taken from here, and the focus is not decided anew for anything else: this runs
            // when nobody moved the focus, so it cannot know better than the component that moved it last.
            scope.launch(Dispatchers.EDT) {
                if (focusedTerminalState.value != null) return@launch
                val held = currentFocusOwner()?.let(terminalHeldBy) ?: return@launch
                focusedTerminalState.value = held
                listedForFocusState.value = held
            }
        }
    }

    /**
     * Hides or shows the project with the given id. The id is stored, so a project that is not open now is hidden or
     * shown when it opens. Terminals keep being tracked while a project is hidden.
     */
    fun setHidden(
        id: String,
        hidden: Boolean,
    ) {
        synchronized(lock) {
            val changed = hiddenProjects.isHidden(id) != hidden
            hiddenProjects.setHidden(id, hidden)
            registry.setHidden(id, hidden)
            if (hidden && changed) rememberProject(id)
        }
        // A project that is shown for good, or hidden again, is no visit any more.
        shownHiddenState.update { if (it == id) null else it }
        refreshToolbars()
    }

    /**
     * The user opens the hidden project [projectId] from the list of the hidden projects: it stays hidden and is listed by the panels while the user is in it, see
     * [temporarilyShown] (the window of a hidden project that the user brings to the front by other means starts the same visit, see [projectWindowActivated]), and the window of the project comes to the front (a minimized one is restored) and its first terminal gets the focus, which is what a click on its
     * row does: the first listed terminal in Focus Mode, else the first one; a project without a terminal only gets its window in front. Does nothing for a project that
     * is not listed and open. A project that is not hidden is only gone to. Call it on the event dispatch thread.
     */
    fun visitHiddenProject(projectId: String) {
        val entry = projects.value.firstOrNull { it.id == projectId } ?: return
        if (listedOpenProject(projectId) == null) return
        // Before the window is raised: the window change that the raise causes must find the visit.
        if (entry.hidden) shownHiddenState.value = projectId
        val first = RowPresentation.clickTarget(entry, focusModeOn.value, listedForFocusState.value)
        if (first != null) focusTerminal(projectId, first.id) else focusProject(projectId)
    }

    /**
     * The window of the project [projectId] became active, whatever the way (the window switcher of the OS, a click on the window, a switch through the panel), and it is not the
     * window of the project that was active before. The visit of another hidden project ends. When [projectId] is a hidden project that is listed and open, the visit of it starts,
     * the same as the visit from the list of the hidden projects, see [visitHiddenProject], but without moving the window or the focus: the user is already there. The window
     * of the project that is visited already keeps its visit, and neither does another application end it, which tells nothing here. A project that is not hidden, not listed or
     * not open is no visit.
     */
    internal fun projectWindowActivated(projectId: String) {
        leaveHiddenProject(except = projectId)
        val entry = projects.value.firstOrNull { it.id == projectId } ?: return
        if (!entry.hidden || listedOpenProject(projectId) == null) return
        if (shownHiddenState.value == projectId) return
        shownHiddenState.value = projectId
        refreshToolbars()
    }

    // Ends the visit of a hidden project, unless it is the project [except].
    private fun leaveHiddenProject(except: String?) {
        val before = shownHiddenState.value
        shownHiddenState.update { if (it != null && it != except) null else it }
        if (before != shownHiddenState.value) refreshToolbars()
    }

    // The button of the hidden projects in the title of the tool window shows what the model has: the toolbars look again at once, not at their next idle look.
    private fun refreshToolbars() {
        // The application is absent in a plain unit test and disposed at the end of the IDE: the tracker is its service, so nothing is asked of either.
        ApplicationManager
            .getApplication()
            ?.takeUnless { it.isDisposed }
            ?.getService(ActivityTracker::class.java)
            ?.inc()
    }

    /**
     * Remembers that the user collapsed or expanded the project, in the flow and in the stored state. Does nothing when
     * the state is the one already kept. Call it on the event dispatch thread, as the panels do.
     */
    fun setProjectCollapsed(
        projectId: String,
        collapsed: Boolean,
    ) {
        // The whole step is under the lock that the limit takes: the snapshot that is published is read after the limit ran, so it
        // cannot bring back the collapsed flag of a project that the limit forgot meanwhile.
        synchronized(lock) {
            val changed = (projectId in collapsedIds.value) != collapsed
            expansionState.setProjectCollapsed(projectId, collapsed)
            if (collapsed && changed) rememberProject(projectId)
            collapsedIds.value = expansionState.collapsedProjects
        }
    }

    /**
     * Remembers that the user closed the one-time message of the panels, in the flow and in the stored state, which the panels of every
     * project window read. It is never undone. Call it on the event dispatch thread, as the message does.
     */
    fun dismissOnboarding() {
        expansionState.dismissOnboarding()
        onboardingClosed.value = expansionState.onboardingDismissed
    }

    /**
     * Remembers the side of the Queue block, in the flow and in the stored state. Does nothing when it is the side already kept. Call it on the
     * event dispatch thread, as the drop of the block does.
     */
    fun setQueueSide(side: QueueSide) {
        expansionState.setQueueOnRight(side == QueueSide.RIGHT)
        queueSideState.value = if (expansionState.queueOnRight) QueueSide.RIGHT else QueueSide.LEFT
    }

    /**
     * Remembers the width of the Queue column in unscaled pixels, in the flow and in the stored state. Call it on the event dispatch thread, as the
     * drag of the edge does.
     */
    fun setQueueWidth(width: Int) {
        expansionState.setQueueWidth(width)
        queueWidthState.value = expansionState.queueWidth
    }

    /**
     * Remembers whether Focus Mode is on, in the flow and in the stored state. Does nothing when the state is the one already kept.
     * Call it on the event dispatch thread, as the action does.
     */
    fun setFocusMode(focusMode: Boolean) {
        expansionState.setFocusMode(focusMode)
        focusModeOn.value = expansionState.focusMode
    }

    /**
     * Puts the project with the id [id] before the project with the id [beforeId], or after the last one when [beforeId]
     * is null, among the projects that are not hidden, and keeps the order in the flow and in the stored state. A hidden
     * project, a project that is not listed and a move that leaves the order as it is change nothing. Call it on the
     * event dispatch thread, as the panels do.
     */
    fun moveProject(
        id: String,
        beforeId: String?,
    ) {
        synchronized(lock) {
            val listed = registry.entries.value
            val shown = listed.filterNot { it.hidden }.map { it.id }
            val index = shown.indexOf(id)
            if (index < 0 || beforeId == id || (beforeId != null && beforeId !in shown)) return
            // The move leaves the order as it is when the project already stands before [beforeId], or is last and goes last.
            if (shown.getOrNull(index + 1) == beforeId) return
            // The stored order also holds the projects that are closed, and the listed projects that have no place in it
            // yet follow it, as the registry sorts them.
            val stored = expansionState.projectOrder
            val order = (stored + listed.map { it.id }.filterNot(stored::contains)).moved(id, beforeId)
            expansionState.setProjectOrder(order)
            limitStoredChoices()
            registry.setOrder(expansionState.projectOrder)
        }
    }

    /**
     * Puts the terminal with the id [terminalId] of the project with the id [projectId] before the terminal with the id
     * [beforeTerminalId], or last when that is null, among all the terminals of the project, also those that a filter does not
     * list, and keeps the order in the flow and in the stored state: the stored names become those of all the live terminals
     * in the new order, then the entries that no terminal has taken in this session. A project or a terminal that is not
     * listed and a move that leaves the order as it is change nothing. Call it on the event dispatch thread, as the panels do.
     */
    fun moveTerminal(
        projectId: String,
        terminalId: String,
        beforeTerminalId: String?,
    ) {
        synchronized(lock) {
            val terminals =
                registry.entries.value
                    .firstOrNull { it.id == projectId }
                    ?.terminals ?: return
            val ids = terminals.map { it.id }
            if (terminalId !in ids || beforeTerminalId == terminalId || (beforeTerminalId != null && beforeTerminalId !in ids)) return
            val moved = ids.moved(terminalId, beforeTerminalId)
            if (moved == ids) return
            val byId = terminals.associateBy { it.id }
            val ordered = moved.map { byId.getValue(it) }
            val order = terminalOrderOf(projectId)
            order.place(ordered)
            registry.setTerminals(projectId, ordered)
            storeTerminalOrder(projectId, order.hints)
            limitStoredChoices()
        }
    }

    // Opening a project or making a choice for it makes it the most recently used one, and may bring the count over the limit.
    // The caller holds [lock]: projectOpened, setHidden and setProjectCollapsed.
    private fun rememberProject(id: String) {
        expansionState.noteProject(id)
        limitStoredChoices()
    }

    /**
     * Keeps the stored choices to [MAX_STORED_PROJECTS] projects, see [AiAgentDashboardExpansionState.limitProjects]. It runs
     * when the choices of a project are added and when the service starts, not on a timer. The projects that are open are
     * those that are listed and those that the platform lists as open, so that a project that is not listed yet is not forgotten.
     * The panel is not changed by it: the projects that go are not open, so they are in no list that the panel shows.
     *
     * The caller holds [lock], and publishes the snapshots that the limit may change (the collapsed ids and the order of the
     * projects) under the same lock, after the limit ran. So a snapshot that was read before a project was forgotten is never
     * published after it. Publishing to a flow does not block and does not call the model back on the thread of the publisher
     * unless a collector runs inline there, and the lock can be taken again by the same thread. The callers that hold the lock
     * are [rememberProject], [setTerminals], [moveProject] and [moveTerminal].
     */
    private fun limitStoredChoices() {
        if (forgetSurplusProjects().isEmpty()) return
        collapsedIds.value = expansionState.collapsedProjects
        registry.setOrder(expansionState.projectOrder)
    }

    // Forgets the projects over the limit in the stored lists and returns their ids. It touches nothing that the panel reads.
    // The caller holds [lock]: [limitStoredChoices], and the start-up block of this class, which runs before the object is shared.
    private fun forgetSurplusProjects(): Set<String> {
        val open = registry.entries.value.mapTo(HashSet(opening)) { it.id }
        for (project in ProjectManager.getInstance().openProjects) {
            if (!project.isDefault && !project.isDisposed) open.add(idOf(project))
        }
        return expansionState.limitProjects(open, hiddenProjects.hiddenIds).also(hiddenProjects::forget)
    }

    /** Brings the window of a project to the front. The tests replace it, because no window exists there. */
    internal var raiseWindow: (Project) -> Unit = { ProjectUtil.focusProjectWindow(it) }

    /**
     * Brings the window of the project to the front and focuses the terminal. Does nothing when the project is not
     * listed or not open, and when it has no terminal with that id. The terminal is resolved first, in the project's
     * terminal service: the published list can still show a terminal that has closed, and a closed terminal raises
     * nothing. With [flashFrame] the frame of the terminal flashes when it shows, whether the window changes or not. Call it on the event dispatch thread.
     */
    fun focusTerminal(
        projectId: String,
        terminalId: String,
        flashFrame: Boolean = false,
    ) {
        val project = listedOpenProject(projectId) ?: return
        val terminal = project.service<AiAgentDashboardTerminalService>().terminal(terminalId) ?: return
        // A switch through the panel to a terminal of another project ends the visit of a hidden project.
        leaveHiddenProject(except = projectId)
        val target = TerminalTarget(projectId, terminalId)
        // The window is brought to the front by this switch, and its activation would play the flashes that wait for the return of the user: they are dropped first.
        consumeHeldFlashes(projectId, terminalId)
        // The switch asks for the blue frame of the terminal, for every way in, before the window is raised, so that a frame that shows at once finds the
        // request. A way in that [flashFrame] says is the user's own request to go there (a notification, its action, a row of the Queue) is a request
        // that flashes the frame when it shows, also inside the window that is active; any other way in only tells the click, which flashes the frame of
        // this terminal and not the one that has the focus in that window first when the raise is a switch to the project, and nothing inside the active
        // window, see [FrameFlashes.clicked] and [FrameFlashes.opened].
        if (flashFrame) frameFlashes.opened(target)
        frameFlashes.clicked(target)
        raiseWindow(project)
        terminal.focus()
    }

    /**
     * The session history of the open project with that id, see [ProjectSessionHistory], or null when the project is not listed or not
     * open. It is the history of the project that the menu was opened on, which can be the project of another window.
     */
    internal fun sessionHistoryOf(projectId: String): SessionHistory? =
        listedOpenProject(projectId)?.service<ProjectSessionHistory>()?.history

    /**
     * Asks the session history of the project to look at the stores of the agents in the background, see [SessionHistory.refresh], and the
     * search for the programs of the agents to look again, see [AgentPrograms.refresh]: the same moments serve both, and a menu that opens
     * after them lists the agents that are installed now.
     */
    internal fun refreshSessionHistory(projectId: String) {
        service<AgentPrograms>().refresh()
        sessionHistoryOf(projectId)?.refresh()
    }

    /**
     * Calls [then] once the first look at the sessions of the project and the first search for the programs of the agents have both ended,
     * on the thread that ended the later one, or at once when both have ended or the project is not listed or not open, see
     * [SessionHistory.afterFirstLook] and [AgentPrograms.afterSearched].
     */
    internal fun afterSessionsLooked(
        projectId: String,
        then: () -> Unit,
    ) {
        val pending = AtomicInteger(2)
        val one = { if (pending.decrementAndGet() == 0) then() }
        service<AgentPrograms>().afterSearched(one)
        sessionHistoryOf(projectId)?.afterFirstLook(one) ?: one()
    }

    /**
     * The state of the session at this moment, for the click on it: the menu shows the state of the last look, which can be old. The stores of
     * the agent are read again off the event dispatch thread, see [SessionHistory.runningNow]. The session itself is returned when the project
     * is not listed or not open, or when the check fails.
     */
    internal suspend fun recheckSession(
        projectId: String,
        session: AgentSession,
    ): AgentSession =
        withContext(Dispatchers.IO) {
            try {
                sessionHistoryOf(projectId)?.runningNow(session) ?: session
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                session
            }
        }

    /**
     * Opens the session in a new tab of the Terminal tool window of the project with that id and resumes it there, after the window of the
     * project was brought to the front: the project can be the one of another window. Returns whether the resume command was sent, see
     * [AiAgentDashboardTerminalService.openSession]; false when the project is not listed or not open. Call it on the event dispatch thread,
     * in the context of no modal dialog.
     */
    internal suspend fun openSession(
        projectId: String,
        session: AgentSession,
    ): Boolean {
        val project = listedOpenProject(projectId) ?: return false
        raiseWindow(project)
        return project.service<AiAgentDashboardTerminalService>().openSession(
            session.harnessId,
            session.sessionId,
            session.directory,
            session.title,
        )
    }

    /**
     * Starts a new session of the agent of the harness [harnessId] in a new tab of the Terminal tool window of the project with that id, in the
     * folder of the project, after the window of the project was brought to the front. The tab is named after the agent. Returns whether the
     * line was sent, see [AiAgentDashboardTerminalService.openNewSession]; false when the project is not listed or not open, has no folder, or
     * the harness is not one that the plugin starts. Call it on the event dispatch thread, in the context of no modal dialog.
     */
    internal suspend fun openNewSession(
        projectId: String,
        harnessId: String,
    ): Boolean {
        val project = listedOpenProject(projectId) ?: return false
        val directory = project.basePath?.let { Path.of(it) } ?: return false
        if (RestoreCommands.newSession(harnessId) == null) return false
        raiseWindow(project)
        return project.service<AiAgentDashboardTerminalService>().openNewSession(
            harnessId,
            directory,
            AgentCommand.productNameOf(harnessId),
        )
    }

    /**
     * Whether the menu of the terminal offers the sessions of the agents, which it does for a terminal that runs no agent and waits at the
     * prompt of its shell, see [tools.automatis.aiagentdashboard.terminal.TerminalHandle.atPrompt]. False for a terminal that runs an agent or
     * another program, for one whose state is not known, and for a terminal or project that is not listed or not open. It waits for nothing, so
     * the menu can ask it on a background thread, and the answer is the one of the moment of the question: a click asks again.
     */
    internal fun terminalOffersSessions(target: TerminalTarget): Boolean {
        val entry =
            projects.value
                .firstOrNull { it.id == target.projectId }
                ?.terminals
                ?.firstOrNull { it.id == target.terminalId } ?: return false
        if (entry.harness != null || entry.state != TerminalState.RUNNING) return false
        val project = listedOpenProject(target.projectId) ?: return false
        return project.service<AiAgentDashboardTerminalService>().terminal(target.terminalId)?.atPrompt == true
    }

    /**
     * Opens the session in the terminal that the menu was opened on, when that terminal is at an empty prompt and in the folder of the session,
     * see [AiAgentDashboardTerminalService.openSessionIn]; otherwise, and when the terminal is gone, in a new tab as [openSession] does. The
     * window of the project is brought to the front. Returns whether the resume command was sent. Call it on the event dispatch thread, in the
     * context of no modal dialog.
     */
    internal suspend fun openSessionIn(
        target: TerminalTarget,
        session: AgentSession,
    ): Boolean {
        val project = listedOpenProject(target.projectId) ?: return false
        raiseWindow(project)
        return when (
            project.service<AiAgentDashboardTerminalService>().openSessionIn(
                target.terminalId,
                session.harnessId,
                session.sessionId,
                session.directory,
            )
        ) {
            SessionPlace.SENT -> true
            SessionPlace.FALLBACK -> openSession(target.projectId, session)
            SessionPlace.REFUSED -> false
        }
    }

    /**
     * Starts a new session of the agent of the harness [harnessId] in the terminal that the menu was opened on, in the directory of its shell, when
     * that terminal is at an empty prompt, see [AiAgentDashboardTerminalService.openNewSessionIn]; otherwise, and when the terminal is gone, in a
     * new tab as [openNewSession] does. Returns whether the line was sent. Call it on the event dispatch thread, in the context of no modal dialog.
     */
    internal suspend fun openNewSessionIn(
        target: TerminalTarget,
        harnessId: String,
    ): Boolean {
        val project = listedOpenProject(target.projectId) ?: return false
        if (RestoreCommands.newSession(harnessId) == null) return false
        raiseWindow(project)
        return when (project.service<AiAgentDashboardTerminalService>().openNewSessionIn(target.terminalId, harnessId)) {
            SessionPlace.SENT -> true
            SessionPlace.FALLBACK -> openNewSession(target.projectId, harnessId)
            SessionPlace.REFUSED -> false
        }
    }

    /**
     * The name that renaming the terminal starts from, the one that the Rename action of its tab offers, see
     * [tools.automatis.aiagentdashboard.terminal.TerminalHandle.nameToEdit]. Null when the project is not listed or not open, when the
     * terminal is gone, and when it has no view yet. Call it on the event dispatch thread.
     */
    fun nameToEdit(target: TerminalTarget): String? = liveTerminal(target)?.nameToEdit()

    /**
     * Gives the terminal the user-defined name [name], the way the Rename action of its tab does, see
     * [tools.automatis.aiagentdashboard.terminal.TerminalHandle.rename]. The model changes nothing itself: the terminal reports its
     * new label, the tracker publishes it, and [setTerminals] renames the stored entry of the terminal with it, so the terminal keeps
     * its place. Does nothing when the project is not listed or not open, or when the terminal is gone. Call it on the event dispatch
     * thread.
     */
    fun renameTerminal(
        target: TerminalTarget,
        name: String,
    ) {
        liveTerminal(target)?.rename(name)
    }

    private fun liveTerminal(target: TerminalTarget): TerminalHandle? =
        listedOpenProject(target.projectId)?.service<AiAgentDashboardTerminalService>()?.terminal(target.terminalId)

    /**
     * Brings the window of the project to the front, the first step of [focusTerminal], for a project without a terminal.
     * Does nothing when the project is not listed or not open. Call it on the event dispatch thread.
     */
    fun focusProject(projectId: String) {
        leaveHiddenProject(except = projectId)
        // The user asks for the window: what waits to flash in it for his return is for this return only when he came by himself.
        if (listedOpenProject(projectId) != null) consumeHeldFlashes(projectId, null)
        listedOpenProject(projectId)?.let(raiseWindow)
    }

    // The flashes of the rows and of the frames that wait for the user to come back are dropped, except those of the terminal that he goes to: see [RowFlashes.navigating].
    private fun consumeHeldFlashes(
        projectId: String,
        terminalId: String?,
    ) {
        flashes.navigating(projectId, terminalId)
        frameFlashes.navigating(projectId, terminalId)
    }

    private fun listedOpenProject(projectId: String): Project? {
        if (projects.value.none { it.id == projectId }) return null
        return ProjectManager.getInstance().openProjects.firstOrNull { idOf(it) == projectId }
    }

    /**
     * The tabs of the Terminal tool window of the project are listed, see
     * [tools.automatis.aiagentdashboard.terminal.TerminalSource.onTabsListed]: from now on a record whose tab is not among the terminals
     * is dropped, and the records that match a terminal that is not started are offered. [startedByIde] is the id of the terminal that
     * the IDE started itself when it restored the tabs, or null. Does nothing when the project is not listed.
     */
    fun tabsListed(
        projectId: String,
        startedByIde: String?,
    ) {
        synchronized(lock) {
            if (registry.entries.value.none { it.id == projectId }) return
            agentsOf(projectId).let { if (it.tabsListed(startedByIde)) agentsChanged(projectId, it) }
        }
    }

    /**
     * The layout of the panes of the Terminal tool window of the project is about to select and move tabs, which starts the shell of a tab that
     * is not started: [terminalIds] are the terminals that it may start. Their records are kept, and they are offered as the tab that the IDE started
     * itself is, until [layoutDone]. Call it after [tabsListed], on the event dispatch thread.
     */
    fun layoutBuilding(
        projectId: String,
        terminalIds: Set<String>,
    ) = changeHold(projectId) { it.layoutBuilding(terminalIds) }

    /** The layout of the panes of the project is done: [started] are the terminals that it started, see [layoutBuilding]. */
    fun layoutDone(
        projectId: String,
        started: Set<String>,
    ) = changeHold(projectId) { it.layoutDone(started) }

    /**
     * The closing of the project starts, and the end of the processes that follows is not the end of the agents: the records of the project
     * are frozen, which keeps them as they are for the next start of the IDE, and nothing is offered. The project can no longer be
     * restored from, and a project that opens again starts from the stored records. The platform calls it before it disposes anything of
     * the project: see [AiAgentDashboardProjectCloseListener].
     */
    fun projectClosing(project: Project) {
        val id = idOf(project)
        // The tabs end with their processes from here on, and the layout of the panes that they leave must not be stored.
        project.getServiceIfCreated(AiAgentDashboardTerminalService::class.java)?.layoutProjectClosing()
        synchronized(lock) {
            if (registry.entries.value.none { it.id == id }) return
            if (agentsOf(id).freeze()) publishRestorable()
        }
    }

    /**
     * Restores the agents of the project that can be restored, see [restorable]: starts the tabs one after another, in their order, and
     * types the command of each agent in its shell. The restore reports to [restoreReports] when it ends, except when it was cancelled.
     * Does nothing when nothing can be restored and when the project is not listed or not open. A restore that is asked for while one of the
     * project runs is queued, and runs after it with what is still on offer, see [AiAgentDashboardTerminalService.restore].
     * Call it on the event dispatch thread.
     */
    fun restoreAgents(projectId: String) = restore(projectId) { it }

    /** Restores the agent of one terminal, like [restoreAgents] for that terminal only. */
    fun restoreAgent(target: TerminalTarget) = restore(target.projectId) { steps -> steps.filter { it.terminalId == target.terminalId } }

    private fun restore(
        projectId: String,
        pick: (List<RestoreStep>) -> List<RestoreStep>,
    ) {
        val project = listedOpenProject(projectId) ?: return
        val steps = pick(synchronized(lock) { projectAgents[projectId]?.steps }.orEmpty())
        if (steps.isEmpty()) return
        if (steps.none { it.commandLine != null }) {
            // Nothing to run: the terminals that the user asked for are not restored, and the result says why, as a restore would.
            reports.tryEmit(RestoreReport(projectId, project.name, steps.map { RestoreResult(it, checkNotNull(it.skip)) }))
            return
        }
        // The terminals are started one after another by the restore, on the event dispatch thread, and what it needs to know it asks at the
        // moment of each turn: what was on offer when the user asked may not be any more, and its record is held only for the turn that starts it.
        val ids = steps.map { it.terminalId }
        project.service<AiAgentDashboardTerminalService>().restore(
            steps,
            guard =
                object : RestoreGuard {
                    override fun mayStart(step: RestoreStep) = isOffered(projectId, step.terminalId)

                    override fun hold(step: RestoreStep) = changeHold(projectId) { it.hold(step.terminalId) }

                    // A step without a session id continues the latest session of the folder, which can be the session that an agent of the
                    // harness runs now, in a terminal or in a tab that is being opened: asked at the turn, which is the moment of the click for one agent.
                    override fun mayContinueLatest(step: RestoreStep) = !agentRuns(projectId, project, step.harness.id)

                    override fun mayType(step: RestoreStep) =
                        synchronized(lock) {
                            projectAgents[projectId]?.isBound(step.terminalId) ==
                                true
                        }

                    override fun release(step: RestoreStep) = changeHold(projectId) { it.release(step.terminalId) }

                    override fun forget(step: RestoreStep) = changeHold(projectId) { it.forget(step.terminalId) }
                },
            onEnd = { results ->
                // A restore that ends has no turn left: whatever it still held is let go, also when it was cancelled.
                ids.forEach { id -> changeHold(projectId) { it.release(id) } }
                if (results != null) reports.tryEmit(RestoreReport(projectId, project.name, results))
            },
        )
    }

    // Whether an agent of the harness runs in a terminal of the project, or is being opened in a new tab of it now.
    private fun agentRuns(
        projectId: String,
        project: Project,
        harnessId: String,
    ): Boolean =
        projects.value
            .firstOrNull { it.id == projectId }
            ?.terminals
            .orEmpty()
            .any { it.harness?.id == harnessId && it.state == TerminalState.RUNNING } ||
            project.service<AiAgentDashboardTerminalService>().isOpening(harnessId)

    // Whether the terminal has a step with a command line on offer now.
    private fun isOffered(
        projectId: String,
        terminalId: String,
    ): Boolean =
        synchronized(lock) { projectAgents[projectId]?.steps.orEmpty().any { it.terminalId == terminalId && it.commandLine != null } }

    // Holds or lets go of a record of the restore, and publishes what that changes.
    private fun changeHold(
        projectId: String,
        change: (ProjectAgents) -> Boolean,
    ) {
        synchronized(lock) {
            projectAgents[projectId]?.let { if (change(it)) agentsChanged(projectId, it) }
        }
    }

    // The records of a project changed: copies them to the state, applies the limit, and publishes the offer. The caller holds [lock].
    private fun agentsChanged(
        projectId: String,
        agents: ProjectAgents,
    ) {
        expansionState.setAgentRecords(projectId, agents.records)
        limitStoredChoices()
        publishRestorable()
    }

    // The caller holds [lock].
    private fun publishRestorable() {
        val offer = projectAgents.mapNotNull { (id, agents) -> agents.steps.takeIf { it.isNotEmpty() }?.let { id to it } }.toMap()
        restorableState.value = offer
    }

    /** Removes the project from the list. */
    fun projectClosed(project: Project) {
        val id = idOf(project)
        synchronized(lock) {
            registry.remove(id)
            terminalOrders.remove(id)
            projectAgents.remove(id)
            publishRestorable()
        }
        focusedTerminalState.update { if (it?.projectId == id) null else it }
        shownHiddenState.update { if (it == id) null else it }
        refreshToolbars()
        listedForFocusState.update { if (it?.projectId == id) null else it }
    }

    /** The ids with [id] before [beforeId], or last when [beforeId] is null. */
    private fun List<String>.moved(
        id: String,
        beforeId: String?,
    ): List<String> {
        val others = filterNot { it == id }
        val index = if (beforeId == null) others.size else others.indexOf(beforeId)
        return others.take(index) + id + others.drop(index)
    }

    companion object {
        private val LOG = logger<AiAgentDashboardModel>()
        private const val FOCUS_OWNER = "focusOwner"

        // The reports that can wait for a collector, which is a notifier on the event dispatch thread: more than one restore of a project
        // at a time cannot run, so a few are enough, and the oldest is dropped when a collector is gone.
        private const val MAX_PENDING_REPORTS = 8

        /**
         * The client property that a AI Agent Dashboard panel sets to true on its root component, so that the model, which does not know
         * the classes of the panel, finds out that the keyboard focus is inside a panel by looking up from the focus owner.
         */
        const val PANEL_MARK = "AiAgentDashboard.Panel"

        /** The id of the project: its location, or the location hash when the project has no base path. */
        fun idOf(project: Project): String = project.basePath ?: project.locationHash

        fun entryOf(project: Project): ProjectEntry = ProjectEntry(id = idOf(project), name = project.name, location = project.basePath)
    }
}
