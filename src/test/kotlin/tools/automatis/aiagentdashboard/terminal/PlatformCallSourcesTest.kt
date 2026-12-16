package tools.automatis.aiagentdashboard.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.name

/**
 * Fails when a new place of the plugin calls directly a method of the platform that selects or creates a terminal tab, or shows the Terminal tool
 * window, which builds the terminal on the stack of the caller. Such a call goes through [PlatformCall], where the method is named by a string.
 * It fails too for a read of `component` or `contentManager` of a tool window: they create the content manager, the decorator and the header of a tool window that is not
 * initialised yet, with the plugin on the stack, and the toolbar of the header keeps that stack for good, so the plugin cannot be unloaded. `contentManagerIfCreated` is the read that
 * creates nothing. (The panel of the plugin is excluded below: it fills its own tool window.)
 */
class PlatformCallSourcesTest {
    // The methods of the tab manager, the content manager and the tool window that build a terminal, and the ones that ask for the tool window.
    // The layout of the panes moves tabs between content managers (a removal selects another tab, and an addition can), and runs the action that
    // splits a pane, which selects a tab: those are listed too. The assignment `manager.selectedContent = content` is the Kotlin form of `setSelectedContent`.
    private val direct =
        Regex(
            """\.(setSelectedContent|setSelectedContentCB|createTab|activate|removeContent|addContent|invokeAction)\(|[tT]oolWindow\??\.show\(|\.selectedContent\s*=[^=]|[tT]oolWindow\??\.(component|contentManager)\b|getToolWindow\([^)]*\)\??\.(component|contentManager)\b""",
        )

    @Test
    fun theScanSeesEachFormOfTheCallsAndNotTheReads() {
        listOf(
            "manager.setSelectedContent(content, true)",
            "builder.createTab()",
            "toolWindow.activate(null)",
            "toolWindow?.show()",
            "manager.selectedContent = content",
            "source.removeContent(content, false)",
            "target.addContent(content, 2)",
            "ActionUtil.invokeAction(action, component, place, null, null)",
            "manager?.selectedContent=content",
            "toolWindow.component",
            "val manager = terminalToolWindow?.contentManager",
            "ToolWindowManager.getInstance(project).getToolWindow(TerminalToolWindowFactory.TOOL_WINDOW_ID)?.component",
            "ToolWindowManager.getInstance(project).getToolWindow(ID).contentManager.addContent(c)",
        ).forEach { assertTrue(it, direct.containsMatchIn(it)) }
        listOf(
            "val selected = manager.selectedContent",
            "if (manager.selectedContent == content) return",
            "manager.selectedContent !== selected",
            "toolWindow?.contentManagerIfCreated?.component",
            "val manager = toolWindow.contentManagerIfCreated",
            "ToolWindowManager.getInstance(project).getToolWindow(ID)?.contentManagerIfCreated",
            "toolWindow.isVisible",
        ).forEach { assertFalse(it, direct.containsMatchIn(it)) }
    }

    @Test
    fun noPlaceOfThePluginCallsAMethodThatBuildsATerminalDirectly() {
        val found =
            Files.walk(Path.of("src/main/kotlin")).use { files ->
                files
                    .filter { it.extension == "kt" }
                    // The panel of the plugin adds its own content to its own tool window, which builds no terminal.
                    .filter { it.name != "AiAgentDashboardToolWindowFactory.kt" }
                    .toList()
                    .flatMap { file ->
                        file.toFile().readLines().mapIndexedNotNull { index, line ->
                            val code = line.trim()
                            if (code.startsWith("*") || code.startsWith("//") || code.startsWith("/*")) return@mapIndexedNotNull null
                            if (direct.containsMatchIn(code)) "${file.name}:${index + 1}: $code" else null
                        }
                    }
            }

        assertEquals("go through PlatformCall", emptyList<String>(), found)
    }
}
