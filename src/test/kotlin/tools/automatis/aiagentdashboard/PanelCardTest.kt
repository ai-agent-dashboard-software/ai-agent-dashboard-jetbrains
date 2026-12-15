package tools.automatis.aiagentdashboard

import com.intellij.ide.ui.LafManager
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardSettings
import java.awt.Color
import java.awt.Container
import java.awt.Dimension
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.beans.PropertyChangeEvent

/** The card of the block of the project of this window: where it is, what it avoids, how it follows the block, and what the rows read against. */
internal class PanelCardTest : ColumnsTestCase() {
    override val queueAtStart = true

    private val tint = Color(0xDBF7F2)

    private fun columnsWithCard(
        width: Int,
        vararg projects: ProjectEntry = arrayOf(alpha, beta),
    ): AiAgentDashboardColumns {
        val columns = columnsOn(MutableStateFlow(projects.toList()))
        columns.cardTint = tint
        layOut(columns, width)
        return columns
    }

    fun testOnlyTheBlockOfTheProjectOfTheWindowHasTheCardAndNoTintMeansNoCard() {
        val columns = columnsWithCard(1000)

        val block = columns.blocks.single { it.key == alpha.id }
        val card = columns.currentCard()!!
        assertEquals(tint, block.card)
        assertTrue(columns.blocks.filter { it !== block }.all { it.card == null })
        assertTrue("the card has the block in it", card.contains(block.bounds))

        columns.cardTint = null

        assertNull(columns.currentCard())
        assertNull(block.card)
    }

    fun testTheCardIsTheHeaderAloneForACollapsedProjectAndNoCardForAProjectThatIsNotListed() {
        model.setProjectCollapsed(alpha.id, true)
        val collapsed = columnsWithCard(1000)
        val header = collapsed.blocks.single { it.key == alpha.id }
        assertEquals(1, header.rows.size)
        assertEquals(
            header.height,
            collapsed.currentCard()!!.height - 2 *
                Math.round(
                    4f *
                        com.intellij.ui.scale.JBUIScale
                            .scale(1f),
                ),
        )

        val hidden = columnsWithCard(1000, beta, gamma)

        assertNull("the project of the window is not listed", hidden.currentCard())
    }

    fun testTheCardTouchesNoLineNoOtherBlockAndNoCardOfTheQueue() {
        for (width in listOf(1000, 700, 300)) {
            val columns = columnsWithCard(width, alpha, beta, ProjectEntry("/work/q", "q", "/work/q"))
            val card = columns.currentCard()!!
            val queueCard = columns.queueCard()

            for (line in columns.separators()) assertFalse("a line at width $width", card.intersects(line))
            for (block in columns.blocks.filter { it.key != alpha.id }) {
                assertFalse(
                    "a block at width $width",
                    card.intersects(block.bounds),
                )
            }
            if (queueCard != null) assertFalse("the card of the Queue at width $width", card.intersects(queueCard))
            assertTrue(
                "inside the view at width $width",
                Rectangle(0, 0, columns.width, Int.MAX_VALUE).contains(card.x, card.y, card.width, 1),
            )
        }
    }

    fun testTheCardFollowsTheBlockAndTheOldPlaceIsPaintedAgain() {
        val columns = columnsWithCard(1000)
        val requests = recordRepaintRequests()
        val old = columns.currentCard()!!
        quiet(requests)

        layOut(columns, 300)

        val now = columns.currentCard()!!
        assertTrue("the card moved", old != now)
        val painted = requests.dirtyAreas.filterIndexed { index, _ -> requests.dirty[index] === columns }
        assertTrue("the old place", painted.any { it.contains(old) })
        assertTrue("the new place", painted.any { it.contains(now) })
    }

    fun testTheBlockOfTheCardIsOpaqueInTheTintSoTheMarksAreReadAgainstIt() {
        val columns = columnsWithCard(1000)
        val block = columns.blocks.single { it.key == alpha.id }

        assertTrue(block.isOpaque)
        assertEquals(tint, block.background)
        assertEquals(tint.rgb and 0xFFFFFF, HarnessMarks.paintedBackground(block.rows[1]))
        assertFalse("a block without a card paints nothing", columns.blocks.first { it.key == beta.id }.isOpaque)
    }

    fun testThePanelGivesTheCardTheTintOfTheColourOfTheProjectAndFollowsAChangeOfTheTheme() {
        var colour: Color? = Color(0x3574F0)
        val parent = Disposer.newDisposable(testRootDisposable, "panel")
        val panel = AiAgentDashboardPanel(model, alpha.id, parent, MutableStateFlow(listOf(alpha, beta)), projectColour = { colour })

        assertEquals(PanelTints.tint(JBUI.CurrentTheme.Tree.BACKGROUND, Color(0x3574F0)), panel.columns.cardTint)

        colour = Color(0xC84D8F)
        ApplicationManager
            .getApplication()
            .messageBus
            .syncPublisher(LafManagerListener.TOPIC)
            .lookAndFeelChanged(LafManager.getInstance())
        settle()
        assertEquals(PanelTints.tint(JBUI.CurrentTheme.Tree.BACKGROUND, Color(0xC84D8F)), panel.columns.cardTint)

        // An icon that has no colour may only be one that the IDE has not made yet, so the card stays for the first looks, and then it goes.
        colour = null
        ApplicationManager
            .getApplication()
            .messageBus
            .syncPublisher(LafManagerListener.TOPIC)
            .lookAndFeelChanged(LafManager.getInstance())
        settle()
        assertNotNull("the card stays while the icon may be on its way", panel.columns.cardTint)
        repeat(9) {
            ApplicationManager
                .getApplication()
                .messageBus
                .syncPublisher(
                    LafManagerListener.TOPIC,
                ).lookAndFeelChanged(LafManager.getInstance())
            settle()
        }
        assertNull("no colour, no tint", panel.columns.cardTint)
    }

    override fun tearDown() {
        try {
            service<AiAgentDashboardSettings>().currentProjectColour = true
        } finally {
            super.tearDown()
        }
    }

    fun testTheOptionActsAtOnceInBothDirectionsInEveryPanel() {
        val parent = Disposer.newDisposable(testRootDisposable, "panels")
        val flow = MutableStateFlow(listOf(alpha, beta))
        val panels = List(2) { AiAgentDashboardPanel(model, alpha.id, parent, flow, projectColour = { Color(0x24A394) }) }
        assertTrue(panels.all { it.columns.cardTint != null })

        service<AiAgentDashboardSettings>().currentProjectColour = false
        settle()
        assertTrue("off in both windows", panels.all { it.columns.cardTint == null && it.columns.currentCard() == null })

        service<AiAgentDashboardSettings>().currentProjectColour = true
        settle()
        assertTrue("on in both windows", panels.all { it.columns.cardTint != null })
    }

    // The panel with the option off is the panel without a colour: no card, no block that paints one, the same colours of the blocks and of the view, and the fills of
    // the theme for the rows (the rows have no fill of a card). Nothing is painted: a test must not paint components, which needs a screen on some machines.
    fun testThePanelWithTheOptionOffIsTheSameAsThePanelWithoutAColour() {
        service<AiAgentDashboardSettings>().currentProjectColour = false

        fun look(panel: AiAgentDashboardPanel): List<Any?> {
            val columns = panel.columns
            val blocks =
                columns.blocks.map { block ->
                    listOf(
                        block.key == QueueGroup,
                        block.isOpaque,
                        block.card,
                        block.bounds,
                        block.rows.map { listOf(it.cardFill(selected = true), it.cardFill(selected = false), it.bounds) },
                    )
                }
            return listOf(columns.cardTint, columns.currentCard(), columns.background, panel.isOpaque, blocks)
        }
        val plain = look(panelOn { null })
        val off = look(panelOn { Color(0x24A394) })

        assertEquals(plain, off)
        assertTrue("no row has a fill of a card", off.flatMap { (it as? List<*>) ?: emptyList() }.none { it is Color })

        service<AiAgentDashboardSettings>().currentProjectColour = true
        val on = look(panelOn { Color(0x24A394) })
        assertFalse("with the option on the card shows", plain == on)
        assertNotNull(on[0])
    }

    private fun panelOn(colour: () -> Color?): AiAgentDashboardPanel {
        val parent = Disposer.newDisposable(testRootDisposable, "panel")
        val panel = AiAgentDashboardPanel(model, alpha.id, parent, MutableStateFlow(listOf(alpha, beta)), projectColour = colour)
        // A window-less panel has no pointer, and asking for it throws on a machine without a screen.
        panel.columns.pointerLocation = { null }
        settle()
        panel.size = Dimension(780, 300)

        fun lay(c: Container) {
            c.doLayout()
            c.components.filterIsInstance<Container>().forEach(::lay)
        }
        lay(panel)
        lay(panel)
        return panel
    }

    private fun <T> inTheme(
        dark: Boolean,
        panel: Int,
        selection: Color,
        block: () -> T,
    ): T {
        val bright = JBColor.isBright()
        JBColor.setDark(dark)
        try {
            var result: T? = null
            withUiColor("Tree.background", Color(panel)) {
                withUiColor("Tree.selectionInactiveBackground", selection) { result = block() }
            }
            @Suppress("UNCHECKED_CAST")
            return result as T
        } finally {
            JBColor.setDark(!bright)
        }
    }

    private fun <T> inDark(
        selection: Color,
        block: () -> T,
    ): T = inTheme(true, 0x2B2D30, selection, block)

    // A theme can give the selected row a translucent fill, black of 8%: on the light panel it is a pale grey, and the fill of the card is made from that grey
    // and not from the black that its red, green and blue say. (A dark card takes no luminance from the fill of the theme.)
    fun testATranslucentFillOfTheThemeIsComposedOverTheViewBeforeTheFillOfTheLightCardIsMade() {
        val translucent = Color(0, 0, 0, 20)
        inTheme(false, 0xF7F8FA, translucent) {
            val panel = panelOn { Color(0x24A394) }
            val row =
                panel.columns.blocks
                    .first { it.key == alpha.id }
                    .rows[1]
            val card = panel.columns.cardTint!!
            val onScreen = Color(HarnessMarks.composite(translucent.rgb, 0xF7F8FA))

            assertEquals(PanelTints.selection(card, onScreen, row.foreground), row.cardFill(selected = true))
            assertFalse(
                "not the fill of its colour alone",
                PanelTints.selection(card, Color.BLACK, row.foreground) == row.cardFill(selected = true),
            )
            assertTrue("a light fill on the light card", row.cardFill(selected = true)!!.red > 0x90)
        }
    }

    fun testAnOpaqueFillOfTheThemeGivesTheFillOfTheCardThatItAlwaysGave() {
        inDark(Color(0x43454A)) {
            val panel = panelOn { Color(0x24A394) }
            val row =
                panel.columns.blocks
                    .first { it.key == alpha.id }
                    .rows[1]
            val card = panel.columns.cardTint!!

            assertEquals(PanelTints.selection(card, Color(0x43454A), row.foreground), row.cardFill(selected = true))
            assertEquals(
                PanelTints.hover(card, PanelTints.selection(card, Color(0x43454A), row.foreground)),
                row.cardFill(selected = false),
            )
        }
    }

    fun testTheFillsAreKeptWhileNeitherTheCardNorTheFillOfTheThemeChanges() {
        inDark(Color(0x43454A)) {
            val panel = panelOn { Color(0x24A394) }
            val row =
                panel.columns.blocks
                    .first { it.key == alpha.id }
                    .rows[1]

            val first = row.cardFill(selected = true)
            assertSame("nothing is made again", first, row.cardFill(selected = true))
            assertSame(row.cardFill(selected = false), row.cardFill(selected = false))
            withUiColor("Tree.selectionInactiveBackground", Color(0x55575C)) {
                assertNotSame("the fill of the theme changed", first, row.cardFill(selected = true))
            }
        }
    }

    fun testATranslucentBackgroundOfThePanelIsComposedBeforeTheCardIsTinted() {
        inDark(Color(0x43454A)) {
            withUiColor("Tree.background", Color(0x2B, 0x2D, 0x30, 0x80)) {
                val panel = panelOn { Color(0x24A394) }
                val onScreen = Color(HarnessMarks.composite(Color(0x2B, 0x2D, 0x30, 0x80).rgb, HarnessMarks.paintedBackground(panel)))

                assertEquals(PanelTints.tint(onScreen, Color(0x24A394)), panel.columns.cardTint)
            }
        }
    }

    // The popup of the toolbar that changes the colour of the project gives the focus back to the window, and does not change the active window.
    fun testAMoveOfTheKeyboardFocusLooksAtTheColourAgainAndTheListenerEndsWithThePanel() {
        val focus = KeyboardFocusManager.getCurrentKeyboardFocusManager()

        fun listeners() = focus.getPropertyChangeListeners("permanentFocusOwner").count { "PanelTint" in it.javaClass.name }
        val before = listeners()
        var colour: Color? = Color(0x3574F0)
        val parent = Disposer.newDisposable(testRootDisposable, "panel")
        val panel = AiAgentDashboardPanel(model, alpha.id, parent, MutableStateFlow(listOf(alpha, beta)), projectColour = { colour })
        assertEquals(before + 1, listeners())
        assertEquals(PanelTints.tint(JBUI.CurrentTheme.Tree.BACKGROUND, Color(0x3574F0)), panel.columns.cardTint)

        colour = Color(0xC84D8F)
        focus.getPropertyChangeListeners("permanentFocusOwner").filter { "PanelTint" in it.javaClass.name }.forEach {
            it.propertyChange(PropertyChangeEvent(focus, "permanentFocusOwner", null, null))
        }
        settle()
        assertEquals(PanelTints.tint(JBUI.CurrentTheme.Tree.BACKGROUND, Color(0xC84D8F)), panel.columns.cardTint)

        Disposer.dispose(parent)
        assertEquals(before, listeners())
    }
}
