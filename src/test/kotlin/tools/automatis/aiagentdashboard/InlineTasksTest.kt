package tools.automatis.aiagentdashboard

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InlineTasksTest {
    // A task that fails must not cancel the tasks of the tests that run after it: a cancelled scope stops every task at its first
    // suspension, and a look that has not finished is then silent.
    @Test
    fun aTaskThatFailsDoesNotStopTheTasksThatFollowIt() {
        assertThrows(OutOfMemoryError::class.java) { InlineTasks.run { throw OutOfMemoryError("test") } }
        val gate = CompletableDeferred<Int>()
        var result = 0

        InlineTasks.run { result = coroutineScope { async { gate.await() }.await() } }
        gate.complete(7)
        InlineTasks.rethrow()

        assertEquals(7, result)
    }
}
