package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.diagnostic.logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.RestoreReport
import tools.automatis.aiagentdashboard.model.RestoreStep

/**
 * Offers the restore of the agents of a project after an IDE restart, and tells what the restore made. It follows [restorable] and
 * [reports] of the model until [dispose].
 *
 * **The offer.** One notification for each project that has agents that can be restored, which is a step with a command line, with the number
 * of them, the name of the project, and the action Restore Previous Sessions. It is shown once for a run of the project: not again on each snapshot, and
 * not again after the user dismissed it. It goes away when the restore ran (a report of the project came), when the user used its action,
 * when fewer agents can be restored than it says (it is not made again: the menus have the actions), when nothing is left to restore in
 * the project, and when the project closes, which removes it from [restorable]; a project that opens
 * again is a new run and is offered again. Nothing is offered while [restorable] has no steps with a command line for the project.
 *
 * **The result.** One notification for each report, with the project name, the number of the terminals that were restored, and the name
 * of each terminal that was not, with the reason. A newer result of a project takes the place of the one before.
 *
 * **The modality.** The snapshots and the reports are collected with any modality, so the offer and the result come also while a modal dialog
 * is open: showing and expiring a notification is safe there. The action of the offer only asks the model to restore, and the restore runs as
 * a task of no modality, which waits until the dialog closes, see the terminal service of the project.
 *
 * Every notification that is shown is expired when the notifier is disposed, so none of them keeps an object of the plugin.
 *
 * @param restorable the offer of the model
 * @param reports the results of the restores of the model
 * @param projects the projects of the model, for their names
 * @param restore asks the model to restore the agents of the project, the code of the action Restore Previous Sessions
 */
internal class RestoreOfferNotifier(
    private val restorable: StateFlow<Map<String, List<RestoreStep>>>,
    private val reports: SharedFlow<RestoreReport>,
    private val projects: StateFlow<List<ProjectEntry>>,
    private val alerts: RestoreAlerts,
    private val restore: (projectId: String) -> Unit,
) : Disposable {
    // The notification of an offer, with the number of agents that it says, which is null once the notification is expired.
    private class Offered(
        val count: Int,
        var shown: ShownNotification?,
    )

    // The projects that were offered in their present run.
    private val offered = LinkedHashMap<String, Offered>()

    // The notification of the last result of each project that is not expired yet: a newer result of the project takes its place, so the
    // count of them is at most the number of the projects.
    private val results = HashMap<String, ShownNotification>()
    private var disposed = false
    private val jobs = ArrayList<Job>()

    /** Starts to follow the model until [dispose]. [scope] is the scope of the plugin. */
    fun start(scope: CoroutineScope) {
        synchronized(this) {
            if (disposed || jobs.isNotEmpty()) return
            jobs += scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) { restorable.collect(::evaluate) }
            jobs += scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) { reports.collect(::reported) }
        }
    }

    /** Takes one snapshot of the offer of the model: shows what is new, and expires what has nothing left. */
    internal fun evaluate(offer: Map<String, List<RestoreStep>>) {
        synchronized(this) {
            if (disposed) return
            val iterator = offered.iterator()
            while (iterator.hasNext()) {
                val (id, entry) = iterator.next()
                val count = offer[id].orEmpty().count { it.commandLine != null }
                if (count == 0) {
                    expireOffer(entry)
                    iterator.remove()
                } else if (count < entry.count) {
                    // The notification names more agents than can be restored now. It is not made again: the actions of the menus remain.
                    expireOffer(entry)
                }
            }
            for ((id, steps) in offer) {
                if (id in offered) continue
                val count = steps.count { it.commandLine != null }
                if (count == 0) continue
                val name = projects.value.firstOrNull { it.id == id }?.name ?: continue
                offered[id] = Offered(count, guarded { alerts.showOffer(id, name, count) { restoreRequested(id) } })
            }
        }
    }

    private fun restoreRequested(projectId: String) {
        synchronized(this) {
            if (disposed) return
            offered[projectId]?.let(::expireOffer)
        }
        restore(projectId)
    }

    /** A restore of a project ended: its offer goes, and the result is shown. */
    internal fun reported(report: RestoreReport) {
        synchronized(this) {
            if (disposed) return
            offered[report.projectId]?.let(::expireOffer)
            results.remove(report.projectId)?.let(::expire)
            guarded { alerts.showResult(report) }?.let { results[report.projectId] = it }
        }
    }

    // The run of the project stays offered, so the notification does not come back when the snapshots go on.
    private fun expireOffer(entry: Offered) {
        entry.shown?.let(::expire)
        entry.shown = null
    }

    private fun expire(shown: ShownNotification) {
        guarded { shown.expire() }
    }

    override fun dispose() {
        synchronized(this) {
            if (disposed) return
            disposed = true
            jobs.forEach(Job::cancel)
            jobs.clear()
            offered.values.forEach { entry -> entry.shown?.let(::expire) }
            offered.clear()
            results.values.forEach(::expire)
            results.clear()
        }
    }

    // An output that fails must not stop the notifier: the collection of the snapshots would end with the exception.
    private fun <T> guarded(output: () -> T): T? =
        try {
            output()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("The notification of the restore of agents failed", e)
            null
        }

    private companion object {
        val LOG = logger<RestoreOfferNotifier>()
    }
}
