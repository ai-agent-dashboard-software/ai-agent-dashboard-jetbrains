package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime

/** The number that says whether the stores of an agent changed: it follows the files that the reader of the agent reads. */
class StoreStampsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home: Path by lazy { folder.root.toPath().toRealPath() }
    private val stamps by lazy { StoreStamps(home) }

    private fun write(
        relative: String,
        text: String = "x",
        seconds: Long = 1_000,
    ): Path {
        val file = home.resolve(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
        Files.setLastModifiedTime(file, FileTime.fromMillis(seconds * 1000))
        return file
    }

    @Test
    fun testAnyStoreIsTheFolderOfAnAgentInTheHome() {
        assertFalse(stamps.anyStore())

        Files.createDirectories(home.resolve(".gemini/antigravity-cli"))

        assertTrue(stamps.anyStore())
    }

    @Test
    fun testAFileThatIsNoFolderOfAStoreIsNoStore() {
        write(".claude")

        assertFalse(stamps.anyStore())
    }

    @Test
    fun testAnAgentWithoutStoresHasAStableStamp() {
        assertEquals(stamps.of("claude-code"), stamps.of("claude-code"))
        assertEquals(stamps.of("codex"), stamps.of("codex"))
    }

    @Test
    fun testAChangedFileChangesTheStampOfItsAgentOnly() {
        write(".claude/history.jsonl")
        write(".codex/state_5.sqlite")
        val claude = stamps.of("claude-code")
        val codex = stamps.of("codex")
        assertEquals(claude, stamps.of("claude-code"))

        write(".claude/history.jsonl", "xx", seconds = 2_000)

        assertNotEquals(claude, stamps.of("claude-code"))
        assertEquals(codex, stamps.of("codex"))
    }

    @Test
    fun testANewFileInAFolderOfTheStoreChangesTheStamp() {
        write(".claude/sessions/1.json")
        val before = stamps.of("claude-code")

        write(".claude/sessions/2.json")

        assertNotEquals(before, stamps.of("claude-code"))
    }

    @Test
    fun testTheWalFileOfADatabaseCounts() {
        write(".codex/state_5.sqlite")
        val before = stamps.of("codex")

        write(".codex/state_5.sqlite-wal")

        assertNotEquals(before, stamps.of("codex"))
    }

    @Test
    fun testEveryAgentWatchesItsStores() {
        val files =
            mapOf(
                "claude-code" to ".claude/history.jsonl",
                "codex" to ".codex/state_5.sqlite",
                "kimi-code" to ".kimi-code/locks/sessions/session_x.lock",
                "grok" to ".grok/active_sessions.json",
                "antigravity-cli" to ".gemini/antigravity-cli/conversation_summaries.db",
            )
        for ((harness, file) in files) {
            val before = stamps.of(harness)
            write(file)
            assertNotEquals(harness, before, stamps.of(harness))
        }
    }

    @Test
    fun testAnUnknownAgentHasNoStamp() {
        assertEquals(0L, stamps.of("gemini-cli"))
    }
}
