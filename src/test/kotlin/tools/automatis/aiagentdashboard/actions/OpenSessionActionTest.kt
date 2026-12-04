package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.history.AgentSession
import tools.automatis.aiagentdashboard.history.Running
import java.nio.file.Path
import java.time.Instant

/** What a session in the menu does, and how it reads. */
class OpenSessionActionTest : BasePlatformTestCase() {
    private val now = Instant.parse("2026-12-03T12:00:00Z")
    private val focused = mutableListOf<Pair<String, String>>()
    private val opened = mutableListOf<Pair<String, AgentSession>>()

    private fun session(
        running: Running,
        harness: String = "claude-code",
        title: String = "Fix focus frame",
        minutesAgo: Long = 12,
        terminalId: String? = null,
        closedAt: Long? = null,
    ) = AgentSession(
        harness,
        "11111111-1111-4111-8111-111111111111",
        title,
        Path.of("/work/alpha"),
        now.minusSeconds(minutesAgo * 60),
        running,
        terminalId,
        closedAt,
    )

    private val rechecked = mutableListOf<Pair<String, AgentSession>>()
    private val told = mutableListOf<Pair<String, String>>()

    // [atClick] is what the check at the moment of the click finds: the state of the session then, which can differ from the one in the menu.
    private fun actionOver(
        session: AgentSession,
        withAgent: Boolean = true,
        atClick: AgentSession = session,
    ) = OpenSessionAction(
        "/work/alpha",
        session,
        withAgent,
        focus = { project, terminal -> focused += project to terminal },
        recheck = { project, shown ->
            rechecked += project to shown
            atClick
        },
        tell = { project, title -> told += project to title },
        open = { project, opening ->
            opened += project to opening
            true
        },
        launch = { block -> kotlinx.coroutines.runBlocking { block() } },
        now = { now },
    )

    private fun updated(action: AnAction): Presentation {
        val event = TestActionEvent.createTestEvent(action)
        ActionUtil.updateAction(action, event)
        return event.presentation
    }

    private fun perform(action: AnAction) = ActionUtil.performAction(action, TestActionEvent.createTestEvent(action))

    fun testItemTextTitleAgentAge() {
        val presentation = updated(actionOver(session(Running.NO)))

        assertEquals("Fix focus frame · Claude · 12m", presentation.text)
        assertTrue(presentation.isEnabled)
        assertNotNull(presentation.icon)
    }

    fun testTheAgentNameIsTheFirstWordOfTheProduct() {
        assertEquals(
            listOf("Claude", "Codex", "Grok", "Kimi", "Antigravity"),
            listOf("claude-code", "codex", "grok", "kimi-code", "antigravity-cli").map {
                updated(actionOver(session(Running.NO, harness = it))).text.split(" · ")[1]
            },
        )
    }

    fun testTheSubmenuOfAnAgentDoesNotRepeatTheAgent() {
        assertEquals("Fix focus frame · 12m", updated(actionOver(session(Running.NO), withAgent = false)).text)
    }

    fun testRecentlyClosedShowsTheAgeOfTheClosingAndTheSubmenuTheLastActivity() {
        val closed = session(Running.NO, minutesAgo = 7 * 60, closedAt = now.toEpochMilli())

        assertEquals("Fix focus frame · Claude · now", updated(actionOver(closed)).text)
        assertEquals("Fix focus frame · 7h", updated(actionOver(closed, withAgent = false)).text)
    }

    fun testATitleIsNeverAMnemonic() {
        val presentation = updated(actionOver(session(Running.NO, title = "Fix _the & bug")))

        assertEquals("Fix _the & bug · Claude · 12m", presentation.text)
        assertEquals(0, presentation.mnemonic)
    }

    fun testOutsideItemDisabledWithHint() {
        val action = actionOver(session(Running.OUTSIDE))
        val presentation = updated(action)

        assertFalse(presentation.isEnabled)
        assertEquals("Running outside this IDE", presentation.description)
        perform(action)
        assertEquals(emptyList<Any>(), opened + focused)
    }

    fun testHereItemGoesToTerminal() {
        perform(actionOver(session(Running.HERE, terminalId = "t7")))

        assertEquals(listOf("/work/alpha" to "t7"), focused)
        assertEquals(emptyList<Any>(), opened)
    }

    fun testOtherItemsOpenTheSession() {
        val unknown = session(Running.UNKNOWN, harness = "codex")
        val no = session(Running.NO)

        perform(actionOver(unknown))
        perform(actionOver(no))

        assertEquals(listOf("/work/alpha" to unknown, "/work/alpha" to no), opened)
        assertEquals(emptyList<Any>(), focused)
    }

    fun testTheClickDecidesByTheStateAtTheClickAndNotByTheOneOfTheMenu() {
        val shown = session(Running.NO)

        perform(actionOver(shown))

        assertEquals(listOf("/work/alpha" to shown), rechecked)
    }

    fun testASessionThatStartedOutsideSinceTheMenuWasOpenedIsNotOpenedAndTheUserIsTold() {
        val shown = session(Running.NO, title = "Fix focus frame")

        perform(actionOver(shown, atClick = session(Running.OUTSIDE)))

        assertEquals(emptyList<Any>(), opened + focused)
        assertEquals(listOf("/work/alpha" to "Fix focus frame"), told)
    }

    fun testASessionThatAnotherTerminalOpenedSinceTheMenuWasOpenedGoesToThatTerminal() {
        perform(
            actionOver(session(Running.UNKNOWN, harness = "codex"), atClick = session(Running.HERE, harness = "codex", terminalId = "t3")),
        )

        assertEquals(listOf("/work/alpha" to "t3"), focused)
        assertEquals(emptyList<Any>(), opened)
        assertEquals(emptyList<Any>(), told)
    }

    fun testASessionThatItsTerminalNoLongerHoldsIsOpened() {
        val now = session(Running.NO)

        perform(actionOver(session(Running.HERE, terminalId = "t7"), atClick = now))

        assertEquals(listOf("/work/alpha" to now), opened)
        assertEquals(emptyList<Any>(), focused)
    }

    fun testASessionThatIsBeingOpenedAlreadyIsNeitherOpenedAgainNorFocused() {
        perform(actionOver(session(Running.NO), atClick = session(Running.HERE, terminalId = null)))

        assertEquals(emptyList<Any>(), opened + focused + told)
    }

    fun testHowLongAgo() {
        fun age(seconds: Long) = SessionAge.of(now.minusSeconds(seconds), now)

        assertEquals(
            listOf("now", "now", "1m", "59m", "1h", "23h", "1d", "6d", "1w", "3w", "104w", "now"),
            listOf(0L, 59, 60, 59 * 60 + 59, 3600, 23 * 3600 + 3599, 86400, 6 * 86400 + 86399, 7 * 86400, 21 * 86400, 728L * 86400, -30)
                .map { age(it) },
        )
    }
}
