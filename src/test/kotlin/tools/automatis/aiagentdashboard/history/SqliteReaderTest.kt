package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/** The read-only access to the SQLite databases of the agents. */
class SqliteReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val reader = SqliteReader()

    private fun database(sql: String): Path {
        val db = folder.root.toPath().resolve("store.db")
        SqliteFixtures.run(db, sql)
        return db
    }

    private fun names(db: Path): List<String>? = reader.query(db, "SELECT name FROM t ORDER BY id", emptyList()) { it.string("name") ?: "" }

    @Test
    fun readsRowsWithTextAndNumbers() {
        val db = database("CREATE TABLE t(id INTEGER, name TEXT); INSERT INTO t VALUES (1, 'one'), (2, NULL);")
        val rows = reader.query(db, "SELECT id, name FROM t ORDER BY id", emptyList()) { it.long("id") to it.string("name") }
        assertEquals(listOf(1L to "one", 2L to null), rows)
    }

    @Test
    fun valuesAreBoundAsLiteralsAndCannotChangeTheStatement() {
        val db = database("CREATE TABLE t(id INTEGER, name TEXT); INSERT INTO t VALUES (1, 'it''s'), (2, 'b');")
        val hostile = "x'; DROP TABLE t; --"
        assertEquals(emptyList<String>(), reader.query(db, "SELECT name FROM t WHERE name = ?", listOf(hostile)) { it.string("name") })
        assertEquals(listOf("it's"), reader.query(db, "SELECT name FROM t WHERE name = ?", listOf("it's")) { it.string("name") })
        assertEquals(listOf("b"), reader.query(db, "SELECT name FROM t WHERE id = ?", listOf(2)) { it.string("name") })
        assertEquals(listOf("it's", "b"), names(db))
    }

    @Test
    fun aStatementThatFailsGivesNull() {
        val db = database("CREATE TABLE t(id INTEGER, name TEXT);")
        assertNull(reader.query(db, "SELECT nothing FROM missing", emptyList()) { it.string("nothing") })
        assertNull(reader.query(db, "SELECT name FROM t WHERE id = ?", emptyList()) { it.string("name") })
    }

    @Test
    fun aMissingOrBrokenFileGivesNull() {
        SqliteFixtures.requireProgram()
        assertNull(names(folder.root.toPath().resolve("absent.db")))
        val broken = folder.root.toPath().resolve("broken.db")
        Files.writeString(broken, "this is not a database, just text that is long enough to be a page".repeat(100))
        assertNull(names(broken))
    }

    @Test
    fun withoutTheProgramThereIsNoAnswer() {
        val db = database("CREATE TABLE t(id INTEGER, name TEXT);")
        assertNull(SqliteReader(executable = null).query(db, "SELECT 1", emptyList()) { it.long("1") })
    }

    @Test
    fun aPathWithSpecialCharactersIsOpened() {
        SqliteFixtures.requireProgram()
        val directory = Files.createDirectory(folder.root.toPath().resolve("a b?c#d%e"))
        val db = directory.resolve("store.db")
        SqliteFixtures.run(db, "CREATE TABLE t(id INTEGER, name TEXT); INSERT INTO t VALUES (1, 'x');")
        assertEquals(listOf("x"), names(db))
    }

    @Test
    fun aDatabaseInWalModeWithoutSharedMemoryFileIsRead() {
        // The case of Antigravity when it does not run: the file says WAL, and the -wal and -shm files are gone.
        val db = database("PRAGMA journal_mode=WAL; CREATE TABLE t(id INTEGER, name TEXT); INSERT INTO t VALUES (1, 'wal');")
        Files.deleteIfExists(Path.of("$db-shm"))
        Files.deleteIfExists(Path.of("$db-wal"))
        assertEquals(listOf("wal"), names(db))
    }

    @Test
    fun rowsThatAreStillOnlyInTheWalAreSeen() {
        // The case of Codex while it runs: the newest thread is in the log and not yet in the main file.
        val program = SqliteFixtures.requireProgram()
        val db = folder.root.toPath().resolve("live.db")
        val writer = ProcessBuilder(program.toString(), db.toString()).redirectErrorStream(true).start()
        try {
            writer.outputStream.write(
                (
                    "PRAGMA journal_mode=WAL; PRAGMA wal_autocheckpoint=0; CREATE TABLE t(id INTEGER, name TEXT);" +
                        " INSERT INTO t VALUES (1, 'in the log');\n.print ready\n"
                ).toByteArray(),
            )
            writer.outputStream.flush()
            val seen = StringBuilder()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!seen.contains("ready") && System.nanoTime() < deadline) {
                if (writer.inputStream.available() > 0) seen.append(writer.inputStream.read().toChar()) else Thread.sleep(20)
            }
            assertEquals(true, seen.contains("ready"))
            assertEquals(true, Files.size(Path.of("$db-wal")) > 0)
            assertEquals(listOf("in the log"), names(db))
        } finally {
            writer.destroyForcibly()
        }
    }

    @Test
    fun aQueryThatRunsTooLongIsStopped() {
        val db = database("CREATE TABLE t(id INTEGER, name TEXT);")
        val slow = SqliteReader(timeout = Duration.ofMillis(300))
        val started = System.nanoTime()
        val rows =
            slow.query(
                db,
                "WITH RECURSIVE c(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM c) SELECT count(*) AS n FROM c",
                emptyList(),
            ) { it.long("n") }
        assertNull(rows)
        assertEquals(true, Duration.ofNanos(System.nanoTime() - started) < Duration.ofSeconds(5))
    }
}
