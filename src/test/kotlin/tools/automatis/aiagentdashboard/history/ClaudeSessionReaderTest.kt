package tools.automatis.aiagentdashboard.history

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant

/** The sessions of Claude Code, read from fixtures of `history.jsonl`, the transcripts and the session files. */
class ClaudeSessionReaderTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val home: Path by lazy { folder.root.toPath().toRealPath() }
    private val claude: Path by lazy { Files.createDirectories(home.resolve(".claude")) }
    private val project: Path by lazy { Files.createDirectories(home.resolve("work").resolve("my.project")) }
    private val alive = mutableSetOf<Long>()
    private val reader by lazy { ClaudeSessionReader(home) { pid, _ -> pid in alive } }

    private fun id(n: Int) = "0a1b2c3d-4e5f-6a7b-8c9d-%012d".format(n)

    private fun json(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private fun historyLine(
        n: Int?,
        at: Long,
        display: String = "prompt",
        cwd: Path = project,
    ) = """{"display":${json(display)},"pastedContents":{},"project":${json(cwd.toString())},"timestamp":$at""" +
        (n?.let { ""","sessionId":"${id(it)}"""" } ?: "") + "}\n"

    private fun history(vararg lines: String) = Files.writeString(claude.resolve("history.jsonl"), lines.joinToString(""))

    private fun transcript(
        n: Int,
        cwd: Path = project,
        vararg lines: String,
        modified: Instant = Instant.ofEpochMilli(1_000),
        inFolder: String = cwd.toString().replace(Regex("[^A-Za-z0-9]"), "-"),
        head: String = """{"type":"user","cwd":${json(cwd.toString())}}""" + "\n",
    ): Path {
        val directory = Files.createDirectories(claude.resolve("projects").resolve(inFolder))
        val file = directory.resolve("${id(n)}.jsonl")
        Files.writeString(file, head + lines.joinToString("") { it + "\n" })
        Files.setLastModifiedTime(file, FileTime.from(modified))
        return file
    }

    @Test
    fun groupsHistoryByFolderAndSession() {
        history(
            historyLine(1, 1_100, "first of one"),
            historyLine(2, 1_200, "two"),
            historyLine(1, 1_300, "second of one"),
            historyLine(3, 1_400, "other folder", cwd = home.resolve("work").resolve("other")),
            historyLine(2, 1_150, "earlier of two"),
        )
        transcript(1)
        transcript(2)
        transcript(3, cwd = home.resolve("work").resolve("other"))
        val sessions = reader.sessions(project, 10)
        assertEquals(listOf(id(1), id(2)), sessions.map { it.sessionId })
        assertEquals(listOf("first of one", "earlier of two"), sessions.map { it.title })
        assertEquals(Instant.ofEpochMilli(1_300), sessions.first().lastActive)
        assertEquals(listOf("claude-code"), sessions.map { it.harnessId }.distinct())
        assertEquals(project, sessions.first().directory)
    }

    @Test
    fun titlePrefersCustomThenLastAiTitleThenFirstPrompt() {
        history(historyLine(1, 1_100, "prompt one"), historyLine(2, 1_200, "prompt two"), historyLine(3, 1_300, "prompt three"))
        transcript(
            1,
            lines =
                arrayOf(
                    """{"type":"ai-title","aiTitle":"Early AI title","sessionId":"${id(1)}"}""",
                    """{"type":"custom-title","customTitle":"Named by the user","sessionId":"${id(1)}"}""",
                    """{"type":"ai-title","aiTitle":"Later AI title","sessionId":"${id(1)}"}""",
                ),
        )
        transcript(
            2,
            lines =
                arrayOf(
                    """{"type":"ai-title","aiTitle":"Early AI title","sessionId":"${id(2)}"}""",
                    """{"type":"ai-title","aiTitle":"Last AI title","sessionId":"${id(2)}"}""",
                ),
        )
        transcript(3)
        val titles = reader.sessions(project, 10).associate { it.sessionId to it.title }
        assertEquals("Named by the user", titles[id(1)])
        assertEquals("Last AI title", titles[id(2)])
        assertEquals("prompt three", titles[id(3)])
    }

    @Test
    fun onlyTheTailOfALargeTranscriptIsSearchedForATitle() {
        history(historyLine(1, 1_100, "the prompt"), historyLine(2, 1_200, "other prompt"))
        val filler = """{"type":"assistant","text":"${"x".repeat(1000)}"}"""
        transcript(
            1,
            lines =
                arrayOf("""{"type":"ai-title","aiTitle":"Too far back"}""") + Array(600) { filler } +
                    arrayOf("""{"type":"ai-title","aiTitle":"In the tail"}"""),
        )
        transcript(2, lines = arrayOf("""{"type":"ai-title","aiTitle":"Too far back"}""") + Array(600) { filler })
        val titles = reader.sessions(project, 10).associate { it.sessionId to it.title }
        assertEquals("In the tail", titles[id(1)])
        assertEquals("other prompt", titles[id(2)])
    }

    @Test
    fun skipsSessionsWithoutTranscript() {
        history(historyLine(1, 1_100), historyLine(2, 1_200))
        transcript(2)
        assertEquals(listOf(id(2)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun aTranscriptInAFolderOfAnotherNameIsFoundWhenItsCwdIsTheFolder() {
        // A long path gets a shortened name of the folder of its transcripts: the name does not tell, the cwd in the transcript does.
        history(historyLine(1, 1_100))
        val file = transcript(1, cwd = project, inFolder = "-work-my-project-shortened-1a2b3c")
        assertTrue(Files.exists(file))
        assertEquals(listOf(id(1)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun aTranscriptThatBelongsToAnotherFolderIsNoSessionOfThisOne() {
        // `claude --resume` finds the transcript of a session in the folder of the directory it runs in; a transcript of another directory, here
        // or in a folder of the same encoded name (the encoding is lossy: my.project and my-project share it), cannot be resumed from this one.
        history(historyLine(1, 1_100), historyLine(2, 1_200))
        val other = home.resolve("work").resolve("my-project")
        transcript(1, cwd = other, inFolder = "-somewhere-else")
        transcript(2, cwd = other, inFolder = project.toString().replace(Regex("[^A-Za-z0-9]"), "-"))
        assertEquals(emptyList<String>(), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun aTranscriptWhoseCwdIsAnotherNameForTheFolderIsKept() {
        // The cwd of the transcript is a link to the folder, or the folder as the IDE spells it.
        val link = home.resolve("link")
        Files.createSymbolicLink(link, project)
        history(historyLine(1, 1_100))
        transcript(1, cwd = link, inFolder = "-the-name-of-the-link-folder")
        assertEquals(listOf(id(1)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun aTranscriptThatNamesNoCwdInItsHeadStaysInItsOwnFolderOnly() {
        history(historyLine(1, 1_100), historyLine(2, 1_200))
        val noCwd = """{"type":"file-history-snapshot"}""" + "\n"
        transcript(1, head = noCwd)
        transcript(2, head = noCwd, inFolder = "-another-name")
        assertEquals(listOf(id(1)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun liveFromSessionsPidFile() {
        history(historyLine(1, 1_100), historyLine(2, 1_200), historyLine(3, 1_300))
        transcript(1)
        transcript(2)
        transcript(3)
        val sessions = Files.createDirectories(claude.resolve("sessions"))
        Files.writeString(sessions.resolve("111.json"), """{"pid":111,"sessionId":"${id(1)}","procStart":"Thu Dec  3 03:20:39 2026"}""")
        Files.writeString(sessions.resolve("222.json"), """{"pid":222,"sessionId":"${id(2)}","status":"idle"}""")
        Files.writeString(sessions.resolve("garbage.json"), "{{{")
        alive += 111
        val byId = reader.sessions(project, 10).associateBy { it.sessionId }
        assertEquals(true, byId.getValue(id(1)).live)
        assertEquals(111L, byId.getValue(id(1)).pid)
        assertEquals("the marker names a process that has ended", false, byId.getValue(id(2)).live)
        assertNull(byId.getValue(id(2)).pid)
        assertEquals("no marker names it", false, byId.getValue(id(3)).live)
    }

    @Test
    fun theStartOfTheProcessIsCheckedAsUtcAndAsLocalTime() {
        history(historyLine(1, 1_100))
        transcript(1)
        val sessions = Files.createDirectories(claude.resolve("sessions"))
        Files.writeString(sessions.resolve("111.json"), """{"pid":111,"sessionId":"${id(1)}","procStart":"Thu Dec  3 03:20:39 2026"}""")
        val seen = mutableListOf<Instant?>()
        ClaudeSessionReader(home) { _, started ->
            seen += started
            false
        }.sessions(project, 10)
        val time = java.time.LocalDateTime.of(2026, 12, 3, 3, 20, 39)
        assertEquals(
            setOf(time.toInstant(java.time.ZoneOffset.UTC), time.atZone(java.time.ZoneId.systemDefault()).toInstant()),
            seen.toSet(),
        )
        // A process that started at the UTC reading is the one of the marker.
        val utc = ClaudeSessionReader(home) { _, started -> started == time.toInstant(java.time.ZoneOffset.UTC) }
        assertEquals(true, utc.sessions(project, 10).single().live)
    }

    @Test
    fun withoutTheDirectoryOfSessionFilesLiveIsUnknown() {
        history(historyLine(1, 1_100))
        transcript(1)
        assertNull(reader.sessions(project, 10).single().live)
    }

    @Test
    fun historyLineWithoutSessionIdIgnored() {
        history(historyLine(null, 1_100, "no session"), historyLine(1, 1_200))
        transcript(1)
        assertEquals(listOf(id(1)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun aSessionWithAnIdOfAnotherShapeIsDropped() {
        history(
            """{"display":"x","project":${json(project.toString())},"timestamp":1100,"sessionId":"../../etc; rm -rf"}""" + "\n",
            historyLine(1, 1_200),
        )
        transcript(1)
        assertEquals(listOf(id(1)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun theUpperCaseIdOfAPromptIsMadeLowerCase() {
        history("""{"display":"x","project":${json(project.toString())},"timestamp":1100,"sessionId":"${id(1).uppercase()}"}""" + "\n")
        transcript(1)
        assertEquals(listOf(id(1)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun aFolderThroughALinkMatches() {
        val link = home.resolve("link")
        try {
            Files.createSymbolicLink(link, project)
        } catch (_: UnsupportedOperationException) {
            return
        } catch (_: java.io.IOException) {
            return
        }
        history(historyLine(1, 1_100, cwd = link))
        transcript(1)
        assertEquals(listOf(id(1)), reader.sessions(project, 10).map { it.sessionId })
    }

    @Test
    fun theLimitKeepsTheNewest() {
        history(*(1..30).map { historyLine(it, 1_000L + it) }.toTypedArray())
        (1..30).forEach { transcript(it) }
        assertEquals((30 downTo 11).map { id(it) }, reader.sessions(project, 20).map { it.sessionId })
    }

    @Test
    fun noStoreGivesEmpty() {
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun aMalformedStoreGivesEmpty() {
        Files.write(
            claude.resolve("history.jsonl"),
            byteArrayOf(0x7B, 0x22, -1, -2, 0x0A, 0x5B, 0x5D, 0x0A) + "not json at all\n".toByteArray(),
        )
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
        history("""{"project":["wrong"],"sessionId":5,"timestamp":"late"}""" + "\n", "[1,2,3]\n", "\"text\"\n")
        assertEquals(emptyList<StoredSession>(), reader.sessions(project, 10))
    }

    @Test
    fun aLargeHistoryIsReadUnderOneSecond() {
        // 50 000 prompts: most of the folders are other ones, and one in five belongs to the folder.
        val other = home.resolve("work").resolve("another-project")
        val text = StringBuilder()
        for (i in 0 until 50_000) {
            text.append(
                if (i % 5 ==
                    0
                ) {
                    historyLine((i / 5) % 40, 2_000L + i, "prompt $i ".repeat(10))
                } else {
                    historyLine(100, 2_000L + i, cwd = other)
                },
            )
        }
        Files.writeString(claude.resolve("history.jsonl"), text)
        (0 until 40).forEach { transcript(it) }
        val started = System.nanoTime()
        val sessions = reader.sessions(project, 20)
        val took = Duration.ofNanos(System.nanoTime() - started)
        assertEquals(20, sessions.size)
        assertTrue("took $took", took < Duration.ofSeconds(1))
        assertFalse(sessions.any { it.sessionId == id(100) })
    }

    @Test
    fun aHistoryThatIsAllOfTheFolderIsReadUnderOneSecond() {
        val text = StringBuilder()
        for (i in 0 until 50_000) text.append(historyLine(i % 40, 2_000L + i, "prompt $i"))
        Files.writeString(claude.resolve("history.jsonl"), text)
        (0 until 40).forEach { transcript(it) }
        val started = System.nanoTime()
        val sessions = reader.sessions(project, 20)
        val took = Duration.ofNanos(System.nanoTime() - started)
        assertEquals(20, sessions.size)
        assertTrue("took $took", took < Duration.ofSeconds(1))
    }
}
