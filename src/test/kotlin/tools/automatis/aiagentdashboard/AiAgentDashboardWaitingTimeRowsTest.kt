package tools.automatis.aiagentdashboard

import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.notification.waitsForUser
import javax.swing.JComponent

/**
 * The time that a terminal row shows while its agent waits for the user. The tests call the functions that the paint uses, the text, the
 * room and the tooltip, and ask for the repaint; they never paint.
 */
internal class AiAgentDashboardWaitingTimeRowsTest : ColumnsTestCase() {
    private val kimi = Harness("kimi-code", "Kimi Code")
    private var now = START

    private fun waiting(
        title: String = "retry sync job",
        state: AgentState = AgentState.YOUR_TURN,
        since: Long? = START,
        id: String = "t1",
    ) = TerminalEntry(id, title, TerminalState.RUNNING, claude, state, waitingSince = since)

    private fun projectOf(vararg terminals: TerminalEntry) =
        ProjectEntry("/work/alpha", "alpha", "/work/alpha", terminals = terminals.toList())

    private fun columnsOf(
        flow: MutableStateFlow<List<ProjectEntry>>,
        width: Int = 1000,
    ): AiAgentDashboardColumns = columnsOn(flow, clock = { now }).also { layOut(it, width) }

    fun testTheTimeCountsTheFirstSecondsAndThenHasTheFormatOfTheSessionMenu() {
        val entry = waiting()

        for ((elapsed, text) in listOf(
            0L to null,
            999L to null,
            1_000L to "1s",
            1_999L to "1s",
            2_000L to "2s",
            9_500L to "9s",
            14_999L to "14s",
            15_000L to "15s",
            29_999L to "29s",
            30_000L to "30s",
            45_000L to "45s",
            59_999L to "59s",
            60_000L to "1m",
            12 * MINUTE to "12m",
            2 * HOUR to "2h",
            DAY to "1d",
            3 * WEEK to "3w",
        )) {
            assertEquals("$elapsed", text, RowPresentation.waitingTime(entry, START + elapsed))
        }
        assertNull("a clock that went back", RowPresentation.waitingTime(entry, START - MINUTE))
    }

    fun testOnlyAnAgentThatWaitsForTheUserAndWhoseStartIsKnownHasATime() {
        val later = START + 5 * MINUTE

        assertEquals("5m", RowPresentation.waitingTime(waiting(state = AgentState.YOUR_TURN), later))
        assertEquals("5m", RowPresentation.waitingTime(waiting(state = AgentState.FINISHED), later))
        assertEquals("5m", RowPresentation.waitingTime(waiting(state = AgentState.FAILED), later))
        for (state in listOf(AgentState.NONE, AgentState.IDLE, AgentState.WORKING, AgentState.EXTERNAL_WAIT)) {
            assertNull(state.name, RowPresentation.waitingTime(waiting(state = state), later))
        }
        assertNull("an unknown start", RowPresentation.waitingTime(waiting(since = null), later))
        assertNull("a terminal without a harness", RowPresentation.waitingTime(waiting().copy(harness = null), later))
    }

    // What the tooltip says of each state that waits: without a time, and before and after the time.
    private val stateTexts =
        mapOf(
            AgentState.YOUR_TURN to ("Asks" to "Asked 12m ago"),
            AgentState.FAILED to ("Stopped with an error" to "Stopped with an error 12m ago"),
            AgentState.FINISHED to ("Finished" to "Finished 12m ago"),
        )

    fun testTheTooltipOfEveryStateThatWaitsSaysTheStateAndHowLongAgo() {
        assertEquals("every state that waits", AgentState.entries.filter { it.waitsForUser() }.toSet(), stateTexts.keys)
        for ((state, texts) in stateTexts) {
            val (plain, ago) = texts
            val entry = waiting(state = state).copy(harness = kimi)

            assertEquals("Kimi Code · $ago", RowPresentation.terminalToolTip(entry, START + 12 * MINUTE))
            assertEquals("Kimi Code · ${ago.replace("12m", "5s")}", RowPresentation.terminalToolTip(entry, START + 5_400))
            assertEquals("less than a second", "Kimi Code · $plain", RowPresentation.terminalToolTip(entry, START + 999))
            assertEquals("without the clock", "Kimi Code · $plain", RowPresentation.terminalToolTip(entry))
            assertEquals(
                "an unknown start",
                "Kimi Code · $plain",
                RowPresentation.terminalToolTip(entry.copy(waitingSince = null), START + 12 * MINUTE),
            )
            assertEquals(
                "a terminal that exited says so",
                "Kimi Code · Exited",
                RowPresentation.terminalToolTip(entry.copy(state = TerminalState.EXITED), START + 12 * MINUTE),
            )
        }
    }

    fun testTheTooltipOfAStateThatDoesNotWaitIsTheNameOfTheHarness() {
        for (state in AgentState.entries.filterNot { it.waitsForUser() }) {
            assertEquals("$state", "Claude Code", RowPresentation.terminalToolTip(waiting(state = state), START + 12 * MINUTE))
        }
    }

    fun testTheTooltipOfARowFollowsAChangeOfTheStateAlone() {
        val flow = MutableStateFlow(listOf(projectOf(waiting(state = AgentState.WORKING, since = null))))
        val columns = columnsOf(flow)
        val row = rowOf(columns, 0, 1)
        assertEquals("Claude Code", row.currentToolTip())

        for ((state, texts) in stateTexts) {
            flow.value = listOf(projectOf(waiting(state = state)))
            settle()
            assertSame("the row stays", row, rowOf(columns, 0, 1))
            assertEquals("Claude Code · ${texts.first}", row.currentToolTip(START))
            assertEquals("the stored text too", "Claude Code · ${texts.first}", row.toolTip)
        }

        flow.value = listOf(projectOf(waiting(state = AgentState.IDLE, since = null)))
        settle()
        assertEquals("Claude Code", row.currentToolTip())
        assertEquals("Claude Code", row.toolTip)
    }

    fun testTheTooltipOfARowIsCurrentWhenItIsAskedForAndTheRowIsNotFilledAgain() {
        val columns = columnsOf(MutableStateFlow(listOf(projectOf(waiting()))))
        val row = rowOf(columns, 0, 1)

        assertEquals("Claude Code · Asks", row.currentToolTip())
        now = START + 3 * MINUTE
        assertEquals("Claude Code · Asked 3m ago", row.currentToolTip())
        now = START + 2 * HOUR
        assertEquals("Claude Code · Asked 2h ago", row.currentToolTip())
        assertEquals("the stored tooltip does not depend on the clock", "Claude Code · Asks", row.toolTip)
    }

    fun testTheTimeIsShownAfterTheNameWhenTheRowHasRoomAndItIsNoFragmentOfTheRow() {
        val columns = columnsOf(MutableStateFlow(listOf(projectOf(waiting()))))
        val row = rowOf(columns, 0, 1)

        assertEquals(listOf("retry sync job") to null, row.shown(now = START + 999))
        assertEquals(listOf("retry sync job") to "7s", row.shown(now = START + 7_000))
        assertEquals(listOf("retry sync job") to "12m", row.shown(now = START + 12 * MINUTE))
        assertEquals("the time is no text of the row", "retry sync job", textOf(row))
    }

    fun testARowThatDoesNotWaitShowsNoTime() {
        val entry = waiting(state = AgentState.WORKING)
        val columns = columnsOf(MutableStateFlow(listOf(projectOf(entry, TerminalEntry("t2", "bash", TerminalState.RUNNING)))))

        for (index in 0..2) assertNull(rowOf(columns, 0, index).shown(now = START + HOUR).second)
    }

    fun testTheTimeTakesItsRoomOutOfTheRoomOfTheNameAndCutsTheNameLikeAnyOtherText() {
        val name = textWiderThan("name", 100)
        val columns = columnsOf(MutableStateFlow(listOf(projectOf(waiting(title = name)))))
        val row = rowOf(columns, 0, 1)
        val plainRoom = row.width - row.ipad.right - row.textLeft()
        val widthOfName = row.getFontMetrics(row.font).stringWidth(name)
        // A room that holds the name and not the name with the time.
        row.setSize(row.textLeft() + widthOfName + row.ipad.right + 4, row.height)

        assertEquals(listOf(name), row.shownText(now = START))
        val (texts, time) = row.shown(now = START + 12 * MINUTE)

        assertEquals("12m", time)
        assertTrue("the name is cut: ${texts.single()}", texts.single().endsWith("…") && name.startsWith(texts.single().dropLast(1)))
        assertTrue(plainRoom > 0)
    }

    fun testANameThatWouldBeCutToFewerThanEightCharactersKeepsItsRoomAndTheTimeIsNotPainted() {
        val name = "a-name-that-is-long-enough"
        val columns = columnsOf(MutableStateFlow(listOf(projectOf(waiting(title = name)))))
        val row = rowOf(columns, 0, 1)
        val metrics = row.getFontMetrics(row.font)
        val timeWidth = metrics.stringWidth("12m")
        val gap = row.iconTextGap

        // The room holds exactly seven characters of the name and the ellipsis next to the time, and then eight.
        fun roomFor(characters: Int) = row.textLeft() + metrics.stringWidth(name.take(characters) + "…") + gap + timeWidth + row.ipad.right
        row.setSize(roomFor(7), row.height)
        val narrow = row.shown(now = START + 12 * MINUTE)
        val withoutTime = row.shownText(now = START)
        row.setSize(roomFor(8), row.height)
        val enough = row.shown(now = START + 12 * MINUTE)

        assertNull("no time for seven characters: $narrow", narrow.second)
        assertEquals("the name is cut as it is without a time", withoutTime, narrow.first)
        assertEquals("12m", enough.second)
        assertTrue(enough.first.single().startsWith(name.take(8)))
        assertEquals("the tooltip still says it", "Claude Code · Asked 12m ago", row.currentToolTip(START + 12 * MINUTE))
    }

    fun testAShortNameThatFitsWithTheTimeKeepsTheTimeAndOneThatWouldBeCutDoesNot() {
        val columns = columnsOf(MutableStateFlow(listOf(projectOf(waiting(title = "dev"), waiting(title = "notes", id = "t2")))))
        val first = rowOf(columns, 0, 1)

        assertEquals("12m", first.shown(now = START + 12 * MINUTE).second)

        val metrics = first.getFontMetrics(first.font)
        first.setSize(first.textLeft() + metrics.stringWidth("dev") + first.ipad.right + 2, first.height)
        assertNull(first.shown(now = START + 12 * MINUTE).second)
        assertEquals(listOf("dev"), first.shownText())
    }

    fun testTheTimeIsNotShownWhileTheRowIsRenamed() {
        val columns = columnsOf(MutableStateFlow(listOf(projectOf(waiting()))))
        val row = rowOf(columns, 0, 1)
        val field = javax.swing.JTextField()

        row.attachEditor(field)

        assertNull(row.shown(now = START + 12 * MINUTE).second)
    }

    fun testAStartThatArrivesChangesTheTimeAndRepaintsOnlyThatRowAndLaysNothingOut() {
        val before = waiting(since = null)
        val flow = MutableStateFlow(listOf(projectOf(before, waiting(title = "other", id = "t2", state = AgentState.IDLE))))
        val columns = columnsOf(flow)
        val row = rowOf(columns, 0, 1)
        now = START + 12 * MINUTE
        row.refreshWait()
        val size = row.preferredSize
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(projectOf(before.copy(waitingSince = START), waiting(title = "other", id = "t2", state = AgentState.IDLE)))
        settle()

        assertEquals("12m", row.waitText())
        assertEquals(listOf<JComponent>(row), requests.dirty)
        assertEquals("no layout", emptyList<JComponent>(), requests.invalid)
        assertEquals("the size of the row does not change", size, row.preferredSize)
    }

    fun testALookRepaintsOnlyTheRowsWhoseTextChangedAndLaysNothingOut() {
        val flow =
            MutableStateFlow(
                listOf(
                    projectOf(
                        waiting(title = "first", since = START),
                        waiting(title = "second", id = "t2", since = START + 31 * MINUTE),
                        waiting(title = "third", id = "t3", state = AgentState.IDLE),
                    ),
                ),
            )
        val columns = columnsOf(flow)
        now = START + 31 * MINUTE
        columns.refreshWaits()
        val sizes = (1..3).map { rowOf(columns, 0, it).preferredSize }
        val requests = recordRepaintRequests()
        quiet(requests)

        columns.refreshWaits()
        assertEquals("nothing changed", emptyList<JComponent>(), requests.dirty)

        now = START + 31 * MINUTE + 1_000
        columns.refreshWaits()
        assertEquals("only the second row got its time", listOf<JComponent>(rowOf(columns, 0, 2)), requests.dirty)

        now = START + 31 * MINUTE + 1_500
        quiet(requests)
        columns.refreshWaits()
        assertEquals("the same second", emptyList<JComponent>(), requests.dirty)

        now = START + 32 * MINUTE
        quiet(requests)
        columns.refreshWaits()
        assertEquals(listOf<JComponent>(rowOf(columns, 0, 1), rowOf(columns, 0, 2)), requests.dirty)
        assertEquals(emptyList<JComponent>(), requests.invalid)
        assertEquals(sizes, (1..3).map { rowOf(columns, 0, it).preferredSize })
        assertEquals("32m", rowOf(columns, 0, 1).waitText())
        assertEquals("1m", rowOf(columns, 0, 2).waitText())
    }

    // The job looks every WAIT_LOOK_MILLIS, whatever the phase of the job and the start of the wait: no second of the first minute may
    // pass between two looks without being seen, and the time of a wait that begins between two looks counts from its own start.
    fun testNoSecondOfTheFirstMinuteIsSkippedWhateverThePhaseOfTheJob() {
        val entry = waiting()
        val expected = (1..59).map { "${it}s" }

        for (phase in 0L until WAIT_LOOK_MILLIS step 50L) {
            val seen = LinkedHashSet<String>()
            var at = START - WAIT_LOOK_MILLIS + phase
            while (at <= START + 61_000) {
                RowPresentation.waitingTime(entry, at)?.let(seen::add)
                at += WAIT_LOOK_MILLIS
            }
            assertEquals("phase $phase", expected, seen.toList().take(59))
        }
    }

    fun testAWaitThatBeginsBetweenTwoLooksCountsFromItsOwnStart() {
        val flow = MutableStateFlow(listOf(projectOf(waiting(since = null))))
        val columns = columnsOf(flow)
        val row = rowOf(columns, 0, 1)
        now = START + 300
        row.refreshWait()

        flow.value = listOf(projectOf(waiting(since = START + 100)))
        settle()
        assertNull(row.waitText())

        now = START + 1_150
        assertEquals("1s", row.waitText())
        assertTrue(row.refreshWait())
    }

    fun testAnEntryWhoseWaitEndsRepaintsItsRow() {
        val flow = MutableStateFlow(listOf(projectOf(waiting())))
        val columns = columnsOf(flow)
        now = START + 5 * MINUTE
        val row = rowOf(columns, 0, 1)
        row.refreshWait()
        val requests = recordRepaintRequests()
        quiet(requests)

        flow.value = listOf(projectOf(waiting(state = AgentState.WORKING, since = null)))
        settle()

        assertNull(row.waitText())
        assertTrue(row in requests.dirty)
    }

    private companion object {
        const val START = 1_700_000_000_000L
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val WEEK = 7 * DAY
    }
}
