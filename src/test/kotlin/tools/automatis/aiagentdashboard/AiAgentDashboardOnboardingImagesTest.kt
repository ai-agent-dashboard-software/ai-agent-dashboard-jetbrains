package tools.automatis.aiagentdashboard

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.JBColor
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.plugins.terminal.TerminalIcons
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Color
import java.awt.Container
import java.awt.Dimension
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import javax.swing.UIManager

/**
 * Paints the panel with the one-time message to image files under `build/tmp_onboarding`, for the eyes of whoever decides on the
 * look: the text of each state of Focus Mode, a narrow and a wide panel, a light and a dark theme, Focus Mode on and off. The files are not part of the
 * product and are never committed. The test fails when a painted message leaves no pixel of its own in the image, which is how it
 * notices a message that is not painted at all.
 */
internal class AiAgentDashboardOnboardingImagesTest : ColumnsTestCase() {
    override val onboardingClosedAtStart: Boolean = false

    private val shown =
        listOf(
            ProjectEntry(
                "/work/backend",
                "backend",
                "/work/backend",
                terminals =
                    listOf(
                        TerminalEntry("b1", "zsh", TerminalState.RUNNING),
                        TerminalEntry("b2", "claude", TerminalState.RUNNING, claude, AgentState.WORKING),
                    ),
            ),
            ProjectEntry(
                "/work/web",
                "web-app",
                "/work/web",
                terminals = listOf(TerminalEntry("w1", "claude", TerminalState.RUNNING, claude, AgentState.YOUR_TURN)),
            ),
            ProjectEntry("/work/docs", "docs", "/work/docs"),
        )

    private fun render(
        focus: Boolean,
        dark: Boolean,
        width: Int,
        height: Int,
    ): File {
        // A headless IDE loads an icon of the platform when its size is asked for; the sizes that the pictures need are asked first.
        listOf(
            AllIcons.General.BalloonInformation,
            AllIcons.Actions.Close,
            AllIcons.Actions.CloseHovered,
            TerminalIcons.OpenTerminal_13x13,
        ).forEach { it.iconWidth }
        AgentState.entries.forEach { AiAgentDashboardIcons.terminal(it).iconWidth }
        model.setFocusMode(focus)
        val parent = Disposer.newDisposable(testRootDisposable, "panel parent")
        val panel = AiAgentDashboardPanel(model, "/work/backend", parent, MutableStateFlow(shown))
        panel.columns.pointerLocation = { null }
        val onboarding = panel.onboarding
        settle()
        // A component without a window counts as shown once it has its peers, and the icons of the platform paint only in a shown one.
        panel.addNotify()
        Disposer.register(parent) { panel.removeNotify() }
        panel.size = Dimension(width, height)

        fun layOutTree(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layOutTree)
        }
        layOutTree(panel)
        layOutTree(panel)
        // Icons of the platform load when they are first painted, and a first picture can show a part of one: one picture is thrown away.
        panel.paint(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).createGraphics())
        val scale = 2
        val image = BufferedImage(width * scale, height * scale, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.color = UIManager.getColor("Tree.background") ?: if (dark) Color(0x2B2D30) else Color.WHITE
            graphics.fillRect(0, 0, image.width, image.height)
            graphics.scale(scale.toDouble(), scale.toDouble())
            panel.paint(graphics)
            drawStandIns(graphics, panel, onboarding.banner, dark)
        } finally {
            graphics.dispose()
        }
        val background = image.getRGB(2, 2)
        val painted = (0 until onboarding.height * scale).any { y -> (0 until image.width).any { x -> image.getRGB(x, y) != background } }
        assertTrue("the message leaves no pixel", painted)
        val directory = File("build/tmp_onboarding").also { it.mkdirs() }
        val file =
            File(directory, "tmp_onboarding_${if (dark) "dark" else "light"}_${width}x${height}_focus-${if (focus) "on" else "off"}.png")
        ImageIO.write(image, "png", file)
        return file
    }

    // The icons of the platform are dummies in a unit test and paint nothing, so the information icon and the close control of the banner are
    // drawn in their places as plain stand-ins: a circle with an i, and a cross. The real icons are the platform's and look otherwise.
    private fun drawStandIns(
        graphics: java.awt.Graphics2D,
        panel: Container,
        banner: Container,
        dark: Boolean,
    ) {
        fun all(container: Container): List<java.awt.Component> =
            container.components.flatMap {
                listOf(it) +
                    ((it as? Container)?.let(::all).orEmpty())
            }
        graphics.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON)
        val ink = if (dark) Color(0x9AA7B0) else Color(0x6C707E)
        graphics.color = ink
        for (component in all(banner)) {
            val box = javax.swing.SwingUtilities.convertRectangle(component.parent, component.bounds, panel)
            if (component is com.intellij.ui.components.JBLabel && component.icon != null) {
                graphics.fillOval(box.x, box.y, box.width, box.height)
                graphics.color = if (dark) Color(0x2B2D30) else Color.WHITE
                graphics.fillRect(box.x + box.width / 2 - 1, box.y + 7, 2, 6)
                graphics.fillRect(box.x + box.width / 2 - 1, box.y + 3, 2, 2)
                graphics.color = ink
            }
            if (component is com.intellij.ui.InplaceButton) {
                graphics.stroke = java.awt.BasicStroke(1.2f)
                val cx = box.x + box.width / 2
                val cy = box.y + box.height / 2
                graphics.drawLine(cx - 4, cy - 4, cx + 4, cy + 4)
                graphics.drawLine(cx - 4, cy + 4, cx + 4, cy - 4)
            }
        }
    }

    // The look of the tests is the light one, so the keys that the panel reads are given as the theme has them.
    private fun inTheme(
        dark: Boolean,
        block: () -> Unit,
    ) {
        val background = Color(if (dark) 0x2B2D30 else 0xFFFFFF)
        val foreground = Color(if (dark) 0xDFE1E5 else 0x1F1F1F)
        val keys =
            mapOf(
                "Tree.background" to background,
                "Panel.background" to background,
                "Tree.foreground" to foreground,
                "Label.foreground" to foreground,
                "List.foreground" to foreground,
                "Tree.textForeground" to foreground,
                "EditorPane.foreground" to foreground,
                "Panel.foreground" to foreground,
            )
        val before = keys.mapValues { UIManager.put(it.key, it.value) }
        try {
            block()
        } finally {
            before.forEach { (key, value) -> UIManager.put(key, value) }
        }
    }

    fun testPaintsTheMessageInEveryVariantAndLook() {
        val bright = JBColor.isBright()
        // A headless IDE does not load icons until it is told to.
        IconLoader.activate()
        val previousLaf = UIManager.getLookAndFeel()
        UIManager.setLookAndFeel(
            com.intellij.ide.ui.laf
                .IntelliJLaf(),
        )
        try {
            for (dark in listOf(false, true)) {
                JBColor.setDark(dark)
                IconLoader.setUseDarkIcons(dark)
                inTheme(dark) {
                    for (focus in listOf(true, false)) {
                        render(focus, dark, 300, 360)
                        render(focus, dark, 900, 300)
                    }
                }
            }
        } finally {
            IconLoader.deactivate()
            UIManager.setLookAndFeel(previousLaf)
            IconLoader.setUseDarkIcons(false)
            JBColor.setDark(!bright)
        }
    }
}
