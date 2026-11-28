package tools.automatis.aiagentdashboard

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.JDOMUtil
import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters
import com.intellij.util.xmlb.XmlSerializer
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.NamedProject
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.model.newTestModel
import tools.automatis.aiagentdashboard.terminal.FakeTerminal
import tools.automatis.aiagentdashboard.terminal.FakeTerminalSource
import tools.automatis.aiagentdashboard.terminal.TerminalTracker

/**
 * A rename from the panel, end to end: the panel hands the name to the terminal, the terminal reports its new title to the tracker, the
 * tracker publishes it to the model, and the model renames the stored entry of the terminal, so the terminal keeps its place, also
 * after a restart of the IDE. The terminals are fakes that do what the platform's title does: they report the new name.
 */
internal class AiAgentDashboardRenameOrderTest : ColumnsTestCase() {
    private lateinit var alphaProject: NamedProject
    private val source = FakeTerminalSource()
    private val flushes = mutableListOf<() -> Unit>()
    private val terminals = listOf(FakeTerminal("a"), FakeTerminal("b"), FakeTerminal("c"))
    private val expansionState get() = service<AiAgentDashboardExpansionState>()
    private val id get() = alphaProject.basePath

    override fun setUp() {
        super.setUp()
        alphaProject = NamedProject(project, "/rename/alpha")
        model.projectClosed(project)
        model.projectOpened(alphaProject)
        settle()
    }

    private fun tracker(into: AiAgentDashboardModel = model): TerminalTracker =
        TerminalTracker(
            source = source,
            publish = { into.setTerminals(alphaProject, it) },
            schedule = { task ->
                flushes += { InlineTasks.run(task) }
                AutoCloseable {}
            },
            poll = { AutoCloseable {} },
            harnessesOf = { emptyMap() },
            sessionStatus = noOutcomes,
        )

    private fun titles(from: AiAgentDashboardModel = model) =
        from.projects.value
            .first { it.id == id }
            .terminals
            .map { it.title }

    private fun reloadStateThroughTheFile() {
        val filter = SkipDefaultValuesSerializationFilters(AiAgentDashboardExpansionState.State())
        val xml = JDOMUtil.write(XmlSerializer.serialize(expansionState.state, filter))
        expansionState.loadState(XmlSerializer.deserialize(JDOMUtil.load(xml), AiAgentDashboardExpansionState.State::class.java))
    }

    fun testARenameFromThePanelReachesTheTerminalAndTheStoredEntryFollowsItSoTheOrderIsKeptAlsoAfterARestart() {
        source.existing(*terminals.toTypedArray())
        val tracker = tracker()
        tracker.start()
        val ids =
            model.projects.value
                .first { it.id == id }
                .terminals
                .map { it.id }
        // The user puts c in front of a: the order of the user is c, a, b, and the stored names are those.
        model.moveTerminal(id, ids[2], ids[0])
        assertEquals(listOf("c", "a", "b"), titles())
        assertEquals(listOf("c", "a", "b"), expansionState.terminalOrder(id))
        val panel =
            AiAgentDashboardPanel(
                model,
                id,
                Disposer.newDisposable(testRootDisposable, "panel parent"),
                model.projects,
                { _, _ -> },
                { _ -> },
                { tracker.terminal(it.terminalId)?.nameToEdit() },
                { target, name -> tracker.terminal(target.terminalId)?.rename(name) },
            )
        // A headless test has no pointer, and asking Swing for it throws. The view asks when it is resized.
        panel.columns.pointerLocation = { null }
        settle()
        layOutPanel(panel)

        assertTrue(panel.renaming.start(TerminalTarget(id, ids[1])))
        val field = fieldsIn(panel).single()
        assertEquals("b", field.text)
        field.text = "Deploy"
        field.postActionEvent()
        flushes.toList().also { flushes.clear() }.forEach { it() }

        assertEquals("the terminal got the name through its title", listOf("Deploy"), terminals[1].renamedTo)
        assertEquals("a rename never moves a terminal", listOf("c", "a", "Deploy"), titles())
        assertEquals("the stored entry was renamed with the terminal", listOf("c", "a", "Deploy"), expansionState.terminalOrder(id))

        // The next start: the tab of the renamed terminal comes back with its name, and the terminals come in the order of the IDE.
        reloadStateThroughTheFile()
        val restarted = newTestModel(testRootDisposable)
        restarted.projectClosed(project)
        restarted.projectOpened(alphaProject)
        settle()
        restarted.setTerminals(
            alphaProject,
            listOf(
                TerminalEntry("n1", "a", TerminalState.RUNNING),
                TerminalEntry("n2", "Deploy", TerminalState.RUNNING),
                TerminalEntry("n3", "c", TerminalState.RUNNING),
            ),
        )
        assertEquals(listOf("c", "a", "Deploy"), titles(restarted))
    }

    // The field of the rename is a child of the row that is renamed.
    private fun fieldsIn(container: java.awt.Container): List<javax.swing.JTextField> =
        container.components.flatMap {
            if (it is javax.swing.JTextField) {
                listOf(
                    it,
                )
            } else {
                (it as? java.awt.Container)?.let(::fieldsIn).orEmpty()
            }
        }
}
