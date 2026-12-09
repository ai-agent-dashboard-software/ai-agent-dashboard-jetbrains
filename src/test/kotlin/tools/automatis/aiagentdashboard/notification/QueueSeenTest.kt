package tools.automatis.aiagentdashboard.notification

import org.junit.Assert.assertEquals
import org.junit.Test

/** How the Queue block stands in for the notifications: the option and the open panel put it in sight, and the IDE says which notification it replaces. */
class QueueSeenTest {
    private fun sight(
        queueOn: Boolean,
        ideActive: Boolean,
        panelOpen: Boolean,
    ) = QueueSeen({ queueOn }, { ideActive }, { panelOpen }).sight()

    @Test
    fun theQueueIsInSightOnlyWithTheOptionOnAndThePanelOpenAndTheIdeSaysHow() {
        for (ideActive in listOf(false, true)) {
            assertEquals(QueueSight.OUT_OF_SIGHT, sight(queueOn = false, ideActive = ideActive, panelOpen = true))
            assertEquals(QueueSight.OUT_OF_SIGHT, sight(queueOn = true, ideActive = ideActive, panelOpen = false))
            assertEquals(QueueSight.OUT_OF_SIGHT, sight(queueOn = false, ideActive = ideActive, panelOpen = false))
        }
        assertEquals(QueueSight.IDE_ACTIVE, sight(queueOn = true, ideActive = true, panelOpen = true))
        assertEquals(QueueSight.IDE_IN_BACKGROUND, sight(queueOn = true, ideActive = false, panelOpen = true))
    }

    @Test
    fun theFactsAreReadWhenAskedAndTheOptionAndThePanelBeforeTheIde() {
        val asked = mutableListOf<String>()
        val answer =
            QueueSeen({
                asked += "queue"
                false
            }, {
                asked += "active"
                true
            }, {
                asked += "panel"
                true
            })

        assertEquals(QueueSight.OUT_OF_SIGHT, answer.sight())
        assertEquals("an option that is off ends the question", listOf("queue"), asked)
        asked.clear()
        assertEquals(
            QueueSight.OUT_OF_SIGHT,
            QueueSeen({ true }, {
                asked += "active"
                true
            }, {
                asked += "panel"
                false
            }).sight(),
        )
        assertEquals("a closed panel ends it before the IDE is asked", listOf("panel"), asked)
    }

    @Test
    fun theQueueThatIsNeverInSightIsTheDefault() {
        assertEquals(QueueSight.OUT_OF_SIGHT, QueueInView.Never.sight())
    }
}
