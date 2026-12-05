package tools.automatis.aiagentdashboard

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.extensions.PluginId
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The header of the tool window shows the version only in a build that is not a release. The build tells the two apart by a resource
 * of the plugin jar, and the tests run both in such a build and in the build of a release (-PreleaseTag, which the release workflow
 * passes to `check`), so the expectations follow the system property that build.gradle.kts sets.
 */
class AiAgentDashboardBuildLabelTest : BasePlatformTestCase() {
    fun testTheHeaderHasTheVersionAfterTheNameWhenThereIsAVersion() {
        assertEquals("AI Agent Dashboard @ v1.3.7", AiAgentDashboardBuildLabel.headerTitle("AI Agent Dashboard", "1.3.7"))
    }

    fun testTheHeaderIsTheNameAloneWithoutAVersion() {
        assertEquals("AI Agent Dashboard", AiAgentDashboardBuildLabel.headerTitle("AI Agent Dashboard", null))
    }

    fun testTheResourceIsInTheJarOfABuildThatIsNotAReleaseAndNotInTheJarOfARelease() {
        val resource = AiAgentDashboardBuildLabel::class.java.getResource(AiAgentDashboardBuildLabel.VERSION_RESOURCE)

        if (isReleaseBuild()) {
            assertNull("the build of a release must not carry the version resource", resource)
        } else {
            assertNotNull("a build that is not a release must carry the version resource", resource)
        }
    }

    fun testTheBuildVersionIsTheVersionOfThePluginWhenTheBuildIsNotARelease() {
        val expected = if (isReleaseBuild()) null else PLUGIN_VERSION

        assertEquals(expected, AiAgentDashboardBuildLabel.buildVersion())
    }

    fun testTheHeaderOfThisBuildMatchesItsKind() {
        assertEquals(expectedHeader("AI Agent Dashboard"), AiAgentDashboardBuildLabel.headerTitle("AI Agent Dashboard"))
    }

    companion object {
        private val PLUGIN_VERSION: String
            get() = PluginManagerCore.getPlugin(PluginId.getId("ai-agent-dashboard"))!!.version

        fun isReleaseBuild(): Boolean = System.getProperty("aiAgentDashboard.releaseBuild") == "true"

        /** The text of the header that the tool window of this build must show for [name]. */
        fun expectedHeader(name: String): String = if (isReleaseBuild()) name else "$name @ v$PLUGIN_VERSION"
    }
}
