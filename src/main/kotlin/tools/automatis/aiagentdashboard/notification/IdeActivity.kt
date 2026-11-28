package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationActivationListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.wm.IdeFrame
import com.intellij.util.messages.MessageBus

/** When the IDE becomes the active application of the system. The seam of the notifier. */
internal interface IdeActivity {
    /** Calls [listener] on the event dispatch thread each time the IDE becomes active, until [parent] is disposed. */
    fun onActivated(
        parent: Disposable,
        listener: () -> Unit,
    )
}

/**
 * The activation of the IDE as the platform reports it. The platform clears the badge of the Dock icon in its own listener of the
 * same topic when the IDE becomes active, and the order of the listeners is not defined, so [onActivated] calls the listener later,
 * in a task of the event dispatch thread, after both listeners ran.
 */
internal class ApplicationIdeActivity(
    private val messageBus: MessageBus = ApplicationManager.getApplication().messageBus,
) : IdeActivity {
    override fun onActivated(
        parent: Disposable,
        listener: () -> Unit,
    ) {
        // Any modality: the number must come back while a modal dialog is open too.
        messageBus.connect(parent).subscribe(
            ApplicationActivationListener.TOPIC,
            object : ApplicationActivationListener {
                override fun applicationActivated(ideFrame: IdeFrame) =
                    ApplicationManager.getApplication().invokeLater(listener, ModalityState.any())
            },
        )
    }
}
