package tools.automatis.aiagentdashboard.actions

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.util.ui.JBUI
import java.awt.Component
import java.awt.Graphics
import javax.swing.Icon

/**
 * The icon of an item of the quick menu that is a check item: the check mark, or the room for it, and the icon of the item after it.
 *
 * The popup of the IDE draws the check mark of a check item only when the item has no icon of its own (see `ActionStepBuilder.calcRawIcons`): with an icon the
 * state would not show at all, so the mark is part of the icon. The room of the mark is there also while the item is off, so the icons of the items stand
 * in one column.
 *
 * @param base the icon that says what the item is
 * @param checked whether the option is on, which paints the mark
 * @param selectedRow whether the icon is for the row that is under the pointer, which has the check mark of a selected row
 */
internal class CheckedIcon(
    private val base: Icon,
    private val checked: Boolean,
    private val selectedRow: Boolean = false,
) : Icon {
    private val mark: Icon get() = if (selectedRow) AllIcons.Actions.Checked_selected else AllIcons.Actions.Checked

    // The same icon for the row that is under the pointer.
    val forSelectedRow: CheckedIcon get() = if (selectedRow) this else CheckedIcon(base, checked, selectedRow = true)

    private fun gap() = JBUI.scale(GAP)

    override fun getIconWidth(): Int = AllIcons.Actions.Checked.iconWidth + gap() + base.iconWidth

    override fun getIconHeight(): Int = maxOf(AllIcons.Actions.Checked.iconHeight, base.iconHeight)

    override fun paintIcon(
        c: Component?,
        g: Graphics,
        x: Int,
        y: Int,
    ) {
        val markWidth = AllIcons.Actions.Checked.iconWidth
        if (checked) mark.paintIcon(c, g, x, y + (iconHeight - mark.iconHeight) / 2)
        base.paintIcon(c, g, x + markWidth + gap(), y + (iconHeight - base.iconHeight) / 2)
    }

    private companion object {
        // Unscaled pixels: between the check mark and the icon.
        const val GAP = 4
    }
}

/**
 * Gives the item of the quick menu the icon [icon], which shows its state, for the row at rest and for the row under the pointer, or leaves the presentation as it is
 * when there is none.
 */
internal fun showState(
    presentation: Presentation,
    icon: CheckedIcon?,
) {
    if (icon == null) return
    presentation.icon = icon
    presentation.selectedIcon = icon.forSelectedRow
}
