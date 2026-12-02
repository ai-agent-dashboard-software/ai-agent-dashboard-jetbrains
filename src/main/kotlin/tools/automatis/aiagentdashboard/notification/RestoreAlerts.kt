package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.util.text.StringUtil
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.model.RestoreOutcome
import tools.automatis.aiagentdashboard.model.RestoreReport
import tools.automatis.aiagentdashboard.model.RestoreResult
import tools.automatis.aiagentdashboard.withPluginIcon

/** The id of the notification group of the restore of agents in `plugin.xml`. The user's choices for the group (balloon, sticky, log) are stored under it. */
internal const val RESTORE_NOTIFICATION_GROUP_ID = "AiAgentDashboard.RestoreAgents"

/** The most terminals that the notification of a result names; the others are counted. */
internal const val MAX_NAMED_SKIPPED = 5

// The outcomes in which the plugin typed nothing into the terminal, and the user can run the command line of the step by hand.
private val NOTHING_SENT =
    setOf(RestoreOutcome.PROMPT_NOT_VERIFIED, RestoreOutcome.USED_MEANWHILE, RestoreOutcome.BUSY, RestoreOutcome.DID_NOT_START)

/**
 * What the user is told about the restore of agents: the offer, and the result. It is the seam of [RestoreOfferNotifier], so a test sees the
 * calls and no balloon is made. Both are called on the event dispatch thread, with any modality: showing a notification is safe in a modal
 * context, and the action that the offer has does not restore in it, see [RestoreOfferNotifier].
 */
internal interface RestoreAlerts {
    /** Shows, in the window of the project, that [count] agents of the project can be restored, with the action Restore Agents, which runs [onRestore]. */
    fun showOffer(
        projectId: String,
        projectName: String,
        count: Int,
        onRestore: () -> Unit,
    ): ShownNotification

    /** Shows what a restore made. */
    fun showResult(report: RestoreReport): ShownNotification
}

/**
 * The texts of the notifications of the restore. A name is text that a program sets: it is made safe as the names of the notifications of
 * a waiting agent are, see [WaitingTexts.plainName], and the notification of the IDE is HTML, so the names are escaped.
 */
internal object RestoreTexts {
    fun offerContent(count: Int): String = AiAgentDashboardBundle.message("notification.restore.offer", count)

    /** The first line of the result: all restored, or how many of the terminals were. */
    fun resultSummary(results: List<RestoreResult>): String {
        val restored = results.count { it.outcome == RestoreOutcome.RESTORED }
        return if (restored == results.size) {
            AiAgentDashboardBundle.message("notification.restore.done", restored)
        } else {
            AiAgentDashboardBundle.message("notification.restore.partial", restored, results.size)
        }
    }

    /** One line for each terminal that was not restored, at most [MAX_NAMED_SKIPPED], then a line that counts the others. As plain text. */
    fun skippedLines(results: List<RestoreResult>): List<String> {
        val skipped = results.filter { it.outcome != RestoreOutcome.RESTORED }
        val named =
            skipped.take(MAX_NAMED_SKIPPED).map { result ->
                val name = WaitingTexts.plainName(result.step.title)
                // Where nothing was typed, the line is there for the user to run by hand: a line of the table, or the resume line with the id.
                val byHand = result.step.commandLine?.takeIf { result.outcome in NOTHING_SENT }
                if (byHand == null) {
                    AiAgentDashboardBundle.message("notification.restore.skipped", name, reasonOf(result))
                } else {
                    AiAgentDashboardBundle.message("notification.restore.skipped.byHand", name, reasonOf(result), byHand)
                }
            }
        val others = skipped.size - named.size
        return if (others > 0) named + AiAgentDashboardBundle.message("notification.restore.others", others) else named
    }

    private fun reasonOf(result: RestoreResult): String =
        when (result.outcome) {
            RestoreOutcome.SEVERAL_TERMINALS -> {
                AiAgentDashboardBundle.message(
                    "notification.restore.reason.several",
                    result.step.harness.productName,
                )
            }

            RestoreOutcome.NOT_SUPPORTED -> {
                AiAgentDashboardBundle.message(
                    "notification.restore.reason.unsupported",
                    result.step.harness.productName,
                )
            }

            RestoreOutcome.DID_NOT_START -> {
                AiAgentDashboardBundle.message("notification.restore.reason.notStarted")
            }

            RestoreOutcome.PROMPT_NOT_VERIFIED -> {
                AiAgentDashboardBundle.message("notification.restore.reason.promptNotVerified")
            }

            RestoreOutcome.USED_MEANWHILE -> {
                AiAgentDashboardBundle.message("notification.restore.reason.usedMeanwhile")
            }

            RestoreOutcome.SENT_NOT_FOUND -> {
                AiAgentDashboardBundle.message("notification.restore.reason.sentNotFound")
            }

            RestoreOutcome.BUSY -> {
                AiAgentDashboardBundle.message("notification.restore.reason.busy")
            }

            RestoreOutcome.FAILED -> {
                AiAgentDashboardBundle.message("notification.restore.reason.failed")
            }

            RestoreOutcome.RESTORED -> {
                throw IllegalArgumentException("a restored terminal has no reason")
            }
        }
}

/** The real outputs: balloons of the IDE from the notification group of the restore. Both are called on the event dispatch thread. */
internal class IdeRestoreAlerts : RestoreAlerts {
    override fun showOffer(
        projectId: String,
        projectName: String,
        count: Int,
        onRestore: () -> Unit,
    ): ShownNotification {
        val notification =
            group()
                .createNotification(
                    StringUtil.escapeXmlEntities(WaitingTexts.plainName(projectName)),
                    RestoreTexts.offerContent(count),
                    NotificationType.INFORMATION,
                ).withPluginIcon()
                .addAction(
                    NotificationAction.createSimple(AiAgentDashboardBundle.message("notification.restore.offer.action"), onRestore),
                )
        notification.notify(projectOf(projectId))
        return ShownNotification { notification.expire() }
    }

    override fun showResult(report: RestoreReport): ShownNotification {
        val lines =
            listOf(RestoreTexts.resultSummary(report.results).let(StringUtil::escapeXmlEntities)) +
                RestoreTexts.skippedLines(report.results).map(StringUtil::escapeXmlEntities)
        val notification: Notification =
            group()
                .createNotification(
                    StringUtil.escapeXmlEntities(WaitingTexts.plainName(report.projectName)),
                    lines.joinToString("<br>"),
                    NotificationType.INFORMATION,
                ).withPluginIcon()
        notification.notify(projectOf(report.projectId))
        return ShownNotification { notification.expire() }
    }

    // The window of the project shows the balloon. A notification of a project that is not open any more belongs to the IDE.
    private fun projectOf(projectId: String): Project? =
        ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed && AiAgentDashboardModel.idOf(it) == projectId }

    private fun group() = NotificationGroupManager.getInstance().getNotificationGroup(RESTORE_NOTIFICATION_GROUP_ID)
}
