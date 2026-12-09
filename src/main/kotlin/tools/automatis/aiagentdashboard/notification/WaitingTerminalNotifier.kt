package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.ProjectEntry

/** Whether an agent in this state waits for the user: it asks, or it has finished or stopped with an error and the user has not looked yet. */
internal fun AgentState.waitsForUser(): Boolean = this in WAITING_STATES

private val WAITING_STATES = setOf(AgentState.YOUR_TURN, AgentState.FINISHED, AgentState.FAILED)

/**
 * Tells the user that an agent waits for them: one notification of the IDE for each terminal, a notification of the system for it
 * while the IDE is not the active application, and the number of the waiting terminals as the badge of the Dock icon.
 *
 * **The waiting set** is the one view of the model that gives the events and the count: the terminals in Your Turn, Failed or Finished
 * of the projects that are not hidden. It does not depend on the keyboard focus, so the number is what the panel shows.
 *
 * **When a terminal notifies.** A terminal that enters the waiting set notifies once, with its project and its name, unless
 * one of these holds, and then it only counts:
 * - It has the keyboard focus: the user sees it. It does not notify when it loses the focus either, the user has seen it.
 * - The plugin did not see it get there: the first snapshot, a terminal that is first seen in a snapshot, a terminal that had no
 *   agent in the snapshot before (an agent that is first found is in Your Turn at once, and it may have been waiting for long),
 *   and a terminal that is shown again because its project is not hidden any more. So the terminals that wait when the plugin
 *   starts, when a project opens and when the user shows a project do not notify in a burst.
 * A terminal that changes from one of these states to another while it waits gets a new notification in place of the old one.
 *
 * **The Queue.** While the Queue block is on and the panel of the window that was in front last is open, see [QueueInView], a terminal that starts to wait
 * gives no balloon of the IDE, whether the IDE is the active application or not: the balloon would cover the panel. While the IDE is active the terminal
 * also gives no notification of the system, and the sound that the user chose for the group of the balloon is played once for it, see [suppressedSound].
 * While another application is active the notification of the system is given as without the Queue, with the same click, and the sound of the Queue is played with it. The
 * row flash, the Dock number and the rest are as without the Queue. The decision is taken when the terminal starts to wait; a balloon that is shown stays
 * until it goes for one of the reasons below.
 *
 * **When a notification goes.** It is expired when the terminal leaves the waiting set (the agent works or rests again, the
 * terminal or its project closes, the project is hidden), when the terminal gets the keyboard focus, when the user uses its action,
 * and for every notification when the notifier is disposed. The notifications are kept in one map of this class and nowhere else.
 *
 * **The click on the system notification** does what the action of the balloon does, see [clicked], also for a terminal that does not
 * wait any more, because the system keeps the notification and the plugin cannot withdraw it. The outputs hold the clicks that the
 * platform may still hold, and the notifier releases them when it is disposed, so that no click reaches a notifier that ended.
 *
 * **The flash.** A terminal that notifies also flashes its row in the panels, once, in the colour of its state. It is the same decision, so a
 * terminal that only counts does not flash, and it does not depend on what the notification does: a user who turned the balloon of the
 * group off, or whose output failed, still gets it. It ends when the notification goes for a reason of the terminal: it leaves the waiting set
 * or gets the keyboard focus. A new notification of the terminal starts it again.
 *
 * **The flash of the frame.** The switch that a click on a notification or its action makes asks the blue frame of the terminal to flash, once, when the
 * frame shows after the switch, see [FrameFlashes]; the switch asks for it itself, in the same task, so it is dropped with the switch.
 *
 * **The Dock.** The number is the size of the waiting set, always while a terminal waits, also while the IDE is the active application.
 * The platform clears the badge when the IDE becomes active, so it is set again then. It is cleared when the notifier is disposed.
 * A snapshot that changes nothing makes no call. To show the number only while the IDE is in the background, the notifier would need to
 * know whether the IDE is active, which it does not.
 *
 * **The modality.** The snapshots are collected and evaluated with any modality, so that a terminal that starts to wait while a modal
 * dialog such as Settings is open is announced and counted at once: a wait that a dialog held back could end before the dialog closes,
 * and a conflated snapshot would then never announce it. So are the output of the number to the Dock and the reaction to the activation
 * of the IDE. Showing and expiring a notification is safe in any modality. The switch to a terminal is not: it activates a tool window and
 * moves the keyboard focus, so the notifier runs [switchTo] only when no modal dialog is open: the click and the action of the balloon
 * expire the notification of the terminal at once, and the switch is a task of no modality (see [switchWhenNoModalDialog]), which waits
 * for the dialog to close and is dropped when the notifier has ended.
 *
 * The state is changed on the event dispatch thread: the snapshots arrive there, the activation of the IDE is reported there, and the
 * action runs there. The methods are also synchronized, because [dispose] can be called by another thread at the end of the IDE.
 *
 * @param projects the projects of the model
 * @param focused the terminal that has the keyboard focus, of the model
 * @param switchTo brings the window of the terminal to the front and focuses the terminal, the code of the Switch to Terminal action; the blue frame of the terminal
 * flashes when it shows, which the switch itself asks for, see [tools.automatis.aiagentdashboard.model.AiAgentDashboardModel.focusTerminal]
 * @param flasher the rows of the panels: they flash for each terminal that notifies, see [RowFlashes]
 * @param whenNoModalDialog runs the switch when no modal dialog is open and drops it when [expired] is true by then; the tests run it in place
 * @param queueInView whether the Queue block is in front of the user now, which holds the balloons back, see above; never by default
 * @param suppressedSound plays the sound that the IDE would play for the balloon that the Queue holds back, see [IdeSuppressedSound]; none by default
 */
internal class WaitingTerminalNotifier(
    private val projects: StateFlow<List<ProjectEntry>>,
    private val focused: StateFlow<TerminalTarget?>,
    private val alerts: WaitAlerts,
    private val badge: DockBadge,
    private val activity: IdeActivity,
    private val switchTo: (projectId: String, terminalId: String) -> Unit,
    private val flasher: RowFlasher = RowFlasher.None,
    private val whenNoModalDialog: (expired: () -> Boolean, task: () -> Unit) -> Unit = { expired, task ->
        ApplicationManager.getApplication().invokeLater(Runnable(task), ModalityState.nonModal()) { expired() }
    },
    private val queueInView: QueueInView = QueueInView.Never,
    private val suppressedSound: SuppressedSound = SuppressedSound.None,
) : Disposable {
    private class Waiting(
        val kind: AgentState,
        var notification: ShownNotification?,
    )

    // The terminals that wait, in the projects that are not hidden: the only place that holds the notifications.
    private val waiting = LinkedHashMap<TerminalTarget, Waiting>()

    // The snapshot that was evaluated last; null before the first one. It tells what a terminal was before it entered the set.
    private var before: List<ProjectEntry>? = null

    // The text that was last given to the badge, or null when none is set. A badge that was never set is never cleared.
    private var badgeText: String? = null
    private var disposed = false
    private var job: Job? = null

    /** Starts to follow the model and the activity of the IDE until [dispose]. [scope] is the scope of the plugin. */
    fun start(scope: CoroutineScope) {
        synchronized(this) {
            if (disposed || job != null) return
            job =
                scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) {
                    // A conflated flow: a burst of snapshots shows only the last one, and only the waiting set of it counts.
                    combine(projects, focused) { snapshot, focus -> snapshot to focus }
                        .collect { (snapshot, focus) -> evaluate(snapshot, focus) }
                }
        }
        listenToActivity()
    }

    /** Follows the activation of the IDE until [dispose]; [start] calls it. */
    internal fun listenToActivity() {
        synchronized(this) { if (disposed) return }
        activity.onActivated(this, ::ideActivated)
    }

    /** Takes one snapshot of the model and the focus, and tells and clears what changed. A snapshot that changes nothing makes no call. */
    internal fun evaluate(
        snapshot: List<ProjectEntry>,
        focus: TerminalTarget?,
    ) {
        synchronized(this) {
            if (disposed) return
            val previous = before
            before = snapshot
            val now = waitingIn(snapshot)
            if (waiting.isNotEmpty()) {
                val iterator = waiting.iterator()
                while (iterator.hasNext()) {
                    val (target, entry) = iterator.next()
                    if (target in now) continue
                    expire(entry)
                    guarded { flasher.end(target) }
                    iterator.remove()
                }
            }
            for ((target, alert) in now) {
                val known = waiting[target]
                if (known != null && known.kind == alert.kind) {
                    if (target == focus) {
                        expire(known)
                        guarded { flasher.end(target) }
                    }
                    continue
                }
                known?.let(::expire)
                val seenGettingThere = known != null || (previous != null && cameFrom(stateBefore(previous, target), alert.kind))
                val announces = seenGettingThere && target != focus
                val notification = if (announces) announce(target, alert) else null
                // A flash of the state that it had before does not go on for a terminal that only counts now.
                if (!announces) guarded { flasher.end(target) }
                waiting[target] = Waiting(alert.kind, notification)
            }
            refreshBadge(force = false)
        }
    }

    // Whether a terminal that was in the state [before] and waits in [now] changed to it in front of the plugin: it was known, it had an agent, and it did not wait in this state already.
    private fun cameFrom(
        before: AgentState?,
        now: AgentState,
    ): Boolean = before != null && before != AgentState.NONE && before != now

    private fun waitingIn(snapshot: List<ProjectEntry>): Map<TerminalTarget, WaitingAlert> {
        var found: LinkedHashMap<TerminalTarget, WaitingAlert>? = null
        for (project in snapshot) {
            if (project.hidden) continue
            for (terminal in project.terminals) {
                if (!terminal.agentState.waitsForUser()) continue
                val map = found ?: LinkedHashMap<TerminalTarget, WaitingAlert>().also { found = it }
                map[TerminalTarget(project.id, terminal.id)] =
                    WaitingAlert(project.name, terminal.title, terminal.agentState, terminal.harness)
            }
        }
        return found ?: emptyMap()
    }

    // The state of a terminal in the snapshot before, or null when the user could not see it there: the project or the terminal is not in
    // it, or the project is hidden. A terminal of a hidden project that gets visible while it waits was not seen getting there, so it
    // counts and does not notify, whatever state it had while it was hidden.
    private fun stateBefore(
        snapshot: List<ProjectEntry>,
        target: TerminalTarget,
    ): AgentState? =
        snapshot
            .firstOrNull { it.id == target.projectId }
            ?.takeUnless { it.hidden }
            ?.terminals
            ?.firstOrNull { it.id == target.terminalId }
            ?.agentState

    private fun announce(
        target: TerminalTarget,
        alert: WaitingAlert,
    ): ShownNotification? {
        // The row flashes whatever the notification does: the user can have turned the balloon of the group off.
        guarded { flasher.call(target, alert.kind) }
        // The Queue block shows the terminal, so the IDE gives no balloon, which would cover the panel; a failing decision is no reason to leave the user uninformed.
        val sight = guarded { queueInView.sight() } ?: QueueSight.OUT_OF_SIGHT
        if (sight == QueueSight.IDE_ACTIVE) {
            // The user looks at the block: no system notification either, and the sound that the user chose for the group instead.
            guarded { suppressedSound.play() }
            return null
        }
        guarded { alerts.showSystem(alert) { clicked(target) } }
        // Another application is active: the notification of the system stands in for the balloon, and the sound of the IDE goes with it, because the notification of the
        // system can be silent, while the balloon of the IDE played the sound.
        if (sight == QueueSight.IDE_IN_BACKGROUND) {
            guarded { suppressedSound.play() }
            return null
        }
        return guarded { alerts.showBalloon(alert) { switched(target) } }
    }

    /**
     * The user clicked the system notification of the terminal. It does what the action of the balloon does, and also when the terminal
     * stopped waiting meanwhile, because the user asks to go there: the IDE notification of the terminal is expired, and the window of
     * the terminal is brought to the front and the terminal is focused (when no modal dialog is open). A terminal that is
     * closed is not found by the model, which then does nothing. After [dispose] it does nothing at all.
     */
    private fun clicked(target: TerminalTarget) {
        synchronized(this) {
            if (disposed) return
            waiting[target]?.let(::expire)
        }
        switchWhenNoModalDialog(target)
    }

    private fun switched(target: TerminalTarget) {
        synchronized(this) {
            // A terminal that waits no more or is closed has no notification any more, and the action has nothing to do.
            val entry = waiting[target] ?: return
            expire(entry)
        }
        switchWhenNoModalDialog(target)
    }

    // The switch activates a tool window and moves the keyboard focus, which the platform does not allow in the context of a modal dialog,
    // so it is a task of no modality: it waits until the dialog closes, and is dropped when the notifier has ended in the meantime.
    private fun switchWhenNoModalDialog(target: TerminalTarget) {
        whenNoModalDialog({ synchronized(this) { disposed } }) {
            switchTo(target.projectId, target.terminalId)
        }
    }

    private fun expire(entry: Waiting) {
        val shown = entry.notification ?: return
        entry.notification = null
        guarded { shown.expire() }
    }

    /** The IDE became active. The platform clears the badge then, so it is set again. */
    private fun ideActivated() {
        synchronized(this) {
            if (disposed) return
            refreshBadge(force = true)
            guarded { flasher.ideActivated() }
        }
    }

    private fun refreshBadge(force: Boolean) {
        val wanted = if (waiting.isNotEmpty()) waiting.size.toString() else null
        if (wanted == null && badgeText == null) return
        if (!force && wanted == badgeText) return
        badgeText = wanted
        guarded { badge.set(wanted) }
    }

    override fun dispose() {
        synchronized(this) {
            if (disposed) return
            disposed = true
            job?.cancel()
            job = null
            waiting.values.forEach(::expire)
            waiting.keys.forEach { target -> guarded { flasher.end(target) } }
            waiting.clear()
            // After this, a click that the system delivers finds a task that was released, and does nothing.
            guarded { alerts.releaseSystemClicks() }
            before = null
            if (badgeText != null) {
                badgeText = null
                guarded { badge.set(null) }
            }
        }
    }

    // An output that fails must not stop the notifier: the collection of the snapshots would end with the exception.
    private fun <T> guarded(output: () -> T): T? =
        try {
            output()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("The notification of a waiting terminal failed", e)
            null
        }

    private companion object {
        val LOG = logger<WaitingTerminalNotifier>()
    }
}
