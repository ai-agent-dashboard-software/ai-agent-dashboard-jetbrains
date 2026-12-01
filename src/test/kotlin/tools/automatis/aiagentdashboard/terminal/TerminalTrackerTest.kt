package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessDetector
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.harness.ProcessSnapshot
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import tools.automatis.aiagentdashboard.noOutcomes
import java.time.Instant
import javax.swing.JPanel

class TerminalTrackerTest {
    private val source = FakeTerminalSource()
    private val published = mutableListOf<List<TerminalEntry>>()
    private val scheduled = mutableListOf<ScheduledTask>()
    private val detectionJobs = mutableListOf<ScheduledTask>()
    private val claude = Harness("claude-code", "Claude Code")
    private val codex = Harness("codex", "Codex")

    // What the detection finds for a shell process id, and the ids that it was asked about.
    private val harnessOfPid = mutableMapOf<Long, Harness?>()
    private val reads = mutableListOf<Long>()

    // The ids whose processes cannot be read, and a read of the whole process list that fails: the JDK throws a
    // RuntimeException when the process list changes while it reads.
    private val unreadablePids = mutableSetOf<Long>()
    private var failWholeRead = false

    // The processes of a shell that run and cannot be read, as the reader lists them. The harness of a shell is the process shell + 1.
    private val runningUnreadable = mutableMapOf<Long, Set<Long>>()

    // Every process has the start time that its id says, unless a test changes it: a reused id, or an unknown time.
    private val startOf = mutableMapOf<Long, Instant?>()

    private fun startOfProcess(pid: Long): Instant? = if (pid in startOf) startOf[pid] else Instant.ofEpochSecond(pid)

    // What happens while the detection reads the processes, which takes time in the real job.
    private var whileReading = {}
    private val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> ScheduledTask(task).also { scheduled += it } },
            poll = { task -> ScheduledTask(task).also { detectionJobs += it } },
            harnessesOf = { pids ->
                reads += pids
                whileReading()
                if (failWholeRead) throw RuntimeException("sysctl failed")
                pids.filter { it !in unreadablePids }.associateWith { shell ->
                    HarnessReading(
                        harnessOfPid[shell]?.let { HarnessMatch(it, ProcessId(shell + 1, startOfProcess(shell + 1))) },
                        runningUnreadable[shell].orEmpty().mapNotNull { pid -> startOfProcess(pid)?.let { ProcessId(pid, it) } }.toSet(),
                    )
                }
            },
            sessionStatus = noOutcomes,
        )

    private val latest: List<TerminalEntry> get() = published.last()

    /** Runs the scheduled flushes that were not cancelled, the way the delay of the real scheduler would. */
    private fun runScheduled() {
        val due = scheduled.filterNot { it.cancelled }
        scheduled.clear()
        due.forEach { it.task() }
    }

    private val openDetectionJobs get() = detectionJobs.filterNot { it.cancelled }

    /** One detection pass of the job that runs, as the real job runs it once each period. */
    private fun runDetection() = openDetectionJobs.single().task()

    @Test
    fun startPublishesAnEmptyListWhenThereAreNoTerminals() {
        tracker.start()

        assertEquals(listOf(emptyList<TerminalEntry>()), published)
    }

    @Test
    fun startPublishesTheExistingTerminalsInOrder() {
        source.existing(FakeTerminal("one"), FakeTerminal("two"), FakeTerminal("three"))

        tracker.start()

        assertEquals(1, published.size)
        assertEquals(listOf("one", "two", "three"), latest.map { it.title })
        assertTrue(latest.all { it.state == TerminalState.RUNNING })
    }

    @Test
    fun aCreatedTerminalIsAppended() {
        source.existing(FakeTerminal("one"))
        tracker.start()

        source.appear(FakeTerminal("two"))

        assertEquals(listOf("one", "two"), latest.map { it.title })
    }

    @Test
    fun aCommandThatRanInATerminalIsPublishedWithItAndTheChangeIsPublished() {
        val one = FakeTerminal("one")
        source.existing(one)
        tracker.start()
        assertEquals(listOf(false), latest.map { it.commandRan })

        one.commandRan = true
        runScheduled()

        assertEquals(listOf(true), latest.map { it.commandRan })
    }

    @Test
    fun aClosedTerminalIsRemoved() {
        val one = FakeTerminal("one")
        val two = FakeTerminal("two")
        source.existing(one, two)
        tracker.start()

        one.close()

        assertEquals(listOf("two"), latest.map { it.title })
    }

    @Test
    fun idsAreUniqueAndStable() {
        val one = FakeTerminal("one")
        source.existing(one, FakeTerminal("two"))
        tracker.start()
        source.appear(FakeTerminal("three"))
        val ids = latest.map { it.id }
        assertEquals(3, ids.toSet().size)

        one.title = "renamed"
        runScheduled()

        assertEquals(ids, latest.map { it.id })
    }

    @Test
    fun aTitleChangeRepublishesWithTheNewTitleAndTheSameId() {
        val terminal = FakeTerminal("old")
        source.existing(terminal)
        tracker.start()
        val id = latest.single().id

        terminal.title = "new"
        runScheduled()

        assertEquals(2, published.size)
        assertEquals(TerminalEntry(id, "new", TerminalState.RUNNING), latest.single())
    }

    @Test
    fun anUnchangedTitlePublishesNothing() {
        val terminal = FakeTerminal("same")
        source.existing(terminal)
        tracker.start()

        terminal.title = "same"
        runScheduled()

        assertEquals(1, published.size)
    }

    @Test
    fun aBurstOfTitleChangesPublishesOnceWithTheLastTitle() {
        val terminal = FakeTerminal("start")
        source.existing(terminal)
        tracker.start()

        terminal.title = "one"
        terminal.title = "two"
        terminal.title = "three"
        assertEquals("nothing is published before the scheduled flush runs", 1, published.size)
        assertEquals("one flush is scheduled for the whole burst", 1, scheduled.size)
        runScheduled()

        assertEquals(2, published.size)
        assertEquals("three", latest.single().title)
    }

    @Test
    fun aTitleThatReturnsToTheOldTextWithinABurstPublishesNothing() {
        val terminal = FakeTerminal("start")
        source.existing(terminal)
        tracker.start()

        terminal.title = "other"
        terminal.title = "start"
        runScheduled()

        assertEquals(1, published.size)
    }

    @Test
    fun anExitMarksTheTerminalExitedAndKeepsTheEntry() {
        val terminal = FakeTerminal("shell")
        source.existing(terminal)
        tracker.start()
        val id = latest.single().id

        terminal.exit()
        runScheduled()

        assertEquals(TerminalEntry(id, "shell", TerminalState.EXITED), latest.single())
    }

    @Test
    fun aCloseAfterTheExitRemovesTheEntry() {
        val terminal = FakeTerminal("shell")
        source.existing(terminal)
        tracker.start()
        terminal.exit()
        runScheduled()

        terminal.close()

        assertTrue(latest.isEmpty())
    }

    @Test
    fun aPendingTabBecomesRunningWithTheSameId() {
        val pending = FakeTerminal("Restored", TerminalState.NOT_STARTED)
        source.existing(pending)
        tracker.start()
        val id = latest.single().id
        assertEquals(TerminalState.NOT_STARTED, latest.single().state)

        pending.start("Local")
        runScheduled()

        assertEquals(TerminalEntry(id, "Local", TerminalState.RUNNING), latest.single())
    }

    @Test
    fun aPendingTabThatIsClosedIsRemoved() {
        val pending = FakeTerminal("Restored", TerminalState.NOT_STARTED)
        source.existing(pending)
        tracker.start()

        pending.close()

        assertTrue(latest.isEmpty())
    }

    @Test
    fun theSameHandleFromTheInitialScanAndTheListenerIsListedOnce() {
        val terminal = FakeTerminal("one")
        source.existing(terminal)
        tracker.start()

        source.appear(terminal)

        assertEquals(1, latest.size)
    }

    @Test
    fun aTerminalThatReturnsFromTheEditorKeepsItsEntryAndItsId() {
        val terminal = FakeTerminal("one")
        source.existing(terminal, FakeTerminal("two"))
        tracker.start()
        val ids = latest.map { it.id }

        source.appear(terminal)

        assertEquals(ids, latest.map { it.id })
        assertEquals(2, latest.size)
    }

    @Test
    fun aTerminalThatWasClosedBeforeItWasReportedIsNotListed() {
        val terminal = FakeTerminal("gone")
        terminal.close()
        source.existing(terminal)

        tracker.start()

        assertTrue(latest.isEmpty())
    }

    @Test
    fun closingATerminalReleasesItsRegistrationsOnly() {
        val one = FakeTerminal("one")
        source.existing(one, FakeTerminal("two"))
        tracker.start()
        val before = source.openRegistrations

        one.close()

        assertEquals(before - 3, source.openRegistrations)
    }

    @Test
    fun noEventPublishesAnythingAfterDispose() {
        val terminal = FakeTerminal("one")
        source.existing(terminal)
        tracker.start()
        terminal.title = "pending"
        val count = published.size

        tracker.dispose()
        runScheduled()
        terminal.title = "later"
        terminal.exit()
        source.appear(FakeTerminal("new"))
        terminal.close()
        runScheduled()

        assertEquals(count, published.size)
    }

    @Test
    fun disposeReleasesEveryRegistrationAndCancelsThePendingFlush() {
        val terminal = FakeTerminal("one")
        source.existing(terminal, FakeTerminal("two"))
        tracker.start()
        source.appear(FakeTerminal("three"))
        terminal.title = "changed"
        assertNotEquals(0, source.openRegistrations)

        tracker.dispose()

        assertEquals(0, source.openRegistrations)
        assertEquals("one flush was scheduled", 1, scheduled.size)
        assertTrue(scheduled.single().cancelled)
    }

    @Test
    fun aSecondStartAttachesOnceAndPublishesNothing() {
        source.existing(FakeTerminal("one"))
        tracker.start()
        val registrations = source.openRegistrations

        tracker.start()

        assertEquals(registrations, source.openRegistrations)
        assertEquals(1, published.size)
        source.appear(FakeTerminal("two"))
        assertEquals(listOf("one", "two"), latest.map { it.title })
    }

    @Test
    fun focusFocusesTheTerminalWithThatIdAndNoOther() {
        val one = FakeTerminal("one")
        val two = FakeTerminal("two")
        source.existing(one, two)
        tracker.start()

        tracker.terminal(latest.single { it.title == "two" }.id)?.focus()

        assertEquals(0, one.focusCount)
        assertEquals(1, two.focusCount)
    }

    @Test
    fun focusFocusesATerminalThatAppearedAfterTheStart() {
        tracker.start()
        val late = FakeTerminal("late")
        source.appear(late)

        tracker.terminal(latest.single().id)?.focus()

        assertEquals(1, late.focusCount)
    }

    @Test
    fun focusWithAnUnknownIdFocusesNothing() {
        val one = FakeTerminal("one")
        source.existing(one)
        tracker.start()

        tracker.terminal("unknown")?.focus()

        assertNull(tracker.terminal("unknown"))
        assertEquals(0, one.focusCount)
    }

    @Test
    fun focusWithTheIdOfAClosedTerminalFocusesNothing() {
        val one = FakeTerminal("one")
        val two = FakeTerminal("two")
        source.existing(one, two)
        tracker.start()
        val closedId = latest.single { it.title == "one" }.id

        one.close()
        tracker.terminal(closedId)?.focus()

        assertNull(tracker.terminal(closedId))
        assertEquals(0, one.focusCount)
        assertEquals(0, two.focusCount)
    }

    @Test
    fun aStartAfterDisposeDoesNothing() {
        source.existing(FakeTerminal("one"))
        tracker.dispose()

        tracker.start()

        assertEquals(0, source.openRegistrations)
        assertTrue(published.isEmpty())
    }

    @Test
    fun aTerminalWithAShellGetsItsHarnessAfterADetectionPass() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()
        assertNull(latest.single().harness)

        runDetection()

        assertEquals(claude, latest.single().harness)
        assertEquals(listOf(100L), reads)
    }

    @Test
    fun aHarnessThatExitsIsRemovedAtTheNextPass() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()
        runDetection()

        harnessOfPid[100] = null
        runDetection()

        assertNull(latest.single().harness)
        assertEquals(3, published.size)
    }

    @Test
    fun aHarnessThatIsReplacedByAnotherOneIsPublishedAtTheNextPass() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()
        runDetection()

        harnessOfPid[100] = codex
        runDetection()

        assertEquals(codex, latest.single().harness)
    }

    @Test
    fun aPassThatFindsTheSameResultPublishesNothing() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100), FakeTerminal("plain", shellPid = 200))
        tracker.start()
        runDetection()
        val count = published.size

        runDetection()
        runDetection()

        assertEquals(count, published.size)
    }

    @Test
    fun aTerminalWithoutAShellIsNotRead() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100), FakeTerminal("pending", TerminalState.NOT_STARTED))
        tracker.start()

        runDetection()

        assertEquals(listOf(100L), reads)
        assertNull(latest.single { it.title == "pending" }.harness)
    }

    @Test
    fun noDetectionJobRunsWhileNoTerminalHasAShell() {
        source.existing(FakeTerminal("pending", TerminalState.NOT_STARTED))
        tracker.start()
        source.appear(FakeTerminal("remote"))

        assertEquals(0, detectionJobs.size)
    }

    @Test
    fun theDetectionJobStartsWhenATerminalGetsAShellAndEndsWhenNoTerminalHasOne() {
        val pending = FakeTerminal("agent", TerminalState.NOT_STARTED)
        source.existing(pending)
        tracker.start()
        assertEquals(0, detectionJobs.size)

        pending.start("Local")
        pending.shellPid = 100
        runScheduled()
        assertEquals(1, openDetectionJobs.size)

        pending.exit()
        runScheduled()
        assertEquals(0, openDetectionJobs.size)
        assertEquals(1, detectionJobs.size)
    }

    @Test
    fun oneJobServesEveryTerminalOfTheProject() {
        harnessOfPid[100] = claude
        harnessOfPid[200] = codex
        source.existing(FakeTerminal("one", shellPid = 100))
        tracker.start()
        source.appear(FakeTerminal("two", shellPid = 200))

        assertEquals(1, detectionJobs.size)
        runDetection()

        assertEquals(listOf(claude, codex), latest.map { it.harness })
    }

    @Test
    fun theDetectionJobEndsWithTheLastTerminalThatHasAShell() {
        val one = FakeTerminal("one", shellPid = 100)
        val two = FakeTerminal("two", shellPid = 200)
        source.existing(one, two)
        tracker.start()

        one.close()
        assertEquals(1, openDetectionJobs.size)
        two.close()

        assertEquals(0, openDetectionJobs.size)
    }

    @Test
    fun aTerminalThatExitsHasNoHarnessAndIsNotReadAgain() {
        harnessOfPid[100] = claude
        val terminal = FakeTerminal("agent", shellPid = 100)
        source.existing(terminal)
        tracker.start()
        runDetection()
        assertEquals(claude, latest.single().harness)

        terminal.exit()
        runScheduled()

        assertEquals(TerminalState.EXITED, latest.single().state)
        assertNull(latest.single().harness)
        assertEquals(listOf(100L), reads)
    }

    @Test
    fun aTerminalThatClosesTakesItsHarnessAway() {
        harnessOfPid[100] = claude
        val terminal = FakeTerminal("agent", shellPid = 100)
        source.existing(terminal, FakeTerminal("plain"))
        tracker.start()
        runDetection()

        terminal.close()

        assertEquals(listOf("plain"), latest.map { it.title })
        assertNull(latest.single().harness)
    }

    @Test
    fun aResultForAShellThatExitedDuringTheReadIsDropped() {
        harnessOfPid[100] = claude
        val terminal = FakeTerminal("agent", shellPid = 100)
        source.existing(terminal)
        tracker.start()
        whileReading = { terminal.exit() }

        runDetection()
        runScheduled()

        assertEquals(TerminalState.EXITED, latest.single().state)
        assertNull(latest.single().harness)
    }

    @Test
    fun aFailedReadKeepsTheHarnessOfThatTerminalAndStillUpdatesTheOthers() {
        harnessOfPid[100] = claude
        harnessOfPid[200] = codex
        source.existing(FakeTerminal("one", shellPid = 100), FakeTerminal("two", shellPid = 200))
        tracker.start()
        runDetection()
        assertEquals(listOf(claude, codex), latest.map { it.harness })
        val count = published.size

        unreadablePids += 100
        harnessOfPid[100] = null
        harnessOfPid[200] = null
        runDetection()

        assertEquals(listOf(claude, null), latest.map { it.harness })
        assertEquals(count + 1, published.size)
    }

    @Test
    fun aPassWhereEveryReadFailsChangesAndPublishesNothing() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("one", shellPid = 100))
        tracker.start()
        runDetection()
        val count = published.size

        unreadablePids += 100
        runDetection()

        assertEquals(count, published.size)
        assertEquals(claude, latest.single().harness)
    }

    @Test
    fun aPassThatFailedIsFollowedByANormalPassOfTheSameJob() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("one", shellPid = 100))
        tracker.start()
        unreadablePids += 100
        runDetection()
        assertNull(latest.single().harness)

        unreadablePids -= 100
        runDetection()

        assertEquals(claude, latest.single().harness)
        assertEquals(1, detectionJobs.size)
        assertEquals(1, openDetectionJobs.size)
    }

    @Test
    fun theJobStillEndsOnDisposeAfterAFailedPass() {
        source.existing(FakeTerminal("one", shellPid = 100))
        tracker.start()
        unreadablePids += 100
        runDetection()

        tracker.dispose()

        assertEquals(0, openDetectionJobs.size)
    }

    @Test
    fun anErrorOfTheReadIsNotHidden() {
        source.existing(FakeTerminal("one", shellPid = 100))
        tracker.start()
        whileReading = { throw OutOfMemoryError("test") }

        assertThrows(OutOfMemoryError::class.java) { runDetection() }
    }

    @Test
    fun aTerminalThatAlreadyHasAShellWhenTheTrackerStartsGetsAJob() {
        source.existing(FakeTerminal("agent", shellPid = 100))

        tracker.start()

        assertEquals(1, openDetectionJobs.size)
    }

    @Test
    fun disposeEndsTheDetectionJob() {
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()

        tracker.dispose()

        assertEquals(0, openDetectionJobs.size)
    }

    @Test
    fun aPassThatFinishesAfterDisposePublishesNothing() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()
        val pass = openDetectionJobs.single().task
        val count = published.size

        tracker.dispose()
        pass()

        assertEquals(count, published.size)
    }

    @Test
    fun aPassReadsAllTheShellsOfTheProjectInOneCall() {
        val calls = mutableListOf<List<Long>>()
        val countingTracker =
            TerminalTracker(
                source = source,
                publish = { published += it },
                schedule = { task -> ScheduledTask(task).also { scheduled += it } },
                poll = { task -> ScheduledTask(task).also { detectionJobs += it } },
                harnessesOf = { pids ->
                    calls += pids
                    emptyMap()
                },
                sessionStatus = noOutcomes,
            )
        source.existing(
            FakeTerminal("one", shellPid = 100),
            FakeTerminal("two", shellPid = 200),
            FakeTerminal("pending", TerminalState.NOT_STARTED),
        )
        countingTracker.start()

        openDetectionJobs.single().task()

        assertEquals(listOf(listOf(100L, 200L)), calls)
    }

    @Test
    fun aPassThatFailsAsAWholeKeepsTheHarnessOfEveryTerminal() {
        harnessOfPid[100] = claude
        harnessOfPid[200] = codex
        source.existing(FakeTerminal("one", shellPid = 100), FakeTerminal("two", shellPid = 200))
        tracker.start()
        runDetection()
        val count = published.size

        failWholeRead = true
        runDetection()

        assertEquals(listOf(claude, codex), latest.map { it.harness })
        assertEquals(count, published.size)
    }

    @Test
    fun aPassThatFinishesBeforeTheFlushOfAnExitDoesNotPublishTheOldHarness() {
        harnessOfPid[100] = claude
        val terminal = FakeTerminal("agent", shellPid = 100)
        source.existing(terminal)
        tracker.start()
        runDetection()
        assertEquals(claude, latest.single().harness)

        terminal.exit()
        runDetection()

        assertEquals(TerminalState.EXITED, latest.single().state)
        assertNull(latest.single().harness)
    }

    @Test
    fun aNewShellDoesNotShowTheHarnessOfThePreviousShellBeforeItIsRead() {
        harnessOfPid[100] = claude
        val terminal = FakeTerminal("agent", shellPid = 100)
        source.existing(terminal)
        tracker.start()
        runDetection()

        unreadablePids += 300
        terminal.shellPid = 300
        runDetection()

        assertNull(latest.single().harness)
        assertEquals(listOf(100L, 300L), reads)
    }

    @Test
    fun aBackgroundProcessThatCannotBeReadDoesNotFreezeTheTerminal() {
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()
        runningUnreadable[100] = setOf(150L)
        runDetection()
        assertNull(latest.single().harness)

        harnessOfPid[100] = claude
        runDetection()
        assertEquals(claude, latest.single().harness)

        harnessOfPid[100] = null
        runDetection()
        assertNull(latest.single().harness)
    }

    @Test
    fun aHarnessWhoseOwnProcessCannotBeReadKeepsItsHarnessWhileItRunsAndLosesItWhenItEnds() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()
        runDetection()
        assertEquals(claude, latest.single().harness)

        // The process of the harness (101) still runs, and its details cannot be read any more.
        harnessOfPid[100] = null
        runningUnreadable[100] = setOf(101L)
        runDetection()
        runDetection()
        assertEquals(claude, latest.single().harness)

        // It ended: it is not listed, and nothing else is the harness.
        runningUnreadable[100] = emptySet()
        runDetection()
        assertNull(latest.single().harness)
    }

    @Test
    fun anUnreadableProcessThatIsNotTheHarnessDoesNotKeepIt() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()
        runDetection()

        harnessOfPid[100] = null
        runningUnreadable[100] = setOf(150L)
        runDetection()

        assertNull(latest.single().harness)
    }

    @Test
    fun theProcessOfAHarnessIsNotKeptUnderAnotherShell() {
        harnessOfPid[100] = claude
        val terminal = FakeTerminal("agent", shellPid = 100)
        source.existing(terminal)
        tracker.start()
        runDetection()

        terminal.shellPid = 300
        runningUnreadable[300] = setOf(101L)
        runDetection()

        assertNull(latest.single().harness)
    }

    // The ranking is the work of the detector, so these tests give the tracker the readings that it makes.
    private fun trackerOverProcesses(processes: () -> List<ProcessSnapshot>): TerminalTracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> ScheduledTask(task).also { scheduled += it } },
            poll = { task -> ScheduledTask(task).also { detectionJobs += it } },
            harnessesOf = { pids -> pids.associateWith { HarnessDetector.detect(it, processes(), windows = false) } },
            sessionStatus = noOutcomes,
        )

    private fun snapshot(
        pid: Long,
        parentPid: Long,
        command: String?,
    ) = ProcessSnapshot(pid, parentPid, command, emptyList(), unreadable = command == null, startInstant = Instant.ofEpochSecond(pid))

    private val claudeCommand = "/Users/someone/.local/bin/claude"
    private val codexCommand = "/Users/someone/.local/bin/codex"

    @Test
    fun aReplacementThatStartsNextToAnUnreadableHarnessShows() {
        var processes = listOf(snapshot(100, 1, "/bin/zsh"), snapshot(101, 100, claudeCommand))
        source.existing(FakeTerminal("agent", shellPid = 100))
        val tracker = trackerOverProcesses { processes }
        tracker.start()
        openDetectionJobs.single().task()
        assertEquals(claude, latest.single().harness)

        // Claude Code (101) cannot be read any more and is not reaped; Codex (102) starts next to it.
        processes = listOf(snapshot(100, 1, "/bin/zsh"), snapshot(101, 100, null), snapshot(102, 100, codexCommand))
        openDetectionJobs.single().task()

        assertEquals(codex, latest.single().harness)
    }

    @Test
    fun anUnreadableOuterHarnessKeepsTheRowAgainstAReadableHelperBelowIt() {
        var processes = listOf(snapshot(100, 1, "/bin/zsh"), snapshot(101, 100, claudeCommand))
        source.existing(FakeTerminal("agent", shellPid = 100))
        val tracker = trackerOverProcesses { processes }
        tracker.start()
        openDetectionJobs.single().task()

        // Claude Code (101) cannot be read any more; a Codex helper runs below it.
        processes = listOf(snapshot(100, 1, "/bin/zsh"), snapshot(101, 100, null), snapshot(102, 101, codexCommand))
        openDetectionJobs.single().task()

        assertEquals(claude, latest.single().harness)
    }

    @Test
    fun aReadableHarnessCloserToTheShellThanTheUnreadableOneWins() {
        var processes =
            listOf(snapshot(100, 1, "/bin/zsh"), snapshot(101, 100, "/bin/zsh"), snapshot(102, 101, claudeCommand))
        source.existing(FakeTerminal("agent", shellPid = 100))
        val tracker = trackerOverProcesses { processes }
        tracker.start()
        openDetectionJobs.single().task()
        assertEquals(claude, latest.single().harness)

        // Claude Code (102) cannot be read any more, and Codex runs closer to the shell.
        processes =
            listOf(snapshot(100, 1, "/bin/zsh"), snapshot(101, 100, "/bin/zsh"), snapshot(102, 101, null), snapshot(103, 100, codexCommand))
        openDetectionJobs.single().task()

        assertEquals(codex, latest.single().harness)
    }

    @Test
    fun anUnreadableProcessWithTheIdOfTheHarnessButAnotherStartTimeDoesNotKeepIt() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100))
        tracker.start()
        runDetection()

        // The id 101 is used again by another process that cannot be read.
        harnessOfPid[100] = null
        runningUnreadable[100] = setOf(101L)
        startOf[101L] = Instant.ofEpochSecond(5000)
        runDetection()

        assertNull(latest.single().harness)
    }

    @Test
    fun aHarnessWhoseStartTimeIsUnknownIsNotKeptBecauseNoUnreadableProcessIsListedForIt() {
        harnessOfPid[100] = claude
        source.existing(FakeTerminal("agent", shellPid = 100))
        startOf[101L] = null
        tracker.start()
        runDetection()
        assertEquals(claude, latest.single().harness)

        harnessOfPid[100] = null
        runningUnreadable[100] = setOf(101L)
        runDetection()

        assertNull(latest.single().harness)
    }

    @Test
    fun aComponentInsideTheViewOfATerminalIsHeldByThatTerminalOnly() {
        val firstView = JPanel()
        val inFirstView = JPanel().also(firstView::add)
        val secondView = JPanel()
        source.existing(FakeTerminal("first").apply { view = firstView }, FakeTerminal("second").apply { view = secondView })
        tracker.start()

        assertEquals(latest[0].id, tracker.terminalHolding(inFirstView))
        assertEquals(latest[0].id, tracker.terminalHolding(firstView))
        assertEquals(latest[1].id, tracker.terminalHolding(secondView))
        assertNull(tracker.terminalHolding(JPanel()))
    }

    @Test
    fun aTerminalWithoutAViewHoldsNothing() {
        val restored = FakeTerminal("restored", TerminalState.NOT_STARTED)
        source.existing(restored)
        tracker.start()

        assertNull(tracker.terminalHolding(JPanel()))
    }

    @Test
    fun aClosedTerminalHoldsNothingAnymore() {
        val view = JPanel()
        val terminal = FakeTerminal("closing").apply { this.view = view }
        source.existing(terminal)
        tracker.start()
        assertEquals(latest.single().id, tracker.terminalHolding(view))

        terminal.close()

        assertNull(tracker.terminalHolding(view))
    }

    private class ScheduledTask(
        body: suspend () -> Unit,
    ) : AutoCloseable {
        val task: () -> Unit = { InlineTasks.run(body) }

        var cancelled = false
            private set

        override fun close() {
            cancelled = true
        }
    }
}
