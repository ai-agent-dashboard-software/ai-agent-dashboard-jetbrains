package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/** The programs of the agents as the menu of a project asks for them: from memory, and with a way to be told when the first search ends. */
class AgentProgramsTest : BasePlatformTestCase() {
    private val programs get() = service<AgentPrograms>()

    fun testTheTestsFindNoAgentOfTheMachineTheyRunOn() {
        programs.cache.refreshNow()

        assertEquals(emptyList<String>(), programs.installed().map { it.id })
        assertEquals(emptyList<String>(), programs.knownInstalled().orEmpty().map { it.id })
    }

    fun testAfterTheSearchTheKnownListIsNotNullAndTheWaitForTheSearchEndsAtOnce() {
        programs.cache.refreshNow()
        var told = false

        programs.afterSearched { told = true }

        assertNotNull(programs.knownInstalled())
        assertTrue(told)
    }

    fun testTheMenuOfAProjectThatIsNotListedHasNothingToWaitFor() {
        programs.cache.refreshNow()
        var told = 0

        service<AiAgentDashboardModel>().afterSessionsLooked("/not/listed") { told++ }
        service<AiAgentDashboardModel>().refreshSessionHistory("/not/listed")

        assertEquals(1, told)
    }

    fun testAnAgentThatIsInstalledMeanwhileIsKnownAfterTheNextRefresh() {
        programs.cache.refreshNow()
        assertEquals(emptyList<String>(), programs.installed().map { it.id })
        val settings = service<tools.automatis.aiagentdashboard.settings.AgentProgramSettings>()
        val file =
            java.nio.file.Files
                .createTempFile("tmp_agent", "")
        file.toFile().setExecutable(true)
        try {
            settings.setPath("grok", file.toString())

            programs.cache.refreshNow()

            assertEquals(listOf("grok"), programs.installed().map { it.id })
        } finally {
            settings.setPath("grok", null)
            java.nio.file.Files
                .deleteIfExists(file)
            programs.cache.refreshNow()
        }
    }
}
