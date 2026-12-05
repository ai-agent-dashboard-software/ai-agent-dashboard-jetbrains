package tools.automatis.aiagentdashboard.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.AiAgentDashboardBundle
import tools.automatis.aiagentdashboard.AiAgentDashboardCoroutineScope
import tools.automatis.aiagentdashboard.HarnessMarkIcon
import tools.automatis.aiagentdashboard.HarnessMarks
import tools.automatis.aiagentdashboard.TerminalTarget
import tools.automatis.aiagentdashboard.harness.Harness
import tools.automatis.aiagentdashboard.history.AgentSession
import tools.automatis.aiagentdashboard.history.Running
import tools.automatis.aiagentdashboard.model.AiAgentDashboardModel
import tools.automatis.aiagentdashboard.notification.SessionNotes
import java.time.Duration
import java.time.Instant

/**
 * One session of the history in the menu of a project. A click on a session that does not run opens it in a new terminal tab, see
 * [AiAgentDashboardModel.openSession], with the window of its project brought to the front. A click on a session that a terminal of this IDE
 * holds goes to that terminal, as Switch to Terminal does. A session that runs outside this IDE is greyed out, with the hint, and does
 * nothing: a second copy of a running agent in the same session would break it.
 *
 * The menu shows the state of the last look at the stores, which can be old, so a click decides by the state at the moment of the click, which
 * [recheck] reads off the event dispatch thread: a session that runs in a terminal of this IDE now goes to that terminal, one that runs outside
 * is not opened and the user is told with the text of the hint, and only a session that does not run is opened. A session that is being opened
 * already (its tab waits for the prompt) is not opened a second time.
 *
 * In the menu of a terminal ([terminal] is not null) a session that does not run is resumed in that terminal, which takes the focus, when the
 * terminal is at an empty prompt and its shell is in the folder of the session, see [AiAgentDashboardModel.openSessionIn]; in any other case
 * at the moment of the click it is opened in a new tab as in the menu of the project, and nothing is typed into a running program.
 *
 * The text is the title, the agent when [withAgent] says so, and how long ago it was: in Recently Closed ([withAgent] is true) a session that
 * was closed in this run of the IDE counts from its closing, see [AgentSession.closedAt], so that the first item is the newest one; in the
 * submenu of an agent, and for any other session, from its last activity, see [SessionAge]. The icon is the mark of the harness. The title comes
 * from a file of the agent, so it is shown as it is, never as a mnemonic.
 *
 * The instances are made by the menu for each time it opens, and are not registered.
 *
 * @param projectId the id of the project whose menu lists the session
 * @param terminal the terminal whose menu lists the session, or null for the menu of the project
 * @param focus goes to the terminal of the project, the model's by default
 * @param recheck the state of the session at the moment of the click, the model's by default
 * @param tell tells the user that the session runs outside this IDE, with the title of the session
 * @param open opens the session in the project, the model's by default
 * @param launch runs the opening on the event dispatch thread, in the context of no modal dialog
 * @param now the time, to tell how long ago the session was active
 */
internal class OpenSessionAction(
    private val projectId: String,
    private val session: AgentSession,
    private val withAgent: Boolean,
    private val terminal: TerminalTarget? = null,
    private val focus: (projectId: String, terminalId: String) -> Unit = { project, terminal ->
        service<AiAgentDashboardModel>().focusTerminal(project, terminal)
    },
    private val recheck: suspend (projectId: String, session: AgentSession) -> AgentSession = { project, session ->
        service<AiAgentDashboardModel>().recheckSession(project, session)
    },
    private val tell: (projectId: String, title: String) -> Unit = SessionNotes::runsOutside,
    private val open: suspend (projectId: String, session: AgentSession) -> Boolean = { project, session ->
        if (terminal != null) {
            service<AiAgentDashboardModel>().openSessionIn(terminal, session)
        } else {
            service<AiAgentDashboardModel>().openSession(project, session)
        }
    },
    private val launch: (block: suspend () -> Unit) -> Unit = { block ->
        service<AiAgentDashboardCoroutineScope>().scope.launch(Dispatchers.EDT + ModalityState.nonModal().asContextElement()) { block() }
    },
    private val now: () -> Instant = Instant::now,
) : AnAction(),
    DumbAware {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val harness = SessionAge.harnessOf(session.harnessId)
        val closedAt = session.closedAt?.takeIf { withAgent }
        val age = SessionAge.of(closedAt?.let { Instant.ofEpochMilli(it) } ?: session.lastActive, now())
        val text =
            if (withAgent) {
                AiAgentDashboardBundle.message("aiAgentDashboard.session.item", session.title, SessionAge.shortName(harness), age)
            } else {
                AiAgentDashboardBundle.message("aiAgentDashboard.session.itemInAgentMenu", session.title, age)
            }
        val presentation = e.presentation
        // The title is text of a file, so no letter of it is a mnemonic.
        presentation.setText(text, false)
        presentation.icon = HarnessMarkIcon(HarnessMarks.icon(harness))
        presentation.isVisible = true
        presentation.isEnabled = session.running != Running.OUTSIDE
        presentation.description =
            when (session.running) {
                Running.OUTSIDE -> {
                    AiAgentDashboardBundle.message("aiAgentDashboard.session.runningOutside")
                }

                Running.HERE -> {
                    AiAgentDashboardBundle.message("aiAgentDashboard.session.runningHere")
                }

                else -> {
                    AiAgentDashboardBundle.message(
                        if (terminal != null) "aiAgentDashboard.session.open.inTerminal" else "aiAgentDashboard.session.open",
                    )
                }
            }
    }

    override fun actionPerformed(e: AnActionEvent) {
        // A session that was greyed out cannot be clicked, and nothing is done for one that could be.
        if (session.running == Running.OUTSIDE) return
        launch {
            val now = recheck(projectId, session)
            when (now.running) {
                Running.OUTSIDE -> tell(projectId, session.title)
                Running.HERE -> now.terminalId?.let { focus(projectId, it) }
                Running.NO, Running.UNKNOWN -> open(projectId, now)
            }
        }
    }
}

/** How a session is named in the menu: the agent as the menu says it, and how long ago the session was active. */
internal object SessionAge {
    private const val MINUTE = 60L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR
    private const val WEEK = 7 * DAY

    /**
     * How long ago the session was active, as the menu shows it: `now` for less than a minute, then whole minutes (`12m`), hours (`2h`), days
     * (`1d`) and weeks (`3w`), always the largest unit that fits. A time in the future is `now`.
     */
    fun of(
        lastActive: Instant,
        now: Instant,
    ): String {
        val seconds = Duration.between(lastActive, now).seconds
        return when {
            seconds < MINUTE -> AiAgentDashboardBundle.message("aiAgentDashboard.session.age.now")
            seconds < HOUR -> AiAgentDashboardBundle.message("aiAgentDashboard.session.age.minutes", seconds / MINUTE)
            seconds < DAY -> AiAgentDashboardBundle.message("aiAgentDashboard.session.age.hours", seconds / HOUR)
            seconds < WEEK -> AiAgentDashboardBundle.message("aiAgentDashboard.session.age.days", seconds / DAY)
            else -> AiAgentDashboardBundle.message("aiAgentDashboard.session.age.weeks", seconds / WEEK)
        }
    }

    /** The harness of the catalogue with that id; an id that it does not know is a harness named by the id, with the mark of an unknown one. */
    fun harnessOf(harnessId: String): Harness =
        tools.automatis.aiagentdashboard.harness.harnessCatalogue
            .firstOrNull { it.harness.id == harnessId }
            ?.harness ?: Harness(harnessId, harnessId)

    /** The name of the agent at the end of an item: the first word of its product name, `Claude` for Claude Code and `Kimi` for Kimi Code. */
    fun shortName(harness: Harness): String = harness.productName.substringBefore(' ')
}
