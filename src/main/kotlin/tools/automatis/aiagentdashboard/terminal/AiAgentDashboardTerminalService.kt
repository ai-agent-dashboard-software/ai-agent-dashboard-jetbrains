package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.plugins.terminal.TerminalToolWindowFactory
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.agent.BoundedSessionReader
import tools.automatis.aiagentdashboard.agent.BoundedTurnReader
import tools.automatis.aiagentdashboard.agent.ClaudeSessionFile
import tools.automatis.aiagentdashboard.agent.SystemTurnFailures
import tools.automatis.aiagentdashboard.agent.TurnFailures
import tools.automatis.aiagentdashboard.agy.AgyHookState
import tools.automatis.aiagentdashboard.agy.AgyQuestionSignals
import tools.automatis.aiagentdashboard.claude.ClaudeFailureSignals
import tools.automatis.aiagentdashboard.claude.ClaudeHookState
import tools.automatis.aiagentdashboard.harness.HarnessDetector
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessTreeReader
import tools.automatis.aiagentdashboard.history.ClosedSession
import tools.automatis.aiagentdashboard.history.HistoryTerminal
import tools.automatis.aiagentdashboard.history.ProjectSessionHistory
import tools.automatis.aiagentdashboard.history.SessionIds
import tools.automatis.aiagentdashboard.kimi.KimiHookState
import tools.automatis.aiagentdashboard.kimi.KimiSignals
import tools.automatis.aiagentdashboard.model.AgentCommand
import tools.automatis.aiagentdashboard.model.AgentLaunch
import tools.automatis.aiagentdashboard.model.AgentPrograms
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.RestoreResult
import tools.automatis.aiagentdashboard.model.RestoreStep
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.guessedContinues
import tools.automatis.aiagentdashboard.notification.FrameFlashStyle
import tools.automatis.aiagentdashboard.notification.SessionNotes
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.awt.Component
import java.nio.file.Path
import javax.swing.SwingUtilities
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * What the terminal service of a project takes from outside, which the tests replace to drive the service with a source of their own and
 * with short limits, and put back when they end.
 */
internal object TerminalServiceParts {
    /** Makes the source of the terminals of a project, which the platform disposes with the service as [Disposable] says. */
    var source: (
        Project,
        CoroutineScope,
        Disposable,
    ) -> TerminalSource = { project, scope, parent -> IdeTerminalSource(project, scope, parent) }

    /** The limits of the restore of one terminal. */
    var timings: RestoreTimings = RestoreTimings()

    /** Reads the harness under each of the shells, which are processes of this machine. */
    var harnessesOf: (List<Long>) -> Map<Long, HarnessReading> = { pids ->
        // The programs that the user chose are the harness of their agent whatever their files are named, see [AgentPrograms].
        val programs = service<AgentPrograms>().recognised()
        ProcessTreeReader.processTreesOf(pids).mapValues { (pid, tree) ->
            HarnessDetector.detect(pid, tree, ProcessTreeReader.isWindows, programs)
        }
    }

    /** The time between two readings of the processes under the shells: a harness that starts or exits shows within it. */
    var detectionPeriod: Duration = 3.seconds

    /** What the hooks of Kimi Code say: the state files of the IDE. */
    var kimiSignals: () -> KimiSignals = { service<KimiHookState>().files }

    /** The time between two readings of the state files of Kimi Code, while a terminal runs it. */
    var kimiPeriod: Duration = 400.milliseconds

    /** What the hook of Claude Code says about the turns that failed: the state files of the IDE. */
    var claudeSignals: () -> ClaudeFailureSignals = { service<ClaudeHookState>().files }

    /** How the last turn of Grok and of Codex ended: their files in the home of the user. */
    var turnFailures: () -> TurnFailures = { SystemTurnFailures.create() }

    /** What the hook of Antigravity says: the state files of the IDE. */
    var agySignals: () -> AgyQuestionSignals = { service<AgyHookState>().files }

    /** The time between two readings of the state files of Antigravity, while a terminal runs it. */
    var agyPeriod: Duration = 400.milliseconds

    /** The mark of a project that tells that this run of the IDE decided the layout of its Terminal tool window, see [ProjectLayoutRun]. */
    var layoutRun: (Project) -> LayoutRun = ::ProjectLayoutRun

    /** The timer that delays the storing of a layout. */
    var layoutTimer: (CoroutineScope) -> LayoutTimer = ::ScopeLayoutTimer

    /** The keyboard focus that the layout gives back. */
    var layoutFocus: (Project) -> LayoutFocus = ::IdeLayoutFocus
}

/**
 * Keeps the terminals of one project in the shared model. The service owns the tracker and its registrations;
 * the platform disposes it with the project, and with the plugin when the plugin is unloaded.
 *
 * The harness of each terminal is found by one job, which belongs to the scope of the service and exists only while the
 * project has a terminal with a shell. It reads the processes under the shells on a background dispatcher, because
 * reading them blocks, and it repeats that every [TerminalServiceParts.detectionPeriod].
 *
 * The state of the harness of each terminal is computed by the tracker. The service tells it which terminal has the keyboard
 * focus, from the model, and gives it the reader of the session files of Claude Code, which lie in `.claude/sessions` of the
 * user's home, through the [BoundedSessionReader] of the project, so that a file that cannot be opened stalls neither the detection job
 * nor a flush, and holds none of the threads that the IDE shares or that another project reads on. The flush that follows a title change runs on the background
 * dispatcher, and waits for such a file without blocking it.
 *
 * The state of Kimi Code comes from its hooks, which the plugin adds to its settings on the user's request, see [KimiHookState]: while some terminal
 * of the project runs Kimi Code, a job reads the state files of the IDE every [TerminalServiceParts.kimiPeriod]. The hook of Antigravity tells
 * that it asks a question, which its title does not say, see [AgyHookState]: a job reads its state files every [TerminalServiceParts.agyPeriod]
 * while some terminal runs Antigravity. The hook of Claude Code tells that a turn failed, see [ClaudeHookState]: the tracker reads its state files
 * in the flush that decides the end of a turn. The files of Grok and of Codex tell how a turn ended, see [tools.automatis.aiagentdashboard.grok.GrokTurns] and [tools.automatis.aiagentdashboard.codex.CodexTurns]: the tracker reads
 * the end of them in that flush too, through the [BoundedTurnReader] of the project.
 *
 * The service opens a session of the history in a new tab, see [openSession], and remembers which session it resumed in which terminal, see
 * [sessionOfTerminal]. It also runs the restore of the agents of the project after an IDE restart, see [restore], and tells the model when the tabs of
 * the Terminal tool window are listed. The restore is a job of the scope of the service, so the platform cancels it when the project
 * closes or the plugin is unloaded, and [dispose] cancels it as well.
 */
@Service(Service.Level.PROJECT)
class AiAgentDashboardTerminalService(
    private val project: Project,
    private val scope: CoroutineScope,
) : Disposable {
    private val projectId = AiAgentDashboardModel.idOf(project)
    private var focusFollowing: Job? = null
    private var tabsListening: AutoCloseable? = null
    private var focusFrame: TerminalFocusFrame? = null
    private var frameFollowing: Job? = null
    private var tabMarks: TabMarks? = null
    private var marksFollowing: Job? = null
    private val sessionReader =
        BoundedSessionReader(ClaudeSessionFile(Path.of(System.getProperty("user.home"), ".claude", "sessions"))::read)
    private val turnReader = BoundedTurnReader(TerminalServiceParts.turnFailures())
    private val source = TerminalServiceParts.source(project, scope, this)
    private var restoring: Job? = null
    private var restoreRunning = false
    private val queuedRestores = ArrayDeque<Request>()
    private val opening = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private var disposed = false
    private val tracker =
        TerminalTracker(
            source = source,
            publish = { service<AiAgentDashboardModel>().setTerminals(project, it) },
            schedule = { task ->
                val job =
                    scope.launch(Dispatchers.IO) {
                        delay(TITLE_UPDATE_DELAY)
                        task()
                    }
                AutoCloseable { job.cancel() }
            },
            poll = { task ->
                val job =
                    scope.launch(Dispatchers.IO) {
                        while (isActive) {
                            task()
                            delay(TerminalServiceParts.detectionPeriod)
                        }
                    }
                AutoCloseable { job.cancel() }
            },
            harnessesOf = { pids -> TerminalServiceParts.harnessesOf(pids) },
            sessionStatus = sessionReader::statusOf,
            kimi = TerminalServiceParts.kimiSignals(),
            pollKimi = { task ->
                val job =
                    scope.launch(Dispatchers.IO) {
                        while (isActive) {
                            task()
                            delay(TerminalServiceParts.kimiPeriod)
                        }
                    }
                AutoCloseable { job.cancel() }
            },
            agy = TerminalServiceParts.agySignals(),
            pollAgy = { task ->
                val job =
                    scope.launch(Dispatchers.IO) {
                        while (isActive) {
                            task()
                            delay(TerminalServiceParts.agyPeriod)
                        }
                    }
                AutoCloseable { job.cancel() }
            },
            claudeHooks = TerminalServiceParts.claudeSignals(),
            turnRead = { harnessId, process, since, ended, late -> turnReader.outcome(harnessId, process, since, ended, late) },
            followSessions = { if (!project.isDisposed) project.service<ProjectSessionHistory>().history.refresh() },
        )
    private val layout =
        TerminalLayoutKeeper(
            source,
            StateLayoutStore(projectId) { service<AiAgentDashboardExpansionState>() },
            TerminalServiceParts.layoutRun(project),
            LayoutRecords(),
            TerminalServiceParts.layoutFocus(project),
            TerminalServiceParts.layoutTimer(scope),
            IdeLayoutLog,
            // The calls of the platform that build a terminal are made by the event queue and waited for, in the context of no modal dialog.
            { block -> scope.launch(Dispatchers.EDT + ModalityState.nonModal().asContextElement()) { block() } },
            { service<AiAgentDashboardSettings>().restoreTerminalLayout },
        )
    private val opener =
        SessionOpener(
            project,
            source,
            TerminalServiceParts.timings,
            AgentLaunch.system,
            programRefused = { harnessId -> SessionNotes.programNotUsable(project, AgentCommand.productNameOf(harnessId)) },
            notStarted = { harnessId -> SessionNotes.notStarted(project, AgentCommand.productNameOf(harnessId)) },
            resumed = tracker::sessionOpened,
        )

    /**
     * Lists the terminals of the project and follows them. Call it on the event dispatch thread. A second call
     * does nothing, and so does a call after the project is disposed.
     */
    fun start() {
        tracker.start()
        startFocusFrame()
        startTabMarks()
        layout.start()
        // The tabs that the IDE restores come when the tool window is first shown: from then on the model knows which records have no tab. The
        // records are bound to the tabs first, in the order in which the IDE restored them, and then the layout of the panes is restored, which may
        // start tabs and move them, so that no record is matched with a tab that is not the one that the IDE restored at that place.
        tabsListening =
            tabsListening ?: source.onTabsListed { selected ->
                service<AiAgentDashboardModel>().tabsListed(projectId, selected?.let(tracker::idOf))
                layout.tabsListed()
            }
        if (focusFollowing == null) {
            focusFollowing =
                scope.launch {
                    service<AiAgentDashboardModel>().seenTerminal.collect { focused ->
                        tracker.focusedTerminalChanged(focused?.takeIf { it.projectId == projectId }?.terminalId)
                    }
                }
        }
    }

    // The frame around the terminal with the keyboard focus, while the Terminal tool window is split, see [TerminalFocusFrame]. The tool
    // window shown or hidden changes which terminals are in the window, and the frame follows it.
    private fun startFocusFrame() {
        if (focusFrame != null || project.isDisposed || synchronized(this) { disposed }) return
        val frame =
            TerminalFocusFrame(
                source,
                LayeredPaneFrame(this),
                this,
                afterWindowLoss = ::afterWindowLoss,
                stateOf = ::agentStateOf,
                toolWindow = ::toolWindowContent,
                flashes = service<AiAgentDashboardModel>().frameFlashes,
                projectId = projectId,
                targetOf = ::targetOf,
                repeatWhile = { task -> repeatOnEdt(FrameFlashStyle.FRAME_MILLIS, task) },
            )
        focusFrame = frame
        frame.start()
        // The frames of the states follow what the model publishes for the terminals of this project: only a change of who has a frame
        // looks at the terminals again.
        frameFollowing =
            scope.launch {
                service<AiAgentDashboardModel>()
                    .projects
                    .map { projects -> projects.firstOrNull { it.id == projectId }?.let(TerminalPanes::stateFramesOf) }
                    .distinctUntilChanged()
                    .collect { frame.refreshLater() }
            }
        // Turning the frame off or on on the settings page shows at once.
        service<AiAgentDashboardSettings>().onChanged(frame) { frame.refreshLater() }
        onToolWindowChanged(frame::refreshLater)
    }

    // The icons and the flashes of the tabs of the Terminal tool window, see [TabMarks]. They follow what the model publishes for the terminals of
    // this project: only a change of an agent or of the place of its tab looks at the tabs again. The tool window that is shown brings its tabs.
    // The registry key of the editor tabs decides whether the tabs can be marked at all, see [ContentTab.iconCanBeCopied].
    private fun startTabMarks() {
        if (tabMarks != null || project.isDisposed || synchronized(this) { disposed }) return
        val marks =
            TabMarks(
                source,
                this,
                agentOf = ::agentOf,
                flashes = service<AiAgentDashboardModel>().flashes,
                projectId = projectId,
                targetOf = ::targetOf,
                tabRow = ::toolWindowContent,
                repeatWhile = { task -> repeatOnEdt(TabMarks.FLASH_FRAME_MILLIS, task) },
            )
        tabMarks = marks
        marks.start()
        marksFollowing =
            scope.launch {
                service<AiAgentDashboardModel>()
                    .projects
                    .map { projects -> projects.firstOrNull { it.id == projectId }?.let(TabMarks::marksOf) }
                    .distinctUntilChanged()
                    .collect { marks.refreshLater() }
            }
        onToolWindowChanged(marks::refreshLater)
        // At once and not a turn later: when the key is on, the user can open an editor tab, and it must find no icon of the plugin.
        ContentTab.onIconCanBeCopiedChanged(marks) {
            if (SwingUtilities.isEventDispatchThread()) marks.refresh() else marks.refreshLater()
        }
    }

    // The component of the content of the Terminal tool window, or null while it has none.
    // Not `ToolWindow.component`: it creates the content manager, the decorator and the header of a tool window that is not initialised yet, with the plugin on the stack, and the
    // toolbar of that header keeps the stack for good, which keeps the class loader of the plugin in memory (the plugin cannot be unloaded). Before the tool window has content there is no
    // terminal in it, no frame to draw and no tab to mark; the frame and the marks look again when the tool window is shown.
    private fun toolWindowContent(): Component? =
        ToolWindowManager
            .getInstance(project)
            .getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)
            ?.contentManagerIfCreated
            ?.component

    private fun targetOf(handle: TerminalHandle): TerminalTarget? = tracker.idOf(handle)?.let { TerminalTarget(projectId, it) }

    private fun onToolWindowChanged(listener: () -> Unit) =
        project.messageBus.connect(this).subscribe(
            ToolWindowManagerListener.TOPIC,
            object : ToolWindowManagerListener {
                // Not the overload with the tool window: it is internal API, and JetBrains Marketplace rejects a plugin that uses it.
                override fun stateChanged(
                    toolWindowManager: ToolWindowManager,
                    changeType: ToolWindowManagerListener.ToolWindowManagerEventType,
                ) = listener()

                override fun toolWindowShown(toolWindow: ToolWindow) = listener()
            },
        )

    // Runs the task every [millis] on the event dispatch thread until it says to stop: one job of the scope, which ends with the service.
    private fun repeatOnEdt(
        millis: Long,
        task: () -> Boolean,
    ): AutoCloseable {
        val job =
            scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) {
                while (isActive) {
                    delay(millis)
                    if (!task()) break
                }
            }
        return AutoCloseable { job.cancel() }
    }

    // Runs the task once on the event dispatch thread when the time of a switch between two windows is over, see [TerminalFocusFrame].
    private fun afterWindowLoss(task: () -> Unit): AutoCloseable {
        val job =
            scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) {
                delay(TerminalFocusFrame.WINDOW_SWITCH_MILLIS)
                task()
            }
        return AutoCloseable { job.cancel() }
    }

    // What the agent of a terminal does as the model publishes it, which is what the panel shows. A project that the user hid is silent,
    // as for the notifications, so its terminals have no frame of a state.
    internal fun agentStateOf(handle: TerminalHandle): AgentState = shownEntryOf(handle)?.agentState ?: AgentState.NONE

    // The agent of a terminal as the model publishes it, with the same silence of a hidden project, or null for a terminal without one.
    internal fun agentOf(handle: TerminalHandle): TabAgent? =
        shownEntryOf(handle)?.let { entry -> entry.harness?.let { TabAgent(it, entry.agentState) } }

    private fun shownEntryOf(handle: TerminalHandle): TerminalEntry? {
        val id = tracker.idOf(handle) ?: return null
        val project = service<AiAgentDashboardModel>().projects.value.firstOrNull { it.id == projectId } ?: return null
        return if (project.hidden) null else project.terminals.firstOrNull { it.id == id }
    }

    /** The live terminal of the project with that id, or null when there is none, for example after it closed. */
    fun terminal(terminalId: String): TerminalHandle? = tracker.terminal(terminalId)

    /**
     * Opens the session [sessionId] of the harness [harnessId] in a new tab of the Terminal tool window, in [directory] and named [title], and
     * resumes it there, see [SessionOpener]. Returns whether the resume command was sent. The terminal then remembers the session, see
     * [sessionOfTerminal]. Call it on the event dispatch thread, in the context of no modal dialog.
     */
    internal suspend fun openSession(
        harnessId: String,
        sessionId: String,
        directory: Path,
        title: String,
    ): Boolean {
        val id = SessionIds.forCommand(harnessId, sessionId) ?: return false
        // The same session chosen twice while the first tab waits for its prompt, or a session that runs here already, opens no second tab.
        if (!tracker.claimSession(harnessId, id)) return false
        opening.merge(harnessId, 1, Int::plus)
        try {
            return opener.open(harnessId, id, directory, title)
        } finally {
            opening.merge(harnessId, -1, Int::plus)
            tracker.releaseSession(harnessId, id)
        }
    }

    /**
     * Whether an agent of the harness is being started in a new tab of the project now (a session that the menu opens, new or past): its tab waits
     * for its prompt, and no agent is seen there yet. The latest session of the folder can be the one that it starts.
     */
    internal fun isOpening(harnessId: String): Boolean = (opening[harnessId] ?: 0) > 0

    /**
     * Opens a new session of the agent of the harness [harnessId] in a new tab of the Terminal tool window, in [directory] and named [title],
     * and starts the agent there, see [SessionOpener.openNew]. Returns whether the line was sent. Call it on the event dispatch thread, in the
     * context of no modal dialog.
     */
    internal suspend fun openNewSession(
        harnessId: String,
        directory: Path,
        title: String,
    ): Boolean {
        opening.merge(harnessId, 1, Int::plus)
        try {
            return opener.openNew(harnessId, directory, title)
        } finally {
            opening.merge(harnessId, -1, Int::plus)
        }
    }

    /**
     * Resumes the session [sessionId] of the harness [harnessId] in the terminal [terminalId], which exists already, see [SessionOpener.openHere]:
     * the session is claimed for the turn, as [openSession] does. [SessionPlace.FALLBACK] says that nothing was typed and the session is to be
     * opened in a new tab, for example when the terminal is gone. Call it on the event dispatch thread, in the context of no modal dialog.
     */
    internal suspend fun openSessionIn(
        terminalId: String,
        harnessId: String,
        sessionId: String,
        directory: Path,
    ): SessionPlace {
        val id = SessionIds.forCommand(harnessId, sessionId) ?: return SessionPlace.REFUSED
        val terminal = tracker.terminal(terminalId) ?: return SessionPlace.FALLBACK
        if (!tracker.claimSession(harnessId, id)) return SessionPlace.REFUSED
        opening.merge(harnessId, 1, Int::plus)
        try {
            return opener.openHere(terminal, harnessId, id, directory)
        } finally {
            opening.merge(harnessId, -1, Int::plus)
            tracker.releaseSession(harnessId, id)
        }
    }

    /**
     * Starts a new session of the agent of the harness [harnessId] in the terminal [terminalId], which exists already, in the directory of its
     * shell, see [SessionOpener.openNewHere]. Call it on the event dispatch thread, in the context of no modal dialog.
     */
    internal suspend fun openNewSessionIn(
        terminalId: String,
        harnessId: String,
    ): SessionPlace {
        val terminal = tracker.terminal(terminalId) ?: return SessionPlace.FALLBACK
        opening.merge(harnessId, 1, Int::plus)
        try {
            return opener.openNewHere(terminal, harnessId)
        } finally {
            opening.merge(harnessId, -1, Int::plus)
        }
    }

    /**
     * The session that the plugin resumed in the live terminal with that id, as the id of the harness and the id of the session, while the
     * agent that resumed it runs there; null for an unknown terminal and for any other terminal.
     */
    fun sessionOfTerminal(terminalId: String): Pair<String, String>? = tracker.openedSession(terminalId)

    /** The terminals of the project as its session history needs them, see [HistoryTerminal]. */
    internal fun historyTerminals(): List<HistoryTerminal> = tracker.historyTerminals()

    /** The sessions whose tab was closed in this run of the IDE, see [TerminalTracker.closedSessions]. */
    internal fun closedSessions(): List<ClosedSession> = tracker.closedSessions()

    /** The sessions that are being opened or restored now, as harness id and session id: their tab waits for its prompt, and no agent runs yet. */
    internal fun claimedSessions(): Set<Pair<String, String>> = tracker.claimedSessions()

    /**
     * The history found that the agent of [harnessId] in the terminal [terminalId] runs the session [sessionId], see
     * [TerminalTracker.sessionFound]: the restore of the agents then resumes that session by its id.
     */
    internal fun sessionFound(
        terminalId: String,
        harnessId: String,
        sessionId: String,
    ) = tracker.sessionFound(terminalId, harnessId, sessionId)

    /** The history found that the agent of [harnessId] in the terminal [terminalId] has no session of its own, see [TerminalTracker.noSessionOfItsOwn]. */
    internal fun noSessionOfItsOwn(
        terminalId: String,
        harnessId: String,
    ) = tracker.noSessionOfItsOwn(terminalId, harnessId)

    /** The id of the live terminal of the project that holds the component, or null when none does. Call it on the event dispatch thread. */
    fun terminalHolding(component: Component): String? = tracker.terminalHolding(component)

    // A restore that is asked for: the steps, what it asks the model at each turn, and what it tells when it ends.
    private class Request(
        val steps: List<RestoreStep>,
        val guard: RestoreGuard,
        val onEnd: (List<RestoreResult>?) -> Unit,
    )

    /**
     * Restores the agents of [steps], one terminal after another in the order of the steps, as [AgentRestorer] does, as a job of the scope of
     * the service on the event dispatch thread, in the context of no modal dialog: it waits while a modal dialog is open. [guard] answers what
     * the restore asks the model at each of its turns. [onEnd] runs when the restore ends, with the result of each step, or null when it was
     * cancelled, which is when the project closes or the plugin is unloaded, and when it failed.
     *
     * A restore that is asked for while another one of the project runs is not dropped: it is queued and runs when the earlier one has ended,
     * with the steps that are still on offer then, as [RestoreGuard.mayStart] says (what the earlier restore did is not done twice); it ends with
     * null and no result when none is left. Returns false, and calls nothing, when the service is disposed. Call it on the event dispatch thread.
     */
    internal fun restore(
        steps: List<RestoreStep>,
        guard: RestoreGuard,
        onEnd: (List<RestoreResult>?) -> Unit,
    ): Boolean {
        val guessed = guessedContinues(steps)
        if (guessed.isNotEmpty()) {
            // Only harness ids. The plugin could not tell whether these agents had a session of their own, so the restore continues the latest one.
            LOG.info(
                "Restore of agents: ${guessed.joinToString()} continue the latest session of the folder, the plugin could not tell if they had a session of their own",
            )
        }
        val request = Request(steps, guard, onEnd)
        val job =
            synchronized(this) {
                if (disposed) return false
                if (restoreRunning) {
                    queuedRestores += request
                    return true
                }
                restoreRunning = true
                scope
                    .launch(Dispatchers.EDT + ModalityState.nonModal().asContextElement(), start = CoroutineStart.LAZY) {
                        try {
                            var next: Request? = request
                            while (next != null) {
                                runRestore(next)
                                next = nextRestore()
                            }
                        } finally {
                            synchronized(this@AiAgentDashboardTerminalService) {
                                restoreRunning = false
                                queuedRestores.clear()
                            }
                        }
                    }.also { restoring = it }
            }
        job.start()
        return true
    }

    // The next queued restore with the steps that are still on offer, or null when there is none; a request with nothing left ends at once.
    private fun nextRestore(): Request? {
        while (true) {
            val next = synchronized(this) { if (disposed) null else queuedRestores.removeFirstOrNull() } ?: return null
            val steps = next.steps.filter { next.guard.mayStart(it) }
            if (steps.isNotEmpty()) return Request(steps, next.guard, next.onEnd)
            next.onEnd(null)
        }
    }

    private suspend fun runRestore(request: Request) {
        var results: List<RestoreResult>? = null
        try {
            results =
                AgentRestorer(
                    source,
                    TerminalServiceParts.timings,
                    request.guard,
                    ::harnessFound,
                    claim = { tracker.claimSession(it.harness.id, checkNotNull(it.sessionId)) },
                    unclaim = { tracker.releaseSession(it.harness.id, checkNotNull(it.sessionId)) },
                    resumed = {
                        terminal,
                        step,
                        ->
                        tracker.sessionOpened(terminal, step.harness.id, checkNotNull(step.sessionId))
                    },
                    launch = AgentLaunch.system,
                ).restore(request.steps.map { AgentRestorer.Target(it, tracker.terminal(it.terminalId)) })
            // Only harness ids and outcomes: no name, title or id of a session, so that a restore can be traced afterwards.
            LOG.info("Restore of agents: " + results.joinToString { "${it.step.harness.id}=${it.outcome}" })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("The restore of the agents failed", e)
        } finally {
            request.onEnd(results)
        }
    }

    // Whether the tracker found the agent of the step in its terminal, which the model shows when the tracker publishes it; waits for it
    // at most for [limit].
    private suspend fun harnessFound(
        step: RestoreStep,
        limit: Duration,
    ): Boolean =
        withTimeoutOrNull(limit) {
            service<AiAgentDashboardModel>().projects.first { projects ->
                projects.any { project ->
                    project.id == projectId && project.terminals.any { it.id == step.terminalId && it.harness?.id == step.harness.id }
                }
            }
        } != null

    /**
     * The project starts to close: the layout of the panes is not stored any more, because the tabs end with their processes, and the project that
     * opens again restores its layout. Call it on the event dispatch thread.
     */
    internal fun layoutProjectClosing() = layout.freeze()

    /** Whether the layout of the panes is decided: the tests wait for it. */
    internal val layoutSettled: Boolean get() = layout.isSettled

    // What the layout tells the records of the agents, by the ids that the tracker gave to the terminals.
    private inner class LayoutRecords : LayoutAgents {
        override fun building(tabs: Collection<TerminalHandle>) = service<AiAgentDashboardModel>().layoutBuilding(projectId, idsOf(tabs))

        override fun done(built: Collection<TerminalHandle>) = service<AiAgentDashboardModel>().layoutDone(projectId, idsOf(built))

        private fun idsOf(tabs: Collection<TerminalHandle>) = tabs.mapNotNullTo(HashSet(), tracker::idOf)
    }

    override fun dispose() {
        synchronized(this) {
            disposed = true
            restoring?.cancel()
        }
        layout.close()
        tabsListening?.close()
        frameFollowing?.cancel()
        marksFollowing?.cancel()
        tracker.dispose()
        sessionReader.close()
        turnReader.close()
    }

    private companion object {
        val LOG = logger<AiAgentDashboardTerminalService>()

        /** The delay that the terminal tool window applies to the labels of its tabs. */
        val TITLE_UPDATE_DELAY = 300.milliseconds
    }
}
