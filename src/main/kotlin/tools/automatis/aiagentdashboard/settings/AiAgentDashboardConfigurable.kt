package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.options.BoundSearchableConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.panel
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.hooks.AgentHooks
import tools.automatis.aiagentdashboard.hooks.HookCommands
import tools.automatis.aiagentdashboard.hooks.HookInstalling
import tools.automatis.aiagentdashboard.hooks.HookStatus
import javax.swing.JButton
import javax.swing.JLabel

/**
 * Settings | Tools | AI Agent Dashboard: the terminal frame (a checkbox, on by default, applied with the page) and the hooks of the agents, one row
 * for each agent that has one: its name, the status of its hook (added, not added or not installed) and one button, which acts at once, as the offer
 * does, and tells the result in the same notifications. A row of an agent that is not installed has no button. The statuses are read on a
 * background thread, because they read files of the agents, and the page shows them when they arrive.
 *
 * @param installers the installers of the agents, whose status the page shows
 * @param commands what a button runs; it blocks on files and processes, so the page runs it on a background thread
 * @param background runs a task off the event dispatch thread; the tests run it at once
 */
internal class AiAgentDashboardConfigurable(
    private val installers: List<HookInstalling> = service<AgentHooks>().installers,
    private val commands: HookCommands = service<AgentHooks>().commands,
    private val background: (Runnable) -> Unit = { ApplicationManager.getApplication().executeOnPooledThread(it) },
) : BoundSearchableConfigurable(AiAgentDashboardBundle.message("settings.displayName"), "", ID) {
    /** One row: the status line and the button of an agent, and the status that the row shows. */
    private class Row(
        val installer: HookInstalling,
    ) {
        val status = JLabel().apply { name = statusName(installer.agent.id) }
        val button = JButton().apply { name = buttonName(installer.agent.id) }
        var shown: HookStatus? = null
    }

    private val rows = installers.map(::Row)

    @Volatile private var live = false
    private var component: DialogPanel? = null

    override fun createPanel(): DialogPanel {
        val settings = service<AiAgentDashboardSettings>()
        live = true
        rows.forEach { row ->
            row.button.addActionListener { press(row) }
            row.status.isVisible = false
            row.button.isVisible = false
        }
        val page =
            panel {
                row {
                    checkBox(AiAgentDashboardBundle.message("settings.frame")).bindSelected(settings::frameFocusedTerminal)
                }
                group(AiAgentDashboardBundle.message("settings.hooks.title")) {
                    row { comment(AiAgentDashboardBundle.message("settings.hooks.comment")) }
                    rows.forEach { hookRow ->
                        row(hookRow.installer.agent.name + ":") {
                            cell(hookRow.status)
                            cell(hookRow.button)
                        }
                    }
                }
                onReset { refreshHooks() }
            }
        component = page
        refreshHooks()
        return page
    }

    override fun disposeUIResources() {
        live = false
        component = null
        super.disposeUIResources()
    }

    // Reads the statuses of the hooks off the event dispatch thread and shows them there.
    internal fun refreshHooks() {
        background {
            val read = rows.map { it to it.installer.status() }
            val page = component
            if (live && page != null) {
                ApplicationManager.getApplication().invokeLater({
                    if (live) {
                        read.forEach { (row, status) ->
                            show(row, status)
                        }
                    }
                }, ModalityState.stateForComponent(page))
            }
        }
    }

    private fun show(
        row: Row,
        read: HookStatus,
    ) {
        val view = hookView(read)
        row.shown = read
        row.status.text = AiAgentDashboardBundle.message(view.statusKey)
        row.status.isVisible = true
        row.button.isVisible = view.buttonKey != null
        row.button.isEnabled = true
        view.buttonKey?.let { row.button.text = AiAgentDashboardBundle.message(it) }
    }

    // The button adds the hook, or removes it while it is added, as the status on the page said.
    private fun press(row: Row) {
        val adding = row.shown != HookStatus.ADDED
        row.button.isEnabled = false
        background {
            if (adding) commands.addAsked(listOf(row.installer)) else commands.remove(row.installer)
            refreshHooks()
        }
    }

    companion object {
        const val ID = "AiAgentDashboard.Settings"

        /** The name of the button of the agent with this id, which the tests find it by. */
        fun buttonName(agentId: String) = "hook-button-$agentId"

        /** The name of the status label of the agent with this id. */
        fun statusName(agentId: String) = "hook-status-$agentId"
    }
}
