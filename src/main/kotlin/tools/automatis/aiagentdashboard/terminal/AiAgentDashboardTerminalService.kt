package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tools.automatis.aiagentdashboard.agent.BoundedSessionReader
import tools.automatis.aiagentdashboard.agent.ClaudeSessionFile
import tools.automatis.aiagentdashboard.harness.HarnessDetector
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessTreeReader
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.RestoreResult
import tools.automatis.aiagentdashboard.model.RestoreStep
import java.awt.Component
import java.nio.file.Path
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
        ProcessTreeReader.processTreesOf(pids).mapValues { (pid, tree) ->
            HarnessDetector.detect(pid, tree, ProcessTreeReader.isWindows)
        }
    }

    /** The time between two readings of the processes under the shells: a harness that starts or exits shows within it. */
    var detectionPeriod: Duration = 3.seconds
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
 * The service also runs the restore of the agents of the project after an IDE restart, see [restore], and tells the model when the tabs of
 * the Terminal tool window are listed. The restore is a job of the scope of the service, so the platform cancels it when the project
 * closes or the plugin is unloaded, and [dispose] cancels it as well.
 */
@Service(Service.Level.PROJECT)
class AiAgentDashboardTerminalService(
    project: Project,
    private val scope: CoroutineScope,
) : Disposable {
    private val projectId = AiAgentDashboardModel.idOf(project)
    private var focusFollowing: Job? = null
    private var tabsListening: AutoCloseable? = null
    private val sessionReader =
        BoundedSessionReader(ClaudeSessionFile(Path.of(System.getProperty("user.home"), ".claude", "sessions"))::read)
    private val source = TerminalServiceParts.source(project, scope, this)
    private var restoring: Job? = null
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
        )

    /**
     * Lists the terminals of the project and follows them. Call it on the event dispatch thread. A second call
     * does nothing, and so does a call after the project is disposed.
     */
    fun start() {
        tracker.start()
        // The tabs that the IDE restores come when the tool window is first shown: from then on the model knows which records have no tab.
        tabsListening =
            tabsListening ?: source.onTabsListed { selected ->
                service<AiAgentDashboardModel>().tabsListed(projectId, selected?.let(tracker::idOf))
            }
        if (focusFollowing == null) {
            focusFollowing =
                scope.launch {
                    service<AiAgentDashboardModel>().focusedTerminal.collect { focused ->
                        tracker.focusedTerminalChanged(focused?.takeIf { it.projectId == projectId }?.terminalId)
                    }
                }
        }
    }

    /** The live terminal of the project with that id, or null when there is none, for example after it closed. */
    fun terminal(terminalId: String): TerminalHandle? = tracker.terminal(terminalId)

    /** The id of the live terminal of the project that holds the component, or null when none does. Call it on the event dispatch thread. */
    fun terminalHolding(component: Component): String? = tracker.terminalHolding(component)

    /**
     * Restores the agents of [steps], one terminal after another in the order of the steps, as [AgentRestorer] does, as a job of the scope of
     * the service on the event dispatch thread, in the context of no modal dialog: it waits while a modal dialog is open. [guard] answers what
     * the restore asks the model at each of its turns. [onEnd] runs when the job ends, with the result of each step, or null when it was
     * cancelled, which is when the project closes or the plugin is unloaded, and when it failed. Returns false, and calls nothing, when a
     * restore of the project runs and when the service is disposed. Call it on the event dispatch thread.
     */
    internal fun restore(
        steps: List<RestoreStep>,
        guard: RestoreGuard,
        onEnd: (List<RestoreResult>?) -> Unit,
    ): Boolean {
        val job =
            synchronized(this) {
                if (disposed || restoring?.isActive == true) return false
                scope
                    .launch(Dispatchers.EDT + ModalityState.nonModal().asContextElement(), start = CoroutineStart.LAZY) {
                        var results: List<RestoreResult>? = null
                        try {
                            results =
                                AgentRestorer(source, TerminalServiceParts.timings, guard, ::harnessFound)
                                    .restore(steps.map { AgentRestorer.Target(it, tracker.terminal(it.terminalId)) })
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            LOG.warn("The restore of the agents failed", e)
                        } finally {
                            onEnd(results)
                        }
                    }.also { restoring = it }
            }
        job.start()
        return true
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

    override fun dispose() {
        synchronized(this) {
            disposed = true
            restoring?.cancel()
        }
        tabsListening?.close()
        tracker.dispose()
        sessionReader.close()
    }

    private companion object {
        val LOG = logger<AiAgentDashboardTerminalService>()

        /** The delay that the terminal tool window applies to the labels of its tabs. */
        val TITLE_UPDATE_DELAY = 300.milliseconds
    }
}
