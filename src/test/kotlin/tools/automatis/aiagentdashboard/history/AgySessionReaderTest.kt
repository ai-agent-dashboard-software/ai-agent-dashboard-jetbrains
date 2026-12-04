package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/** The conversations of Antigravity, read from a fixture of its summary database. */
class AgySessionReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home: Path by lazy { folder.root.toPath() }
    private val project: Path by lazy { Files.createDirectory(home.resolve("my project")) }
    private val reader by lazy { AgySessionReader(home) }

    private fun id(n: Int) = "f2a9dcb9-3b6b-4b01-9410-%012d".format(n)

    private val schema =
        """
        CREATE TABLE `conversation_summaries` (`conversation_id` text, `title` text NOT NULL DEFAULT "",
            `preview` text NOT NULL DEFAULT "", `last_modified_time` datetime NOT NULL, `workspace_uris` text NOT NULL,
            `parent_conversation_id` text NOT NULL DEFAULT "", `nesting_depth` integer NOT NULL DEFAULT 0);
        """.trimIndent()

    private fun database(insert: String = "") {
        val directory = Files.createDirectories(home.resolve(".gemini").resolve("antigravity-cli"))
        SqliteFixtures.run(directory.resolve("conversation_summaries.db"), schema + "\n" + insert)
    }

    private val workspace get() = """["file://$home/my%20project"]"""

    private fun conversation(
        n: Int,
        title: String = "",
        preview: String = "",
        at: String = "2026-12-02 22:4$n:01.684676+00:00",
        workspace: String = this.workspace,
        parent: String = "",
        depth: Int = 0,
    ): String {
        fun text(value: String) = "'" + value.replace("'", "''") + "'"
        return "INSERT INTO conversation_summaries VALUES (${text(id(n))}, ${text(title)}, ${text(preview)}, ${text(at)}, " +
            "${text(workspace)}, ${text(parent)}, $depth);\n"
    }

    @Test
    fun matchesWorkspaceUri() {
        database(
            conversation(1, title = "old") + conversation(3, title = "newest") + conversation(2, title = "middle") +
                conversation(4, title = "elsewhere", workspace = """["file:///somewhere/else"]""") +
                conversation(5, title = "two folders", workspace = """["file://$home/my%20project","file:///x"]"""),
        )
        val sessions = reader.sessions(project, 10)
        assertEquals(listOf("newest", "middle", "old"), sessions.map { it.title })
        assertEquals(listOf(id(3), id(2), id(1)), sessions.map { it.sessionId })
        assertEquals(Instant.parse("2026-12-02T22:43:01.684676Z"), sessions.first().lastActive)
        assertEquals("antigravity-cli", sessions.first().harnessId)
        assertEquals(project, sessions.first().directory)
    }

    @Test
    fun theNewestOfAFolderWithManyConversationsAreRead() {
        // Together the texts of the folder are larger than the largest answer that is read.
        database(
            "WITH RECURSIVE n(i) AS (SELECT 0 UNION ALL SELECT i + 1 FROM n WHERE i < 29999) " +
                "INSERT INTO conversation_summaries SELECT printf('f2a9dcb9-3b6b-4b01-9410-%012d', i), " +
                "printf('%05d ', i) || hex(zeroblob(200)), hex(zeroblob(200)), " +
                "strftime('%Y-%m-%d %H:%M:%S', 1750000000 + i * 60, 'unixepoch') || '.5+00:00', '$workspace', '', 0 FROM n;\n",
        )
        val sessions = reader.sessions(project, 20)
        assertEquals((29999 downTo 29980).map(::id), sessions.map { it.sessionId })
    }

    // The store percent-encodes a space (checked on a real store). No real store had a path with letters beyond ASCII, so both ways to write
    // them are matched: the letters as they are, and their UTF-8 bytes percent-encoded, which is how URL libraries write a path.
    @Test
    fun aFolderWithLettersBeyondAsciiMatchesBothSpellingsOfItsUri() {
        val unicode = Files.createDirectory(home.resolve("проєкт café"))
        database(
            conversation(1, title = "raw", workspace = """["file://$home/проєкт%20café"]""") +
                conversation(
                    2,
                    title = "encoded",
                    workspace = """["file://$home/%D0%BF%D1%80%D0%BE%D1%94%D0%BA%D1%82%20caf%C3%A9"]""",
                ) +
                conversation(3, title = "elsewhere", workspace = """["file://$home/other"]"""),
        )

        assertEquals(listOf("encoded", "raw"), reader.sessions(unicode, 10).map { it.title }.sorted())
    }

    @Test
    fun hidesChildConversations() {
        database(
            conversation(1, title = "shown") +
                conversation(2, title = "child", parent = id(1)) +
                conversation(3, title = "nested", depth = 1) +
                conversation(4, title = "", preview = ""),
        )
        assertEquals(listOf("shown"), reader.sessions(project, 10).map { it.title })
    }

    @Test
    fun titleFallsBackToPreview() {
        database(conversation(1, title = "the title", preview = "the preview") + conversation(2, title = "", preview = "the\npreview"))
        assertEquals(listOf("the preview", "the title"), reader.sessions(project, 10).map { it.title })
    }

    @Test
    fun liveIsUnknown() {
        database(conversation(1, title = "one"))
        val session = reader.sessions(project, 10).single()
        assertNull(session.live)
        assertNull(session.pid)
    }

    @Test
    fun timesOfDifferentLengthAreOrderedByTheirValue() {
        database(
            conversation(1, title = "shorter fraction", at = "2026-12-02 22:47:01.9+00:00") +
                conversation(2, title = "longer fraction", at = "2026-12-02 22:47:01.123456+00:00") +
                conversation(3, title = "bad time", at = "yesterday"),
        )
        assertEquals(listOf("shorter fraction", "longer fraction"), reader.sessions(project, 10).map { it.title })
    }

    @Test
    fun aMissingTableOrFileGivesEmpty() {
        SqliteFixtures.requireProgram()
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
        val directory = Files.createDirectories(home.resolve(".gemini").resolve("antigravity-cli"))
        SqliteFixtures.run(directory.resolve("conversation_summaries.db"), "CREATE TABLE other(id TEXT);")
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun aDatabaseInWalModeThatNobodyHoldsIsRead() {
        database("PRAGMA journal_mode=WAL;\n" + conversation(1, title = "wal"))
        val directory = home.resolve(".gemini").resolve("antigravity-cli")
        Files.deleteIfExists(directory.resolve("conversation_summaries.db-shm"))
        Files.deleteIfExists(directory.resolve("conversation_summaries.db-wal"))
        assertEquals(listOf("wal"), reader.sessions(project, 10).map { it.title })
    }
}
