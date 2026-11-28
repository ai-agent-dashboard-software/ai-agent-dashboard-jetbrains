package tools.automatis.aiagentdashboard.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * The definition of the order, checked on the class itself: the placed terminals in the order of the user, then the others in
 * the order of the latest snapshot. A snapshot is written as `id:title` for each terminal.
 */
class TerminalOrderTest {
    // The title that each terminal had in the latest snapshot that named it.
    private val titles = HashMap<String, String>()

    private fun entry(id: String) = TerminalEntry(id, titles.getValue(id), TerminalState.RUNNING)

    private fun TerminalOrder.update(vararg specs: String): List<String> =
        update(
            specs.map {
                val (id, title) = it.split(":")
                titles[id] = title
                entry(id)
            },
        ).map { it.id }

    // The model gives the live terminals, each once, in the order that the user chose.
    private fun TerminalOrder.drop(vararg ids: String) = place(ids.map(::entry))

    @Test
    fun withoutAHintAndWithoutADropTheOrderIsTheOrderOfTheLatestSnapshotWhateverHappenedBefore() {
        val order = TerminalOrder(emptyList())

        assertEquals(listOf("A"), order.update("A:a"))
        assertEquals(listOf("B", "A"), order.update("B:b", "A:a"))
        assertEquals(listOf("A", "C"), order.update("A:a", "C:c"))
        assertEquals(listOf("C", "A", "B"), order.update("C:c", "A:a", "B:b"))
        assertEquals(listOf("C", "B"), order.update("C:x", "B:y"))
        assertEquals(listOf("A", "C", "B"), order.update("A:b", "C:a", "B:c"))
        assertEquals(emptyList<Pair<String, Int?>>(), order.placement())
        assertEquals(emptyList<String>(), order.hints)
    }

    @Test
    fun aDropPlacesEveryLiveTerminalAndALaterNewTerminalFollowsThePlacedOnesInTheOrderOfTheIde() {
        val order = TerminalOrder(emptyList())
        order.update("A:a", "B:b", "C:c")

        order.drop("C", "A", "B")

        assertEquals(listOf("C", "A", "B"), order.update("A:a", "B:b", "C:c"))
        assertEquals(listOf("C", "A", "B", "N", "M"), order.update("N:n", "A:a", "M:m", "B:b", "C:c"))
        assertEquals(listOf("C", "A", "B", "M", "N"), order.update("M:m", "N:n", "A:a", "B:b", "C:c"))
        assertEquals(listOf("c", "a", "b"), order.hints)
    }

    @Test
    fun aTerminalThatTakesAHintWhenItAppearsIsPlacedAtThePositionOfItsEntryAndOneThatDoesNotIsNot() {
        val order = TerminalOrder(listOf("c", "b", "a"))

        assertEquals(listOf("A", "N"), order.update("N:n", "A:a"))
        assertEquals(listOf("C", "A", "N", "X"), order.update("N:n", "X:x", "A:a", "C:c"))
        assertEquals(listOf("C", "B", "A", "N", "X"), order.update("N:n", "X:x", "A:a", "C:c", "B:b"))
        assertEquals(listOf("c", "b", "a"), order.hints)
        assertEquals(listOf("C" to 0, "B" to 1, "A" to 2), order.placement())
    }

    @Test
    fun aTerminalThatWasSeenWithoutAnEntryNeverTakesOneLaterWhateverItIsCalled() {
        val order = TerminalOrder(listOf("q", "a"))

        assertEquals(listOf("A", "X"), order.update("X:x", "A:a"))
        assertEquals(listOf("A", "X"), order.update("X:q", "A:a"))
        assertEquals(listOf("A", "X"), order.update("X:a", "A:a"))
        assertEquals(listOf("A" to 1), order.placement())
    }

    @Test
    fun aTerminalThatAppearsWhenEveryEntryIsTakenIsNotPlacedAndNeverTakesAnEntryThatBecomesFreeLater() {
        val order = TerminalOrder(listOf("a", "b"))
        assertEquals(listOf("A", "B"), order.update("A:a", "B:b"))

        assertEquals(listOf("A", "B", "N"), order.update("A:a", "N:a", "B:b"))
        assertEquals(listOf("A", "N"), order.update("A:a", "N:b"))
        assertEquals(listOf("A" to 0), order.placement())
        assertEquals(listOf("a", "b"), order.hints)
    }

    @Test
    fun aRenameOfAPlacedTerminalThatHasNoEntryChangesNeitherTheHintsNorTheOrder() {
        val order = TerminalOrder(emptyList())
        val specs = (1..MAX_STORED_TERMINAL_NAMES + 1).map { "t$it:n$it" }.toTypedArray()
        order.update(*specs)
        order.drop(*(1..MAX_STORED_TERMINAL_NAMES + 1).map { "t$it" }.toTypedArray())
        val hints = order.hints

        val renamed = order.update(*specs.dropLast(1).toTypedArray(), "t101:renamed")

        assertEquals((1..MAX_STORED_TERMINAL_NAMES + 1).map { "t$it" }, renamed)
        assertEquals(hints, order.hints)
    }

    @Test
    fun aRenameNeverMovesATerminalAndEditsOnlyItsOwnEntry() {
        val order = TerminalOrder(listOf("b", "a"))
        order.update("A:a", "B:b", "N:n")

        assertEquals(listOf("B", "A", "N"), order.update("A:z", "B:b", "N:q"))
        assertEquals(listOf("b", "z"), order.hints)
        assertEquals(listOf("B", "A", "N"), order.update("A:b", "B:b", "N:n"))
        assertEquals(listOf("b", "b"), order.hints)
    }

    @Test
    fun aTerminalThatClosesLeavesAndOneThatComesBackIsNewAgainAndTakesAFreeEntryByItsName() {
        val order = TerminalOrder(listOf("b", "a"))
        assertEquals(listOf("B", "A"), order.update("A:a", "B:b"))

        assertEquals(listOf("B"), order.update("B:b"))
        assertEquals(listOf("B", "A"), order.update("A:a", "B:b"))
        assertEquals(listOf("B" to 0, "A" to 1), order.placement())
    }

    @Test
    fun placedTerminalsBeyondTheLimitKeepTheOrderOfTheUserAndALateHintedTerminalStandsBeforeThoseWithoutAnEntry() {
        val order = TerminalOrder(emptyList())
        val ids = (1..MAX_STORED_TERMINAL_NAMES + 2).map { "t$it" }
        val specs = ids.map { "$it:n${it.drop(1)}" }.toTypedArray()
        order.update(*specs)
        val moved = listOf("t102") + ids.take(MAX_STORED_TERMINAL_NAMES + 1)
        order.drop(*moved.toTypedArray())

        assertEquals(moved, order.update(*specs))
        assertEquals(MAX_STORED_TERMINAL_NAMES, order.hints.size)
        assertEquals(listOf(null, null), order.placement().takeLast(2).map { it.second })

        // The fifth terminal closes, and a new terminal that is called as it was takes its entry: it stands where that terminal
        // stood, before the two terminals that the limit left without an entry.
        val fifth = moved[4]
        val others = specs.filter { !it.startsWith("$fifth:") }.toTypedArray()
        assertEquals(moved - fifth, order.update(*others))
        assertEquals(moved.take(4) + "late" + moved.drop(5), order.update("late:n4", *others))
        assertEquals(listOf(null, null), order.placement().takeLast(2).map { it.second })
    }

    @Test
    fun theOrderOfTheSessionSatisfiesTheDefinitionAndTheHintListItsInvariantOverRandomSequences() {
        val random = Random(20261126)
        val pool = listOf("a", "b", "c", "d")
        repeat(300) { run ->
            val order = TerminalOrder(if (run % 3 == 0) listOf("b", "a", "c") else emptyList())
            var published = emptyList<String>()
            repeat(25) { step ->
                val where = "run $run, step $step"
                val placedBefore = order.placement().map { it.first }
                if (random.nextInt(4) == 0 && published.isNotEmpty()) {
                    val shuffled = published.shuffled(random)
                    order.drop(*shuffled.toTypedArray())
                    assertEquals("a drop places every live terminal in order, $where", shuffled, order.placement().map { it.first })
                    published = shuffled
                } else {
                    val ids = (1..6).filter { random.nextInt(3) != 0 }.shuffled(random).map { "t$it" }
                    val specs = ids.map { "$it:${pool[random.nextInt(pool.size)]}" }.toTypedArray()
                    published = order.update(*specs)
                    val placed = order.placement().map { it.first }
                    assertEquals("each terminal once, $where", ids.toSet(), published.toSet())
                    assertEquals(ids.size, published.size)
                    val others = ids.filter { it !in placed }
                    assertEquals("the placed first, the others in the order of the snapshot, $where", placed + others, published)
                    val survivors = placedBefore.filter { it in placed }
                    assertEquals("a snapshot never moves a placed terminal, $where", survivors, placed.filter { it in placedBefore })
                }
                val placement = order.placement()
                val entries = placement.mapNotNull { it.second }
                assertEquals("the entries follow the order of the placed terminals, $where", entries.sorted(), entries)
                assertEquals(entries.distinct(), entries)
                val unnumbered = placement.dropWhile { it.second != null }
                assertTrue("the terminals without an entry are last, $where", unnumbered.all { it.second == null })
                assertTrue(entries.all { it < order.hints.size })
                assertTrue(order.hints.size <= MAX_STORED_TERMINAL_NAMES)
                for ((id, entry) in placement) {
                    if (entry == null) continue
                    assertEquals("the entry holds the name of its terminal, $where", storedNameOf(titles.getValue(id)), order.hints[entry])
                }
            }
        }
    }
}
