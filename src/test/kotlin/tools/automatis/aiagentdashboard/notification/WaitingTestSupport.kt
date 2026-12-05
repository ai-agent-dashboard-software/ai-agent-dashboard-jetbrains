package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import kotlinx.coroutines.flow.MutableStateFlow
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState

/** The IDE and the system notifications of a test: every call is recorded, nothing is shown. */
internal class FakeAlerts : WaitAlerts {
    class Balloon(
        val alert: WaitingAlert,
        val onSwitch: () -> Unit,
    ) : ShownNotification {
        var expireCalls = 0
            private set
        val isExpired: Boolean get() = expireCalls > 0

        override fun expire() {
            expireCalls++
        }
    }

    /** A system notification with its click. */
    class System(
        val alert: WaitingAlert,
        val onClick: () -> Unit,
    )

    val balloons = mutableListOf<Balloon>()
    val systemShown = mutableListOf<System>()
    val systems: List<WaitingAlert> get() = systemShown.map { it.alert }
    var failOnBalloon = false

    /** How many times the clicks of the system notifications were released. */
    var releaseCalls = 0
        private set

    /** The balloons that are not expired. */
    val live: List<Balloon> get() = balloons.filterNot { it.isExpired }

    override fun showBalloon(
        alert: WaitingAlert,
        onSwitch: () -> Unit,
    ): ShownNotification {
        if (failOnBalloon) throw IllegalStateException("the balloon failed")
        return Balloon(alert, onSwitch).also { balloons += it }
    }

    override fun showSystem(
        alert: WaitingAlert,
        onClick: () -> Unit,
    ) {
        systemShown += System(alert, onClick)
    }

    override fun releaseSystemClicks() {
        releaseCalls++
    }
}

/** The badge of a test: every call is recorded. */
internal class FakeBadge : DockBadge {
    val calls = mutableListOf<String?>()

    override fun set(text: String?) {
        calls += text
    }
}

internal class FakeActivity : IdeActivity {
    private var listener: (() -> Unit)? = null
    val hasListener: Boolean get() = listener != null

    override fun onActivated(
        parent: Disposable,
        listener: () -> Unit,
    ) {
        this.listener = listener
        Disposer.register(parent) { this.listener = null }
    }

    /** The IDE becomes active. */
    fun activate() {
        listener?.invoke()
    }
}

internal fun terminal(
    id: String,
    state: AgentState,
    title: String = "tab $id",
) = TerminalEntry(id, title, TerminalState.RUNNING, agentState = state)

internal fun project(
    id: String,
    name: String,
    vararg terminals: TerminalEntry,
    hidden: Boolean = false,
) = ProjectEntry(id, name, id, terminals.toList(), hidden)

/** What the notifier tells the rows, in order. */
internal class RecordingFlasher : RowFlasher {
    val events = mutableListOf<String>()

    override fun call(
        target: TerminalTarget,
        state: AgentState,
    ) {
        events += "call ${target.terminalId} $state"
    }

    override fun end(target: TerminalTarget) {
        events += "end ${target.terminalId}"
    }

    override fun ideActivated() {
        events += "activated"
    }
}

/** What the notifier asks of the frames, in order, and what was done before it. */
internal class RecordingFrameFlasher(
    private val log: MutableList<String>,
) : FrameFlasher {
    override fun opened(target: TerminalTarget) {
        log += "frame ${target.terminalId}"
    }
}

/** A notifier with its fake outputs, driven by snapshots. [update] is what the model and the focus would publish. */
internal class NotifierFixture(
    val flasher: RowFlasher = RowFlasher.None,
    val frameFlasher: FrameFlasher = FrameFlasher.None,
) {
    val alerts = FakeAlerts()
    val badge = FakeBadge()
    val activity = FakeActivity()
    val switched = mutableListOf<TerminalTarget>()
    val projects = MutableStateFlow<List<ProjectEntry>>(emptyList())
    val focused = MutableStateFlow<TerminalTarget?>(null)
    val notifier =
        WaitingTerminalNotifier(
            projects,
            focused,
            alerts,
            badge,
            activity,
            { projectId, terminalId -> switched += TerminalTarget(projectId, terminalId) },
            flasher,
            frameFlasher,
            // The switch runs in place: the fixture needs no platform. WaitingSwitchModalityTest tests the real wait for a dialog.
            { _, task -> task() },
        )

    init {
        notifier.listenToActivity()
    }

    /** Publishes the snapshot and the focus, and evaluates them, as the collection of the flows on the event dispatch thread does. */
    fun update(
        vararg snapshot: ProjectEntry,
        focus: TerminalTarget? = focused.value,
    ) {
        projects.value = snapshot.toList()
        focused.value = focus
        notifier.evaluate(projects.value, focused.value)
    }
}
