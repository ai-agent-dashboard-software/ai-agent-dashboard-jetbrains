package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.notification.RowFlashStyle
import tools.automatis.aiagentdashboard.notification.RowFlashes
import java.awt.Color
import java.awt.Dimension
import java.awt.image.BufferedImage
import javax.swing.JComponent
import javax.swing.SwingUtilities

/**
 * The flash of a row in the columns: which row flashes, that it only paints, and that nothing runs when nothing flashes. The clock is the
 * test's, and the paint goes into an image.
 */
internal class AiAgentDashboardRowFlashTest : ColumnsTestCase() {
    private var time = 10_000L
    private val flashes = RowFlashes({ time }, { true })
    private val agentTarget = TerminalTarget(alpha.id, agent.id)

    private fun columnsWith(
        flow: MutableStateFlow<List<ProjectEntry>>,
        width: Int = JBUI.scale(300),
    ): AiAgentDashboardColumns {
        // A flash of an earlier picture of the same test would show on the new view at once.
        flashes.end(agentTarget)
        return columnsOn(flow, flashes = flashes).also {
            layOut(it, width)
        }
    }

    private fun asking(entry: TerminalEntry = agent) = entry.copy(agentState = AgentState.YOUR_TURN)

    private fun flashing(columns: AiAgentDashboardColumns): List<Any> =
        columns.blocks
            .flatMap { it.rows }
            .filter { it.flash != null }
            .map { it.item }

    private fun peak() {
        time += RowFlashStyle.RISE_MILLIS
        // The view looks at the flashes when it is told and every frame; a test looks when it wants to.
    }

    fun testTheRowOfTheTerminalFlashesInTheColourOfItsState() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha.copy(terminals = listOf(shell, asking())))))

        flashes.call(agentTarget, AgentState.YOUR_TURN)
        peak()
        columns.showFlashes()

        val colour = rowOf(columns, 0, 2).flash!!
        val mark = StateColours.of(AgentState.YOUR_TURN)!!
        assertEquals(listOf<Any>(asking()), flashing(columns))
        assertEquals(RowFlashStyle.alpha(1f, JBColor.isBright()), colour.alpha)
        assertEquals(listOf(mark.red, mark.green, mark.blue), listOf(colour.red, colour.green, colour.blue))
    }

    fun testNoRowFlashesBeforeACallAndAfterTheFlashRanOut() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha)))
        assertEquals(emptyList<Any>(), flashing(columns))

        flashes.call(agentTarget, AgentState.FAILED)
        peak()
        columns.showFlashes()
        assertEquals(1, flashing(columns).size)

        time += RowFlashStyle.TOTAL_MILLIS
        assertFalse("nothing is left to look at", columns.showFlashes())

        assertEquals(emptyList<Any>(), flashing(columns))
    }

    fun testTheFlashStartsAtNothingAndTheRowIsNotPaintedWithItYet() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha)))

        flashes.call(agentTarget, AgentState.YOUR_TURN)

        assertEquals(emptyList<Any>(), flashing(columns))
    }

    fun testTheHeaderOfACollapsedProjectFlashesInPlaceOfTheHiddenRow() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha)))
        model.setProjectCollapsed(alpha.id, true)
        settle()

        flashes.call(agentTarget, AgentState.YOUR_TURN)
        peak()
        columns.showFlashes()

        assertEquals(listOf<Any>(alpha), flashing(columns))
    }

    fun testTheRowComesBackToTheTerminalWhenTheProjectIsExpandedDuringTheFlash() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha)))
        model.setProjectCollapsed(alpha.id, true)
        settle()
        flashes.call(agentTarget, AgentState.YOUR_TURN)
        peak()
        columns.showFlashes()

        model.setProjectCollapsed(alpha.id, false)
        settle()

        assertEquals(listOf<Any>(agent), flashing(columns))
    }

    fun testInFocusModeAListedTerminalFlashesItsOwnRowAndANotListedOneFlashesItsProject() {
        // A terminal without a harness is not listed by Focus Mode, and an agent that waits is.
        val unlisted = TerminalEntry("t3", "plain", TerminalState.RUNNING, agentState = AgentState.YOUR_TURN)
        val project = alpha.copy(terminals = listOf(shell, asking(), unlisted))
        val columns = columnsWith(MutableStateFlow(listOf(project)))
        model.setFocusMode(true)
        settle()

        flashes.call(agentTarget, AgentState.YOUR_TURN)
        flashes.call(TerminalTarget(alpha.id, "t3"), AgentState.YOUR_TURN)
        peak()
        columns.showFlashes()

        assertEquals(setOf<Any>(asking(), project), flashing(columns).toSet())
    }

    fun testThePanelOfEveryWindowPlaysTheFlash() {
        val flow = MutableStateFlow(listOf(alpha.copy(terminals = listOf(shell, asking()))))
        val first = columnsWith(flow)
        val second = columnsWith(flow)

        flashes.call(agentTarget, AgentState.YOUR_TURN)
        peak()
        first.showFlashes()
        second.showFlashes()

        assertEquals(listOf<Any>(asking()), flashing(first))
        assertEquals(listOf<Any>(asking()), flashing(second))
    }

    fun testTheFlashEndsAtOnceWhenTheTerminalLeavesTheWaitingSet() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha)))
        flashes.call(agentTarget, AgentState.YOUR_TURN)
        peak()
        columns.showFlashes()
        assertEquals(1, flashing(columns).size)

        flashes.end(agentTarget)

        assertEquals(emptyList<Any>(), flashing(columns))
    }

    fun testANewCallRestartsTheFlashFromNothing() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha)))
        flashes.call(agentTarget, AgentState.YOUR_TURN)
        time += RowFlashStyle.RISE_MILLIS + 1_000
        columns.showFlashes()
        val late = rowOf(columns, 0, 2).flash!!.alpha

        flashes.call(agentTarget, AgentState.YOUR_TURN)
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertTrue(rowOf(columns, 0, 2).flash!!.alpha > late)
    }

    fun testAFlashThatWaitsForTheReturnOfTheUserIsNotPaintedUntilThen() {
        var active = false
        val waiting = RowFlashes({ time }, { active })
        val columns = columnsOn(MutableStateFlow(listOf(alpha)), flashes = waiting)
        layOut(columns, JBUI.scale(300))

        waiting.call(agentTarget, AgentState.FAILED)
        time += 5_000
        columns.showFlashes()
        assertEquals(emptyList<Any>(), flashing(columns))

        active = true
        waiting.ideActivated()
        time += RowFlashStyle.RISE_MILLIS
        columns.showFlashes()

        assertEquals(listOf<Any>(agent), flashing(columns))
    }

    fun testTheFlashRepaintsOnlyTheFlashingRowsAndAsksForNoLayout() {
        val columns = columnsInScrollPaneOn(MutableStateFlow(listOf(alpha, beta)), flashes)
        layOut(columns)
        val agentRow = rowOf(columns, 0, 2)
        val requests = recordRepaintRequests()
        quiet(requests)

        flashes.call(agentTarget, AgentState.YOUR_TURN)
        peak()
        columns.showFlashes()
        assertEquals(setOf<JComponent>(agentRow), requests.dirty.toSet())

        requests.dirty.clear()
        time += 200
        columns.showFlashes()
        assertEquals(setOf<JComponent>(agentRow), requests.dirty.toSet())

        requests.dirty.clear()
        flashes.end(agentTarget)
        assertEquals(setOf<JComponent>(agentRow), requests.dirty.toSet())
        assertEquals(emptyList<JComponent>(), requests.invalid)
    }

    fun testTheFlashChangesNeitherTheSizesNorTheOrderNorTheScroll() {
        val columns = columnsInScrollPaneOn(MutableStateFlow(listOf(alpha, beta)), flashes)
        layOut(columns)
        val sizes = columns.blocks.flatMap { it.rows }.map { it.preferredSize }
        val bounds = columns.blocks.flatMap { it.rows }.map { it.bounds }
        val preferred: Dimension = columns.preferredSize
        val order = itemsOf(columns)

        flashes.call(agentTarget, AgentState.FAILED)
        peak()
        columns.showFlashes()
        layOut(columns)

        assertEquals(sizes, columns.blocks.flatMap { it.rows }.map { it.preferredSize })
        assertEquals(bounds, columns.blocks.flatMap { it.rows }.map { it.bounds })
        assertEquals(preferred, columns.preferredSize)
        assertEquals(order, itemsOf(columns))
    }

    fun testNothingRunsWhileNothingFlashes() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha)))
        assertFalse(columns.flashTicking)

        flashes.call(agentTarget, AgentState.YOUR_TURN)
        assertTrue(columns.flashTicking)

        // The clock of the test passes the end, and the job looks once more and ends.
        time += RowFlashStyle.TOTAL_MILLIS
        waitFor("the job of the flash to end") { !columns.flashTicking }
        assertEquals(emptyList<Any>(), flashing(columns))
    }

    fun testAnEndedFlashStopsTheJobAtOnce() {
        val columns = columnsWith(MutableStateFlow(listOf(alpha)))
        flashes.call(agentTarget, AgentState.YOUR_TURN)

        flashes.end(agentTarget)

        waitFor("the job of the flash to end") { !columns.flashTicking }
    }

    fun testTheJobAndTheListenerEndWithTheOwnerOfTheColumns() {
        val parent = Disposer.newDisposable(testRootDisposable, "owner")
        val columns = columnsOn(MutableStateFlow(listOf(alpha)), parent, flashes = flashes)
        layOut(columns, JBUI.scale(300))
        flashes.call(agentTarget, AgentState.YOUR_TURN)
        assertTrue(columns.flashTicking)

        Disposer.dispose(parent)

        assertFalse(columns.flashTicking)
        flashes.call(agentTarget, AgentState.FAILED)
        assertFalse(columns.flashTicking)
    }

    // The painting. The columns are painted into an image, as Swing does, and the pixel in the free middle of a row is read.

    private fun paintColumns(columns: AiAgentDashboardColumns): BufferedImage {
        val image = BufferedImage(columns.width, columns.height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            columns.paint(graphics)
        } finally {
            graphics.dispose()
        }
        return image
    }

    private fun middleOf(
        columns: AiAgentDashboardColumns,
        row: ColumnRow,
    ) = SwingUtilities.convertPoint(row, row.width / 2, row.height / 2, columns)

    private fun over(
        front: Color,
        back: Int,
    ): List<Int> {
        val a = front.alpha / 255.0
        return listOf(
            Math.round(front.red * a + (back shr 16 and 0xFF) * (1 - a)).toInt(),
            Math.round(front.green * a + (back shr 8 and 0xFF) * (1 - a)).toInt(),
            Math.round(front.blue * a + (back and 0xFF) * (1 - a)).toInt(),
        )
    }

    private fun channels(rgb: Int) = listOf(rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF)

    private fun assertClose(
        what: String,
        expected: List<Int>,
        actual: List<Int>,
    ) {
        assertTrue("$what: expected $expected, was $actual", expected.zip(actual).all { (e, a) -> Math.abs(e - a) <= 1 })
    }

    fun testTheRowIsPaintedWithTheColourOfTheStateAtTheOpacityOfTheFlashOverItsBackgroundInBothPalettes() {
        inBothPalettes { dark ->
            val columns = columnsWith(MutableStateFlow(listOf(alpha)))
            val row = rowOf(columns, 0, 2)
            val at = middleOf(columns, row)
            val before = paintColumns(columns).getRGB(at.x, at.y)

            flashes.call(agentTarget, AgentState.YOUR_TURN)
            peak()
            columns.showFlashes()
            val during = paintColumns(columns).getRGB(at.x, at.y)

            assertClose("dark=$dark", over(row.flash!!, before), channels(during))
            assertTrue(during != before)
        }
    }

    fun testTheFlashOverASelectedAndAHoveredRowIsComposedOverTheirHighlight() {
        inBothPalettes { dark ->
            val columns = columnsWith(MutableStateFlow(listOf(alpha)))
            val row = rowOf(columns, 0, 2)
            val at = middleOf(columns, row)
            for (state in listOf("hovered", "marked")) {
                row.hovered = state == "hovered"
                row.marked = state == "marked"
                flashes.end(agentTarget)
                val before = paintColumns(columns).getRGB(at.x, at.y)
                flashes.call(agentTarget, AgentState.FAILED)
                peak()
                columns.showFlashes()

                val during = paintColumns(columns).getRGB(at.x, at.y)

                assertClose("dark=$dark $state", over(row.flash!!, before), channels(during))
            }
        }
    }

    fun testARepaintOfAFlashingRowGivesTheSamePixelsAndTheEndRestoresTheRowExactly() {
        inBothPalettes { dark ->
            val columns = columnsWith(MutableStateFlow(listOf(alpha)))
            val row = rowOf(columns, 0, 2)
            val at = middleOf(columns, row)
            val before = paintColumns(columns).getRGB(at.x, at.y)
            flashes.call(agentTarget, AgentState.YOUR_TURN)
            peak()
            columns.showFlashes()

            val first = paintColumns(columns).getRGB(at.x, at.y)
            val second = paintColumns(columns).getRGB(at.x, at.y)
            flashes.end(agentTarget)
            val after = paintColumns(columns).getRGB(at.x, at.y)

            assertEquals("dark=$dark: no darkening by repainting", first, second)
            assertEquals("dark=$dark: nothing is left of the flash", before, after)
        }
    }

    // The backgrounds of the tree in the default themes of the IDE: the tree, and the hover and the selection of a tree that has no focus.
    // The look of a test has other colours for the hover and the selection, so the test names these.
    fun testTheNameStaysReadableUnderTheStrongestFlashOnEveryBackgroundInBothPalettes() {
        inBothPalettes { dark ->
            val text = if (dark) 0xDFE1E5 else 0x1F1F1F
            val backgrounds =
                if (dark) {
                    mapOf("plain" to 0x2B2D30, "hovered" to 0x393B40, "selected" to 0x43454A)
                } else {
                    mapOf("plain" to 0xFFFFFF, "hovered" to 0xEBECF0, "selected" to 0xDFE1E5)
                }
            for (state in listOf(AgentState.YOUR_TURN, AgentState.FAILED, AgentState.FINISHED)) {
                val colour = StateColours.of(state)!!
                val peak = Color(colour.red, colour.green, colour.blue, RowFlashStyle.alpha(1f, JBColor.isBright()))
                for ((name, background) in backgrounds) {
                    val under = HarnessMarks.composite(peak.rgb, background)
                    val ratio = HarnessMarks.contrast(text, under)
                    assertTrue("dark=$dark $state on $name: contrast $ratio", ratio >= HarnessMarks.MINIMUM_CONTRAST)
                }
            }
        }
    }
}
