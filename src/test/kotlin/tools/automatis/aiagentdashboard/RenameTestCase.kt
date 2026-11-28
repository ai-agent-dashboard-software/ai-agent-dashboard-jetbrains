package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.testFramework.TestActionEvent
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.AWTEventListenerProxy
import java.awt.event.FocusEvent
import java.awt.event.MouseEvent
import javax.swing.JPanel
import javax.swing.JTextField

/**
 * The renaming of a terminal in place, in the row of the columns. The platform is replaced by what the panel asks of it: the name that a terminal offers, which a test sets, and the
 * saving of a name, which a test records. A saved name does not change the row: the row follows the title that the terminal reports,
 * which a test does by changing the entry in the flow, as the tracker does after the platform reports the title.
 */
internal abstract class RenameTestCase : FocusViewTestCase() {
    // What each terminal offers for editing, by id. A terminal that is not in the map cannot be renamed.
    protected val offered = mutableMapOf("t1" to "bash", "t2" to "build", "b1" to "other")
    protected val saved = mutableListOf<Pair<TerminalTarget, String>>()

    // Whether the platform fails when a name is set.
    protected var platformFails = false
    protected val focusRequests = mutableListOf<Component>()
    protected var focusOwnerNow: Component? = null
    protected val terminalView = JPanel()

    protected val panels = mutableListOf<AiAgentDashboardPanel>()

    /** The name that the columns show in the row of the terminal, or null when they show no such row. */
    protected fun nameShown(
        panel: AiAgentDashboardPanel,
        target: TerminalTarget,
    ): String? =
        panel.columns.blocks
            .firstNotNullOfOrNull { block ->
                block.rows.firstOrNull {
                    val entry = it.item as? TerminalEntry
                    entry != null && target.matches((block.header.item as ProjectEntry).id, entry.id)
                }
            }?.let(::textOf)

    /** Every size that a layout of the columns gives, so that a test sees that the field changes none. */
    protected fun sizesOf(panel: AiAgentDashboardPanel): List<Any> =
        panel.columns.blocks.flatMap { block -> block.rows.flatMap { listOf(it.bounds, it.preferredSize) } + block.bounds } +
            panel.columns.preferredSize

    override fun newPanel(parent: Disposable): AiAgentDashboardPanel {
        val panel =
            AiAgentDashboardPanel(
                model,
                projectA.id,
                parent,
                flow,
                { projectId, terminalId -> navigated.add(projectId to terminalId) },
                { projectId -> raised.add(projectId) },
                { offered[it.terminalId] },
                { target, name ->
                    if (platformFails) throw IllegalStateException("the platform failed")
                    saved.add(target to name)
                },
            )
        panel.renaming.focusOwner = { focusOwnerNow }
        panel.renaming.requestFocus = { focusRequests.add(it) }
        panels.add(panel)
        return panel
    }

    /** Gives the panel [width] and lays every component out. [layOutPanel] always gives it the same width. */
    protected fun layOutAtWidth(
        panel: AiAgentDashboardPanel,
        width: Int,
    ) {
        panel.size = java.awt.Dimension(width, 400)

        fun layOutTree(container: java.awt.Container) {
            container.doLayout()
            container.components.filterIsInstance<java.awt.Container>().forEach(::layOutTree)
        }
        layOutTree(panel)
    }

    /** Starts the rename and lays the view out, as the event queue does after the field is added. */
    protected fun start(
        panel: AiAgentDashboardPanel,
        target: TerminalTarget = idleTarget,
    ): JTextField {
        assertTrue("the rename of $target starts", panel.renaming.start(target))
        layOutPanel(panel)
        return fieldOf(panel)!!
    }

    /** Enter in the field. */
    protected fun enter(panel: AiAgentDashboardPanel) = fieldOf(panel)!!.postActionEvent()

    /** Escape in the field, through the action that the field registers for the key. */
    protected fun escape(panel: AiAgentDashboardPanel) {
        val field = fieldOf(panel)!!
        val action = ActionUtil.getActions(field).single()
        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action))
    }

    /**
     * A press of the left button on the surface at [point], handed to the listener of the pointer behaviour and to the listeners that
     * the rename registered with the toolkit. The listeners of the plugin are called by themselves, so that the test does not depend on
     * the toolkit.
     */
    override fun press(
        panel: AiAgentDashboardPanel,
        point: Point,
    ) {
        val event = mouse(surfaceOf(panel), MouseEvent.MOUSE_PRESSED, point)
        pointerOf(panel).gestureListener.mousePressed(event)
        pressInTheIde(event)
    }

    /** The toolkit tells its listeners about every press in the IDE, whatever component gets it. */
    protected fun pressInTheIde(event: MouseEvent) = renamingListeners().forEach { it.eventDispatched(event) }

    /** The keyboard focus leaves the field, for any reason. */
    protected fun loseFocus(panel: AiAgentDashboardPanel) {
        val field = fieldOf(panel)!!
        focusOwnerNow = JPanel()
        // The focus manager drops the event of a field that it does not hold as the focus owner, so the listeners are called by themselves.
        val event = FocusEvent(field, FocusEvent.FOCUS_LOST, false, focusOwnerNow)
        field.focusListeners.forEach { it.focusLost(event) }
    }

    protected fun entryWithTitle(
        entry: TerminalEntry,
        title: String,
    ) = entry.copy(title = title)

    protected fun fieldBounds(panel: AiAgentDashboardPanel): Rectangle {
        val field = fieldOf(panel)!!
        return javax.swing.SwingUtilities.convertRectangle(field.parent, field.bounds, surfaceOf(panel))
    }

    /**
     * The field of the rename, or null while there is none: the one text field in the panel, which is only there during an edit. It is
     * found in the component tree because nothing in the plugin needs to ask for it.
     */
    protected fun fieldOf(panel: AiAgentDashboardPanel): JTextField? {
        fun fieldsIn(container: java.awt.Container): List<JTextField> =
            container.components.flatMap { if (it is JTextField) listOf(it) else (it as? java.awt.Container)?.let(::fieldsIn).orEmpty() }
        // The text of the one-time message has text fields of its own, which are not the field of a rename.
        return fieldsIn(panel.columns).singleOrNull()
    }

    /** The listeners of the toolkit that the rename registered, which are those of the classes of the rename. */
    protected fun renamingListeners(): List<AWTEventListener> =
        Toolkit
            .getDefaultToolkit()
            .getAWTEventListeners(AWTEvent.MOUSE_EVENT_MASK)
            .map { (it as? AWTEventListenerProxy)?.listener as? AWTEventListener ?: it }
            .filter { it.javaClass.name.startsWith(RENAMING_CLASS) }

    private companion object {
        const val RENAMING_CLASS = "tools.automatis.aiagentdashboard.RowRenaming"
    }
}
