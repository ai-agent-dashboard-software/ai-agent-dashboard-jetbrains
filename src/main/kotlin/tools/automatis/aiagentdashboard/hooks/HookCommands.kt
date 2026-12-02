package tools.automatis.aiagentdashboard.hooks

/** What the user is told about the hooks. The IDE shows balloons; a test records the calls. */
internal interface HookAlerts {
    /** Offers the hooks of [agents], which are all installed and lack the hook: [onAdd] is the action Add hook, [onNever] the action Don't ask again. */
    fun showOffer(
        agents: List<HookAgent>,
        onAdd: () -> Unit,
        onNever: () -> Unit,
    )

    /** Tells that the hooks of [agents] were added. */
    fun showAdded(agents: List<HookAgent>)

    fun showRemoved(agent: HookAgent)

    /** Tells that [agent] was not changed, and why. */
    fun showRefused(
        agent: HookAgent,
        reason: HookRefusal,
    )
}

/**
 * Adds or removes the hooks, tells the user the result, and keeps what the user chose. Both block on files and processes: call them off the
 * event dispatch thread.
 */
internal class HookCommands(
    private val alerts: HookAlerts,
    private val consent: HookConsent,
) {
    /**
     * Adds the hooks that the user asked for, with Add hook of the offer or on the settings page: the hook that the user removed before is
     * wanted again.
     */
    fun addAsked(installers: List<HookInstalling>) {
        installers.forEach { consent.setRemovedByUser(it.agent.id, false) }
        add(installers)
    }

    /** Adds the hooks that the agreement of the user covers, to agents that were installed after the question. */
    fun add(installers: List<HookInstalling>) {
        val added = mutableListOf<HookAgent>()
        for (installer in installers) {
            when (val outcome = installer.add()) {
                HookOutcome.Done, HookOutcome.Nothing -> added += installer.agent
                HookOutcome.NotInstalled -> alerts.showRefused(installer.agent, HookRefusal.NOT_INSTALLED)
                is HookOutcome.Refused -> alerts.showRefused(installer.agent, outcome.reason)
            }
        }
        if (added.isNotEmpty()) alerts.showAdded(added)
    }

    /** Removes the hook that the user asked to remove: it stays removed. */
    fun remove(installer: HookInstalling) {
        consent.setRemovedByUser(installer.agent.id, true)
        when (val outcome = installer.remove()) {
            HookOutcome.Done, HookOutcome.Nothing -> alerts.showRemoved(installer.agent)
            HookOutcome.NotInstalled -> alerts.showRefused(installer.agent, HookRefusal.NOT_INSTALLED)
            is HookOutcome.Refused -> alerts.showRefused(installer.agent, outcome.reason)
        }
    }
}
