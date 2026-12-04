package tools.automatis.aiagentdashboard.harness

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.nio.file.Path

/** Which agents are installed, as the menu asks for it: an answer from the memory that never waits for a search, which a refresh renews. */
class ProgramCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val root: Path get() = folder.root.toPath()
    private val configured = mutableMapOf<String, String>()
    private val onPath = mutableMapOf<String, Path>()
    private val searched = mutableListOf<String>()
    private val queued = mutableListOf<Runnable>()

    private fun cache() =
        ProgramCache(
            configured = { configured[it] },
            search = { command ->
                searched += command
                onPath[command]
            },
            background = { queued += it },
        )

    private fun program(name: String): Path {
        val file = folder.newFile(name).toPath()
        file.toFile().setExecutable(true)
        return file
    }

    @Test
    fun beforeTheFirstSearchNothingIsKnownAndNothingIsSearched() {
        val cache = cache()

        assertFalse(cache.isSearched)
        assertEquals(emptyList<Harness>(), cache.installed())
        assertNull(cache.automatic("codex"))
        assertNull(cache.programOf("codex"))
        assertEquals(emptyList<String>(), searched)
        assertTrue(cache.recognised().isEmpty())
    }

    @Test
    fun everyAgentThatTheSearchFindsIsInstalledInTheOrderOfTheCatalogue() {
        onPath["agy"] = program("agy")
        onPath["claude"] = program("claude")
        onPath["codex"] = program("codex")
        val cache = cache()

        cache.refreshNow()

        assertTrue(cache.isSearched)
        assertEquals(listOf("claude-code", "codex", "antigravity-cli"), cache.installed().map { it.id })
        assertEquals(onPath["codex"], cache.automatic("codex"))
        assertEquals(onPath["codex"], cache.programOf("codex"))
        assertNull(cache.programOf("grok"))
        assertEquals("one search for each of the six agents", listOf("claude", "codex", "gemini", "grok", "kimi", "agy"), searched)
    }

    @Test
    fun aProgramThatTheUserChoseIsInstalledAndWinsOverTheOneOnThePath() {
        val own = program("my-claude")
        onPath["claude"] = program("claude")
        configured["claude-code"] = own.toString()
        val cache = cache()

        cache.refreshNow()

        assertEquals(own, cache.programOf("claude-code"))
        assertEquals("the automatic one is still known, for the page of the settings", onPath["claude"], cache.automatic("claude-code"))
    }

    @Test
    fun aProgramThatTheUserChoseIsInstalledWhereTheSearchFindsNothing() {
        val own = program("my-grok")
        configured["grok"] = own.toString()
        val cache = cache()

        cache.refreshNow()

        assertEquals(listOf("grok"), cache.installed().map { it.id })
        assertNull(cache.automatic("grok"))
    }

    @Test
    fun aChoiceThatIsNotUsableDoesNotHideAnAgentThatTheSearchFindsAndDoesNotInventOne() {
        onPath["codex"] = program("codex")
        configured["codex"] = root.resolve("gone").toString()
        configured["kimi-code"] = "relative/kimi"
        val cache = cache()

        cache.refreshNow()

        assertEquals("the click can then say what is wrong", listOf("codex"), cache.installed().map { it.id })
        assertNull("a path that is no program is never the program", cache.programOf("codex"))
        assertNull(cache.programOf("kimi-code"))
    }

    @Test
    fun theProgramsThatTheUserChoseAreRecognisedByTheirPathAndByTheirRealPath() {
        val real = program("real-claude")
        val link = Files.createSymbolicLink(root.resolve("claude-link"), real)
        configured["claude-code"] = link.toString()
        configured["codex"] = root.resolve("gone").toString()
        val cache = cache()

        cache.refreshNow()

        val recognised = cache.recognised()
        assertEquals(setOf(link.toString(), real.toRealPath().toString()), recognised.keys)
        assertEquals(setOf("claude-code"), recognised.values.map { it.id }.toSet())
    }

    @Test
    fun anAgentThatWasInstalledAfterTheLastSearchIsNoticedByTheNextRefresh() {
        val cache = cache()
        cache.refreshNow()
        assertEquals(emptyList<Harness>(), cache.installed())

        onPath["kimi"] = program("kimi")
        assertEquals("the old answer stays until a search ends", emptyList<Harness>(), cache.installed())

        cache.refresh()
        queued.removeFirst().run()

        assertEquals(listOf("kimi-code"), cache.installed().map { it.id })
    }

    @Test
    fun refreshRunsInTheBackgroundAndAskedWhileOneIsPendingItIsNotQueuedTwice() {
        val cache = cache()

        cache.refresh()
        cache.refresh()
        cache.refresh()

        assertEquals(emptyList<String>(), searched)
        assertEquals(1, queued.size)
        queued.removeFirst().run()
        assertTrue(cache.isSearched)

        cache.refresh()
        assertEquals("after the search ended a new one is queued", 1, queued.size)
    }

    @Test
    fun aSearchThatFailsLeavesThePreviousAnswer() {
        onPath["codex"] = program("codex")
        var failing = false
        val cache =
            ProgramCache(
                configured = { null },
                search = { if (failing) throw IllegalStateException("no environment") else onPath[it] },
                background = { queued += it },
            )
        cache.refreshNow()

        failing = true
        cache.refresh()
        queued.removeFirst().run()

        assertEquals(listOf("codex"), cache.installed().map { it.id })
        cache.refresh()
        assertEquals("a failed search does not stop the next one", 1, queued.size)
    }

    @Test
    fun theListenerOfTheFirstSearchIsCalledOnceWhenItEndsAndAtOnceWhenItEndedAlready() {
        val cache = cache()
        var told = 0
        cache.afterFirstSearch { told++ }
        assertEquals(0, told)

        cache.refreshNow()
        cache.refreshNow()
        assertEquals(1, told)

        cache.afterFirstSearch { told++ }
        assertEquals("called at once, on the calling thread", 2, told)
    }

    @Test
    fun aFirstSearchThatFailsEndsTheWaitWithNoAgentsInsteadOfWaitingForGood() {
        val cache =
            ProgramCache(configured = { null }, search = { throw IllegalStateException("no environment") }, background = { queued += it })
        var told = 0
        cache.afterFirstSearch { told++ }

        cache.refresh()
        queued.removeFirst().run()

        assertTrue(cache.isSearched)
        assertEquals(emptyList<Harness>(), cache.installed())
        assertEquals(1, told)
    }

    @Test
    fun theRealPathOfALinkToASharedLauncherIsNotRegisteredBecauseOtherProcessesRunThroughIt() {
        val shim = program("volta-shim")
        val link = Files.createSymbolicLink(root.resolve("claude"), shim)
        configured["claude-code"] = link.toString()
        val cache = cache()

        cache.refreshNow()

        assertEquals("only the path of the link is the agent", setOf(link.toString()), cache.recognised().keys)
    }

    @Test
    fun theRealPathOfALinkToAnInterpreterIsNotRegistered() {
        val node = program("node")
        val link = Files.createSymbolicLink(root.resolve("my-gemini"), node)
        configured["gemini-cli"] = link.toString()
        val cache = cache()

        cache.refreshNow()

        assertEquals(setOf(link.toString()), cache.recognised().keys)
    }

    @Test
    fun aRealPathThatTwoAgentsResolveToIsNotRegisteredForEither() {
        val one = program("one-launcher")
        val first = Files.createSymbolicLink(root.resolve("first"), one)
        val second = Files.createSymbolicLink(root.resolve("second"), one)
        configured["claude-code"] = first.toString()
        onPath["codex"] = second
        val cache = cache()

        cache.refreshNow()

        assertEquals(
            "the real path is shared with the program that the search found for another agent",
            setOf(first.toString()),
            cache.recognised().keys,
        )
    }

    @Test
    fun aRefreshThatIsAskedWhileASearchRunsRunsOnceMoreAfterItAndOnlyOnce() {
        lateinit var cache: ProgramCache
        var searches = 0
        cache =
            ProgramCache(
                configured = { null },
                search = {
                    searches++
                    // Two requests come while the first search is under way: the install that they are about is not in that search.
                    if (searches == 1) {
                        cache.refresh()
                        cache.refresh()
                    }
                    null
                },
                background = { it.run() },
            )

        cache.refresh()

        assertEquals("the six agents searched twice, not three times", 12, searches)
    }
}
