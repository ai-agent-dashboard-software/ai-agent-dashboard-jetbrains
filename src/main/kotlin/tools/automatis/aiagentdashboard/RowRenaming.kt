package tools.automatis.aiagentdashboard

import com.intellij.ide.ui.laf.darcula.DarculaUIUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonShortcuts
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.platform.util.coroutines.childScope
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.JBTextField
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.model.MAX_STORED_TERMINAL_NAME_LENGTH
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.AWTEvent
import java.awt.Component
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.MouseEvent
import javax.swing.JTextField
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.text.AbstractDocument
import javax.swing.text.AttributeSet
import javax.swing.text.DocumentFilter
import javax.swing.text.StyleConstants

/**
 * The view that shows the row of a rename: the columns. It owns where the field stands, [RowRenaming] owns everything else.
 */
internal interface RenameSite {
    /**
     * Puts [field] over the name of the row of [target], in the font of the row, and keeps it there whenever the view lays itself out.
     * Returns false, and leaves nothing behind, when the view shows no row of [target].
     */
    fun attach(
        target: TerminalTarget,
        field: JTextField,
    ): Boolean

    /** Takes [field] away from the view. */
    fun detach(field: JTextField)
}

/**
 * Renames a terminal in place, in the row of a panel: a text field over the name of the row, with the name that the Rename action of
 * the terminal tab offers. There is one for each panel, which is one for each project window, and it holds one edit at a time. The
 * field exists in the window where the edit started: the other windows see the new name when the terminal reports it, as they see a
 * rename that was made on the tab.
 *
 * [target] is the one owner of which terminal is being edited in this window; the views read it, [RowPresentation.isListed] lists the
 * row while it is edited, and the rest here, the field and what it needs to be removed, belongs to the edit and ends with it.
 *
 * The edit ends in one of these ways:
 * - Enter saves. The text is trimmed and cut to [MAX_STORED_TERMINAL_NAME_LENGTH] UTF-16 units, never between the two halves of a
 *   surrogate pair, which is the length that the plugin stores for a terminal name; the field itself takes no more. The platform's own
 *   rename trims nothing and sets no limit. A name that is empty after the trim is not saved, and the edit goes on with the outline of
 *   an error on the field, as the platform's rename does for an empty field; the platform's rename saves a blank name, which this one
 *   counts as empty. A text that is what the field showed when it opened, or whose name, after the trim and the cut, is that text, saves
 *   nothing and ends the edit, so that a name that the program set is not made the user's own by an Enter without a change, see [save].
 *   Any other name is given to [rename], which sets the user-defined title of the terminal, also when the program has meanwhile set the
 *   same title, and that is all: the row shows the new name when the terminal reports it.
 * - Escape ends it, and so does a press of a mouse button anywhere outside of the field, in the IDE or in another window of it, which
 *   then acts as it always does (the press is not consumed), and so does the loss of the keyboard focus, whatever its cause, another
 *   window that is activated, the IDE that is deactivated, a tool window that hides the panel.
 * - The terminal goes, its project closes or is hidden, the view changes, or the panel is disposed: the edit ends at once and nothing
 *   is saved.
 *
 * Every ending removes everything that the edit registered at one point, [stop]: the listener of the toolkit for the presses, the
 * listener of the focus, the action of Escape, and the field itself. The listener of the presses is the one of the toolkit
 * (`Toolkit.addAWTEventListener`): it sees a press on a control that takes no focus, which no focus listener sees.
 *
 * A title that is changed from outside while the field is open, on the tab or by the program in the terminal, is not read: the field
 * keeps what the user typed, and saving it overwrites that change. A name that the user set wins over the title of the program by the
 * rule of the platform, and the user chose this name after seeing the field.
 *
 * Starting moves the keyboard focus into the field. When the edit ends and the field still has the keyboard focus, which is the case
 * for Enter, for Escape and for a terminal that goes, the focus returns to the component that had it when the edit started. A component
 * that is not there any more is not given the focus: the platform refuses the request, and the focus goes where Swing moves it when
 * the field leaves. The field is not part of a terminal, so it does not count as looking at the terminal.
 *
 * @param projects the projects of the panel, which tell when the row of the terminal goes
 * @param siteOf the view that shows the rows now
 * @param nameToEdit the name that the terminal starts from, or null when it cannot be renamed
 * @param rename sets the user-defined name of the terminal
 */
internal class RowRenaming(
    private val projects: StateFlow<List<ProjectEntry>>,
    private val siteOf: () -> RenameSite,
    private val nameToEdit: (TerminalTarget) -> String?,
    private val rename: (TerminalTarget, String) -> Unit,
    parentDisposable: Disposable,
) {
    // What belongs to one edit and ends with it; the terminal is [target].
    private class Edit(
        val field: JTextField,
        val site: RenameSite,
        val previousFocus: Component?,
        val opened: String,
        val disposable: Disposable,
    )

    private val renamed = MutableStateFlow<TerminalTarget?>(null)
    private var edit: Edit? = null

    /** The terminal whose row is being edited in this window, or null. */
    val target: StateFlow<TerminalTarget?> get() = renamed

    /** The component that has the keyboard focus now. The tests replace it, because a headless test has no focus. */
    internal var focusOwner: () -> Component? = { KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner }

    /** Asks the platform for the keyboard focus. The tests replace it, because a headless test has no focus. */
    internal var requestFocus: (Component) -> Unit = { IdeFocusManager.getGlobalInstance().requestFocus(it, true) }

    init {
        val scope = service<AiAgentDashboardCoroutineScope>().scope.childScope("RowRenaming", Dispatchers.EDT)
        Disposer.register(parentDisposable) {
            stop()
            scope.cancel()
        }
        // The row of the terminal can go while the field is open: the terminal closes, or its project closes or is hidden.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            projects.collect {
                val open = renamed.value ?: return@collect
                if (entryOf(open) == null) stop()
            }
        }
    }

    // The terminal of a project that is shown, or null: a project that is hidden has no terminal rows.
    private fun entryOf(target: TerminalTarget): TerminalEntry? =
        projects.value
            .firstOrNull { it.id == target.projectId && !it.hidden }
            ?.terminals
            ?.firstOrNull { it.id == target.terminalId }

    /**
     * Whether the terminal can be renamed now: it is listed, and it has a view. A restored tab that is not started has none, and the
     * platform's rename needs the title of the view.
     */
    fun canStart(target: TerminalTarget): Boolean = entryOf(target)?.let { it.state != TerminalState.NOT_STARTED } == true

    /**
     * Starts the edit of the terminal in the view that [siteOf] gives, and moves the keyboard focus into the field. An edit that is
     * open ends first. Returns false, and changes nothing, when the terminal cannot be renamed or its view shows no row for it. Call it
     * on the event dispatch thread.
     */
    fun start(target: TerminalTarget): Boolean {
        stop()
        if (!canStart(target)) return false
        val name = nameToEdit(target) ?: return false
        val site = siteOf()
        val field = JBTextField(name)
        val disposable = Disposer.newDisposable("RowRenaming edit")
        // The field has the look of the platform's text field, in the compact height of a field in a table or in a tree.
        field.putClientProperty(DarculaUIUtil.COMPACT_PROPERTY, true)
        field.selectAll()
        // What the user sees when the field opens, which is not always the title: Swing turns a line feed into a space in a field of one
        // line. The filter below does not change it, it only watches what comes later.
        val opened = field.text
        (field.document as AbstractDocument).documentFilter = LengthFilter
        field.addActionListener { save() }
        field.document.addDocumentListener(
            object : DocumentAdapter() {
                override fun textChanged(event: DocumentEvent) = showError(field, false)
            },
        )
        val lostFocus =
            object : FocusAdapter() {
                override fun focusLost(event: FocusEvent) = stop()
            }
        field.addFocusListener(lostFocus)
        // A press anywhere in the IDE that is not on the field ends the edit, also a press on a control that takes no focus, which no
        // focus listener sees, and in another window. The press is not consumed: it goes on as a click, after the edit has ended.
        val outsidePress =
            AWTEventListener { event ->
                if (event is MouseEvent && event.id == MouseEvent.MOUSE_PRESSED && !isOn(field, event)) stop()
            }
        Toolkit.getDefaultToolkit().addAWTEventListener(outsidePress, AWTEvent.MOUSE_EVENT_MASK)
        Disposer.register(disposable) {
            Toolkit.getDefaultToolkit().removeAWTEventListener(outsidePress)
            field.removeFocusListener(lostFocus)
            // The views take no text input, so that the platform of macOS does not keep one of them as its client of input after a
            // temporary loss of the focus, which would keep the plugin in memory after an unload. The field takes input while it is
            // edited, and gives it up here: the input context lets go of a component that has its input methods turned off.
            field.enableInputMethods(false)
        }
        // The platform's action of a key that a component registers, which the key handling of the IDE runs before the keymap, so Escape
        // ends the edit and does not leave the tool window.
        object : DumbAwareAction() {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT

            override fun actionPerformed(event: AnActionEvent) = stop()
        }.registerCustomShortcutSet(CommonShortcuts.ESCAPE, field, disposable)
        // The views read the target while they attach: a row that stays listed in Focus Mode and the place of the field.
        renamed.value = target
        if (!site.attach(target, field)) {
            renamed.value = null
            Disposer.dispose(disposable)
            return false
        }
        edit = Edit(field, site, focusOwner(), opened, disposable)
        requestFocus(field)
        return true
    }

    /** Ends the edit without saving, if one is open: removes the field and gives the keyboard focus back if the field has it. */
    fun stop() {
        val ended = edit ?: return
        // The first thing: taking the field away moves the focus, which tells the focus listener, and that must find no edit.
        edit = null
        val hadFocus = focusOwner() === ended.field
        Disposer.dispose(ended.disposable)
        ended.site.detach(ended.field)
        renamed.value = null
        if (hadFocus) ended.previousFocus?.let(requestFocus)
    }

    /**
     * Enter. Which name is written, from the text that the field showed when it opened (opened: what the field held after it was made,
     * after Swing's own filtering of the title, which turns a line feed into a space, with no trim and no cut), the text at Enter (text,
     * as it is) and the name that the text stands for (name: trimmed, cut at the bound):
     * - text equals opened: nothing was changed, nothing is written, the title keeps being what it was, automatic or the user's own;
     * - name is empty: the edit goes on with an error, nothing is written;
     * - name equals opened: the change was only in what is trimmed or cut away, so the name is what the field showed, and nothing is
     *   written, which keeps an automatic title automatic (`shell` typed as `shell `);
     * - otherwise name is written as the user-defined title, also when the program has meanwhile set the same title, because the name is
     *   the user's choice and a later title of the program must not replace it. The title as it is at Enter is not looked at for this.
     *   That includes a title that Swing changed on its way into the field: `shell` and a line feed show as `shell ` with a space, and
     *   the user who makes it `shell` has edited it, so `shell` is written.
     * The edit ends in every case except the empty name, also when the platform fails to set the name; the failure is not hidden.
     */
    private fun save() {
        val open = edit ?: return
        val target = renamed.value ?: return
        val text = open.field.text
        if (text == open.opened) {
            stop()
            return
        }
        val name = normalised(text)
        if (name.isEmpty()) {
            showError(open.field, true)
            return
        }
        try {
            if (name != open.opened) rename(target, name)
        } finally {
            stop()
        }
    }

    // The name that a text stands for: trimmed, cut at the bound.
    private fun normalised(text: String): String = cutName(text.trim(), MAX_STORED_TERMINAL_NAME_LENGTH).trimEnd()

    // Whether the press is on the field or on a component inside it. A press that a window gets is looked up by its point, as the
    // retargeting of mouse events to the lightweight component under it does, which the toolkit reports as well.
    private fun isOn(
        field: JTextField,
        event: MouseEvent,
    ): Boolean {
        val source = event.component ?: return false
        val target = SwingUtilities.getDeepestComponentAt(source, event.x, event.y) ?: source
        return SwingUtilities.isDescendingFrom(target, field)
    }

    // The client property of the outline that the platform's text fields paint; its own rename sets it for an empty field.
    private fun showError(
        field: JTextField,
        error: Boolean,
    ) {
        if ((field.getClientProperty(OUTLINE) == ERROR) == error) return
        field.putClientProperty(OUTLINE, if (error) ERROR else null)
        field.repaint()
    }

    // Takes no more text than the limit allows, so a long paste is cut instead of refused, and never cuts a surrogate pair in two. The text
    // that an input method is composing is not cut: Swing records where it stands by its length, and removes it from there when the
    // composition changes or is committed, so a shorter text would make that range take in text that was there before. The committed
    // text, which replaces it, is cut, and so is the text at the end of the edit.
    private object LengthFilter : DocumentFilter() {
        override fun insertString(
            bypass: FilterBypass,
            offset: Int,
            text: String?,
            attributes: AttributeSet?,
        ) = replace(bypass, offset, 0, text, attributes)

        override fun replace(
            bypass: FilterBypass,
            offset: Int,
            length: Int,
            text: String?,
            attributes: AttributeSet?,
        ) {
            if (attributes?.isDefined(StyleConstants.ComposedTextAttribute) == true) {
                super.replace(bypass, offset, length, text, attributes)
                return
            }
            val room = MAX_STORED_TERMINAL_NAME_LENGTH - (bypass.document.length - length)
            super.replace(bypass, offset, length, text?.let { cutName(it, maxOf(room, 0)) }, attributes)
        }
    }

    private companion object {
        const val OUTLINE = "JComponent.outline"
        const val ERROR = "error"
    }
}

/** The first [limit] UTF-16 units of [text], or fewer, when the limit would be between the two halves of a surrogate pair. */
internal fun cutName(
    text: String,
    limit: Int,
): String {
    if (text.length <= limit) return text
    val split = limit > 0 && text[limit - 1].isHighSurrogate() && text[limit].isLowSurrogate()
    return text.substring(0, if (split) limit - 1 else limit)
}
