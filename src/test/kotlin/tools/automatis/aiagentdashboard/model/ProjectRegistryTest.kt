package tools.automatis.aiagentdashboard.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ProjectRegistryTest {
    @Test
    fun entriesAreEmptyAtFirst() {
        assertTrue(ProjectRegistry().entries.value.isEmpty())
    }

    @Test
    fun entriesAreSortedByNameIgnoringCaseThenById() {
        val registry = ProjectRegistry()

        registry.put(ProjectEntry("/b", "beta", "/b"))
        registry.put(ProjectEntry("/a2", "Alpha", "/a2"))
        registry.put(ProjectEntry("/a1", "alpha", "/a1"))

        assertEquals(listOf("/a1", "/a2", "/b"), registry.entries.value.map { it.id })
    }

    @Test
    fun theChosenOrderComesFirstAndTheOtherEntriesFollowSortedByName() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "alpha", "/a"))
        registry.put(ProjectEntry("/b", "beta", "/b"))
        registry.put(ProjectEntry("/c", "gamma", "/c"))
        registry.put(ProjectEntry("/d", "delta", "/d"))

        registry.setOrder(listOf("/c", "/a"))

        assertEquals(listOf("/c", "/a", "/b", "/d"), registry.entries.value.map { it.id })

        registry.put(ProjectEntry("/e", "aardvark", "/e"))

        assertEquals(listOf("/c", "/a", "/e", "/b", "/d"), registry.entries.value.map { it.id })
    }

    @Test
    fun theOrderThatSetOrderPublishesIsTheOneThatEveryLaterSnapshotIsSortedByAndTheNextCallReplacesIt() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "alpha", "/a"))
        registry.put(ProjectEntry("/b", "Beta", "/b"))
        registry.put(ProjectEntry("/c", "gamma", "/c"))
        registry.put(ProjectEntry("/d2", "delta", "/d2"))
        registry.put(ProjectEntry("/d1", "Delta", "/d1"))

        registry.setOrder(listOf("/c"))
        assertEquals(listOf("/c", "/a", "/b", "/d1", "/d2"), registry.entries.value.map { it.id })

        // A change of another entry sorts by the same order, and the entries without a place stay in the order of the names.
        registry.setHidden("/a", true)
        registry.setOrder(listOf("/d2", "/b"))

        assertEquals(listOf("/d2", "/b", "/a", "/d1", "/c"), registry.entries.value.map { it.id })
        registry.put(ProjectEntry("/aa", "aardvark", "/aa"))
        assertEquals(listOf("/d2", "/b", "/aa", "/a", "/d1", "/c"), registry.entries.value.map { it.id })
    }

    @Test
    fun anEntryThatIsPutInAgainReturnsToItsPlaceInTheChosenOrder() {
        val registry = ProjectRegistry()
        registry.setOrder(listOf("/c", "/a", "/b"))
        registry.put(ProjectEntry("/a", "alpha", "/a"))
        registry.put(ProjectEntry("/b", "beta", "/b"))
        registry.put(ProjectEntry("/c", "gamma", "/c"))

        registry.remove("/c")
        assertEquals(listOf("/a", "/b"), registry.entries.value.map { it.id })
        registry.put(ProjectEntry("/c", "gamma", "/c"))

        assertEquals(listOf("/c", "/a", "/b"), registry.entries.value.map { it.id })
    }

    @Test
    fun anOrderThatNamesNoEntryKeepsTheOrderByName() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/b", "beta", "/b"))
        registry.put(ProjectEntry("/a", "alpha", "/a"))

        registry.setOrder(listOf("/unknown"))

        assertEquals(listOf("/a", "/b"), registry.entries.value.map { it.id })
    }

    @Test
    fun putReplacesTheEntryWithTheSameId() {
        val registry = ProjectRegistry()

        registry.put(ProjectEntry("/p", "old", "/p"))
        registry.put(ProjectEntry("/p", "new", "/p"))

        assertEquals(listOf(ProjectEntry("/p", "new", "/p")), registry.entries.value)
    }

    @Test
    fun removeDeletesTheEntryAndIgnoresUnknownIds() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        registry.put(ProjectEntry("/b", "b", "/b"))

        registry.remove("/a")
        registry.remove("/unknown")

        assertEquals(listOf("/b"), registry.entries.value.map { it.id })
    }

    @Test
    fun everySnapshotIsANewImmutableList() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        val before = registry.entries.value

        registry.put(ProjectEntry("/b", "b", "/b"))
        val after = registry.entries.value

        assertEquals(listOf("/a"), before.map { it.id })
        assertEquals(listOf("/a", "/b"), after.map { it.id })
        assertNotSame(before, after)
        // A snapshot is a plain List: a caller that casts it cannot change what other readers see.
        @Suppress("UNCHECKED_CAST")
        val mutable = after as MutableList<ProjectEntry>
        try {
            mutable.clear()
        } catch (_: UnsupportedOperationException) {
            // expected for an immutable snapshot
        }
        assertEquals(2, registry.entries.value.size)
    }

    @Test
    fun setTerminalsStoresTheListForAKnownProjectAndIgnoresAnUnknownOne() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        val terminals = listOf(TerminalEntry("t1", "Local", TerminalState.RUNNING), TerminalEntry("t2", "Local (2)", TerminalState.EXITED))
        val before = registry.entries.value

        registry.setTerminals("/unknown", terminals)
        assertSame(before, registry.entries.value)

        registry.setTerminals("/a", terminals)
        val entry = registry.entries.value.single()
        assertEquals(terminals, entry.terminals)
    }

    @Test
    fun putKeepsTheTerminalsThatTheRegistryAlreadyHolds() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "old", "/a"))
        val terminals = listOf(TerminalEntry("t1", "Local", TerminalState.NOT_STARTED))
        registry.setTerminals("/a", terminals)

        registry.put(ProjectEntry("/a", "new", "/a"))

        assertEquals(ProjectEntry("/a", "new", "/a", terminals), registry.entries.value.single())
    }

    @Test
    fun anEqualListOfTerminalsEmitsNoNewSnapshot() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        registry.setTerminals("/a", listOf(TerminalEntry("t1", "Local", TerminalState.RUNNING)))
        val before = registry.entries.value

        registry.setTerminals("/a", listOf(TerminalEntry("t1", "Local", TerminalState.RUNNING)))

        assertSame(before, registry.entries.value)
    }

    @Test
    fun theTerminalListsOfASnapshotAreImmutable() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        val source = mutableListOf(TerminalEntry("t1", "Local", TerminalState.RUNNING))
        registry.setTerminals("/a", source)

        source.clear()

        val entry = registry.entries.value.single()
        val stored = entry.terminals
        assertEquals(1, stored.size)
        @Suppress("UNCHECKED_CAST")
        assertThrows(UnsupportedOperationException::class.java) { (stored as MutableList<TerminalEntry>).clear() }
    }

    @Test
    fun setHiddenMarksTheEntryInANewSnapshotAndLeavesTheOldOneAlone() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        registry.put(ProjectEntry("/b", "b", "/b"))
        val before = registry.entries.value

        registry.setHidden("/a", true)

        assertNotSame(before, registry.entries.value)
        assertEquals(listOf("/a" to true, "/b" to false), registry.entries.value.map { it.id to it.hidden })
        assertEquals(listOf("/a" to false, "/b" to false), before.map { it.id to it.hidden })
    }

    @Test
    fun setHiddenFalseShowsTheEntryAgain() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a", hidden = true))

        registry.setHidden("/a", false)

        val entry = registry.entries.value.single()
        assertFalse(entry.hidden)
    }

    @Test
    fun anUnchangedHiddenValueEmitsNoNewSnapshot() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        registry.put(ProjectEntry("/b", "b", "/b", hidden = true))
        val before = registry.entries.value

        registry.setHidden("/a", false)
        registry.setHidden("/b", true)

        assertSame(before, registry.entries.value)
    }

    @Test
    fun setMinimizedMarksTheEntryInANewSnapshotAndLeavesTheOldOneAlone() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        registry.put(ProjectEntry("/b", "b", "/b"))
        val before = registry.entries.value

        registry.setMinimized("/a", true)

        assertFalse(before.first { it.id == "/a" }.minimized)
        assertEquals(listOf(true, false), registry.entries.value.map { it.minimized })
        registry.setMinimized("/a", false)
        assertEquals(listOf(false, false), registry.entries.value.map { it.minimized })
    }

    @Test
    fun anUnchangedMinimizedValueEmitsNoNewSnapshot() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        registry.put(ProjectEntry("/b", "b", "/b", minimized = true))
        val before = registry.entries.value

        registry.setMinimized("/a", false)
        registry.setMinimized("/b", true)

        assertSame(before, registry.entries.value)
    }

    @Test
    fun setMinimizedIgnoresAnUnknownId() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        val before = registry.entries.value

        registry.setMinimized("/unknown", true)

        assertSame(before, registry.entries.value)
    }

    @Test
    fun aReplacedEntryKeepsTheMinimizedFlagThatItHad() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        registry.setMinimized("/a", true)

        registry.put(ProjectEntry("/a", "a", "/a"))

        assertTrue(
            registry.entries.value
                .single()
                .minimized,
        )
    }

    @Test
    fun setHiddenIgnoresAnUnknownId() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "a", "/a"))
        val before = registry.entries.value

        registry.setHidden("/unknown", true)

        assertSame(before, registry.entries.value)
    }

    @Test
    fun hidingAProjectKeepsItsTerminalsAndTheSortOrder() {
        val registry = ProjectRegistry()
        registry.put(ProjectEntry("/a", "alpha", "/a"))
        registry.put(ProjectEntry("/b", "beta", "/b"))
        val terminals = listOf(TerminalEntry("t1", "Local", TerminalState.RUNNING))
        registry.setTerminals("/a", terminals)

        registry.setHidden("/a", true)

        assertEquals(listOf("/a", "/b"), registry.entries.value.map { it.id })
        assertEquals(
            terminals,
            registry.entries.value
                .first()
                .terminals,
        )
    }

    @Test
    fun concurrentPutsFromManyThreadsAreAllKept() {
        val registry = ProjectRegistry()
        val threads = 8
        val perThread = 200
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        try {
            repeat(threads) { thread ->
                pool.execute {
                    start.await()
                    repeat(perThread) { index ->
                        val id = "/t$thread/p$index"
                        registry.put(ProjectEntry(id, "p$index", id))
                    }
                    done.countDown()
                }
            }
            start.countDown()
            assertTrue("the writer threads did not finish", done.await(30, TimeUnit.SECONDS))
        } finally {
            pool.shutdownNow()
        }

        assertEquals(threads * perThread, registry.entries.value.size)
    }
}
