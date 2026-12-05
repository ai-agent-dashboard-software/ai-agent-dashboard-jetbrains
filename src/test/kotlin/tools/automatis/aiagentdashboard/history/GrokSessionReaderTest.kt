package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/** The sessions of Grok, read from fixtures of its session directories. */
class GrokSessionReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home: Path by lazy { folder.root.toPath().toRealPath() }
    private val grok: Path by lazy { Files.createDirectories(home.resolve(".grok")) }
    private val project: Path by lazy { Files.createDirectories(home.resolve("work").resolve("my project's (x)")) }
    private val seen = mutableListOf<Pair<Long, Instant?>>()
    private val alive = mutableSetOf<Long>()
    private val reader by lazy {
        GrokSessionReader(home) { pid, started ->
            seen += pid to started
            pid in alive
        }
    }

    private fun id(n: Int) = "01a21390-e013-7ea1-a40a-%012d".format(n)

    private fun json(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""

    // JavaScript leaves  - _ . ! ~ * ' ( )  as they are, and Java's encoder writes a space as + and `*` as it is.
    private fun encoded(path: Path) =
        URLEncoder
            .encode(
                path.toString(),
                Charsets.UTF_8,
            ).replace("+", "%20")
            .replace("%21", "!")
            .replace("%27", "'")
            .replace("%28", "(")
            .replace("%29", ")")
            .replace("%7E", "~")

    private fun session(
        n: Int,
        cwd: Path = project,
        generatedTitle: String? = null,
        summary: String? = null,
        kind: String? = null,
        messages: Int? = 2,
        lastActive: String? = "2026-11-25T16:4$n:55.721994Z",
        chat: List<String>? = null,
    ): Path {
        val directory = Files.createDirectories(grok.resolve("sessions").resolve(encoded(cwd)).resolve(id(n)))
        val fields =
            listOfNotNull(
                """"info":{"id":"${id(n)}","cwd":${json(cwd.toString())}}""",
                generatedTitle?.let { """"generated_title":${json(it)}""" },
                summary?.let { """"session_summary":${json(it)}""" },
                kind?.let { """"session_kind":${json(it)}""" },
                messages?.let { """"num_chat_messages":$it""" },
                lastActive?.let { """"last_active_at":${json(it)}""" },
                """"created_at":"2026-11-25T16:36:31.430576Z"""",
            )
        Files.writeString(directory.resolve("summary.json"), fields.joinToString(",", "{", "}"))
        chat?.let { Files.writeString(directory.resolve("chat_history.jsonl"), it.joinToString("\n", postfix = "\n")) }
        return directory
    }

    private fun active(text: String) = Files.writeString(grok.resolve("active_sessions.json"), text)

    @Test
    fun listsByEncodedFolder() {
        session(1, generatedTitle = "one")
        session(2, generatedTitle = "two")
        session(3, cwd = home.resolve("work").resolve("elsewhere"), generatedTitle = "elsewhere")
        val sessions = reader.sessions(project, 10)
        assertEquals(listOf("two", "one"), sessions.map { it.title })
        assertEquals(listOf(id(2), id(1)), sessions.map { it.sessionId })
        assertEquals(Instant.parse("2026-11-25T16:42:55.721994Z"), sessions.first().lastActive)
        assertEquals(listOf("grok"), sessions.map { it.harnessId }.distinct())
        assertEquals(project, sessions.first().directory)
    }

    @Test
    fun hidesHeadlessSubagentAndEmpty() {
        session(1, generatedTitle = "shown")
        session(2, generatedTitle = "headless", kind = "headless")
        session(3, generatedTitle = "subagent", kind = "subagent")
        session(4, generatedTitle = "resume", kind = "subagent_resume")
        session(5, generatedTitle = "no messages", messages = 0)
        session(6, generatedTitle = "an unknown kind stays", kind = "interactive")
        assertEquals(listOf("an unknown kind stays", "shown"), reader.sessions(project, 10).map { it.title }.sorted())
    }

    @Test
    fun titleFallbacks() {
        session(1, generatedTitle = "generated", summary = "summary")
        session(2, generatedTitle = "", summary = "the summary")
        session(
            3,
            chat =
                listOf(
                    """{"type":"system","content":"You are Grok"}""",
                    """{"type":"user","content":[{"type":"text","text":"<reminder>"}],"synthetic_reason":"system_reminder"}""",
                    """{"type":"user","content":[{"type":"text","text":"the first\nmessage"}]}""",
                    """{"type":"user","content":[{"type":"text","text":"the second message"}]}""",
                ),
        )
        session(4, chat = listOf("""{"type":"user","content":"as plain text"}"""))
        session(5, chat = listOf("""{"type":"system","content":"only a system line"}"""))
        session(6)
        val titles = reader.sessions(project, 10).associate { it.sessionId to it.title }
        assertEquals("generated", titles[id(1)])
        assertEquals("the summary", titles[id(2)])
        assertEquals("the first message", titles[id(3)])
        assertEquals("as plain text", titles[id(4)])
        assertNull(titles[id(5)])
        assertNull(titles[id(6)])
    }

    @Test
    fun liveFromActiveSessions() {
        session(1, generatedTitle = "running")
        session(2, generatedTitle = "pid reused")
        session(3, generatedTitle = "not listed")
        active(
            """[{"session_id":"${id(1)}","pid":111,"pid_start":1796000000000,"cwd":"/x"},
               {"session_id":"${id(2)}","pid":222,"pid_start":"2026-12-02T10:00:00Z"}]""",
        )
        alive += 111
        val byId = reader.sessions(project, 10).associateBy { it.sessionId }
        assertEquals(true, byId.getValue(id(1)).live)
        assertEquals(111L, byId.getValue(id(1)).pid)
        assertEquals(false, byId.getValue(id(2)).live)
        assertEquals(false, byId.getValue(id(3)).live)
        assertTrue(seen.contains(111L to Instant.ofEpochMilli(1_796_000_000_000L)))
        assertTrue(seen.contains(222L to Instant.parse("2026-12-02T10:00:00Z")))
    }

    @Test
    fun theStartTimeThatGrokWritesInMicrosecondsIsUnderstood() {
        session(1, generatedTitle = "running")
        active("""[{"session_id":"${id(1)}","pid":111,"pid_start":1796420345032210,"cwd":"/x"}]""")
        alive += 111
        assertEquals(true, reader.sessions(project, 10).single().live)
        assertTrue(seen.contains(111L to Instant.ofEpochSecond(1_796_420_345L, 32_210_000L)))
    }

    @Test
    fun withoutActiveSessionsLiveIsUnknown() {
        session(1, generatedTitle = "one")
        assertNull(reader.sessions(project, 10).single().live)
        active("not json")
        assertNull(reader.sessions(project, 10).single().live)
        active("""{"unknown":"shape"}""")
        assertNull(reader.sessions(project, 10).single().live)
    }

    @Test
    fun aSessionWithAnIdOfAnotherShapeIsDropped() {
        session(1, generatedTitle = "good")
        val bad = Files.createDirectories(grok.resolve("sessions").resolve(encoded(project)).resolve("x; rm -rf ~"))
        Files.writeString(
            bad.resolve("summary.json"),
            """{"info":{"cwd":${json(project.toString())}},"generated_title":"bad","last_active_at":"2026-11-25T16:43:55Z"}""",
        )
        assertEquals(listOf("good"), reader.sessions(project, 10).map { it.title })
    }

    @Test
    fun aSessionOfAnotherFolderInTheDirectoryIsNotListed() {
        val directory = session(1, cwd = home.resolve("work").resolve("elsewhere"), generatedTitle = "belongs elsewhere")
        val target = Files.createDirectories(grok.resolve("sessions").resolve(encoded(project)))
        Files.move(directory, target.resolve(directory.fileName))
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun theLimitKeepsTheNewest() {
        (1..30).forEach { session(it, generatedTitle = "t$it", lastActive = "2026-11-25T16:00:%02d.000000Z".format(it)) }
        assertEquals((30 downTo 11).map { "t$it" }, reader.sessions(project, 20).map { it.title })
    }

    @Test
    fun noStoreGivesEmpty() {
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun aMalformedStoreGivesEmpty() {
        val broken = Files.createDirectories(grok.resolve("sessions").resolve(encoded(project)).resolve(id(1)))
        Files.write(broken.resolve("summary.json"), byteArrayOf(0x7B, -1, -2, 0x22))
        val wrongTypes = Files.createDirectories(grok.resolve("sessions").resolve(encoded(project)).resolve(id(2)))
        Files.writeString(
            wrongTypes.resolve("summary.json"),
            """{"info":[1],"generated_title":5,"last_active_at":{"x":1},"num_chat_messages":"many"}""",
        )
        Files.createDirectories(grok.resolve("sessions").resolve(encoded(project)).resolve(id(3)))
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }
}
