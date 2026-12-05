package tools.automatis.aiagentdashboard.terminal

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import tools.automatis.aiagentdashboard.runPumped

/** The call of a static method of the platform, which the functions of an object of the platform are, such as those of `ActionUtil`. */
class PlatformCallStaticTest : BasePlatformTestCase() {
    private val integer: Class<*> = Class.forName("java.lang.Integer")

    fun testAStaticMethodIsCalledWithItsArgumentsAndGivesItsResult() {
        assertEquals(7, runPumped { PlatformCall.ofStatic(integer, "sum", 3, 4).await() })
    }

    fun testAnArgumentThatIsACallIsMadeAtTheMomentOfTheCallAndAfterThePreviousCall() {
        val order = mutableListOf<String>()
        val first = PlatformCall.of(MutableList::class.java, order, "add", "first")
        val sum = PlatformCall.ofStatic(integer, "sum", 1, PlatformCall.ofStatic(integer, "max", 5, 6))

        assertEquals(7, runPumped { first.then(sum).await() })
        assertEquals(listOf("first"), order)
    }

    fun testAnInstanceMethodIsNotTakenForAStaticOneAndTheOtherWayRound() {
        val staticFailure = runCatching { PlatformCall.ofStatic(MutableList::class.java, "add", "x") }.exceptionOrNull()
        val instanceFailure = runCatching { PlatformCall.of(StringBuilder::class.java, StringBuilder(), "sum", 1, 2) }.exceptionOrNull()

        assertTrue(staticFailure is IllegalStateException)
        assertTrue(instanceFailure is IllegalStateException)
    }
}
