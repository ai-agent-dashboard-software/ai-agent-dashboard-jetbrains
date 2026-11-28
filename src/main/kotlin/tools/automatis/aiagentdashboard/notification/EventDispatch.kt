package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import java.awt.EventQueue

/**
 * Runs [task] on the event dispatch thread: at once when the caller is on it, otherwise as a task of the IDE queue that has the
 * modality [modality]. The caller says which modality the task needs, see [WaitingTerminalNotifier].
 */
internal fun runOnEventDispatchThread(
    modality: ModalityState,
    task: () -> Unit,
) {
    if (EventQueue.isDispatchThread()) task() else ApplicationManager.getApplication().invokeLater(task, modality)
}
