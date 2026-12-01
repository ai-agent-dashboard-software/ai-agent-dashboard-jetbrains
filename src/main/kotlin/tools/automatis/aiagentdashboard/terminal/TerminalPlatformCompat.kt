package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.project.Project
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTab
import com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManager
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentManager
import com.intellij.ui.content.ContentManagerListener
import java.lang.reflect.InvocationTargetException

// The places where the terminal plugin and the content manager of the platform differ between IDE 2026.1 (261) and the later releases. The
// plugin is compiled against 2026.1, so every member here either exists in all supported IDEs or is looked up at run time.

// 2026.2 and later: `Content.getTerminalTab()` reads the tab from the user data of the content, and never creates anything. It is looked up at
// run time because 2026.1 has no such function. There `TerminalToolWindowTabsManager.tabs` is a plain list; in 2026.2 and later `tabs` asks
// the tool window for its content manager, which creates the content of the Terminal tool window, and the source must never do that.
private val contentTabGetter =
    runCatching {
        Class
            .forName(
                "com.intellij.terminal.frontend.toolwindow.TerminalToolWindowTabsManagerKt",
            ).getMethod("getTerminalTab", Content::class.java)
    }.getOrNull()

/**
 * Whether the tabs of the terminals are found by the list of the tab manager only. In 2026.1 the tabs of a split pane are in no list of
 * contents that the tool window gives (`contentsRecursively` of its content manager lacks them, and the content manager gets no event for
 * them), so only `TerminalToolWindowTabsManager.tabs` has them all, in the order in which the IDE created them and restores them. From
 * 2026.2 the lookup of a content is `getTerminalTab`, and the contents of the tool window include its split panes.
 */
internal val tabsOnlyInTabManager: Boolean get() = contentTabGetter == null

/** The terminal tab of a content of the Terminal tool window, or null. */
internal fun Content.terminalTab(project: Project): TerminalToolWindowTab? {
    val getter = contentTabGetter
    if (getter != null) {
        try {
            return getter.invoke(null, this) as TerminalToolWindowTab?
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
    }
    return TerminalToolWindowTabsManager.getInstance(project).tabs.firstOrNull { it.content === this }
}

private val recursiveAdd = recursiveMethod("addRecursiveContentManagerListener")
private val recursiveRemove = recursiveMethod("removeRecursiveContentManagerListener")

private fun recursiveMethod(name: String) =
    runCatching { ContentManager::class.java.getMethod(name, ContentManagerListener::class.java) }.getOrNull()

private fun ContentManager.invokeOrElse(
    method: java.lang.reflect.Method?,
    listener: ContentManagerListener,
    fallback: () -> Unit,
) {
    if (method == null) {
        fallback()
        return
    }
    try {
        method.invoke(this, listener)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }
}

/** Listens to the contents of the manager and of its split panes. Before 2026.2 the platform has no such listener: only the manager itself is heard. */
internal fun ContentManager.addRecursiveListener(listener: ContentManagerListener) =
    invokeOrElse(recursiveAdd, listener) { addContentManagerListener(listener) }

internal fun ContentManager.removeRecursiveListener(listener: ContentManagerListener) =
    invokeOrElse(recursiveRemove, listener) { removeContentManagerListener(listener) }
