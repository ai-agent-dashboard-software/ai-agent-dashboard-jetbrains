package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.IdeFocusManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tools.automatis.aiagentdashboard.model.AiAgentDashboardExpansionState
import tools.automatis.aiagentdashboard.model.SavedNode
import java.awt.Component
import java.awt.KeyboardFocusManager

/** The layout of one project in the state of the plugin. [state] is looked up at each call, so that a service that ends holds no state. */
internal class StateLayoutStore(
    private val projectId: String,
    private val state: () -> AiAgentDashboardExpansionState,
) : LayoutStore {
    override fun load(): SavedNode? = state().terminalLayout(projectId)

    override fun save(layout: SavedNode?) = state().setTerminalLayout(projectId, layout)
}

/**
 * The mark of a project that this run of the IDE decided its layout. It sits on the object of the project, so it ends with the project: a project that
 * is closed and opened again is a new object, whatever happened to the plugin meanwhile. The key is found by its name, because every load of the plugin
 * makes its own key objects, and the value is a flag of the platform's own class: the mark holds nothing of the plugin, so it does not keep the plugin
 * in memory after an update, and the next version of the plugin that is loaded into the running IDE finds it.
 */
internal class ProjectLayoutRun(
    private val project: Project,
) : LayoutRun {
    // The key of an earlier load of the plugin has a flag as its value too: the name is the plugin's own.
    @Suppress("UNCHECKED_CAST")
    private val key: Key<Boolean> get() = (Key.findKeyByName(KEY_NAME) as Key<Boolean>?) ?: Key.create(KEY_NAME)

    override fun started(): Boolean = project.getUserData(key) == true

    override fun start() {
        project.putUserData(key, true)
    }

    override fun clear() {
        project.putUserData(key, null)
    }

    internal companion object {
        const val KEY_NAME = "tools.automatis.aiagentdashboard.terminalLayoutDecided"
    }
}

/** Runs the task of the timer on the event dispatch thread after the delay, as a job of the scope of the service, which ends with the service. */
internal class ScopeLayoutTimer(
    private val scope: CoroutineScope,
) : LayoutTimer {
    override fun after(
        millis: Long,
        task: () -> Unit,
    ): AutoCloseable {
        val job =
            scope.launch(Dispatchers.EDT + ModalityState.any().asContextElement()) {
                delay(millis)
                task()
            }
        return AutoCloseable { job.cancel() }
    }
}

/** The keyboard focus of the IDE. */
internal class IdeLayoutFocus(
    private val project: Project,
) : LayoutFocus {
    override fun owner(): Component? = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner

    override fun whenSettled(task: () -> Unit) {
        IdeFocusManager.getInstance(project).doWhenFocusSettlesDown(task, ModalityState.any())
    }

    override fun giveBack(
        before: Component,
        isTerminal: (Component) -> Boolean,
    ) {
        // The platform requests the focus for the tab that it selects, and a request is carried out later. When the requests are settled, the focus is
        // given back only if it is in a terminal, which is where the layout moved it: a focus that the user put anywhere else stays there.
        IdeFocusManager.getInstance(project).doWhenFocusSettlesDown(
            {
                val now = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
                if (!project.isDisposed && now != null && now !== before && isTerminal(now) && before.isShowing && before.isFocusable) {
                    LOG.debug("layout: the focus is given back to the component that had it")
                    IdeFocusManager.getInstance(project).requestFocus(before, true)
                } else {
                    LOG.debug("layout: the focus is left where it is")
                }
            },
            ModalityState.any(),
        )
    }

    private companion object {
        val LOG = logger<IdeLayoutFocus>()
    }
}

/** The log of the layout in the log of the IDE: debug lines for the steps, one info line for the result. */
internal object IdeLayoutLog : LayoutLog {
    private val LOG = logger<TerminalLayoutKeeper>()

    override fun debug(message: String) = LOG.debug(message)

    override fun info(message: String) = LOG.info(message)

    override fun warn(
        message: String,
        error: Throwable?,
    ) = LOG.warn(message, error)
}
