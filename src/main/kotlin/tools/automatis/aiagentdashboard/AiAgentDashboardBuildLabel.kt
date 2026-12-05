package tools.automatis.aiagentdashboard

/**
 * The text of the tool window header. A build that is not a release carries its version in a resource of the plugin jar, and the
 * header shows it after the name ("AI Agent Dashboard @ v1.3.7"), so that the person who tests such a build sees which one is
 * installed. The build of a release has no such resource, and its header is the name alone.
 */
object AiAgentDashboardBuildLabel {
    /** The resource that the build writes into the jar of a build that is not a release. See the task of the same purpose in build.gradle.kts. */
    const val VERSION_RESOURCE = "/tools/automatis/aiagentdashboard/build-version.txt"

    fun headerTitle(name: String): String = headerTitle(name, buildVersion())

    fun headerTitle(
        name: String,
        buildVersion: String?,
    ): String = if (buildVersion == null) name else "$name @ v$buildVersion"

    /** The version that a build that is not a release carries, or null in the build of a release. */
    fun buildVersion(): String? =
        AiAgentDashboardBuildLabel::class.java
            .getResourceAsStream(VERSION_RESOURCE)
            ?.use { it.readBytes().toString(Charsets.UTF_8).trim() }
            ?.takeIf { it.isNotEmpty() }
}
