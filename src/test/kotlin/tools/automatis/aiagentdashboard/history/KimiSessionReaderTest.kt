package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

/** The sessions of Kimi Code, read from fixtures of its session directories. */
class KimiSessionReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home: Path by lazy { folder.root.toPath().toRealPath() }
    private val kimi: Path by lazy { Files.createDirectories(home.resolve(".kimi-code")) }
    private val project: Path by lazy { Files.createDirectories(home.resolve("work").resolve("My Project_2")) }
    private val alive = mutableSetOf<Long>()
    private val marks = mutableListOf<Pair<Long, Instant?>>()
    private val reader by lazy {
        KimiSessionReader(
            home,
            object : ProcessLiveness {
                override fun isAlive(
                    pid: Long,
                    startedAt: Instant?,
                ) = pid in alive

                override fun isAliveAt(
                    pid: Long,
                    markedAt: Instant,
                ): Boolean {
                    marks += pid to markedAt
                    return pid in alive
                }
            },
        )
    }

    private fun id(n: Int) = "session_6050b074-4318-4e28-801c-%012d".format(n)

    private fun hash(path: Path) =
        MessageDigest
            .getInstance("SHA-256")
            .digest(path.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(12)

    private fun json(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun session(
        n: Int,
        title: String = "",
        lastPrompt: String? = null,
        archived: Boolean = false,
        updatedAt: Long = 1_796_000_000_000L + n * 1000,
        cwd: Path = project,
        directory: String = "wd_my-project_2_${hash(cwd)}",
    ): Path {
        val dir = Files.createDirectories(kimi.resolve("sessions").resolve(directory).resolve(id(n)))
        Files.writeString(
            dir.resolve("state.json"),
            """{"id":"${id(n)}","cwd":${json(cwd.toString())},"archived":$archived,"title":${json(title)},""" +
                (lastPrompt?.let { """"lastPrompt":${json(it)},""" } ?: "") + """"updatedAt":$updatedAt,"createdAt":1,"version":1}""",
        )
        return dir
    }

    private fun lock(
        n: Int,
        text: String,
    ) {
        Files.writeString(Files.createDirectories(kimi.resolve("locks").resolve("sessions")).resolve("${id(n)}.lock"), text)
    }

    @Test
    fun findsFolderDirectoryByHash() {
        session(1, title = "one")
        session(2, title = "two")
        session(3, title = "other folder", cwd = home.resolve("work").resolve("elsewhere"))
        val sessions = reader.sessions(project, 10)
        assertEquals(listOf(id(2), id(1)), sessions.map { it.sessionId })
        assertEquals(listOf("two", "one"), sessions.map { it.title })
        assertEquals(Instant.ofEpochMilli(1_796_000_002_000L), sessions.first().lastActive)
        assertEquals(listOf("kimi-code"), sessions.map { it.harnessId }.distinct())
        assertEquals(project, sessions.first().directory)
    }

    @Test
    fun aDirectoryOfTheHashWithAnotherFolderInItIsNotListed() {
        session(1, title = "belongs elsewhere", cwd = home.resolve("work").resolve("elsewhere"), directory = "wd_x_${hash(project)}")
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun hidesArchivedAndEmpty() {
        session(1, title = "shown")
        session(2, title = "archived", archived = true)
        session(3, title = "", lastPrompt = null)
        session(4, title = "  ", lastPrompt = "\n")
        assertEquals(listOf(id(1)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun titleThenLastPrompt() {
        session(1, title = "the title", lastPrompt = "the prompt")
        session(2, title = "", lastPrompt = "the\nprompt")
        val titles = reader.sessions(project, 10).associate { it.sessionId to it.title }
        assertEquals("the title", titles[id(1)])
        assertEquals("the prompt", titles[id(2)])
    }

    @Test
    fun liveFromLockFile() {
        session(1, title = "running")
        session(2, title = "lock of a dead process")
        session(3, title = "no lock")
        lock(1, """{"pid":111,"startedAt":1796000000000}""")
        lock(2, """{"pid":222,"startedAt":"2026-12-02T10:00:00Z"}""")
        alive += 111
        val byId = reader.sessions(project, 10).associateBy { it.sessionId }
        assertEquals(true, byId.getValue(id(1)).live)
        assertEquals(111L, byId.getValue(id(1)).pid)
        assertEquals(false, byId.getValue(id(2)).live)
        assertNull(byId.getValue(id(2)).pid)
        assertEquals(false, byId.getValue(id(3)).live)
        assertTrue(marks.contains(111L to Instant.ofEpochMilli(1_796_000_000_000L)))
        assertTrue(marks.contains(222L to Instant.parse("2026-12-02T10:00:00Z")))
    }

    @Test
    fun withoutTheDirectoryOfLocksLiveIsUnknown() {
        session(1, title = "one")
        assertNull(reader.sessions(project, 10).single().live)
    }

    @Test
    fun aDirectoryThatIsNoSessionIdIsDropped() {
        session(1, title = "good")
        val bad = Files.createDirectories(kimi.resolve("sessions").resolve("wd_my-project_2_${hash(project)}").resolve("session_x; rm -rf"))
        Files.writeString(bad.resolve("state.json"), """{"cwd":${json(project.toString())},"title":"bad","updatedAt":1}""")
        val bare =
            Files.createDirectories(
                kimi.resolve("sessions").resolve("wd_my-project_2_${hash(project)}").resolve("6050b074-4318-4e28-801c-000000000009"),
            )
        Files.writeString(bare.resolve("state.json"), """{"cwd":${json(project.toString())},"title":"no prefix","updatedAt":1}""")
        assertEquals(listOf("good"), reader.sessions(project, 10).map { it.title })
    }

    @Test
    fun theLimitKeepsTheNewest() {
        (1..30).forEach { session(it, title = "t$it") }
        assertEquals((30 downTo 11).map { "t$it" }, reader.sessions(project, 20).map { it.title })
    }

    @Test
    fun noStoreGivesEmpty() {
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun aMalformedStoreGivesEmpty() {
        session(1, title = "good")
        val directory = kimi.resolve("sessions").resolve("wd_my-project_2_${hash(project)}")
        val broken = Files.createDirectories(directory.resolve(id(2)))
        Files.write(broken.resolve("state.json"), byteArrayOf(0x7B, -1, -2, 0x22))
        val wrongTypes = Files.createDirectories(directory.resolve(id(3)))
        Files.writeString(wrongTypes.resolve("state.json"), """{"cwd":5,"title":["x"],"updatedAt":"late","archived":"yes"}""")
        val noFile = Files.createDirectories(directory.resolve(id(4)))
        assertTrue(Files.isDirectory(noFile))
        assertEquals(listOf("good"), reader.sessions(project, 10).map { it.title })
        Files.writeString(directory.resolve(id(1)).resolve("state.json"), "[1,2]")
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun aLargeStoreIsReadAtOnce() {
        (1..2000).forEach { session(it, title = "t$it", lastPrompt = "p".repeat(300)) }
        val started = System.nanoTime()
        val sessions = reader.sessions(project, 20)
        val took = Duration.ofNanos(System.nanoTime() - started)
        assertEquals(20, sessions.size)
        assertTrue("took $took", took < Duration.ofSeconds(2))
    }
}
