package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.BoundSearchableConfigurable
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.Disposer
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.COLUMNS_LARGE
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.ProgramCache
import tools.automatis.aiagentdashboard.harness.ProgramCheck
import tools.automatis.aiagentdashboard.harness.ProgramPath
import tools.automatis.aiagentdashboard.harness.harnessCatalogue
import tools.automatis.aiagentdashboard.hooks.AgentHooks
import tools.automatis.aiagentdashboard.hooks.HookCommands
import tools.automatis.aiagentdashboard.hooks.HookInstalling
import tools.automatis.aiagentdashboard.hooks.HookStatus
import tools.automatis.aiagentdashboard.model.AgentPrograms
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JLabel

/**
 * Settings | Tools | AI Agent Dashboard: the on/off options (checkboxes of [AiAgentDashboardSettings.toggles], on by default, applied with the page) and
 * the agents, one row for each of them: its name, the path of its program, and for an agent that has a hook, the status of the hook (added, not added
 * or not installed) and one button, which acts at once, as the offer does, and tells the result in the same notifications. One short comment above the rows
 * says what a hook is for.
 *
 * The path field is empty for "automatic": the program that the search finds, which the grey hint of the empty field shows, or "Not found". A path
 * that the user writes has to be the absolute path of an executable file, see [ProgramPath.check], and the page refuses to apply anything else.
 * The path is kept for this computer only, see [AgentProgramSettings]. A row of an agent without a hook has no status and no button.
 *
 * The statuses and the hints read files of the agents, so they are read on a background thread, and the page shows them when they arrive.
 *
 * @param installers the installers of the agents that have a hook, whose status the page shows
 * @param commands what a button runs; it blocks on files and processes, so the page runs it on a background thread
 * @param overrides where the paths that the user chose are kept
 * @param programs the picture of the programs that the search found, which the page renews when the paths change
 * @param background runs a task off the event dispatch thread; the tests run it at once
 */
internal class AiAgentDashboardConfigurable(
    private val installers: List<HookInstalling> = service<AgentHooks>().installers,
    private val commands: HookCommands = service<AgentHooks>().commands,
    private val overrides: AgentProgramSettings = service<AgentProgramSettings>(),
    private val programs: ProgramCache = service<AgentPrograms>().cache,
    private val background: (Runnable) -> Unit = { ApplicationManager.getApplication().executeOnPooledThread(it) },
) : BoundSearchableConfigurable(AiAgentDashboardBundle.message("settings.displayName"), "", ID) {
    /** One row: the path field of an agent, and, for an agent with a hook, the status line and the button, and the status that the row shows. */
    private class Row(
        val harness: Harness,
        val installer: HookInstalling?,
    ) {
        val field = TextFieldWithBrowseButton().apply { name = programFieldName(harness.id) }
        val status = JLabel().apply { name = statusName(harness.id) }
        val button = JButton().apply { name = buttonName(harness.id) }
        var shown: HookStatus? = null
    }

    private val rows = harnessCatalogue.map { Row(it.harness, installers.firstOrNull { installer -> installer.agent.id == it.harness.id }) }

    @Volatile private var live = false
    private var component: DialogPanel? = null

    // The on/off options of the page: their check boxes, and the value that each box showed last, which the page compares with.
    private val boxes = LinkedHashMap<ToggleSetting, JBCheckBox>()
    private val shown = HashMap<ToggleSetting, Boolean>()
    private var pageLife: Disposable? = null

    override fun createPanel(): DialogPanel {
        val settings = service<AiAgentDashboardSettings>()
        live = true
        rows.forEach { row ->
            row.button.addActionListener { press(row) }
            row.status.isVisible = false
            row.button.isVisible = false
            row.field.addBrowseFolderListener(
                null,
                FileChooserDescriptorFactory.createSingleFileNoJarsDescriptor().withTitle(row.harness.productName),
            )
        }
        val page =
            panel {
                for (toggle in settings.toggles) {
                    row {
                        val box = checkBox(AiAgentDashboardBundle.message(toggle.textKey))
                        boxes[toggle] = box.component
                        shown[toggle] = toggle.get()
                        box.component.isSelected = toggle.get()
                        // The page writes only what the user changed on it: a value that the quick menu changed while the page was open stays.
                        box
                            .onReset {
                                shown[toggle] = toggle.get()
                                box.component.isSelected = toggle.get()
                            }.onIsModified { box.component.isSelected != shown[toggle] }
                            .onApply {
                                if (box.component.isSelected != shown[toggle]) toggle.set(box.component.isSelected)
                                shown[toggle] = box.component.isSelected
                            }
                    }
                }
                group(AiAgentDashboardBundle.message("settings.agents.title")) {
                    // Without it the button of a hook has no explanation.
                    row { comment(AiAgentDashboardBundle.message("settings.hooks.comment")) }
                    rows.forEach { agentRow ->
                        row(agentRow.harness.productName + ":") {
                            cell(agentRow.field)
                                .columns(COLUMNS_LARGE)
                                .bindText(
                                    { overrides.path(agentRow.harness.id).orEmpty() },
                                    { overrides.setPath(agentRow.harness.id, it) },
                                ).validationOnInput { validatedText(it.text) }
                                .validationOnApply { validated(it.text) }
                            if (agentRow.installer != null) {
                                cell(agentRow.status)
                                cell(agentRow.button)
                            }
                        }
                    }
                }
                onApply {
                    // The settings keep the path without the spaces around it, so the field shows it so, and is not modified by them.
                    rows.forEach { if (it.field.text != it.field.text.trim()) it.field.text = it.field.text.trim() }
                    programs.refresh()
                }
                onReset { refreshHooks() }
            }
        component = page
        // A change from the quick menu while the page is open shows in the box that the user did not touch, and leaves the others as they are.
        val life = Disposer.newDisposable("AiAgentDashboardConfigurable")
        pageLife = life
        settings.onChanged(life) { ApplicationManager.getApplication().invokeLater({ if (live) followSettings() }, ModalityState.any()) }
        refreshHooks()
        return page
    }

    // The page applies only when every path is good: the platform asks the panel to validate, and this also holds when something else applies the page.
    override fun apply() {
        val problem = component?.validateAll()?.firstOrNull()
        if (problem != null) throw ConfigurationException(problem.message)
        super.apply()
    }

    // The box of an option that the setting changed under the page takes the new value, unless the user changed that box: his choice is not lost.
    internal fun followSettings() {
        for ((toggle, box) in boxes) {
            val now = toggle.get()
            if (shown[toggle] == now) continue
            if (box.isSelected == shown[toggle]) box.isSelected = now
            shown[toggle] = now
        }
    }

    override fun disposeUIResources() {
        live = false
        component = null
        pageLife?.let { Disposer.dispose(it) }
        pageLife = null
        boxes.clear()
        shown.clear()
        super.disposeUIResources()
    }

    // At each keystroke only the text is checked, which looks at no file: the page validates on the event dispatch thread, and a file on a slow
    // disk would freeze the typing. The file is checked when the page is applied.
    private fun validatedText(text: String): ValidationInfo? {
        if (text.isBlank()) return null
        val problem = ProgramPath.checkText(text) ?: return null
        return ValidationInfo(AiAgentDashboardBundle.message("settings.program.error.${problem.name}"))
    }

    // The text of a field is empty (automatic) or a program that can be run, with the reason in the words of the page when it is not.
    private fun validated(text: String): ValidationInfo? {
        if (text.isBlank()) return null
        val check = ProgramPath.check(text) as? ProgramCheck.Rejected ?: return null
        return ValidationInfo(AiAgentDashboardBundle.message("settings.program.error.${check.problem.name}"))
    }

    // Reads the statuses of the hooks and the programs that the search finds off the event dispatch thread and shows them there.
    internal fun refreshHooks() {
        background {
            programs.refreshNow()
            val read = rows.mapNotNull { row -> row.installer?.let { row to it.status() } }
            val found = rows.map { row -> row to programs.automatic(row.harness.id) }
            val page = component
            if (live && page != null) {
                ApplicationManager.getApplication().invokeLater({
                    if (live) {
                        read.forEach { (row, status) -> show(row, status) }
                        found.forEach { (row, path) -> hint(row, path) }
                    }
                }, ModalityState.stateForComponent(page))
            }
        }
    }

    // The grey text of an empty field: what "automatic" means now.
    private fun hint(
        row: Row,
        found: Path?,
    ) {
        (row.field.textField as? JBTextField)?.emptyText?.text =
            found?.toString() ?: AiAgentDashboardBundle.message("settings.program.notFound")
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
        val installer = row.installer ?: return
        val adding = row.shown != HookStatus.ADDED
        row.button.isEnabled = false
        background {
            if (adding) commands.addAsked(listOf(installer)) else commands.remove(installer)
            refreshHooks()
        }
    }

    companion object {
        const val ID = "AiAgentDashboard.Settings"

        /** The name of the button of the agent with this id, which the tests find it by. */
        fun buttonName(agentId: String) = "hook-button-$agentId"

        /** The name of the status label of the agent with this id. */
        fun statusName(agentId: String) = "hook-status-$agentId"

        /** The name of the field of the path of the program of the agent with this id. */
        fun programFieldName(agentId: String) = "program-field-$agentId"
    }
}
