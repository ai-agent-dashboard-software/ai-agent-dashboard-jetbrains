package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path
import java.time.Instant

/**
 * Which session an agent runs in a terminal when its agent keeps no marker that names it, from the stores alone: a session of the agent that was active
 * after the agent began is its own, and none is a sign that the agent has no session of its own yet. What cannot be told stays unknown.
 */
class OwnSessionsTest {
    private val folder = Path.of("/work/alpha")
    private val other = Path.of("/work/beta")
    private val start = Instant.parse("2026-12-05T06:00:00Z")

    private fun id(n: Int) = "%08d-0000-4000-8000-%012d".format(n, 0)

    private fun session(
        harness: String,
        n: Int,
        at: Instant,
    ) = StoredSession(harness, id(n), "title $n", folder, at, live = null, pid = null)

    private fun terminal(
        id: String,
        harness: String? = "codex",
        startedAt: Instant? = start,
        directory: Path? = folder,
        sessionId: String? = null,
        running: Boolean = true,
        exact: Boolean = false,
    ) = HistoryTerminal(id, running, 100, harness, sessionId, startedAt?.toEpochMilli(), directory, exact)

    private fun verdicts(
        terminals: List<HistoryTerminal>,
        sessions: List<StoredSession>,
        held: Set<Pair<String, String>> = emptySet(),
    ) = OwnSessions.of(terminals, sessions.groupBy { it.harnessId }, folder, held)

    @Test
    fun anAgentThatShowsItsPromptOnlyHasNoSessionOfItsOwn() {
        val result = verdicts(listOf(terminal("a")), listOf(session("codex", 1, start.minusSeconds(3600))))

        assertEquals(mapOf("a" to OwnSession.None), result)
    }

    @Test
    fun aSessionThatWasActiveAfterTheAgentBeganIsTheSessionOfTheAgent() {
        val result =
            verdicts(
                listOf(terminal("a")),
                listOf(
                    session("codex", 1, start.minusSeconds(3600)),
                    session("codex", 2, start.plusSeconds(60)),
                    session("codex", 3, start.plusSeconds(30)),
                ),
            )

        assertEquals(mapOf("a" to OwnSession.Found(id(2))), result)
    }

    @Test
    fun aSessionThatEndedJustBeforeTheAgentBeganByTheClockOfTheProcessIsNotItsOwn() {
        val result = verdicts(listOf(terminal("a")), listOf(session("codex", 1, start.minusSeconds(5))))

        assertEquals(mapOf("a" to OwnSession.None), result)
    }

    @Test
    fun aSessionThatAnotherTerminalHoldsIsNotTheSessionOfThisOne() {
        val result =
            verdicts(
                listOf(terminal("a")),
                listOf(session("codex", 1, start.plusSeconds(60))),
                held = setOf("codex" to id(1)),
            )

        assertEquals(mapOf("a" to OwnSession.None), result)
    }

    @Test
    fun twoAgentsOfOneKindInOneFolderHaveNoSessionsWhenNoSessionIsNewerThanTheirStart() {
        val result =
            verdicts(
                listOf(terminal("a"), terminal("b", startedAt = start.plusSeconds(10))),
                listOf(session("codex", 1, start.minusSeconds(3600))),
            )

        assertEquals(mapOf("a" to OwnSession.None, "b" to OwnSession.None), result)
    }

    @Test
    fun twoAgentsOfOneKindInOneFolderCannotBeToldApartWhenASessionIsNewerThanTheirStart() {
        val result =
            verdicts(
                listOf(terminal("a"), terminal("b", startedAt = start.plusSeconds(10))),
                listOf(session("codex", 1, start.plusSeconds(60))),
            )

        assertEquals(emptyMap<String, OwnSession>(), result)
    }

    @Test
    fun anAgentWhoseSessionTheLiveMarkerNamesIsLeftAlone() {
        val result =
            verdicts(
                listOf(terminal("a", harness = "kimi-code", sessionId = "session_" + id(9))),
                listOf(session("kimi-code", 1, start.plusSeconds(60))),
            )

        assertEquals(emptyMap<String, OwnSession>(), result)
    }

    @Test
    fun anAgentWithoutAMarkerThatWasResumedByAnIdHasNoAnswerWhenNoOtherSessionWasActiveSinceItBegan() {
        val result =
            verdicts(
                listOf(terminal("a", sessionId = id(9))),
                listOf(session("codex", 9, start.minusSeconds(3600))),
                held =
                    setOf("codex" to id(9)),
            )

        // Its own session is an old one that nobody touched: that is its session, and it is no reason to say that it has none.
        assertEquals(emptyMap<String, OwnSession>(), result)
    }

    @Test
    fun anAgentWithoutAMarkerThatWasResumedByAnIdGetsAnotherSessionThatBecameActiveAfterItBegan() {
        val result =
            verdicts(
                listOf(terminal("a", sessionId = id(9))),
                listOf(session("codex", 9, start.minusSeconds(3600)), session("codex", 2, start.plusSeconds(60))),
                held = setOf("codex" to id(9)),
            )

        // It started a new session with /new: the new one is the session of the agent now.
        assertEquals(mapOf("a" to OwnSession.Found(id(2))), result)
    }

    @Test
    fun aSessionThatTheFilesOfTheAgentTiedToItsProcessIsNeverReplacedByAGuessFromTheStores() {
        // Another session of the folder became active after the agent began (a Codex in a terminal outside the IDE): the agent still runs its own.
        val result =
            verdicts(
                listOf(terminal("a", sessionId = id(9), exact = true)),
                listOf(session("codex", 9, start.minusSeconds(3600)), session("codex", 2, start.plusSeconds(60))),
                held = setOf("codex" to id(9)),
            )

        assertEquals(emptyMap<String, OwnSession>(), result)
    }

    @Test
    fun severalAgentsOfOneKindWithOneThatHasAnIdAreNotToldApartByASessionThatCameLater() {
        val result =
            verdicts(
                listOf(terminal("a", sessionId = id(9)), terminal("b")),
                listOf(session("codex", 9, start.minusSeconds(3600)), session("codex", 2, start.plusSeconds(60))),
                held = setOf("codex" to id(9)),
            )

        assertEquals(emptyMap<String, OwnSession>(), result)
    }

    @Test
    fun anAgentWhoseStartOrFolderIsNotKnownIsLeftUnknown() {
        val result =
            verdicts(
                listOf(terminal("a", startedAt = null), terminal("b", directory = null), terminal("c", directory = other)),
                emptyList(),
            )

        assertEquals(emptyMap<String, OwnSession>(), result)
    }

    @Test
    fun anAgentWithoutAStoreThatTheHistoryReadsIsLeftUnknown() {
        val result = verdicts(listOf(terminal("a", harness = "gemini-cli")), emptyList())

        assertEquals(emptyMap<String, OwnSession>(), result)
    }

    @Test
    fun aTerminalThatDoesNotRunIsLeftAlone() {
        val result = verdicts(listOf(terminal("a", running = false), terminal("b", harness = null)), emptyList())

        assertEquals(emptyMap<String, OwnSession>(), result)
    }

    @Test
    fun eachHarnessIsToldApartFromTheOthers() {
        val result =
            verdicts(
                listOf(terminal("a", "codex"), terminal("b", "antigravity-cli"), terminal("c", "kimi-code")),
                listOf(session("antigravity-cli", 1, start.plusSeconds(5))),
            )

        assertEquals(
            mapOf("a" to OwnSession.None, "b" to OwnSession.Found(id(1)), "c" to OwnSession.None),
            result,
        )
        assertTrue(OwnSessions.HARNESSES.containsAll(listOf("codex", "antigravity-cli", "kimi-code", "grok")))
    }
}
