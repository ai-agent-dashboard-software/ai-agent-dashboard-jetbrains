package tools.automatis.aiagentdashboard.terminal

import tools.automatis.aiagentdashboard.InlineTasks
import tools.automatis.aiagentdashboard.agent.ReadMarkers
import tools.automatis.aiagentdashboard.agent.ReadResult
import tools.automatis.aiagentdashboard.agent.TurnOutcome
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.harness.HarnessMatch
import tools.automatis.aiagentdashboard.harness.HarnessReading
import tools.automatis.aiagentdashboard.harness.ProcessId
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.TerminalEntry
import java.time.Instant

/**
 * The fixture of the tests of the state of Grok and Codex when their files say that the turn failed. The titles say that the turn is over; the end is
 * decided by the flush after the delay, which asks the files of the agent how the turn ended. The tests drive the titles, the flushes and the detection
 * passes by hand.
 */
abstract class TurnFailureTestCase {
    protected val grok = Harness("grok", "Grok")
    protected val codex = Harness("codex", "Codex")
    protected val spinner = "⠙"

    protected val source = FakeTerminalSource()
    protected val published = mutableListOf<List<TerminalEntry>>()
    protected val flushes = mutableListOf<Task>()
    protected val detections = mutableListOf<Task>()
    protected val harnessOfShell = mutableMapOf<Long, Harness?>()
    protected var now = 1_000_000L

    // What the files say: the reads that were asked, and what each next read answers.
    protected class Asked(
        val harnessId: String,
        val process: ProcessId,
        val since: Long,
        val ended: Long,
    )

    protected val asked = mutableListOf<Asked>()
    protected val answers = ArrayDeque<Boolean>()

    // The session that each next read says the turn belongs to (null: it cannot tell), and the callbacks of the reads for what they find late.
    protected val sessions = ArrayDeque<String?>()
    internal val lateOutcomes = mutableListOf<(TurnOutcome) -> Unit>()

    // For each read, the callback that tells the tracker that the read found a failure after it had given its answer in time.
    protected val lates = mutableListOf<() -> Unit>()
    protected var whileReading: () -> Unit = {}

    protected val tracker =
        TerminalTracker(
            source = source,
            publish = { published += it },
            schedule = { task -> Task(task).also { flushes += it } },
            poll = { task -> Task(task).also { detections += it } },
            harnessesOf = { pids ->
                pids.associateWith { shell -> HarnessReading(harnessOfShell[shell]?.let { HarnessMatch(it, process(shell)) }) }
            },
            sessionStatus = { processes -> processes.map { ReadResult(ReadMarkers.next(), null) } },
            turnRead = { harnessId, process, since, ended, late ->
                asked += Asked(harnessId, process, since, ended)
                lates += { late(TurnOutcome(failed = true)) }
                lateOutcomes += late
                whileReading()
                TurnOutcome(if (answers.isEmpty()) false else answers.removeFirst(), sessions.removeFirstOrNull())
            },
            clock = { now },
        )

    // When the agent process began, in milliseconds by the clock of the tracker: null is a process that began long ago.
    protected var processStartedAt: Long? = null

    protected fun process(shell: Long) =
        ProcessId(shell + 1, processStartedAt?.let(Instant::ofEpochMilli) ?: Instant.ofEpochSecond(shell + 1))

    protected val latest get() = published.last()

    protected fun stateOf() = latest.single().agentState

    protected fun terminal(harness: Harness): FakeTerminal {
        val terminal = FakeTerminal("tab", shellPid = 100)
        harnessOfShell[100] = harness
        source.existing(terminal)
        tracker.start()
        runDetection()
        return terminal
    }

    protected fun runDetection() = detections.filterNot { it.cancelled }.single().task()

    protected fun runFlush() {
        val due = flushes.filterNot { it.cancelled }
        flushes.clear()
        due.forEach { it.task() }
    }

    protected fun title(
        terminal: FakeTerminal,
        title: String,
    ) {
        terminal.applicationTitle = title
        runFlush()
    }

    protected fun working(harness: Harness) = if (harness == grok) "$spinner - Thinking - session - grok" else "$spinner thread | project"

    protected fun resting(harness: Harness) = if (harness == grok) "session - grok" else "thread | project"

    protected fun turn(
        terminal: FakeTerminal,
        harness: Harness,
        failed: Boolean,
    ) {
        title(terminal, working(harness))
        answers += failed
        title(terminal, resting(harness))
    }

    protected class Task(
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
