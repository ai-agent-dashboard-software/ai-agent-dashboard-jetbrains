package tools.automatis.aiagentdashboard

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.model.newTestModel
import tools.automatis.aiagentdashboard.notification.RowFlashes
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.awt.Color
import java.awt.Container
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.RepaintManager
import javax.swing.SwingUtilities
import javax.swing.UIManager

/**
 * What the tests of the columns share: a model of their own, the entries, and helpers that lay the component out and read
 * what it shows. The tests lay the component out and call the handlers; they never paint it.
 */
internal abstract class ColumnsTestCase : BasePlatformTestCase() {
    protected val claude = Harness("claude-code", "Claude Code")
    protected val shell = TerminalEntry("t1", "bash", TerminalState.RUNNING)
    protected val agent = TerminalEntry("t2", "claude", TerminalState.RUNNING, claude)
    protected val alpha = ProjectEntry("/work/alpha", "alpha", "/work/alpha", terminals = listOf(shell, agent))
    protected val beta = ProjectEntry("/work/beta", "beta", "/work/beta")
    protected val gamma = ProjectEntry("/work/gamma", "gamma", "/work/gamma", hidden = true)
    protected val delta = ProjectEntry("/work/delta", "delta", "/work/delta", hidden = true)
    protected val navigated = mutableListOf<Pair<String, String>>()
    protected val raised = mutableListOf<String>()
    protected val moved = mutableListOf<Pair<String, String?>>()
    protected val movedTerminals = mutableListOf<Triple<String, String, String?>>()

    /** The switches that a click on a row of the Queue made, which are also in [navigated]. */
    protected val queueNavigated = mutableListOf<Pair<String, String>>()
    protected lateinit var model: AiAgentDashboardModel

    /**
     * Whether Focus Mode is on when a test starts. The product starts with it on, and most tests describe the list without it, so they
     * start with it off and a test of Focus Mode turns it on itself; a test of the start overrides this.
     */
    protected open val focusModeAtStart: Boolean = false

    /** Whether the option "Show Queue" is on when a test starts: most tests describe the panel without the block. */
    protected open val queueAtStart: Boolean = false

    /** Whether the one-time message of the panel is closed when a test starts: most tests are about the list, which it must not move. */
    protected open val onboardingClosedAtStart: Boolean = true

    // The images that the tests paint are at a scale of 1, whatever screen the tests run on, and the marks of the harnesses are sized for
    // the scale of the screen, so the tests give the scale of the screen the value that their images have.
    private var systemScale = 1f

    override fun setUp() {
        super.setUp()
        systemScale = JBUIScale.sysScale()
        JBUIScale.setSystemScaleFactor(1f)
        TestTerminalService.install(project, testRootDisposable)
        // The Queue block is on by default and is no part of the lists that most tests describe: a test of the queue turns it on itself.
        service<AiAgentDashboardSettings>().showQueue = queueAtStart
        model = newTestModel(testRootDisposable)
        model.setFocusMode(focusModeAtStart)
        if (onboardingClosedAtStart) model.dismissOnboarding()
    }

    override fun tearDown() {
        try {
            service<AiAgentDashboardSettings>().showQueue = true
            JBUIScale.setSystemScaleFactor(systemScale)
        } finally {
            super.tearDown()
        }
    }

    // Project i has the given number of terminals, so that the heights of the blocks are known.
    protected fun projectsWithTerminals(vararg terminalCounts: Int) =
        terminalCounts.mapIndexed { index, count ->
            ProjectEntry(
                "/work/q$index",
                "q$index",
                "/work/q$index",
                terminals = (1..count).map { TerminalEntry("q$index-t$it", "tab $it", TerminalState.RUNNING) },
            )
        }

    protected fun columnsOn(
        flow: MutableStateFlow<List<ProjectEntry>>,
        parent: Disposable = Disposer.newDisposable(testRootDisposable, "columns parent"),
        clock: () -> Long = System::currentTimeMillis,
        flashes: RowFlashes = model.flashes,
    ): AiAgentDashboardColumns {
        val columns =
            AiAgentDashboardColumns(
                alpha.id,
                model,
                flow,
                { projectId, terminalId -> navigated.add(projectId to terminalId) },
                { projectId -> raised.add(projectId) },
                { id, beforeId -> moved.add(id to beforeId) },
                { projectId, terminalId, beforeId -> movedTerminals.add(Triple(projectId, terminalId, beforeId)) },
                parent,
                clock = clock,
                flashes = flashes,
                navigateFromQueue = { projectId, terminalId ->
                    navigated.add(projectId to terminalId)
                    queueNavigated.add(projectId to terminalId)
                },
            )
        // A headless test has no pointer, and asking Swing for it throws. The view asks when its viewport changes.
        columns.pointerLocation = { null }
        settle()
        return columns
    }

    /**
     * Runs [block] with the scale of the IDE [user] and the scale of the default screen [system], and puts both back. A test that
     * depends on a scale says which, and does not take the one that the tests run with, which is another when they run with another UI
     * scale or on another screen.
     */
    protected fun withScales(
        user: Float = JBUIScale.scale(1f),
        system: Float = JBUIScale.sysScale(),
        block: () -> Unit,
    ) {
        val oldUser = JBUIScale.scale(1f)
        val oldSystem = JBUIScale.sysScale()
        JBUIScale.setUserScaleFactorForTest(user)
        JBUIScale.setSystemScaleFactor(system)
        try {
            block()
        } finally {
            JBUIScale.setSystemScaleFactor(oldSystem)
            JBUIScale.setUserScaleFactorForTest(oldUser)
        }
    }

    /**
     * Runs [block] once with a light palette and once with a dark one, whatever theme the tests run in: the preferred grey follows
     * [JBColor], and the background and the foreground of the tree, which the view and the tree take from the theme, are given as the
     * default light theme has them (white and #1F1F1F) and the default dark theme (#2B2D30 and #DFE1E5). The palette is put back.
     */
    protected fun inBothPalettes(block: (dark: Boolean) -> Unit) {
        val bright = JBColor.isBright()
        try {
            for (dark in listOf(false, true)) {
                JBColor.setDark(dark)
                withUiColor("Tree.background", Color(if (dark) 0x2B2D30 else 0xFFFFFF)) {
                    withUiColor("Tree.foreground", Color(if (dark) 0xDFE1E5 else 0x1F1F1F)) { block(dark) }
                }
            }
        } finally {
            JBColor.setDark(!bright)
        }
    }

    /**
     * A translucent highlight for which the letters are not in the same colour when the highlight is composed over [base] as it is painted
     * and when its colour is taken as opaque, with [foreground] as the colour of the name and the preferred grey: the first of a few
     * fills that does it in the palette that is current, because which fill does it depends on the palette. The test that asks for it fails
     * when none does.
     */
    protected fun highlightThatChangesTheInk(
        foreground: Color,
        base: Int,
    ): Color =
        listOf(Color(0, 0, 0, 77), Color(255, 255, 255, 128), Color(0, 0, 0, 160), Color(255, 255, 255, 77), Color(128, 128, 128, 128))
            .firstOrNull { fill ->
                HarnessMarks.inkOn({ foreground }, fill, base) !==
                    HarnessMarks.inkOn({ foreground }, Color(fill.red, fill.green, fill.blue), base)
            }
            ?: error(
                "no fill of the list changes the ink on ${Integer.toHexString(
                    base,
                )} with the name ${Integer.toHexString(foreground.rgb)}",
            )

    /**
     * Runs [block] with the colour [color] under the key [key] of the theme, as a theme that gives it, and puts the key back: the
     * override that the key had before, or none, so that the key falls back to the current look again. The value that `UIManager.get`
     * gives is the effective one, which may come from the look, and putting that back would leave an override of its own.
     */
    protected fun withUiColor(
        key: String,
        color: Color,
        block: () -> Unit,
    ) {
        val previousOverride = UIManager.put(key, color)
        try {
            block()
        } finally {
            UIManager.put(key, previousOverride)
        }
    }

    /**
     * [text] made longer with [filler] until it is wider than [width] pixels in the font of the labels. The paddings and the columns follow
     * the UI scale and the font of a test does not, so a name that is cut in a column at a scale of 1 fits whole at a scale of 3; a test
     * that needs a name that is cut takes the width in which it must be cut, and gets [text] itself where that is already so.
     */
    protected fun textWiderThan(
        text: String,
        width: Int,
        filler: String = "-more",
    ): String {
        val metrics = JPanel().getFontMetrics(UIUtil.getLabelFont())
        var result = text
        var added = 0
        while (metrics.stringWidth(result) <= width) {
            // A filler that adds no width, or a width that no name reaches, ends here and not in a loop without end.
            check(filler.isNotEmpty() && added < MAX_FILLERS) {
                "the text is still not wider than $width pixels (it is ${metrics.stringWidth(result)}) after $added fillers of \"$filler\""
            }
            result += filler
            added++
        }
        return result
    }

    protected fun settle() {
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    /** Gives the component a width and puts the blocks, and the rows in them, at their places. */
    protected fun layOut(
        columns: AiAgentDashboardColumns,
        width: Int = 1000,
    ) {
        columns.size = Dimension(width, 600)

        fun layOutTree(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layOutTree)
        }
        layOutTree(columns)
    }

    protected fun itemsOf(columns: AiAgentDashboardColumns): List<List<Any>> = columns.blocks.map { block -> block.rows.map { it.item } }

    protected fun rowOf(
        columns: AiAgentDashboardColumns,
        block: Int,
        row: Int,
    ): ColumnRow = columns.blocks[block].rows[row]

    protected fun centerOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ): Point = SwingUtilities.convertPoint(row, row.width / 2, row.height / 2, columns)

    protected fun fragmentsOf(row: SimpleColoredComponent): List<Pair<String, SimpleTextAttributes>> {
        val iterator = row.iterator()
        return buildList {
            while (iterator.hasNext()) {
                val text = iterator.next()
                add(text to iterator.textAttributes)
            }
        }
    }

    /** The texts of the fragments of a row, which is what the user reads. */
    protected fun textOf(row: SimpleColoredComponent): String = fragmentsOf(row).joinToString("") { it.first }

    // The release of a click, as the platform's click listener passes it on: only the listener sees it.
    protected fun released(
        columns: AiAgentDashboardColumns,
        point: Point,
        button: Int = MouseEvent.BUTTON1,
        modifiers: Int = 0,
    ) = MouseEvent(columns, MouseEvent.MOUSE_RELEASED, System.currentTimeMillis(), modifiers, point.x, point.y, 1, false, button)

    // The press and the drag of a gesture, as the gesture listener of the pointer behaviour sees them.
    protected fun pressed(
        columns: AiAgentDashboardColumns,
        point: Point,
    ) = MouseEvent(
        columns,
        MouseEvent.MOUSE_PRESSED,
        System.currentTimeMillis(),
        InputEvent.BUTTON1_DOWN_MASK,
        point.x,
        point.y,
        1,
        false,
        MouseEvent.BUTTON1,
    )

    protected fun dragged(
        columns: AiAgentDashboardColumns,
        point: Point,
    ) = MouseEvent(
        columns,
        MouseEvent.MOUSE_DRAGGED,
        System.currentTimeMillis(),
        InputEvent.BUTTON1_DOWN_MASK,
        point.x,
        point.y,
        1,
        false,
        MouseEvent.BUTTON1,
    )

    // Swing lays a view out and paints it again only when it is asked to: changing the children only invalidates them. The
    // test replaces the repaint manager, which records the requests, and never paints.
    class RecordingRepaintManager : RepaintManager() {
        val invalid = mutableListOf<JComponent>()
        val dirty = mutableListOf<JComponent>()

        /** The areas that were asked to be painted, with the component of each in [dirty] at the same index. */
        val dirtyAreas = mutableListOf<Rectangle>()

        override fun addInvalidComponent(invalidComponent: JComponent) {
            invalid.add(invalidComponent)
        }

        override fun addDirtyRegion(
            c: JComponent,
            x: Int,
            y: Int,
            w: Int,
            h: Int,
        ) {
            dirty.add(c)
            dirtyAreas.add(Rectangle(x, y, w, h))
        }
    }

    protected fun recordRepaintRequests(): RecordingRepaintManager {
        val previous = RepaintManager.currentManager(JPanel())
        val recording = RecordingRepaintManager()
        RepaintManager.setCurrentManager(recording)
        Disposer.register(testRootDisposable) { RepaintManager.setCurrentManager(previous) }
        return recording
    }

    /** Gives the panel [height] and puts every component in it at its place. */
    protected fun layOutPanel(
        panel: AiAgentDashboardPanel,
        height: Int = 400,
    ) {
        panel.size = Dimension(300, height)

        fun layOutTree(container: Container) {
            container.doLayout()
            container.components.filterIsInstance<Container>().forEach(::layOutTree)
        }
        layOutTree(panel)
    }

    /** Waits for the events that are queued, and forgets what the repaint manager recorded, so that a test reads only what comes after. */
    protected fun quiet(requests: RecordingRepaintManager) {
        settle()
        requests.invalid.clear()
        requests.dirty.clear()
        requests.dirtyAreas.clear()
    }

    /** The view in a scroll pane, as the panel holds it: a view without a parent does not ask for a layout. */
    protected fun columnsInScrollPaneOn(
        flow: MutableStateFlow<List<ProjectEntry>>,
        flashes: RowFlashes = model.flashes,
    ): AiAgentDashboardColumns {
        val columns = columnsOn(flow, flashes = flashes)
        JScrollPane(columns)
        return columns
    }
}

// The most fillers that [ColumnsTestCase.textWiderThan] adds before it fails: a width that needs more is not the width of a column.
private const val MAX_FILLERS = 200

/** A colour that counts how many times its value was read, handed to the code through the theme to see what the code reads. */
internal class RecordingColor(
    argb: Int,
) : Color(argb, true) {
    var reads = 0
        private set

    override fun getRGB(): Int {
        reads++
        return super.getRGB()
    }
}
