package tools.automatis.aiagentdashboard.history

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The merge of the sessions of all agents of a project: the three newest that can be opened, the twenty of each agent, the running state
 * and the cache. The readers and the terminals of the IDE are fakes; the folder is a real one.
 */
class SessionHistoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val home: Path by lazy { folder.root.toPath().toRealPath() }
    private val project: Path by lazy { Files.createDirectories(home.resolve("work").resolve("alpha")) }
    private val base = Instant.parse("2026-12-03T10:00:00Z")

    @After
    fun tearDown() = scope.cancel()

    private fun id(n: Int) = "%08d-0000-4000-8000-%012d".format(n, 0)

    private fun stored(
        harness: String,
        n: Int,
        minutesAgo: Long = n.toLong(),
        live: Boolean? = null,
        pid: Long? = null,
        title: String = "$harness $n",
    ) = StoredSession(
        harness,
        if (harness ==
            "kimi-code"
        ) {
            "session_" + id(n)
        } else {
            id(n)
        },
        title,
        project,
        base.minusSeconds(minutesAgo * 60),
        live,
        pid,
    )

    /** A reader that gives [sessions] for the folder that it was asked for and notes what it was asked. */
    private class FakeReader(
        override val harnessId: String,
        var sessions: List<StoredSession>,
    ) : SessionReader {
        val folders = mutableListOf<Path>()
        val limits = mutableListOf<Int>()
        var failure: RuntimeException? = null
        var gate: CountDownLatch? = null
        val reads = AtomicInteger()

        override fun sessions(
            folder: Path,
            limit: Int,
        ): List<StoredSession> {
            reads.incrementAndGet()
            folders.add(folder)
            limits.add(limit)
            gate?.await(10, TimeUnit.SECONDS)
            failure?.let { throw it }
            return sessions.sortedByDescending { it.lastActive }.take(limit)
        }
    }

    private class FakeEnvironment(
        var folder: Path?,
    ) : HistoryEnvironment {
        var terminals: List<HistoryTerminal> = emptyList()
        var trees: Map<Long, Set<Long>> = emptyMap()
        var claimed: Set<Pair<String, String>> = emptySet()
        var closed: List<ClosedSession> = emptyList()
        val found = mutableListOf<List<Any?>>()
        val none = mutableListOf<Pair<String, String>>()

        override fun noSessionOfItsOwn(
            terminalId: String,
            harnessId: String,
        ) {
            none += terminalId to harnessId
        }

        override fun folder() = folder

        override fun claimed() = claimed

        override fun closed() = closed

        override fun terminals() = terminals

        override fun processesUnder(shellPids: List<Long>) = trees.filterKeys { it in shellPids }

        override fun sessionFound(
            terminalId: String,
            harnessId: String,
            sessionId: String,
        ) {
            found += listOf(terminalId, harnessId, sessionId)
        }
    }

    private var stamp = 1L
    private var clock = 0L
    private var alive = mutableSetOf<Long>()
    private val environment by lazy { FakeEnvironment(project) }

    private fun historyOf(vararg readers: SessionReader) =
        SessionHistory(readers.toList(), environment, { stamp }, { pid, _ -> pid in alive }, { clock }, scope)

    @Test
    fun testAnAgentWithoutAMarkerThatHasNoSessionAfterItsStartHasNoSessionOfItsOwn() {
        val codex = FakeReader("codex", listOf(stored("codex", 1, minutesAgo = 600)))
        environment.terminals = listOf(HistoryTerminal("t1", true, 10, "codex", null, base.minusSeconds(60).toEpochMilli(), project))
        val history = historyOf(codex)

        history.refreshNow()

        assertEquals(listOf("t1" to "codex"), environment.none)
        assertEquals(emptyList<List<Any?>>(), environment.found)
    }

    @Test
    fun testAnAgentWithoutAMarkerGetsTheSessionThatWasActiveAfterItsStart() {
        val codex = FakeReader("codex", listOf(stored("codex", 1, minutesAgo = 600), stored("codex", 2, minutesAgo = 0)))
        environment.terminals = listOf(HistoryTerminal("t1", true, 10, "codex", null, base.minusSeconds(60).toEpochMilli(), project))
        val history = historyOf(codex)

        history.refreshNow()

        assertEquals(listOf(listOf("t1", "codex", id(2))), environment.found)
        assertEquals(emptyList<Pair<String, String>>(), environment.none)
    }

    @Test
    fun testAnAgentWhoseMarkerNamesItsSessionIsNotGuessedFrom() {
        val kimi = FakeReader("kimi-code", listOf(stored("kimi-code", 1, minutesAgo = 0, live = true, pid = 11)))
        alive += 11
        environment.terminals = listOf(HistoryTerminal("t1", true, 10, "kimi-code", null, base.minusSeconds(60).toEpochMilli(), project))
        environment.trees = mapOf(10L to setOf(10L, 11L))
        val history = historyOf(kimi)

        history.refreshNow()

        assertEquals(listOf(listOf("t1", "kimi-code", "session_" + id(1))), environment.found)
        assertEquals(emptyList<Pair<String, String>>(), environment.none)
    }

    @Test
    fun testNewestThreeAcrossAgentsOpenableOnly() {
        val claude =
            FakeReader("claude-code", listOf(stored("claude-code", 1, live = true, pid = 10), stored("claude-code", 4, live = false)))
        val codex = FakeReader("codex", listOf(stored("codex", 2), stored("codex", 5)))
        val kimi = FakeReader("kimi-code", listOf(stored("kimi-code", 3), stored("kimi-code", 6, live = false)))
        alive += 10
        val history = historyOf(claude, codex, kimi)

        history.refreshNow()

        // The newest session of Claude runs outside this IDE, so it is not among the sessions that can be opened.
        assertEquals(listOf("codex 2", "kimi-code 3", "claude-code 4"), history.current().newest.map { it.title })
        assertEquals(listOf(Running.UNKNOWN, Running.UNKNOWN, Running.NO), history.current().newest.map { it.running })
    }

    @Test
    fun testTwentyPerAgentNewestFirst() {
        val many = (1..30).map { stored("claude-code", it) }
        val history = historyOf(FakeReader("claude-code", many), FakeReader("codex", emptyList()))

        history.refreshNow()

        val list = history.current().byAgent.getValue("claude-code")
        assertEquals(20, list.size)
        assertEquals((1..20).map { "claude-code $it" }, list.map { it.title })
        assertEquals(
            "an agent without sessions is absent",
            listOf("claude-code"),
            history
                .current()
                .byAgent.keys
                .toList(),
        )
    }

    @Test
    fun testAgentsAreInTheOrderOfTheCatalogue() {
        val history =
            historyOf(
                FakeReader("antigravity-cli", listOf(stored("antigravity-cli", 1))),
                FakeReader("kimi-code", listOf(stored("kimi-code", 2))),
                FakeReader("claude-code", listOf(stored("claude-code", 3))),
                FakeReader("grok", listOf(stored("grok", 4))),
                FakeReader("codex", listOf(stored("codex", 5))),
            )

        history.refreshNow()

        assertEquals(
            listOf("claude-code", "codex", "grok", "kimi-code", "antigravity-cli"),
            history
                .current()
                .byAgent.keys
                .toList(),
        )
    }

    // ---- the state of one session, made again at the click

    private fun viewed(
        history: SessionHistory,
        harness: String,
        n: Int,
    ) = history
        .current()
        .byAgent
        .getValue(harness)
        .first { it.sessionId == stored(harness, n).sessionId }

    @Test
    fun testARunningSessionThatTheViewShowedAsFreeIsOutsideAtTheClick() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1, live = false)))
        val history = historyOf(reader)
        history.refreshNow()
        val shown = viewed(history, "claude-code", 1)
        assertEquals(Running.NO, shown.running)

        // The session starts in another application; nothing in the stores that the stamps watch has changed since the view.
        reader.sessions = listOf(stored("claude-code", 1, live = true, pid = 10))
        alive += 10
        val now = history.runningNow(shown)

        assertEquals(Running.OUTSIDE, now.running)
        assertEquals("the view is not changed by a click", Running.NO, viewed(history, "claude-code", 1).running)
    }

    @Test
    fun testAFreeSessionThatAProcessOfTheStoreHasLeftIsFreeAtTheClick() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1, live = true, pid = 10)))
        alive += 10
        val history = historyOf(reader)
        history.refreshNow()
        val shown = viewed(history, "claude-code", 1)
        assertEquals(Running.OUTSIDE, shown.running)

        alive -= 10

        assertEquals(Running.NO, history.runningNow(shown).running)
    }

    @Test
    fun testASessionThatATerminalHoldsNowIsHereAtTheClickWithItsTerminal() {
        val reader = FakeReader("codex", listOf(stored("codex", 1)))
        val history = historyOf(reader)
        history.refreshNow()
        val shown = viewed(history, "codex", 1)
        assertEquals(Running.UNKNOWN, shown.running)

        environment.terminals =
            listOf(HistoryTerminal("t9", running = true, shellPid = 100, harnessId = "codex", sessionId = shown.sessionId))
        val now = history.runningNow(shown)

        assertEquals(Running.HERE, now.running)
        assertEquals("t9", now.terminalId)
    }

    @Test
    fun testASessionThatIsBeingOpenedIsHereWithoutATerminalYet() {
        val history = historyOf(FakeReader("codex", listOf(stored("codex", 1))))
        history.refreshNow()
        val shown = viewed(history, "codex", 1)

        environment.claimed = setOf("codex" to shown.sessionId)

        val now = history.runningNow(shown)
        assertEquals(Running.HERE, now.running)
        assertEquals(null, now.terminalId)
        history.refreshNow()
        assertEquals("the menu shows it too", Running.HERE, viewed(history, "codex", 1).running)
        assertEquals(
            "a session that is being opened is not one of the newest that can be opened",
            emptyList<String>(),
            history.current().newest.map { it.title },
        )
    }

    @Test
    fun testASessionThatLeftTheNewestOfItsAgentKeepsWhatTheTerminalsSay() {
        val reader = FakeReader("codex", (1..25).map { stored("codex", it) })
        val history = historyOf(reader)
        history.refreshNow()
        val shown = viewed(history, "codex", 1)
        // The session is not in the list that the reader gives now (twenty newer ones came, or the store lost it).
        reader.sessions = (2..25).map { stored("codex", it) }

        assertEquals(Running.UNKNOWN, history.runningNow(shown).running)
        environment.terminals =
            listOf(HistoryTerminal("t1", running = true, shellPid = 100, harnessId = "codex", sessionId = shown.sessionId))
        assertEquals(Running.HERE, history.runningNow(shown).running)
    }

    @Test
    fun testRunningHereByPidInTerminalTree() {
        val running = stored("kimi-code", 1, live = true, pid = 150)
        val history = historyOf(FakeReader("kimi-code", listOf(running, stored("kimi-code", 2))))
        alive += 150
        environment.terminals = listOf(HistoryTerminal("t1", running = true, shellPid = 100, harnessId = null, sessionId = null))
        environment.trees = mapOf(100L to setOf(100L, 101L, 150L))

        history.refreshNow()

        val session =
            history
                .current()
                .byAgent
                .getValue("kimi-code")
                .first()
        assertEquals(Running.HERE, session.running)
        assertEquals("t1", session.terminalId)
        assertEquals(listOf("kimi-code 2"), history.current().newest.map { it.title })
        // The id found by the pid goes to the record of the terminal, so that a restore resumes this session.
        assertEquals(listOf(listOf("t1", "kimi-code", running.sessionId)), environment.found)
    }

    // /new in Kimi Code or Grok: the process stays, the session changes, and the marker names the new one.
    @Test
    fun testTheNewSessionOfTheProcessOfATerminalIsFoundAndTheOldOneIsNoLongerHere() {
        val old = stored("kimi-code", 2, live = false)
        val new = stored("kimi-code", 1, live = true, pid = 150)
        val history = historyOf(FakeReader("kimi-code", listOf(old, new)))
        alive += 150
        environment.terminals =
            listOf(HistoryTerminal("t1", running = true, shellPid = 100, harnessId = "kimi-code", sessionId = old.sessionId))
        environment.trees = mapOf(100L to setOf(100L, 150L))

        history.refreshNow()

        assertEquals(listOf(listOf("t1", "kimi-code", new.sessionId)), environment.found)
        environment.terminals =
            listOf(HistoryTerminal("t1", running = true, shellPid = 100, harnessId = "kimi-code", sessionId = new.sessionId))
        history.refreshNow()
        assertEquals(
            listOf(Running.HERE, Running.NO),
            history
                .current()
                .byAgent
                .getValue("kimi-code")
                .map { it.running },
        )
    }

    @Test
    fun testRunningHereBySessionIdOfTheTerminal() {
        val claude = stored("claude-code", 1, live = true, pid = 10)
        val codex = stored("codex", 2)
        val history = historyOf(FakeReader("claude-code", listOf(claude)), FakeReader("codex", listOf(codex)))
        alive += 10
        environment.terminals =
            listOf(
                HistoryTerminal("t1", true, 100, "claude-code", claude.sessionId.uppercase()),
                HistoryTerminal("t2", true, 200, "codex", codex.sessionId),
            )

        history.refreshNow()

        assertEquals(
            Running.HERE to "t1",
            history
                .current()
                .byAgent
                .getValue("claude-code")
                .first()
                .let { it.running to it.terminalId },
        )
        assertEquals(
            Running.HERE to "t2",
            history
                .current()
                .byAgent
                .getValue("codex")
                .first()
                .let { it.running to it.terminalId },
        )
        assertTrue(history.current().newest.isEmpty())
        assertEquals("an id that the plugin knows already is not reported", emptyList<List<Any?>>(), environment.found)
    }

    @Test
    fun testATerminalThatDoesNotRunHoldsNothing() {
        val codex = stored("codex", 2)
        val history = historyOf(FakeReader("codex", listOf(codex)))
        environment.terminals =
            listOf(HistoryTerminal("t2", running = false, shellPid = null, harnessId = "codex", sessionId = codex.sessionId))

        history.refreshNow()

        assertEquals(
            Running.UNKNOWN,
            history
                .current()
                .byAgent
                .getValue("codex")
                .first()
                .running,
        )
    }

    @Test
    fun testRunningOutside() {
        val outside = stored("grok", 1, live = true, pid = 77)
        val history = historyOf(FakeReader("grok", listOf(outside)))
        alive += 77
        environment.terminals = listOf(HistoryTerminal("t1", true, 100, null, null))
        environment.trees = mapOf(100L to setOf(100L))

        history.refreshNow()

        assertEquals(
            Running.OUTSIDE,
            history
                .current()
                .byAgent
                .getValue("grok")
                .single()
                .running,
        )
        assertTrue(history.current().newest.isEmpty())
    }

    @Test
    fun testALiveMarkerOfAProcessThatEndedMeansNotRunning() {
        val history = historyOf(FakeReader("grok", listOf(stored("grok", 1, live = true, pid = 77))))

        history.refreshNow()
        assertEquals(
            Running.NO,
            history
                .current()
                .byAgent
                .getValue("grok")
                .single()
                .running,
        )

        alive += 77
        history.refreshNow()
        assertEquals(
            Running.OUTSIDE,
            history
                .current()
                .byAgent
                .getValue("grok")
                .single()
                .running,
        )

        // The process ends while the stores stay as they are: the next look at the same stores sees it.
        alive -= 77
        history.refreshNow()
        assertEquals(
            Running.NO,
            history
                .current()
                .byAgent
                .getValue("grok")
                .single()
                .running,
        )
    }

    @Test
    fun testUnknownIsOpenable() {
        val history = historyOf(FakeReader("codex", listOf(stored("codex", 1, live = null))))

        history.refreshNow()

        assertEquals(
            Running.UNKNOWN,
            history
                .current()
                .newest
                .single()
                .running,
        )
    }

    @Test
    fun testSymlinkedProjectFolderMatches() {
        val link = home.resolve("link")
        Files.createSymbolicLink(link, project)
        environment.folder = link
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1)))
        val history = historyOf(reader)

        history.refreshNow()

        assertEquals("the readers get the real path", listOf(project), reader.folders)
        assertEquals(1, history.current().newest.size)
    }

    @Test
    fun testAFolderThatDoesNotExistGivesNoHistory() {
        environment.folder = home.resolve("gone")
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1)))
        val history = historyOf(reader)

        history.refreshNow()

        assertEquals(HistoryView.ELSEWHERE, history.current())
        assertEquals(0, reader.reads.get())
    }

    @Test
    fun testTerminalsThatAreNotLocalGiveNoHistory() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1)))
        val history = historyOf(reader)
        environment.terminals = listOf(HistoryTerminal("t1", running = true, shellPid = null, harnessId = null, sessionId = null))

        history.refreshNow()

        assertEquals(HistoryView.ELSEWHERE, history.current())
        assertTrue(history.current().elsewhere)
        assertEquals(0, reader.reads.get())
    }

    @Test
    fun testBeforeTheFirstLookTheSessionsAreLoadingWhichIsNotAnEmptyHistory() {
        val history = historyOf(FakeReader("claude-code", emptyList()))

        assertTrue(history.current().loading)
        assertTrue(history.current().isEmpty)
        assertEquals(HistoryView.LOADING, history.current())

        history.refreshNow()

        assertFalse("a look that found nothing is done", history.current().loading)
        assertEquals(HistoryView.EMPTY, history.current())
    }

    @Test
    fun testAFirstLookThatFailsEndsTheLoading() {
        val environmentThatFails =
            object : HistoryEnvironment by environment {
                override fun terminals(): List<HistoryTerminal> = throw IllegalStateException("no terminals")
            }
        val history =
            SessionHistory(
                listOf(FakeReader("claude-code", emptyList())),
                environmentThatFails,
                { stamp },
                { _, _ -> false },
                { clock },
                scope,
            )

        try {
            history.refreshNow()
            fail("the look should have thrown")
        } catch (_: IllegalStateException) {
        }

        assertEquals(HistoryView.EMPTY, history.current())
    }

    @Test
    fun testAfterFirstLookCallsTheListenerOnceWhenTheFirstLookEnds() {
        val history = historyOf(FakeReader("claude-code", emptyList()))
        val calls = AtomicInteger()
        history.afterFirstLook { calls.incrementAndGet() }

        assertEquals("not before the look", 0, calls.get())

        history.refreshNow()
        history.refreshNow()

        assertEquals(1, calls.get())
    }

    @Test
    fun testAfterFirstLookCallsAtOnceWhenTheFirstLookHasEnded() {
        val history = historyOf(FakeReader("claude-code", emptyList()))
        history.refreshNow()
        val calls = AtomicInteger()

        history.afterFirstLook { calls.incrementAndGet() }

        assertEquals(1, calls.get())
    }

    @Test
    fun testAfterFirstLookAlsoWhenTheFirstLookFails() {
        val environmentThatFails =
            object : HistoryEnvironment by environment {
                override fun terminals(): List<HistoryTerminal> = throw IllegalStateException("no terminals")
            }
        val history =
            SessionHistory(
                listOf(FakeReader("claude-code", emptyList())),
                environmentThatFails,
                { stamp },
                { _, _ -> false },
                { clock },
                scope,
            )
        val calls = AtomicInteger()
        history.afterFirstLook { calls.incrementAndGet() }

        try {
            history.refreshNow()
        } catch (_: IllegalStateException) {
        }

        assertEquals(1, calls.get())
    }

    @Test
    fun testAListenerThatFailsDoesNotStopTheOthers() {
        val history = historyOf(FakeReader("claude-code", emptyList()))
        val calls = AtomicInteger()
        history.afterFirstLook { throw IllegalStateException("broken") }
        history.afterFirstLook { calls.incrementAndGet() }

        history.refreshNow()

        assertEquals(1, calls.get())
    }

    @Test
    fun testHasStoresAsksTheMachine() {
        var exist = false
        val history =
            SessionHistory(emptyList(), environment, { stamp }, { _, _ -> false }, { clock }, scope, storesExist = { exist })

        assertFalse(history.hasStores())
        exist = true
        assertTrue(history.hasStores())
    }

    @Test
    fun testFailingReaderLeavesOthers() {
        val failing = FakeReader("claude-code", listOf(stored("claude-code", 1)))
        failing.failure = IllegalStateException("format changed")
        val history = historyOf(failing, FakeReader("codex", listOf(stored("codex", 2))))

        history.refreshNow()
        history.refreshNow()

        assertEquals(
            listOf("codex"),
            history
                .current()
                .byAgent.keys
                .toList(),
        )
        assertEquals(listOf("codex 2"), history.current().newest.map { it.title })
    }

    @Test
    fun testEqualTimesStableOrder() {
        val time = base.minusSeconds(60)
        val sameTime = { harness: String, n: Int -> stored(harness, n).copy(lastActive = time) }
        val history =
            historyOf(
                FakeReader("grok", listOf(sameTime("grok", 5), sameTime("grok", 3))),
                FakeReader("codex", listOf(sameTime("codex", 9))),
                FakeReader("claude-code", listOf(sameTime("claude-code", 8))),
            )

        history.refreshNow()

        assertEquals(
            listOf("claude-code" to id(8), "codex" to id(9), "grok" to id(3)),
            history.current().newest.map { it.harnessId to it.sessionId },
        )
        assertEquals(
            listOf(id(3), id(5)),
            history
                .current()
                .byAgent
                .getValue("grok")
                .map { it.sessionId },
        )
    }

    @Test
    fun testReadersAreAskedOncePerStateOfTheirStores() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1)))
        val history = historyOf(reader)

        history.refreshNow()
        history.refreshNow()
        assertEquals(1, reader.reads.get())
        assertEquals(listOf(20), reader.limits)

        stamp++
        history.refreshNow()
        assertEquals("the stores changed", 2, reader.reads.get())

        clock += SessionHistory.MAX_AGE_MILLIS + 1
        history.refreshNow()
        assertEquals("the stores may change in a way that their files do not show", 3, reader.reads.get())
    }

    @Test
    fun testCurrentReturnsLastResultWhileRefreshing() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1)))
        val history = historyOf(reader)
        history.refreshNow()
        assertEquals(listOf("claude-code 1"), history.current().newest.map { it.title })

        reader.sessions = listOf(stored("claude-code", 2))
        reader.gate = CountDownLatch(1)
        stamp++
        history.refresh()
        Thread.sleep(100)

        // The read waits for its gate: the call does not wait for it and gives what the last read found.
        assertEquals(listOf("claude-code 1"), history.current().newest.map { it.title })

        reader.gate!!.countDown()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (history.current().newest.map { it.title } != listOf("claude-code 2") && System.nanoTime() < deadline) Thread.sleep(10)
        assertEquals(listOf("claude-code 2"), history.current().newest.map { it.title })
    }

    // Codex and Antigravity keep no live marker: a session that the user started by hand in a terminal has the state UNKNOWN while it runs.

    @Test
    fun testTheSessionThatATerminalOfAnAgentWithoutAMarkerMostLikelyRunsIsNotListedAsClosed() {
        val codex = FakeReader("codex", listOf(stored("codex", 1), stored("codex", 2), stored("codex", 3)))
        val claude = FakeReader("claude-code", listOf(stored("claude-code", 4, live = false)))
        environment.terminals = listOf(HistoryTerminal("t1", running = true, shellPid = 100, harnessId = "codex", sessionId = null))
        val history = historyOf(codex, claude)

        history.refreshNow()

        assertEquals(listOf("codex 2", "codex 3", "claude-code 4"), history.current().newest.map { it.title })
        assertEquals(
            "the submenu of the agent keeps every session",
            listOf("codex 1", "codex 2", "codex 3"),
            history
                .current()
                .byAgent
                .getValue("codex")
                .map { it.title },
        )
    }

    @Test
    fun testOneNewestUnknownSessionIsLeftOutForEachTerminalThatRunsTheAgentAndNotForOtherAgents() {
        val codex = FakeReader("codex", listOf(stored("codex", 1), stored("codex", 2), stored("codex", 3), stored("codex", 4)))
        val agy = FakeReader("antigravity-cli", listOf(stored("antigravity-cli", 5), stored("antigravity-cli", 6)))
        environment.terminals =
            listOf(
                HistoryTerminal("t1", running = true, shellPid = 100, harnessId = "codex", sessionId = null),
                HistoryTerminal("t2", running = true, shellPid = 101, harnessId = "codex", sessionId = null),
                HistoryTerminal("t3", running = false, shellPid = null, harnessId = "antigravity-cli", sessionId = null),
                HistoryTerminal("t4", running = true, shellPid = 102, harnessId = null, sessionId = null),
            )
        val history = historyOf(codex, agy)

        history.refreshNow()

        assertEquals(
            "two terminals of Codex hide two sessions; a closed terminal and one without an agent hide none",
            listOf("codex 3", "antigravity-cli 5", "codex 4").sortedBy { it },
            history
                .current()
                .newest
                .map { it.title }
                .sortedBy { it },
        )
    }

    @Test
    fun testASessionThatThePluginResumedInATerminalIsHeldByItAndNothingElseIsLeftOut() {
        val codex = FakeReader("codex", listOf(stored("codex", 1), stored("codex", 2)))
        environment.terminals = listOf(HistoryTerminal("t1", running = true, shellPid = 100, harnessId = "codex", sessionId = id(2)))
        val history = historyOf(codex)

        history.refreshNow()

        assertEquals(listOf("codex 1"), history.current().newest.map { it.title })
        assertEquals(
            Running.HERE,
            history
                .current()
                .byAgent
                .getValue("codex")
                .single { it.title == "codex 2" }
                .running,
        )
    }

    // The sessions whose tab was closed in this IDE while the agent lingers, see ClosedSession.

    private fun closedRecord(
        harness: String,
        n: Int,
        agentPid: Long?,
        at: Long,
        shellPid: Long? = null,
    ) = ClosedSession(harness, stored(harness, n).sessionId, agentPid, shellPid, at)

    @Test
    fun testALingeringAgentOfAClosedTabIsClosedAtOnce() {
        val reader =
            FakeReader("claude-code", listOf(stored("claude-code", 1, live = true, pid = 10), stored("claude-code", 2, live = false)))
        alive += 10
        environment.closed = listOf(closedRecord("claude-code", 1, agentPid = 10, at = 500))
        val history = historyOf(reader)

        history.refreshNow()

        val session = viewed(history, "claude-code", 1)
        assertEquals(Running.NO, session.running)
        assertEquals(500L, session.closedAt)
        assertEquals("it is listed as closed, first", listOf("claude-code 1", "claude-code 2"), history.current().newest.map { it.title })
        assertEquals("a click resumes it", Running.NO, history.runningNow(session).running)
    }

    @Test
    fun testTheSameSessionStartedLaterByAnotherProcessIsOutsideAgain() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1, live = true, pid = 11)))
        alive += 11
        environment.closed = listOf(closedRecord("claude-code", 1, agentPid = 10, at = 500))
        val history = historyOf(reader)

        history.refreshNow()

        val session = viewed(history, "claude-code", 1)
        assertEquals(Running.OUTSIDE, session.running)
        assertEquals(emptyList<String>(), history.current().newest.map { it.title })
        assertEquals(Running.OUTSIDE, history.runningNow(session).running)
    }

    @Test
    fun testALingeringAgentStaysClosedWhenItsShellIsGoneAndAnotherProcessIsItsParent() {
        // The record names the agent, so nothing of the tree of the shell is needed: the shell 5 is gone, the agent has another parent.
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1, live = true, pid = 10)))
        alive += 10
        environment.closed = listOf(closedRecord("claude-code", 1, agentPid = 10, at = 500, shellPid = 5))
        val history = historyOf(reader)

        history.refreshNow()

        assertEquals(Running.NO, viewed(history, "claude-code", 1).running)
    }

    @Test
    fun testAMarkerThatNamesAProcessUnderTheShellOfTheClosedTabIsTheLingeringAgentToo() {
        // The agent that was seen is a wrapper, and its marker names the process under it.
        val reader = FakeReader("kimi-code", listOf(stored("kimi-code", 1, live = true, pid = 12)))
        alive += 12
        environment.trees = mapOf(5L to setOf(5L, 11L, 12L))
        environment.closed = listOf(closedRecord("kimi-code", 1, agentPid = 11, at = 500, shellPid = 5))
        val history = historyOf(reader)

        history.refreshNow()

        assertEquals(Running.NO, viewed(history, "kimi-code", 1).running)
    }

    @Test
    fun testAClosedSessionThatRunsInAnotherTerminalOfThisIdeStaysHere() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1, live = true, pid = 10)))
        alive += 10
        environment.closed = listOf(closedRecord("claude-code", 1, agentPid = 10, at = 500))
        environment.terminals =
            listOf(
                HistoryTerminal(
                    "t2",
                    running = true,
                    shellPid = 100,
                    harnessId = "claude-code",
                    sessionId = stored("claude-code", 1).sessionId,
                ),
            )
        val history = historyOf(reader)

        history.refreshNow()

        val session = viewed(history, "claude-code", 1)
        assertEquals(Running.HERE, session.running)
        assertEquals("t2", session.terminalId)
        assertEquals(emptyList<String>(), history.current().newest.map { it.title })
    }

    @Test
    fun testTheSessionThatWasClosedLastIsFirstWhateverItsLastActivity() {
        val claude = FakeReader("claude-code", listOf(stored("claude-code", 1, minutesAgo = 1), stored("claude-code", 2, minutesAgo = 600)))
        val codex = FakeReader("codex", listOf(stored("codex", 3, minutesAgo = 300), stored("codex", 4, minutesAgo = 2)))
        environment.closed =
            listOf(
                closedRecord("codex", 3, agentPid = null, at = 100),
                closedRecord("claude-code", 2, agentPid = null, at = 200),
            )
        val history = historyOf(claude, codex)

        history.refreshNow()

        // The two that were closed in this run, the last one first, and then the rest by their last activity.
        assertEquals(listOf("claude-code 2", "codex 3", "claude-code 1"), history.current().newest.map { it.title })
    }

    @Test
    fun testASessionThatWasClosedTwiceHasTheLaterTime() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1, live = true, pid = 10)))
        alive += 10
        environment.closed =
            listOf(closedRecord("claude-code", 1, agentPid = 9, at = 100), closedRecord("claude-code", 1, agentPid = 10, at = 300))
        val history = historyOf(reader)

        history.refreshNow()

        assertEquals(300L, viewed(history, "claude-code", 1).closedAt)
        assertEquals(Running.NO, viewed(history, "claude-code", 1).running)
    }

    @Test
    fun testASessionThatWasClosedHereIsNotTakenForTheOneThatATerminalOfAnAgentWithoutAMarkerRuns() {
        val codex = FakeReader("codex", listOf(stored("codex", 1), stored("codex", 2)))
        environment.terminals = listOf(HistoryTerminal("t1", running = true, shellPid = 100, harnessId = "codex", sessionId = null))
        environment.closed = listOf(closedRecord("codex", 1, agentPid = null, at = 100))
        val history = historyOf(codex)

        history.refreshNow()

        // The terminal that runs Codex by hand most likely runs the newest session that is not known to be closed.
        assertEquals(listOf("codex 1"), history.current().newest.map { it.title })
    }

    @Test
    fun testALookThatRunsWhenATabClosesIsFollowedByOneThatSeesTheClose() {
        val reader = FakeReader("claude-code", listOf(stored("claude-code", 1, live = true, pid = 10)))
        alive += 10
        val history = historyOf(reader)
        history.refreshNow()
        assertEquals(Running.OUTSIDE, viewed(history, "claude-code", 1).running)

        reader.gate = CountDownLatch(1)
        stamp++
        history.refresh()
        waitFor { reader.reads.get() >= 2 }
        // The tab closes while the look waits for the store, and the closing asks for a look.
        environment.closed = listOf(closedRecord("claude-code", 1, agentPid = 10, at = 500))
        history.refresh()
        reader.gate!!.countDown()

        waitFor { history.current().newest.map { it.title } == listOf("claude-code 1") }
        assertEquals(Running.NO, viewed(history, "claude-code", 1).running)
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("the condition did not come true", condition())
    }
}
