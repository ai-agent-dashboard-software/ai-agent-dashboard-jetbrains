package tools.automatis.aiagentdashboard.history

import org.junit.Assume
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Makes the database files of the reader tests with the same `sqlite3` program that the readers use. A system without the program
 * skips these tests, as the readers then give no sessions.
 */
internal object SqliteFixtures {
    fun requireProgram(): Path = SqliteReader.locate().also { Assume.assumeNotNull(it) }!!

    /** Runs [sql] on the database file [db], which is made if it is missing. */
    fun run(
        db: Path,
        sql: String,
    ) {
        val process =
            ProcessBuilder(requireProgram().toString(), db.toString())
                .redirectErrorStream(true)
                .start()
        process.outputStream.use { it.write(sql.toByteArray()) }
        val text = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0) { "sqlite3 failed: $text" }
    }
}
