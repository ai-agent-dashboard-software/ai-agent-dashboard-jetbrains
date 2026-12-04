package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/** The sessions of Codex, read from a fixture of its thread database. */
class CodexSessionReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home: Path by lazy { folder.root.toPath() }
    private val project: Path by lazy { Files.createDirectory(home.resolve("project")) }
    private val reader by lazy { CodexSessionReader(home) }

    private fun id(n: Int) = "01a22f9d-e405-7ae0-8d7c-%012d".format(n)

    private val schema =
        """
        CREATE TABLE threads(
            id TEXT PRIMARY KEY, name TEXT, title TEXT NOT NULL DEFAULT '', first_user_message TEXT NOT NULL DEFAULT '',
            cwd TEXT NOT NULL, archived INTEGER NOT NULL DEFAULT 0, thread_source TEXT, source TEXT NOT NULL,
            updated_at INTEGER NOT NULL DEFAULT 0, updated_at_ms INTEGER
        );
        """.trimIndent()

    private fun database(
        insert: String = "",
        version: Int = 5,
    ) {
        val directory = Files.createDirectories(home.resolve(".codex"))
        SqliteFixtures.run(directory.resolve("state_$version.sqlite"), schema + "\n" + insert)
    }

    private fun thread(
        n: Int,
        cwd: Path = project,
        name: String? = null,
        title: String = "",
        first: String = "",
        archived: Int = 0,
        threadSource: String? = "user",
        source: String = "cli",
        at: Long = 1_796_000_000_000L + n * 1000,
    ): String {
        fun text(value: String?) = value?.let { "'" + it.replace("'", "''") + "'" } ?: "NULL"
        return "INSERT INTO threads(id, name, title, first_user_message, cwd, archived, thread_source, source, updated_at_ms) VALUES " +
            "('${id(n)}', ${text(name)}, ${text(title)}, ${text(first)}, ${text(cwd.toString())}, $archived, ${text(threadSource)}, " +
            "${text(source)}, $at);\n"
    }

    @Test
    fun listsUserThreadsOfTheFolderNewestFirst() {
        database(
            thread(1, name = "old") + thread(3, name = "newest") + thread(2, name = "middle") +
                thread(4, name = "elsewhere", cwd = home.resolve("other")),
        )
        val sessions = reader.sessions(project, 10)
        assertEquals(listOf("newest", "middle", "old"), sessions.map { it.title })
        assertEquals(listOf(id(3), id(2), id(1)), sessions.map { it.sessionId })
        assertEquals(Instant.ofEpochMilli(1_796_000_003_000L), sessions.first().lastActive)
        assertEquals(listOf("codex"), sessions.map { it.harnessId }.distinct())
        assertEquals(project, sessions.first().directory)
    }

    @Test
    fun hidesGuardianSubagentAutomationExecAndArchived() {
        database(
            thread(1, name = "shown") +
                thread(2, name = "guardian", threadSource = "guardian_review") +
                thread(3, name = "subagent", threadSource = "subagent") +
                thread(4, name = "automation", threadSource = "automation") +
                thread(5, name = "handoff", threadSource = "chatgpt_handoff") +
                thread(6, name = "exec", source = "exec") +
                thread(7, name = "archived", archived = 1) +
                thread(8, name = "old format cli", threadSource = null, source = "cli") +
                thread(9, name = "old format subagent", threadSource = null, source = """{"subagent":"review"}"""),
        )
        assertEquals(listOf("old format cli", "shown"), reader.sessions(project, 10).map { it.title })
    }

    @Test
    fun titleFallsBackToTitleThenFirstMessage() {
        database(
            thread(1, name = "the name", title = "the title", first = "the message") +
                thread(2, name = null, title = "the title", first = "the message") +
                thread(3, name = " ", title = "", first = "the\nmessage   text") +
                thread(4, name = null, title = "", first = "") +
                thread(5, name = null, title = "", first = "x".repeat(500)),
        )
        val titles = reader.sessions(project, 10).associate { it.sessionId to it.title }
        assertEquals("the name", titles[id(1)])
        assertEquals("the title", titles[id(2)])
        assertEquals("the message text", titles[id(3)])
        assertNull("a thread with no text at all is no session", titles[id(4)])
        assertEquals(MAX_TITLE_LENGTH, titles.getValue(id(5)).length)
        assertTrue(titles.getValue(id(5)).endsWith("…"))
    }

    @Test
    fun liveIsUnknown() {
        database(thread(1, name = "one"))
        val session = reader.sessions(project, 10).single()
        assertNull(session.live)
        assertNull(session.pid)
    }

    @Test
    fun theLimitKeepsTheNewest() {
        database((1..30).joinToString("") { thread(it, name = "t$it") })
        assertEquals((30 downTo 11).map { "t$it" }, reader.sessions(project, 20).map { it.title })
    }

    @Test
    fun aThreadWithAnIdOfAnotherShapeIsDropped() {
        database(
            thread(1, name = "good") +
                "INSERT INTO threads(id, name, cwd, source, thread_source, updated_at_ms) VALUES " +
                "('abc; rm -rf ~', 'bad', '$project', 'cli', 'user', 1796000099000);\n",
        )
        assertEquals(listOf("good"), reader.sessions(project, 10).map { it.title })
    }

    @Test
    fun theNewestDatabaseVersionIsRead() {
        database(thread(1, name = "five"), version = 5)
        database(thread(2, name = "six"), version = 6)
        assertEquals(listOf("six"), reader.sessions(project, 10).map { it.title })
    }

    @Test
    fun missingTableGivesEmpty() {
        val directory = Files.createDirectories(home.resolve(".codex"))
        SqliteFixtures.run(directory.resolve("state_5.sqlite"), "CREATE TABLE other(id TEXT);")
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun aChangedFormatGivesEmpty() {
        val directory = Files.createDirectories(home.resolve(".codex"))
        SqliteFixtures.run(directory.resolve("state_5.sqlite"), "CREATE TABLE threads(id TEXT, cwd TEXT);")
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
        Files.writeString(directory.resolve("state_5.sqlite"), "not a database at all, but a text".repeat(200))
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun noStoreGivesEmpty() {
        SqliteFixtures.requireProgram()
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun aLargeStoreIsReadAtOnce() {
        // 8 000 threads, as after a year of daily use, most of them of other folders and of subagents.
        database()
        val directory = home.resolve(".codex")
        SqliteFixtures.run(
            directory.resolve("state_5.sqlite"),
            """
            WITH RECURSIVE c(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM c WHERE n < 8000)
            INSERT INTO threads(id, name, title, first_user_message, cwd, thread_source, source, updated_at_ms)
            SELECT printf('01a22f9d-e405-7ae0-8d7c-%012d', n), NULL, 'title ' || n, 'first ' || n || ' ' || hex(randomblob(200)),
                   CASE WHEN n % 4 = 0 THEN '$project' ELSE '/elsewhere/' || (n % 50) END,
                   CASE WHEN n % 3 = 0 THEN 'guardian_review' ELSE 'user' END, 'cli', 1796000000000 + n
            FROM c;
            """.trimIndent(),
        )
        val started = System.nanoTime()
        val sessions = reader.sessions(project, 20)
        val took = Duration.ofNanos(System.nanoTime() - started)
        assertEquals(20, sessions.size)
        assertTrue("took $took", took < Duration.ofSeconds(2))
        assertEquals(sessions.sortedByDescending { it.lastActive }, sessions)
    }
}
