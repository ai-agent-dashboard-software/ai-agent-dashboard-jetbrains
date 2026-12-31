package tools.automatis.aiagentdashboard.terminal

import com.intellij.ide.DataManager
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.TerminalTitleListener
import com.intellij.terminal.frontend.toolwindow.TerminalTabsManagerListener
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabBuilder
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentManager
import com.intellij.ui.content.ContentManagerEvent
import com.intellij.ui.content.ContentManagerListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.plugins.terminal.TerminalToolWindowFactory
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import org.jetbrains.plugins.terminal.startup.TerminalProcessType
import org.jetbrains.plugins.terminal.util.TerminalTitleUtils.buildSettingsAwareFullTitle
import org.jetbrains.plugins.terminal.util.TerminalTitleUtils.buildSettingsAwareTitle
import org.jetbrains.plugins.terminal.util.getNow
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandBlock
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandExecutionListener
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalCommandFinishedEvent
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalOutputStatus
import org.jetbrains.plugins.terminal.view.shellIntegration.TerminalShellIntegration
import tools.automatis.aiagentdashboard.agent.AgentTitle
import tools.automatis.aiagentdashboard.harness.ShellKind
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import java.beans.PropertyChangeListener
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.BooleanSupplier
import javax.swing.SwingUtilities
import kotlin.coroutines.resume
import kotlin.time.Duration

/**
 * The terminals of a project as the IDE's terminal plugin has them. Only this file uses the terminal plugin's API.
 *
 * A terminal is a [TerminalView]. The tool window tab of a terminal is a [Content]. A tab that the IDE restored
 * after a restart has a content and no view until the user selects it, so it is listed as not started and gets
 * its view later. The source finds terminals in four ways:
 * - the contents of the Terminal tool window, including the split panes, through a recursive content listener;
 * - the terminal plugin's `tabAdded` event, which also tells when a restored tab gets its view;
 * - the terminal plugin's `terminalViewCreated` event, which is the only event of a terminal that lives in the
 *   editor area since the IDE restored it, because such a terminal has no content in the tool window;
 * - the editors that hold a terminal when the source starts.
 *
 * A terminal ends when its view's coroutine scope ends. A restored tab ends when the tool window removes its
 * content for good, or when its content is disposed, which can happen without a removal when the tab sits in the
 * editor area. A temporary removal is a move, for example to the editor area, and ends nothing. A move to the
 * editor area and back therefore needs no handling.
 *
 * The tabs of the Classic terminal engine are contents without a view as well, and the plugin does not support
 * that engine: [adopt] skips them, and tells them from restored tabs by the terminal plugin's own map from a
 * content to its classic widget.
 *
 * Focusing a terminal selects its tab in the content manager that holds the tab, which activates the tool window
 * first when it is not active, and then moves the keyboard focus into the terminal view. A terminal in the editor
 * area is focused in the editor window that holds its file, which is selected there and brought to the front,
 * and then, a moment later on the event dispatch thread, the keyboard focus goes into the editor. No file is opened
 * for it.
 *
 * A terminal holds a component when the component is the component of its view or inside it, so a terminal has the keyboard
 * focus when the focus owner is a descendant of that component, in the tool window and in the editor area alike. A terminal
 * without a view, a restored tab that is not started, holds nothing.
 *
 * The process id of the shell comes from the start options of the view, the terminal plugin's experimental API for it.
 * The source reports it while the terminal runs, and a change of it as a change of the terminal. The id of the shell
 * that the terminal plugin holds in its internal session is not used.
 *
 * The title is the label of the terminal tab. The tab recomputes its label when the title changes and when a
 * command finishes, from the title, the process type and whether a command runs, all as they are at that moment
 * (`TerminalTitleUpdating` of the terminal plugin). The source recomputes it on the same events, from the same
 * inputs, and on no other event. Its first label is made at the attach from the present title and from the inputs
 * that are available then; the tab gets the same label at its next update, and until then it can show an older one.
 *
 * Every event that adds a terminal arrives on the event dispatch thread, and so does the first call of
 * [terminals]; only the end of a terminal and the readers of the list come from other threads.
 *
 * The source never creates the Terminal tool window's content: it reads `contentManagerIfCreated`, and attaches
 * when the tool window is shown or when a terminal appears.
 *
 * The terminal plugin restores the tabs of a trusted project in its own listener of `toolWindowShown` for the Terminal tool window, when
 * the tool window is first shown, and it selects the first tab, which starts its session. [onTabsListed] is called on a later turn of the
 * event queue after that event, when that listener has finished, and for a tool window that is shown when the source starts.
 *
 * The restore of an agent uses the public API of the terminal plugin only: it selects the content of the not started tab without the
 * keyboard focus (`ContentManager.setSelectedContent(content, false)`), waits for the session state of its view, waits for the shell
 * integration (`shellIntegrationDeferred` and `outputStatus`), and sends the command line with `createSendTextBuilder().shouldExecute()`,
 * after it checked the process type of the startup options and `hasChildProcesses()`.
 *
 * @param scope the scope of the plugin's service, never the scope of a terminal
 * @param parent the plugin-owned disposable that ends every registration of the source
 * @param isTrusted whether the project is trusted, which is whether the terminal plugin restores its tabs; the tests say otherwise, because a
 * test environment trusts every project
 */
internal class IdeTerminalSource(
    private val project: Project,
    private val scope: CoroutineScope,
    parent: Disposable,
    private val isTrusted: (Project) -> Boolean = { TrustedProjects.isProjectTrusted(it) },
) : TerminalSource {
    private val disposable = Disposer.newCheckedDisposable(parent, "IdeTerminalSource")
    private val lock = Any()
    private val terminals = mutableListOf<IdeTerminal>()
    private var attached = false
    private var detached = false
    private val appearListeners = CopyOnWriteArrayList<(TerminalHandle) -> Unit>()
    private val tabsListedListeners = mutableListOf<(TerminalHandle?) -> Unit>()

    // Set when the tabs were listed, with the terminal of the tab that was selected then. Guarded by the lock.
    private var tabsListedWith: TabsListed? = null

    // Whether this source saw the event that shows the Terminal tool window, and so saw the restoration of the tabs happen.
    @Volatile private var shownObserved = false

    private val contentListener =
        object : ContentManagerListener {
            override fun contentAdded(event: ContentManagerEvent) {
                adopt(event.content)
                refreshTabPositions()
                idePanes.changed()
            }

            override fun contentRemoved(event: ContentManagerEvent) {
                if (event.content.getUserData(Content.TEMPORARY_REMOVED_KEY) != true) {
                    synchronized(lock) { terminals.find { it.pendingContent === event.content } }?.close()
                }
                // A move, for example to the editor area, is no end: the terminal stays and is no tab of the tool window until it returns.
                refreshTabPositions()
                idePanes.changed()
            }

            // A tab that the user dragged to another place is seen at the next event of the tool window, as the IDE stores it.
            override fun selectionChanged(event: ContentManagerEvent) {
                refreshTabPositions()
                idePanes.changed()
            }
        }

    private fun terminalToolWindow(): ToolWindow? =
        ToolWindowManager.getInstance(project).getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)

    // The panes of the tool window, with the platform's content managers and splitters. IDE 2026.1 lists the tabs of a split pane in no content manager
    // that the plugin can read, so there the panes are not offered, and the layout stays as the IDE made it.
    private val idePanes =
        IdePanes(
            topManager = { terminalToolWindow()?.contentManagerIfCreated },
            canSplit = { terminalToolWindow()?.canSplitTabs() == true },
            handleOf = { content -> terminalOf(content) },
            contentOf = { handle -> (handle as? IdeTerminal)?.tabContent() },
            dataNote = { splitter -> IdePanes.toolWindowNote(terminalToolWindow(), splitter) },
            split = ActionSplit(PlatformBuildingCalls),
            building = PlatformBuildingCalls,
        )

    override val panes: ToolWindowPanes? get() = idePanes.takeUnless { tabsOnlyInTabManager }

    init {
        Disposer.register(disposable) { idePanes.close() }
        val connection = project.messageBus.connect(disposable)
        connection.subscribe(
            TerminalTabsManagerListener.TOPIC,
            object : TerminalTabsManagerListener {
                override fun terminalViewCreated(view: TerminalView) {
                    attach()
                    // The tab of the view does not exist yet. A tab in the tool window, and a restored tab that gets
                    // its view, report themselves right after this call, so a view that is still unknown after that
                    // lives in the editor area.
                    scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) {
                        // The source can end before this runs, and a terminal cannot join a disposed source.
                        if (!disposable.isDisposed) adoptView(view)
                    }
                    refreshTabPositionsLater()
                }

                override fun tabAdded(tab: TerminalToolWindowTab) {
                    attach()
                    adopt(tab.content)
                    refreshTabPositionsLater()
                }

                override fun tabDetached(tab: TerminalToolWindowTab) {
                    refreshTabPositionsLater()
                }
            },
        )
        connection.subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                override fun toolWindowShown(toolWindow: ToolWindow) {
                    if (toolWindow.id != TerminalToolWindowFactory.TOOL_WINDOW_ID) return
                    attach()
                    // The platform restores the tabs in its listener of this event, which runs after this one: what follows sees them.
                    shownObserved = true
                    listTabsAfterTheEvent()
                }
            },
        )
    }

    override fun terminals(): List<TerminalHandle> {
        attach()
        editorTerminals().forEach { adoptView(it.second) }
        return synchronized(lock) { terminals.toList() }
    }

    override fun onTerminalAppeared(listener: (TerminalHandle) -> Unit): AutoCloseable {
        appearListeners += listener
        return AutoCloseable { appearListeners -= listener }
    }

    override fun onTabsListed(listener: (TerminalHandle?) -> Unit): AutoCloseable {
        val active = AtomicBoolean(true)
        // A listener is told once: by the listing, when it is registered before it, or by its own turn of the queue, when it is registered after.
        val told =
            synchronized(lock) {
                tabsListedWith.also { if (it == null) tabsListedListeners += listener }
            }
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)
        when {
            // The tabs were listed before this listener came: it gets what the others got, on a later turn as they did.
            told != null -> {
                scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) {
                    if (active.get() && !disposable.isDisposed) listener(told.selected)
                }
            }

            // A tool window that is shown already has its tabs, so the listener is not left waiting for an event that has passed.
            toolWindow != null && toolWindow.isVisible && toolWindow.contentManagerIfCreated != null -> {
                listTabsAfterTheEvent()
            }
        }
        return AutoCloseable {
            active.set(false)
            synchronized(lock) { tabsListedListeners -= listener }
        }
    }

    // The platform restores the tabs in its own listener of the event that shows the tool window, and the listeners of an event run one
    // after another on the event dispatch thread, so what follows the event is after them all. The tabs of a project that is not trusted
    // are not restored, and it is not told that they are listed.
    private fun listTabsAfterTheEvent() {
        scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) {
            if (disposable.isDisposed || project.isDisposed || !isTrusted(project)) return@launch
            val (selected, listeners) =
                synchronized(lock) {
                    if (tabsListedWith != null) return@launch
                    refreshTabPositions()
                    val selected = startedByIde()
                    tabsListedWith = TabsListed(selected)
                    selected to tabsListedListeners.toList().also { tabsListedListeners.clear() }
                }
            listeners.forEach { it(selected) }
        }
    }

    // The terminal of the tab that the IDE started itself, or null. The platform rule (`TerminalToolWindowTabsManagerImpl.restoreTabs`): it adds
    // the restored tabs at their stored places, and when the tool window had no tab before, it selects the first tab of the tool window, which
    // builds that tab and starts its session. The tab is the first one by position, whatever is selected later, so the selection now says
    // nothing. When this source saw the restoration, that selection is there still unless the user moved it; when it did not see it (the
    // tool window was shown before the source attached), the first tab is the one, and the model gives the exception only to such a tab
    // that runs an idle shell, so a tab that the user started after it is not taken. The caller holds the lock.
    private fun startedByIde(): IdeTerminal? {
        val manager =
            ToolWindowManager
                .getInstance(project)
                .getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)
                ?.contentManagerIfCreated ?: return null
        val first = manager.contents.firstOrNull() ?: return null
        if (shownObserved && manager.selectedContent !== first) return null
        return terminalOf(first)
    }

    // IDE 2026.1 sends no event of the content manager for a tab that a split pane adds or loses, and a tab is announced before its content
    // sits in its manager, so the places are read again on the next turn of the event queue after each event of the tab manager.
    private fun refreshTabPositionsLater() {
        scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) {
            if (!disposable.isDisposed && !project.isDisposed) refreshTabPositions()
        }
    }

    // The place of each terminal among the tabs of the Terminal tool window, in the order of its content manager now, or -1 for a terminal
    // that is no tab of it. Call it on the event dispatch thread, where the content manager is read.
    private fun refreshTabPositions() {
        val order = toolWindowTabs()
        synchronized(lock) { terminals.toList() }.forEach { terminal -> terminal.placeAt(order.indexOfFirst(terminal::isTabOf)) }
    }

    override suspend fun <T> restoring(block: suspend () -> T): T {
        val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)
        // The session of a tab starts while the tab is shown, so the tool window is shown. It is not activated, which would take the focus.
        if (toolWindow != null && !toolWindow.isVisible) PlatformCall.of(ToolWindow::class.java, toolWindow, "show").await()
        val manager = toolWindow?.contentManagerIfCreated
        val selected = manager?.selectedContent
        // Once, at the end, and only when the tab is still there and another one is selected now. It is asked again when the call runs.
        val reselect =
            BooleanSupplier {
                selected != null && !disposable.isDisposed && !project.isDisposed &&
                    manager.selectedContent !== selected && manager.getIndexOfContent(selected) >= 0
            }
        try {
            return block()
        } finally {
            // The restore needs no result of it, so it does not wait for the turn of the call, also when it was cancelled.
            if (reselect.asBoolean) {
                select(
                    manager!!,
                    selected!!,
                    false,
                ).onlyIf(reselect).runLater("The selection of a tab after the restore failed")
            }
        }
    }

    // The selection of a tab can build its terminal, so it is made by the event queue and not by the plugin, see [PlatformCall].
    private fun select(
        manager: ContentManager,
        content: Content,
        focus: Boolean,
    ) = PlatformCall.of(ContentManager::class.java, manager, "setSelectedContent", content, focus)

    override suspend fun openTab(
        directory: Path,
        name: String,
    ): TerminalHandle? {
        if (disposable.isDisposed || project.isDisposed) return null
        // The public builder of the terminal plugin: the shell starts at once, in the directory, and the tab is the tab of the user, so it takes
        // the keyboard focus. The name is the one that the user gives a tab, and the shell is the default shell of the IDE.
        val builder =
            TerminalToolWindowTabsManager
                .getInstance(project)
                .createTabBuilder()
                .workingDirectory(directory.toString())
                .tabName(name)
                .requestFocus(true)
                .deferSessionStartUntilUiShown(false)
        // The platform builds the terminal in this call, so the event queue makes it, see [PlatformCall].
        val tab = PlatformCall.of(TerminalToolWindowTabBuilder::class.java, builder, "createTab").await() as TerminalToolWindowTab
        if (disposable.isDisposed || project.isDisposed) return null
        // The tab is announced to the listeners of the tab manager as well; this makes sure it is a terminal of the source now.
        attach()
        adopt(tab.content)
        refreshTabPositions()
        val terminal = terminalOf(tab.content) ?: return null
        // Shows the tool window, selects the tab and moves the focus into it, as a click on the row of the terminal does.
        terminal.focus()
        return terminal
    }

    /** Listens to the contents of the Terminal tool window, once its content exists, and adopts the contents it has. */
    private fun attach() {
        val manager =
            ToolWindowManager
                .getInstance(project)
                .getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)
                ?.contentManagerIfCreated ?: return
        synchronized(lock) {
            if (attached) return
            attached = true
        }
        // A source that is disposed meanwhile refuses the registration, and then there is nothing to listen to. A disposal that comes
        // between the registration and the adding would remove a listener that is not there yet, so adding and removing exclude each
        // other, and the removal also ends any later adding.
        if (!Disposer.tryRegister(disposable) {
                synchronized(lock) {
                    detached = true
                    manager.removeRecursiveListener(contentListener)
                }
            }
        ) {
            return
        }
        synchronized(lock) {
            if (detached) return
            manager.addRecursiveListener(contentListener)
        }
        toolWindowTabs().forEach(::adopt)
        refreshTabPositions()
    }

    /** Lists the terminal of a tab, or the not started tab, or connects the not started tab to its new view. */
    private fun adopt(content: Content) {
        val view = content.terminalTab(project)?.view
        if (view == null && TerminalToolWindowManager.findWidgetByContent(content) != null) return
        val known = terminalOf(content)
        when {
            known == null -> create(IdeTerminal(content.takeIf { view == null }, view, tabPosition = toolWindowTabs().indexOf(content)))
            view != null && known.view == null -> known.connect(view)
        }
    }

    // The contents of the Terminal tool window in the order of its tabs, or none while its content manager does not exist. In IDE 2026.1 the
    // tabs of a split pane are not among the contents of the content manager, so the tabs of the tab manager, in the order in which the IDE
    // created them, which is the order in which it restores them, come first, without the terminals that moved to the editor area, and the
    // contents of the content manager that are no terminal tab after them.
    private fun toolWindowTabs(): List<Content> {
        val contents =
            ToolWindowManager
                .getInstance(project)
                .getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)
                ?.contentManagerIfCreated
                ?.contentsRecursively
                ?: return emptyList()
        if (!tabsOnlyInTabManager) return contents
        val inEditors = editorTerminals().map { it.second }.toSet()
        val tabs =
            TerminalToolWindowTabsManager
                .getInstance(project)
                .tabs
                .filter { it.view !in inEditors }
                .map { it.content }
        return tabs + contents.filter { it !in tabs }
    }

    // The terminal of the content of a tab of the tool window: the restored tab that holds it, or the one that has its view.
    private fun terminalOf(content: Content): IdeTerminal? {
        val view = content.terminalTab(project)?.view
        return synchronized(lock) { terminals.firstOrNull { it.pendingContent === content || (view != null && it.view === view) } }
    }

    private fun adoptView(view: TerminalView) {
        if (synchronized(lock) { terminals.none { it.view === view } }) create(IdeTerminal(null, view, tabPosition = -1))
    }

    private fun create(terminal: IdeTerminal) {
        synchronized(lock) { terminals += terminal }
        terminal.start()
        appearListeners.forEach { it(terminal) }
    }

    /**
     * The terminals in the editor area, each as the file of its editor tab and its view. The sequence is lazy: it reads
     * an editor when the caller asks for the next terminal, so the caller consumes it at once, on the event dispatch
     * thread. A terminal that was restored there has no view until its editor tab is first shown; the editor then has
     * no focusable component, and the terminal appears later through `terminalViewCreated`.
     */
    private fun editorTerminals(): Sequence<Pair<VirtualFile, TerminalView>> =
        FileEditorManager.getInstance(project).allEditors.asSequence().mapNotNull { editor ->
            val file = editor.file?.takeIf { it.fileType.name in EDITOR_FILE_TYPES } ?: return@mapNotNull null
            val view =
                editor.preferredFocusedComponent
                    ?.let { DataManager.getInstance().getDataContext(it).getData(TerminalView.DATA_KEY) } ?: return@mapNotNull null
            file to view
        }

    private inner class IdeTerminal(
        @Volatile var pendingContent: Content?,
        @Volatile var view: TerminalView?,
        @Volatile override var tabPosition: Int,
    ) : TerminalHandle {
        private val terminalDisposable = Disposer.newDisposable(disposable, "IdeTerminal")
        private val changedListeners = CopyOnWriteArrayList<() -> Unit>()
        private val titleListeners = CopyOnWriteArrayList<() -> Unit>()

        // Two numbers that stand for the application title, see AgentTitle.fingerprintOf: its length and its hash. Any change of what the
        // program set shows as a change of them, and a change of the name of the tab or of the tag does not. They are not the title and
        // cannot give it back, and no string or reference to it is kept. The title is read once for each change of it, and only a hash
        // collision of two titles of the same length is not seen.
        @Volatile private var applicationTitleFingerprint = 0L
        private val closedListeners = mutableListOf<() -> Unit>()
        private var closed = false

        private val isClosed get() = synchronized(this) { closed }

        // Serialises the updates of title and state, which come from several threads: a later update must not be
        // overwritten by an earlier one that read its inputs before the change.
        private val updateLock = Any()

        // What the label depends on besides the title: the process type and whether a command runs. They are read at
        // the moment of the update, as the tab reads them, and changing them updates nothing.
        @Volatile private var nonShell = false

        // The process id that the start options of the view report: null before the start, and for a shell that runs
        // elsewhere (WSL, a Dev Container).
        @Volatile private var startedPid: Long? = null

        @Volatile private var shellIntegration: TerminalShellIntegration? = null

        // Ends the registrations that follow a restored tab: the name listener, and the end of its content.
        private var pendingWatch: Disposable? = null

        @Volatile override var title = ""
            private set

        @Volatile override var state = TerminalState.NOT_STARTED
            private set

        // Set by the end of a command that the shell integration reports, and never cleared: the restore of the agents must know that the
        // idle shell of a tab is no longer the one that the IDE started.
        @Volatile override var commandRan = false
            private set

        // The title is read from the view each time: the terminal plugin keeps it, and the plugin keeps no copy of text that a
        // program controls.
        override val applicationTitle: String get() = view?.title?.applicationTitle.orEmpty()

        // The id is of no use once the shell exited, and the terminal plugin keeps the start options.
        override val shellPid: Long? get() = startedPid.takeIf { state == TerminalState.RUNNING }

        // The program that the IDE started as the shell of the tab names the shell; a view that has not reported its start options tells nothing.
        override val shellKind: ShellKind
            get() =
                view
                    ?.startupOptionsDeferred
                    ?.getNow()
                    ?.shellCommand
                    ?.let(ShellKind::of) ?: ShellKind.UNKNOWN

        // The content of the tab of this terminal in the tool window, or null when it has none: a terminal in the editor area, and a closed one.
        fun tabContent(): Content? =
            pendingContent ?: view?.let { tabView -> toolWindowTabs().firstOrNull { it.terminalTab(project)?.view === tabView } }

        // A restored tab keeps its content while it is in the editor area, so the place decides whether the terminal has a tab here.
        // The plugin changes no tab whose icon the IDE can copy, see [ContentTab.iconCanBeCopied].
        override val tab: TerminalTab?
            get() = if (isClosed || !inToolWindow || ContentTab.iconCanBeCopied()) null else tabContent()?.let { ContentTab(project, it) }

        // Whether [content] is the content of the tab of this terminal.
        fun isTabOf(content: Content): Boolean {
            val tabView = content.terminalTab(project)?.view
            return pendingContent === content || (tabView != null && view === tabView)
        }

        /** Takes the place among the tabs of the tool window, or -1 for a terminal that is none, and reports a change. */
        fun placeAt(position: Int) {
            if (tabPosition == position) return
            update { tabPosition = position }
        }

        fun start() {
            view?.let(::wire)
            pendingContent?.let(::watchPending)
        }

        fun connect(view: TerminalView) {
            synchronized(updateLock) {
                this.view = view
                pendingContent = null
            }
            pendingWatch?.let(Disposer::dispose)
            pendingWatch = null
            wire(view)
        }

        /** Follows a restored tab: its name, which the user can change, and the disposal of its content. */
        private fun watchPending(content: Content) {
            val watch = Disposer.newDisposable(terminalDisposable, "PendingTab")
            val rename = PropertyChangeListener { if (it.propertyName == Content.PROP_DISPLAY_NAME) updateTitle() }
            content.addPropertyChangeListener(rename)
            // A content that sits in the editor area and is closed there before it is shown is disposed with no
            // removal from the tool window. The disposable is the plugin's, in the tree of the content only until
            // this registration ends, so that nothing of the plugin stays in the content after an unload.
            var watching = true
            val disposal = Disposable { if (watching) close() }
            Disposer.register(content, disposal)
            Disposer.register(watch) {
                watching = false
                content.removePropertyChangeListener(rename)
                Disposer.dispose(disposal)
            }
            pendingWatch = watch
            updateTitle()
        }

        /** Follows the view: its title, its session state, and the commands that run in its shell. */
        private fun wire(view: TerminalView) {
            // A terminal that existed before the source attached (a plugin installed or updated with terminals open, a
            // terminal restored by the IDE) has its start options and its shell integration already. The first label is
            // made from the present title and from the inputs that are available now, read with `getNow` the way the tab
            // reads them at its triggers, and not a moment later in the coroutine below. This is the label that the tab
            // gets at its next update; until then the tab can show an older label, because it updates only at a title
            // change or the end of a command, throttled, and not when an input completes.
            view.startupOptionsDeferred.getNow()?.let { nonShell = it.processType == TerminalProcessType.NON_SHELL }
            view.shellIntegrationDeferred.getNow()?.let { shellIntegration = it }
            applicationTitleFingerprint = AgentTitle.fingerprintOf(view.title.applicationTitle.orEmpty())
            view.title.addTitleListener(
                object : TerminalTitleListener {
                    // The platform calls it when any part of the title differs from before: the name of the tab and the tag as well as what the
                    // program set. The listeners of the title are told only when the program set another title, and before the change
                    // is announced, so that whoever listens to both knows that the change that follows is one of the application title.
                    override fun onTitleChanged(terminalTitle: TerminalTitle) {
                        val fingerprint = AgentTitle.fingerprintOf(terminalTitle.applicationTitle.orEmpty())
                        if (fingerprint != applicationTitleFingerprint) {
                            applicationTitleFingerprint = fingerprint
                            titleListeners.forEach { it() }
                        }
                        updateTitle()
                    }
                },
                terminalDisposable,
            )
            val job =
                scope.launch {
                    launch { view.sessionState.collect { updateState(view) } }
                    launch {
                        val options = view.startupOptionsDeferred.await()
                        nonShell = options.processType == TerminalProcessType.NON_SHELL
                        update { startedPid = options.pid }
                    }
                    launch {
                        val integration = view.shellIntegrationDeferred.await()
                        shellIntegration = integration
                        // The parent joins the terminal's tree after the listener is added: the terminal can end while
                        // this coroutine runs, and a parent that is already disposed rejects a listener.
                        val commands = Disposer.newDisposable()
                        integration.addCommandExecutionListener(
                            commands,
                            object : TerminalCommandExecutionListener {
                                override fun commandFinished(event: TerminalCommandFinishedEvent) {
                                    update { commandRan = true }
                                    updateTitle()
                                }
                            },
                        )
                        if (!Disposer.tryRegister(terminalDisposable, commands)) Disposer.dispose(commands)
                    }
                }
            var completion: DisposableHandle? = null
            Disposer.register(terminalDisposable) {
                job.cancel()
                completion?.dispose()
            }
            completion =
                view.coroutineScope.coroutineContext.job
                    .invokeOnCompletion { close() }
            updateTitle()
            updateState(view)
        }

        /** Makes the label the way the terminal tab makes it, and tells the listeners. */
        private fun updateTitle() =
            update {
                val view = view
                title =
                    if (view == null) {
                        pendingContent?.displayName.orEmpty()
                    } else {
                        view.title.buildSettingsAwareTitle(commandRunning)
                    }
            }

        // Whether a command runs, as the terminal tab reads it for its label and for the name that its Rename action offers.
        private val commandRunning get() = nonShell || shellIntegration?.outputStatus?.value == TerminalOutputStatus.ExecutingCommand

        private fun updateState(view: TerminalView) =
            update {
                state =
                    when (view.sessionState.value) {
                        TerminalViewSessionState.NotStarted -> TerminalState.NOT_STARTED
                        TerminalViewSessionState.Running -> TerminalState.RUNNING
                        TerminalViewSessionState.Terminated -> TerminalState.EXITED
                    }
            }

        private fun update(change: () -> Unit) {
            synchronized(updateLock, change)
            changedListeners.forEach { it() }
        }

        fun close() {
            val toNotify =
                synchronized(this) {
                    if (closed) return
                    closed = true
                    closedListeners.toList().also { closedListeners.clear() }
                }
            synchronized(lock) { terminals -= this }
            Disposer.dispose(terminalDisposable)
            toNotify.forEach { it() }
            // The tabs behind a closed tab move up.
            if (!disposable.isDisposed) refreshTabPositionsLater()
        }

        // The name that the terminal plugin stores for the tab: the name that the user gave it, or else its default name, as the plugin writes
        // it when it stores the tabs (the title of the view without the title that the program set and without the tag). A tab that is not
        // started has the name that was stored. Read each time: it is the user's or the plugin's text, and the handle keeps no copy.
        override val tabName: String
            get() {
                if (isClosed) return ""
                val view = view ?: return pendingContent?.displayName.orEmpty()
                return (view.title.userDefinedTitle ?: view.title.defaultTitle).orEmpty()
            }

        override suspend fun start(limit: Duration): StartResult {
            if (isClosed) return StartResult.FAILED
            // A terminal whose session was started already, by the user or by the IDE, is not started by the restore.
            if (state !=
                TerminalState.NOT_STARTED
            ) {
                return if (state == TerminalState.RUNNING) StartResult.WAS_RUNNING else StartResult.FAILED
            }
            // A restored tab has no session until it is selected and shown. Selecting it without the focus keeps the focus where it is.
            pendingContent?.let { content ->
                val manager = content.manager ?: return StartResult.FAILED
                // The selection builds the terminal of the tab, so the event queue makes it, see [PlatformCall]. It is not made when the
                // restore is cancelled before its turn, nor when the terminal ended or the tab moved meanwhile.
                // When the call is skipped, nothing starts, and the restore does not wait for a session that cannot come.
                var made = false
                select(manager, content, false)
                    .onlyIf { (!isClosed && content.manager === manager).also { made = it } }
                    .await()
                if (!made) return StartResult.FAILED
            }
            withTimeoutOrNull(limit) { awaitUntil { isClosed || state != TerminalState.NOT_STARTED } }
            return if (!isClosed && state == TerminalState.RUNNING) StartResult.STARTED else StartResult.FAILED
        }

        override suspend fun awaitPrompt(limit: Duration): Boolean {
            val view = view ?: return false
            return try {
                withTimeoutOrNull(limit) {
                    view.shellIntegrationDeferred
                        .await()
                        .outputStatus
                        .first { it == TerminalOutputStatus.TypingCommand }
                    true
                } ?: false
            } catch (e: CancellationException) {
                // A shell integration that the terminal plugin cancelled is no prompt. Only the cancellation of the restore itself goes on.
                currentCoroutineContext().ensureActive()
                false
            }
        }

        override val atPrompt: Boolean get() = view?.let { promptReady(it) } == true

        // The IDE reports the directory of the shell at each prompt; before the first report it is empty.
        override val currentDirectory: String?
            get() =
                try {
                    view?.getCurrentDirectory()?.takeIf { it.isNotBlank() }
                } catch (_: RuntimeException) {
                    null
                }

        override suspend fun send(
            commandLine: String,
            stillAllowed: () -> Boolean,
        ): Boolean = sendChecked(commandLine, stillAllowed, emptyPromptOnly = false)

        override suspend fun sendToEmptyPrompt(
            commandLine: String,
            stillAllowed: () -> Boolean,
        ): Boolean = sendChecked(commandLine, stillAllowed, emptyPromptOnly = true)

        private suspend fun sendChecked(
            commandLine: String,
            stillAllowed: () -> Boolean,
            emptyPromptOnly: Boolean,
        ): Boolean {
            val view = view ?: return false
            if (!canReceiveCommand(view, stillAllowed) || view.hasChildProcesses()) return false
            // The question above suspended: what it looked at can have changed meanwhile, also to the same value as before. Everything is asked
            // again, and nothing suspends between the last answer and the send.
            if (!canReceiveCommand(view, stillAllowed)) return false
            if (emptyPromptOnly && !PromptText.isEmpty(view)) return false
            view.createSendTextBuilder().shouldExecute().send(commandLine)
            return true
        }

        // The terminal is a tab of the tool window, which the IDE restored and the restore may act on, and a plain shell of the IDE that runs and
        // waits for a command: its session runs, it is not a program that the
        // terminal runs in place of a shell, and the shell integration says that the prompt is ready. Without that report there is no sign
        // that the shell is at a prompt, and a shell can wait for input in a startup script, so nothing is sent.
        private fun canReceiveCommand(
            view: TerminalView,
            stillAllowed: () -> Boolean,
        ): Boolean = stillAllowed() && promptReady(view)

        private fun promptReady(view: TerminalView): Boolean {
            if (isClosed || state != TerminalState.RUNNING || !inToolWindow) return false
            if (view.startupOptionsDeferred.getNow()?.processType != TerminalProcessType.SHELL) return false
            val integration = view.shellIntegrationDeferred.getNow() ?: return false
            return integration.outputStatus.value == TerminalOutputStatus.TypingCommand
        }

        // Suspends until [done] is true, which is checked now, after each change of the terminal, and when it closes.
        private suspend fun awaitUntil(done: () -> Boolean) {
            if (done()) return
            var registrations: List<AutoCloseable> = emptyList()
            try {
                suspendCancellableCoroutine { continuation ->
                    val resumed = AtomicBoolean()
                    val check = {
                        if (done() && resumed.compareAndSet(false, true)) continuation.resume(Unit)
                    }
                    registrations = listOf(onChanged(check), onClosed(check))
                    check()
                }
            } finally {
                registrations.forEach(AutoCloseable::close)
            }
        }

        override fun focus() {
            if (isClosed) return
            val view = view
            val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)
            // The tab sits in the Terminal tool window, possibly in a split pane, or it does not and the terminal is in
            // the editor area. A tab that moved to the editor has no manager.
            val content =
                pendingContent
                    ?: view?.let { tabView ->
                        toolWindowTabs().firstOrNull { it.terminalTab(project)?.view === tabView }
                    }
            val manager = content?.manager
            // A tab in a split pane of IDE 2026.1 has no content manager that the plugin can reach, and is still a tab of the tool window.
            if (toolWindow != null && content != null && (manager != null || inToolWindow)) {
                // The selection can build the terminal of the tab, and so can the activation of the tool window, so both are made by the
                // event queue, see [PlatformCall]. The tool window runs the selection later, when it is active: the terminal can have ended
                // and the tab can have moved since, and the call asks again when it runs, the activation too.
                val stillThere =
                    BooleanSupplier { !isClosed && !project.isDisposed && !disposable.isDisposed && content.manager === manager }
                val select =
                    listOfNotNull(
                        manager?.let { select(it, content, true) },
                        view?.let {
                            PlatformCall.of(
                                IdeFocusManager::class.java,
                                IdeFocusManager.getInstance(project),
                                "requestFocus",
                                PlatformCall.of(TerminalView::class.java, it, "getPreferredFocusableComponent"),
                                true,
                            )
                        },
                    ).reduceOrNull(PlatformCall::then)?.onlyIf(stillThere) ?: return
                val activate = PlatformCall.of(ToolWindow::class.java, toolWindow, "activate", select.asRunnable(), false, false)
                PlatformCall
                    .choose({ toolWindow.isActive }, select, activate)
                    .onlyIf(stillThere)
                    .runLater("The focus of a terminal failed")
            } else if (view != null) {
                // Select the editor tab where it is: in a window of the editor area other than the current one or in a
                // detached window. No file is opened: a call that opens a file creates a second tab in the current window
                // or closes this one. A tab that is not open any more is left alone.
                val file = editorTerminals().firstOrNull { it.second === view }?.first ?: return
                val editors = FileEditorManagerEx.getInstanceEx(project)
                val window =
                    editors.currentWindow?.takeIf { it.isFileOpen(file) }
                        ?: editors.windows.firstOrNull { it.isFileOpen(file) }
                        ?: return
                window.setSelectedComposite(file, false)
                // Not editors.currentWindow = window: its setter fails for a window of another splitters, a detached one.
                window.setAsCurrentWindow(false)
                window.toFront()
                // The focus is requested after the window changes above have settled, and only if the source, the project
                // and the tab still exist then. The source's scope ends with the plugin, so the request cannot outlive it.
                scope.launch(Dispatchers.EDT + ModalityState.nonModal().asContextElement()) {
                    if (disposable.isDisposed || project.isDisposed || !window.isFileOpen(file)) return@launch
                    val target = window.getComposite(file)?.preferredFocusedComponent
                    if (target != null) IdeFocusManager.getGlobalInstance().requestFocusInProject(target, project)
                }
            }
        }

        // The name that the Rename action of the tab offers: the platform builds it with the same call, from the title of the view.
        // The title is a platform object that keeps the text, so this reads it again each time and the plugin keeps no copy.
        override fun nameToEdit(): String? = if (isClosed) null else view?.title?.buildSettingsAwareFullTitle(commandRunning)

        // The Rename action of the tab, of a tab in the Terminal tool window, in a split pane and in the editor area, changes the
        // title of the view this way and no other. The title tells its listeners, and the one of this handle updates [title].
        override fun rename(name: String) {
            if (isClosed) return
            view?.title?.change { userDefinedTitle = name }
        }

        override val viewComponent: Component? get() = view?.component

        override fun holds(component: Component): Boolean = view?.let { SwingUtilities.isDescendingFrom(component, it.component) } == true

        override fun onChanged(listener: () -> Unit): AutoCloseable {
            changedListeners += listener
            return AutoCloseable { changedListeners -= listener }
        }

        override fun onTitleChanged(listener: () -> Unit): AutoCloseable {
            titleListeners += listener
            return AutoCloseable { titleListeners -= listener }
        }

        override fun onClosed(listener: () -> Unit): AutoCloseable {
            val alreadyClosed =
                synchronized(this) {
                    if (!closed) closedListeners += listener
                    closed
                }
            if (alreadyClosed) {
                listener()
                return AutoCloseable {}
            }
            return AutoCloseable { synchronized(this) { closedListeners -= listener } }
        }
    }

    // What the listeners of the listing were told: the terminal of the tab that was selected.
    private class TabsListed(
        val selected: TerminalHandle?,
    )

    private companion object {
        /** The file types of the editor tabs that hold a terminal: the platform's tab-in-editor type, and the terminal plugin's own. */
        val EDITOR_FILE_TYPES = setOf("TOOL_WINDOW_TAB", "Terminal View")
    }
}

/**
 * What the user typed at the prompt of a terminal, read from the public blocks of its shell integration: the text of the regular screen from
 * where the command of the active block begins to the end of the output. Typed text, a suggestion that the shell shows after the cursor and a
 * right-hand prompt all count as text, so a prompt that shows any of them is not empty: that only sends a choice of the menu to a new tab. Call
 * it on the event dispatch thread, where the screen model is read.
 */
internal object PromptText {
    /**
     * Whether nothing is typed at the prompt of [view]. False when something is, and also when that cannot be told: no active command block,
     * a command that has not begun, a full-screen program, or a model that fails.
     */
    fun isEmpty(view: TerminalView): Boolean =
        try {
            val integration = view.shellIntegrationDeferred.getNow()
            val block = integration?.blocksModel?.activeBlock as? TerminalCommandBlock
            val start = block?.commandStartOffset
            val models = view.outputModels
            val model = models.active.value
            if (start == null || model !== models.regular || start > model.endOffset) {
                false
            } else {
                model.getText(start, model.endOffset).isBlank()
            }
        } catch (_: RuntimeException) {
            false
        }
}
