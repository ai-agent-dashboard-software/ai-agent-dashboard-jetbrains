package tools.automatis.aiagentdashboard.hooks

/** An installer that a test drives: its status and the outcome of its commands are what the test says. */
internal class FakeInstaller(
    override val agent: HookAgent,
    var status: HookStatus = HookStatus.NOT_ADDED,
    var outcome: HookOutcome = HookOutcome.Done,
) : HookInstalling {
    var adds = 0
    var removes = 0

    /** Whether the files that are installed are older than the files of this plugin: an add brings them up to date. */
    var outdated = false

    override fun status() = status

    override fun isOutdated() = outdated

    override fun add(): HookOutcome {
        adds++
        if (outcome == HookOutcome.Done) {
            status = HookStatus.ADDED
            outdated = false
        }
        return outcome
    }

    override fun remove(): HookOutcome {
        removes++
        if (outcome == HookOutcome.Done) status = HookStatus.NOT_ADDED
        return outcome
    }
}

/** What the user was told, as short words. */
internal class RecordingAlerts : HookAlerts {
    val events = mutableListOf<String>()
    var offered: List<HookAgent> = emptyList()
    var onAdd: () -> Unit = {}
    var onNever: () -> Unit = {}

    override fun showOffer(
        agents: List<HookAgent>,
        onAdd: () -> Unit,
        onNever: () -> Unit,
    ) {
        events += "offer:" + agents.joinToString("+") { it.id }
        offered = agents
        this.onAdd = onAdd
        this.onNever = onNever
    }

    override fun showAdded(agents: List<HookAgent>) {
        events += "added:" + agents.joinToString("+") { it.id }
    }

    override fun showRemoved(agent: HookAgent) {
        events += "removed:${agent.id}"
    }

    override fun showRefused(
        agent: HookAgent,
        reason: HookRefusal,
    ) {
        events += "refused:${agent.id}:$reason"
    }
}

/** The choices of the user, kept in memory. */
internal class MemoryConsent : HookConsent {
    override var agreed = false
    override var declined = false
    val removed = mutableSetOf<String>()

    override fun isRemovedByUser(agentId: String) = agentId in removed

    override fun setRemovedByUser(
        agentId: String,
        removed: Boolean,
    ) {
        if (removed) this.removed += agentId else this.removed -= agentId
    }
}
