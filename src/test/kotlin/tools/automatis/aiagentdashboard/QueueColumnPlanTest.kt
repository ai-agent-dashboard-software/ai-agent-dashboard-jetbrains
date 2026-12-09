package tools.automatis.aiagentdashboard

import junit.framework.TestCase

/** How the width of the view is shared between the Queue column and the project columns, with a font-free pure function. */
class QueueColumnPlanTest : TestCase() {
    private val min = 220
    private val max = 320

    private fun plan(
        available: Int,
        others: Int,
        chosen: Int? = null,
    ) = planQueueColumns(available, min, max, others, chosen)

    // The columns fill the width: no empty strip between the project columns and the queue or the edge of the view.
    private fun assertFilled(
        available: Int,
        plan: QueueColumnPlan,
    ) = assertEquals(available, plan.queueWidth + plan.blockColumns * plan.blockColumnWidth + plan.remainder)

    fun testWithoutAChosenWidthTheQueueIsAsWideAsAProjectColumn() {
        val plan = plan(available = 4 * min, others = 8)

        assertEquals(3, plan.blockColumns)
        assertEquals(min, plan.queueWidth)
        assertEquals(min, plan.blockColumnWidth)
        assertFilled(4 * min, plan)
    }

    // A few projects stretch to fill the project area: no maximum width of a column while the queue has a column of its own.
    fun testFewProjectsStretchToTheWholeProjectAreaWithoutAMaximum() {
        val plan = plan(available = 10 * min, others = 2)

        assertEquals(2, plan.blockColumns)
        assertEquals("the queue is as wide as a maximum project column", max, plan.queueWidth)
        assertEquals("the two columns share the rest, 1880 pixels", (10 * min - max) / 2, plan.blockColumnWidth)
        assertTrue(plan.blockColumnWidth > max)
        assertFilled(10 * min, plan)
    }

    // The reported case: a wide chosen queue and three projects. The chosen width is used as it is, and the project area, which holds one minimum column, is all one column.
    fun testAWideChosenQueueIsKeptAndTheProjectColumnsFillTheAreaThatIsLeft() {
        val plan = plan(available = 1100, others = 3, chosen = 700)

        assertEquals("the chosen width is not changed", 700, plan.queueWidth)
        assertEquals(1, plan.blockColumns)
        assertEquals("the one column takes the whole area, there is no gap", 400, plan.blockColumnWidth)
        assertFilled(1100, plan)
    }

    fun testAChosenWidthIsTheWidthOfTheQueueAndTheProjectColumnsShareTheRestEqually() {
        val plan = plan(available = 1000, others = 8, chosen = 400)

        assertEquals(400, plan.queueWidth)
        assertEquals("600 pixels hold two minimum columns", 2, plan.blockColumns)
        assertEquals(300, plan.blockColumnWidth)
        assertFilled(1000, plan)
    }

    fun testAnUnevenAreaGivesTheLeftoverPixelsToTheFirstColumns() {
        val plan = plan(available = 1001, others = 8, chosen = 400)

        assertEquals(400, plan.queueWidth)
        assertEquals(2, plan.blockColumns)
        assertEquals(300, plan.blockColumnWidth)
        assertEquals(1, plan.remainder)
        assertFilled(1001, plan)
    }

    fun testFewBlocksTakeFewColumnsAndTheyShareTheWholeAreaWhateverTheChosenWidth() {
        val plan = plan(available = 2000, others = 2, chosen = 300)

        assertEquals(300, plan.queueWidth)
        assertEquals("at most one column for each block", 2, plan.blockColumns)
        assertEquals(850, plan.blockColumnWidth)
        assertFilled(2000, plan)
        assertEquals(7, plan(available = 2000, others = 8, chosen = 300).blockColumns)
    }

    fun testAChosenWidthIsClampedToTheMinimumColumn() {
        val plan = plan(available = 1000, others = 3, chosen = 50)

        assertEquals(min, plan.queueWidth)
        assertFilled(1000, plan)
    }

    fun testAChosenWidthIsClampedSoThatOneMinimumProjectColumnStillFits() {
        val plan = plan(available = 1000, others = 3, chosen = 5000)

        assertEquals(1000 - min, plan.queueWidth)
        assertEquals(1, plan.blockColumns)
        assertEquals(min, plan.blockColumnWidth)
        assertFilled(1000, plan)
    }

    fun testTheSameChosenWidthIsClampedAgainWhenTheViewGetsNarrowerAndTheValueIsNeverChanged() {
        val chosen = 600
        val wide = plan(available = 1200, others = 3, chosen = chosen)
        val narrow = plan(available = 700, others = 3, chosen = chosen)

        assertEquals(600, wide.queueWidth)
        assertEquals(700 - min, narrow.queueWidth)
        assertEquals(600, plan(available = 1200, others = 3, chosen = chosen).queueWidth)
        assertFilled(700, narrow)
    }
}
