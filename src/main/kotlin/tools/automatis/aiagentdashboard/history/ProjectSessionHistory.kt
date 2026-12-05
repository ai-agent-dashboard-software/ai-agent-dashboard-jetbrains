package tools.automatis.aiagentdashboard.history

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import kotlinx.coroutines.CoroutineScope
import tools.automatis.aiagentdashboard.harness.ProcessTreeReader
import tools.automatis.aiagentdashboard.terminal.AiAgentDashboardTerminalService
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * The sessions of one project, see [SessionHistory]. The service owns the readers of the agents' stores in the home directory of the user
 * and the coroutine scope of its looks, which the platform cancels when the project closes or the plugin is unloaded.
 */
@Service(Service.Level.PROJECT)
class ProjectSessionHistory(
    project: Project,
    scope: CoroutineScope,
) {
    internal val history: SessionHistory =
        Path.of(System.getProperty("user.home")).let { home ->
            val stamps = StoreStamps(home)
            SessionHistory(
                readersIn(home),
                ProjectHistoryEnvironment(project),
                stamps::of,
                ProcessLiveness.SYSTEM,
                System::currentTimeMillis,
                scope,
                storesExist = stamps::anyStore,
            )
        }

    internal companion object {
        /** The readers of the agents that keep sessions, in the home directory [home]. */
        fun readersIn(home: Path): List<SessionReader> =
            listOf(
                ClaudeSessionReader(home),
                CodexSessionReader(home),
                GrokSessionReader(home),
                KimiSessionReader(home),
                AgySessionReader(home),
            )
    }
}

/** The project of the IDE and its terminal service, as the history takes them. */
internal class ProjectHistoryEnvironment(
    private val project: Project,
) : HistoryEnvironment {
    // A path of a network share (a WSL distribution is one on Windows) is not a folder of this machine's agents' stores.
    override fun folder(): Path? =
        try {
            project.basePath?.let { Path.of(it) }?.takeUnless { it.root?.toString()?.startsWith("\\\\") == true }
        } catch (_: InvalidPathException) {
            null
        }

    override fun terminals(): List<HistoryTerminal> =
        if (project.isDisposed) emptyList() else project.service<AiAgentDashboardTerminalService>().historyTerminals()

    override fun claimed(): Set<Pair<String, String>> =
        if (project.isDisposed) emptySet() else project.service<AiAgentDashboardTerminalService>().claimedSessions()

    override fun closed(): List<ClosedSession> =
        if (project.isDisposed) emptyList() else project.service<AiAgentDashboardTerminalService>().closedSessions()

    override fun processesUnder(shellPids: List<Long>): Map<Long, Set<Long>> =
        ProcessTreeReader.processTreesOf(shellPids).mapValues { (_, tree) -> tree.mapTo(HashSet()) { it.pid } }

    override fun sessionFound(
        terminalId: String,
        harnessId: String,
        sessionId: String,
    ) {
        if (!project.isDisposed) project.service<AiAgentDashboardTerminalService>().sessionFound(terminalId, harnessId, sessionId)
    }

    override fun noSessionOfItsOwn(
        terminalId: String,
        harnessId: String,
    ) {
        if (!project.isDisposed) project.service<AiAgentDashboardTerminalService>().noSessionOfItsOwn(terminalId, harnessId)
    }
}
