package tools.automatis.aiagentdashboard.hooks

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.model.ProjectEntry

/**
 * The one question about the hooks of all the agents that have one (Kimi Code and Antigravity, and any later one), and what follows the answer.
 *
 * - The question is a single notification, once for each run of the IDE, that names only the agents that are installed and lack the hook. It is
 *   made when the dashboard first sees one of these agents run in a terminal. Nothing is asked when no such agent is installed, or when every
 *   installed one has its hook already, or when the user chose Don't ask again; the settings page still adds a hook.
 * - After the user agreed, the agreement covers the agents that are installed later too: such an agent gets its hook without a new question,
 *   when the IDE starts or when the agent runs in a terminal. A hook that the user removed on the settings page stays removed.
 * - Dismissing the balloon is "not now": it comes again in the next run of the IDE.
 * - When the IDE starts, the hooks that are added are brought up to date, see [keepCurrent].
 * - The IDEs of one user share the homes of the agents, and an IDE that unloads the plugin (disable, uninstall, an update on the Plugins page) takes
 *   the hooks out for all of them. So while a terminal runs an agent, an agreed hook that is gone is put back without a word, see [heal]: the user
 *   allowed it already. A hook that the user removed, or that nobody agreed to, is not.
 *
 * Only agents that are installed are ever looked at or changed: the status of an agent that is not installed says so, and it is left out.
 *
 * @param projects the model, where the terminals show which agent runs
 * @param installers one for each agent that has a hook
 */
internal class HookOffer(
    private val projects: StateFlow<List<ProjectEntry>>,
    private val installers: List<HookInstalling>,
    private val alerts: HookAlerts,
    private val consent: HookConsent,
    private val commands: HookCommands = HookCommands(alerts, consent),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val ids = installers.map { it.agent.id }.toSet()
    private var agentWasRunning = false
    private var offered = false
    private var healedAt: Long? = null

    /**
     * Follows the model on a background thread: the checks read files and run programs. [before] runs first on that thread, so that nothing
     * looks at an agent that it is about to change.
     */
    fun start(
        scope: CoroutineScope,
        before: () -> Unit = {},
    ) {
        scope.launch(Dispatchers.IO) {
            runCatching(before)
            runCatching(::keepCurrent)
            runCatching { settle(mayAsk = false) }
            projects.collect(::evaluate)
        }
    }

    /**
     * Brings the hooks that are added up to date: an update of the plugin can bring a newer script, which is written over the old one. A hook
     * that is current is left alone, and nothing is changed for an agent that has no hook.
     */
    internal fun keepCurrent() {
        installers.filter { it.status() == HookStatus.ADDED }.forEach { runCatching { it.add() } }
    }

    /** Takes one snapshot of the model. The hooks are looked at when an agent appears in a terminal, not at each snapshot. */
    @Synchronized
    fun evaluate(snapshot: List<ProjectEntry>) {
        val runningIds = snapshot.flatMap { project -> project.terminals.mapNotNull { it.harness?.id } }.filter { it in ids }.toSet()
        val running = runningIds.isNotEmpty()
        val appeared = running && !agentWasRunning
        agentWasRunning = running
        if (appeared) settle(mayAsk = true)
        if (running) heal(runningIds)
    }

    /**
     * Puts back, silently, the hook of an agent that runs in a terminal when it is gone: the user agreed to hooks and did not remove this one.
     * Another IDE that unloads the plugin takes the hooks out of the shared home, and a running agent that has the hook in its settings then fails
     * on a script that is not there. Files that another IDE with an older version of the plugin wrote over ours are brought to this version too
     * ([HookInstalling.isOutdated]); equal and newer files are never written, so two IDEs of one version do not write in turns. It looks at most once in [HEAL_INTERVAL_MS], at a snapshot of the model, so that it costs a few file reads. An agent
     * that is not installed, or that cannot be read, is left out.
     */
    private fun heal(runningIds: Set<String>) {
        if (!consent.agreed || consent.declined) return
        val now = clock()
        if (healedAt?.let { now - it < HEAL_INTERVAL_MS } == true) return
        healedAt = now
        installers
            .filter { it.agent.id in runningIds && !consent.isRemovedByUser(it.agent.id) }
            .filter {
                when (it.status()) {
                    HookStatus.NOT_ADDED -> true

                    // Files that an IDE with an older version of the plugin wrote over ours: put back, once, and then they are equal.
                    HookStatus.ADDED -> it.isOutdated()

                    else -> false
                }
            }.forEach { runCatching { it.add() } }
    }

    // The agents that are installed, lack the hook, and whose hook the user did not remove.
    private fun wanting(): List<HookInstalling> =
        installers.filter {
            it.status() == HookStatus.NOT_ADDED &&
                !consent.isRemovedByUser(it.agent.id)
        }

    @Synchronized
    private fun settle(mayAsk: Boolean) {
        val missing = wanting()
        if (missing.isEmpty()) return
        if (consent.agreed) {
            commands.add(missing)
            return
        }
        if (!mayAsk || offered || consent.declined) return
        offered = true
        alerts.showOffer(
            missing.map { it.agent },
            onAdd = {
                consent.agreed = true
                commands.addAsked(missing)
            },
            onNever = { consent.declined = true },
        )
    }

    internal companion object {
        /** The time between two looks at the hooks of the running agents. */
        const val HEAL_INTERVAL_MS = 10_000L
    }
}
