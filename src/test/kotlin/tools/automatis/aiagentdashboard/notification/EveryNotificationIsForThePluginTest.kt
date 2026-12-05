package tools.automatis.aiagentdashboard.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every notification of the plugin is made with `forPlugin`, which lets the plugin go at an update without a restart (#32, see [forPlugin]). A
 * notification that is made without it keeps the class loader of the plugin in memory through the timeline of the Notifications tool window, so this
 * test reads the sources: after each `createNotification(` of the plugin, up to the next one, there must be a call of `forPlugin(`, and the code must
 * use no other way to make a notification.
 */
class EveryNotificationIsForThePluginTest {
    private val sources: List<File> =
        File("src/main/kotlin")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .toList()

    @Test
    fun `the sources are found`() {
        assertTrue("${sources.size} source files", sources.size > 50)
        assertTrue(sources.any { it.name == "PluginNotifications.kt" })
    }

    @Test
    fun `every notification is made with forPlugin`() {
        val made = mutableListOf<String>()
        for (file in sources) {
            val text = file.readText()
            val starts = Regex("""\.createNotification\(""").findAll(text).map { it.range.first }.toList()
            for ((i, start) in starts.withIndex()) {
                val end = starts.getOrNull(i + 1) ?: text.length
                val statement = text.substring(start, end)
                made += "${file.name}@$start"
                assertTrue("${file.name}: a notification at $start is made without forPlugin", statement.contains(".forPlugin("))
            }
        }
        // The places that make notifications now: the waits, the restore (offer, result), the session notes (3) and the hooks (4).
        assertEquals(made.toString(), 10, made.size)
    }

    @Test
    fun `no other way to make or show a notification is used`() {
        val forbidden =
            listOf(
                Regex("""(?<![A-Za-z.])Notification\("""),
                Regex("""Notifications\.Bus"""),
                Regex("""(?<![A-Za-z])NotificationGroup\("""),
            )
        for (file in sources) {
            // The helper itself and the doc comments name them.
            val text =
                file
                    .readText()
                    .lines()
                    .filterNot {
                        it.trimStart().startsWith(
                            "*",
                        ) || it.trimStart().startsWith("//")
                    }.joinToString("\n")
            for (pattern in forbidden) assertTrue("${file.name} uses $pattern", !pattern.containsMatchIn(text))
        }
    }

    @Test
    fun `an action is made by forPlugin and not with the platform's own factories`() {
        for (file in sources.filter { it.name != "PluginNotifications.kt" }) {
            val text =
                file
                    .readText()
                    .lines()
                    .filterNot {
                        it.trimStart().startsWith(
                            "*",
                        ) || it.trimStart().startsWith("//")
                    }.joinToString("\n")
            assertTrue("${file.name} adds an action by hand", !Regex("""NotificationAction\.|\.addAction\(""").containsMatchIn(text))
        }
    }
}
