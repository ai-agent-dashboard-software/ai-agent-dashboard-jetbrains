package tools.automatis.aiagentdashboard.hooks

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** The choices of the user as the IDE keeps them, and the old choice of the question that was about Kimi Code only. */
class HookConsentTest : BasePlatformTestCase() {
    private val keys =
        listOf(
            "aiAgentDashboard.agentHooks.agreed",
            "aiAgentDashboard.agentHooks.declined",
            "aiAgentDashboard.agentHooks.removedByUser",
            "aiAgentDashboard.kimiHook.declined",
            "aiAgentDashboard.agentHooks.removedOnUnloadAt",
        )

    override fun setUp() {
        super.setUp()
        Disposer.register(testRootDisposable) { keys.forEach { PropertiesComponent.getInstance().unsetValue(it) } }
        keys.forEach { PropertiesComponent.getInstance().unsetValue(it) }
    }

    fun testNothingIsDecidedAtFirst() {
        val consent = IdeHookConsent()

        assertFalse(consent.agreed)
        assertFalse(consent.declined)
        assertFalse(consent.isRemovedByUser("kimi-code"))
    }

    fun testTheAgreementAndDontAskAgainAreKept() {
        IdeHookConsent().agreed = true
        IdeHookConsent().declined = true

        assertTrue(IdeHookConsent().agreed)
        assertTrue(IdeHookConsent().declined)
    }

    fun testDontAskAgainOfTheOldQuestionAboutKimiCodeStillCounts() {
        PropertiesComponent.getInstance().setValue("aiAgentDashboard.kimiHook.declined", true)

        assertTrue(IdeHookConsent().declined)
    }

    fun testARemovalIsKeptForEachAgentAndCanBeTakenBack() {
        val consent = IdeHookConsent()

        consent.setRemovedByUser("kimi-code", true)
        consent.setRemovedByUser("antigravity-cli", true)
        assertTrue(IdeHookConsent().isRemovedByUser("kimi-code"))
        assertTrue(IdeHookConsent().isRemovedByUser("antigravity-cli"))
        assertFalse(IdeHookConsent().isRemovedByUser("codex"))

        consent.setRemovedByUser("kimi-code", false)
        assertFalse(IdeHookConsent().isRemovedByUser("kimi-code"))
        assertTrue(IdeHookConsent().isRemovedByUser("antigravity-cli"))
    }

    fun testTheMemoryOfTheKeeperKeepsARemovalAndForgetsIt() {
        val memory = IdeHookMemory()
        assertNull(memory.removal())

        memory.remember(HookRemoval(7L, setOf("kimi-code", "antigravity-cli")))
        assertEquals(HookRemoval(7L, setOf("kimi-code", "antigravity-cli")), IdeHookMemory().removal())

        memory.remember(null)
        assertNull(IdeHookMemory().removal())
    }
}
