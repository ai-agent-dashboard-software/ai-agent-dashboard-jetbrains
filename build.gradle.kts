import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask.FailureLevel
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

version = "1.4.33"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

// The IntelliJ IDEA that the plugin is compiled against and that the tests run in: the lowest release that the plugin
// supports (since-build 261, IDE 2026.1). A plugin that is compiled against a newer platform can call members that an
// older one lacks, and the Kotlin compiler also writes calls that depend on the platform version (the verifier found
// them when the plugin was compiled against 2026.3 and checked against 2026.2). The one exception is a run of the tests
// in a newer IDE: -PplatformVersion=2026.3.0.1 compiles and tests against that version instead. CI uses it for its job of
// the newest IDE. The plugin zip of a release is always built without the property.
val platformVersion: Provider<String> = providers.gradleProperty("platformVersion").orElse("2026.1.5.2")

// Build-time tool that writes the local plugin repository. It is not part of the plugin; it has its own source
// set so that it does not need the IDE, and the unit tests of the test source set can call it.
val repositoryTool: SourceSet = sourceSets.create("repositoryTool")

dependencies {
    intellijPlatform {
        intellijIdea(platformVersion)
        bundledPlugin("org.jetbrains.plugins.terminal")
        testFramework(org.jetbrains.intellij.platform.gradle.TestFrameworkType.Platform)
        pluginVerifier()
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
    // The default stdlib dependency is switched off for this build (kotlin.stdlib.default.dependency=false in
    // gradle.properties), and the repository tool runs outside the IDE, so it declares the stdlib itself.
    add(repositoryTool.implementationConfigurationName, kotlin("stdlib"))
    testImplementation(repositoryTool.output)
}

// The Apache License 2.0 asks that a binary distribution carries the licence text. LICENSE and NOTICE stay at the
// repository root, the only source of each file, and are copied into META-INF of the main resources, so the plugin
// jar and the test class path both have META-INF/LICENSE and META-INF/NOTICE.
tasks.processResources {
    from(files("LICENSE", "NOTICE")) {
        into("META-INF")
    }
}

// True in the build of a release: the release workflow passes -PreleaseTag=v<version> to that build and to no other.
val isReleaseBuild: Provider<Boolean> = providers.gradleProperty("releaseTag").map { true }.orElse(false)

// Writes the version of the plugin into a resource of the plugin jar, in a build that is not a release. The header of the tool
// window shows it after the name, so that the person who tests such a build sees which version is installed. The build of a
// release gets no resource, and its header is the name alone. The version and the kind of the build are inputs, so that a change
// of the version or of the property runs the task again, and the task removes what it wrote earlier, so that a resource of an
// earlier run does not stay in the jar. The task is an abstract class with typed properties and does not capture the build script,
// which keeps it safe for the configuration cache.
abstract class WriteBuildVersion : DefaultTask() {
    @get:Input
    abstract val pluginVersion: Property<String>

    @get:Input
    abstract val releaseBuild: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun write() {
        val directory = outputDirectory.get().asFile
        directory.deleteRecursively()
        directory.mkdirs()
        if (!releaseBuild.get()) {
            val file = directory.resolve("tools/automatis/aiagentdashboard/build-version.txt")
            file.parentFile.mkdirs()
            file.writeText(pluginVersion.get())
        }
    }
}

val buildVersion = version.toString()

val writeBuildVersion =
    tasks.register<WriteBuildVersion>("writeBuildVersion") {
        group = "build"
        description = "Writes the version of the plugin into a resource of the jar, unless the build is a release (-PreleaseTag)."
        pluginVersion.set(buildVersion)
        releaseBuild.set(isReleaseBuild)
        outputDirectory.set(layout.buildDirectory.dir("generated/build-version"))
    }

tasks.processResources {
    from(writeBuildVersion)
}

kotlin {
    jvmToolchain(25)
    compilerOptions {
        // Compile interface default methods as JVM default methods without compatibility bridges. The bridges
        // would copy the deprecated and experimental default methods of ToolWindowFactory into the plugin class.
        jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
    }
}

ktlint {
    version.set("1.8.0")
}

// One IDE that verifyPlugin checks the plugin against: the product, the release of the platform (261 is IDE 2026.1) and
// the version of the distribution.
data class VerifierIde(
    val type: IntelliJPlatformType,
    val release: String,
    val version: String,
)

// The IDEs that verifyPlugin checks the plugin against. IntelliJ IDEA is verified in all three releases that the plugin
// supports. The other products are verified in the lowest release (the one that the plugin is compiled against, so its
// own members are checked as they are) and in the newest one; the releases between are covered by IntelliJ IDEA, which
// has the same platform. Each release uses the build of the product that is as close as the releases allow to the
// IntelliJ IDEA build of that release: 261.27258.x for 2026.1, and 263.7307.x for 2026.3.
val verifierIdes: List<VerifierIde> =
    listOf(
        VerifierIde(IntelliJPlatformType.IntellijIdea, "261", "2026.1.5.2"),
        VerifierIde(IntelliJPlatformType.IntellijIdea, "262", "2026.2.5.1"),
        VerifierIde(IntelliJPlatformType.IntellijIdea, "263", "2026.3.0.1"),
        VerifierIde(IntelliJPlatformType.WebStorm, "261", "2026.1.5.2"),
        VerifierIde(IntelliJPlatformType.WebStorm, "263", "2026.3.0.1"),
        VerifierIde(IntelliJPlatformType.PyCharm, "261", "2026.1.5.2"),
        VerifierIde(IntelliJPlatformType.PyCharm, "263", "2026.3.0.2"),
        VerifierIde(IntelliJPlatformType.PhpStorm, "261", "2026.1.5.2"),
        VerifierIde(IntelliJPlatformType.PhpStorm, "263", "2026.3.0.1"),
        VerifierIde(IntelliJPlatformType.GoLand, "261", "2026.1.5.2"),
        VerifierIde(IntelliJPlatformType.GoLand, "263", "2026.3.0.1"),
    )

// The property verifyIdes limits the run to the named IDEs, separated by commas. A name is the product code of the
// platform type (IU, WS, PY, PS, GO; the case does not matter), which selects every release of the product, or the code
// and the release (IU:262, WS:261), which selects one. A name that is not in the list fails the build, so a typo cannot
// end in a verification of nothing.
val selectedVerifierIdes: List<VerifierIde> =
    providers.gradleProperty("verifyIdes").orNull.let { requested ->
        if (requested == null) {
            verifierIdes
        } else {
            val names = requested.split(',').map { it.trim().uppercase() }
            val known = verifierIdes.map { "${it.type.code}:${it.release}" }
            val unknown = names.filter { name -> verifierIdes.none { name == it.type.code || name == "${it.type.code}:${it.release}" } }
            if (unknown.isNotEmpty()) {
                throw GradleException(
                    "Unknown IDE in -PverifyIdes=$requested: ${unknown.joinToString { "'$it'" }}. " +
                        "Use a comma-separated list of the product codes ${verifierIdes.map { it.type.code }.distinct().joinToString(
                            ", ",
                        )} " +
                        "or of the codes with a release (${known.joinToString(", ")}), or leave the property out to verify all of them.",
                )
            }
            verifierIdes.filter { ide -> names.any { it == ide.type.code || it == "${ide.type.code}:${ide.release}" } }
        }
    }

intellijPlatform {
    // Disabled because the plugin has no settings pages, so there are no searchable options to index.
    // Re-enable it (remove this line) when the plugin adds a settings page.
    buildSearchableOptions = false
    // The plugin has no GUI Designer forms or Java @NotNull classes to instrument. Turning it off also
    // removes the Gradle 10 deprecation notice (Task.getAnt()) from the instrumentation tasks.
    instrumentCode = false
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "261"
            untilBuild = provider { null }
        }
    }
    publishing {
        // The token of JetBrains Marketplace comes from the environment only, so that it is never written into a file
        // or a log. The release workflow sets it for the publishing step and for no other. No channel is set, so the
        // plugin goes to the default (stable) channel.
        token = providers.environmentVariable("PUBLISH_TOKEN")
    }
    pluginVerification {
        // Fail on every finding of the verifier that JetBrains Marketplace flags on an upload: an incompatible build, a
        // build that would need an IDE restart, a use of the internal API (Marketplace rejected 1.1.14 for one), a use
        // of override-only, non-extendable or scheduled-for-removal API, a structure problem or a missing dependency.
        // Two kinds stay allowed: experimental API, which the plugin needs for the terminal and which Marketplace
        // accepts, and deprecated API, which Marketplace accepts and which a new IDE release can add to code that did
        // not change.
        failureLevel =
            FailureLevel.ALL.filterNot {
                it == FailureLevel.EXPERIMENTAL_API_USAGES || it == FailureLevel.DEPRECATED_API_USAGES
            }
        // The IDEs are listed in verifierIdes above. With no property set, all of them are verified.
        // -PverifyIdes=GO,WS:263 limits the run to the named ones (CI verifies one IDE per job).
        ides {
            selectedVerifierIdes.forEach { create(it.type, it.version) }
        }
    }
}

// Stops the build of a plugin repository when the version was already released: a released version must not be
// rebuilt under the same number, because the IDE offers an update only when the version number rises.
// It checks only the local git tags, so a tag that exists only on the remote is not seen. buildPluginRepository
// depends on it, and the plugin zip and the repository are written after it, so a rejected version writes neither;
// compile tasks that run earlier may already have run.
// The release workflow builds the repository on the commit that carries the tag v<version>, so the tag exists by
// definition. It passes -PreleaseTag=v<version>. The guard then does not look for an existing tag; it requires
// instead that the property equals v<version> and that the tag points at the checked-out commit (HEAD).
val checkVersionIsNew =
    tasks.register("checkVersionIsNew") {
        group = "verification"
        description =
            "Fails when the local git tag v<version> already exists, unless -PreleaseTag=v<version> states that " +
            "HEAD is the release of that tag. Needs a git checkout and git on PATH."
        // Local values only: the action must not capture the build script, to stay safe for the configuration cache.
        val releaseVersion = version.toString()
        val tag = "v$releaseVersion"
        val releaseTag = providers.gradleProperty("releaseTag")
        val needsGit = "The version check needs a git checkout and 'git' on PATH: run the build inside a git checkout with git on PATH."
        val gitTags =
            providers.exec {
                commandLine("git", "tag", "--list", tag)
                isIgnoreExitValue = true
            }
        val gitTagsAtHead =
            providers.exec {
                commandLine("git", "tag", "--points-at", "HEAD")
                isIgnoreExitValue = true
            }
        doLast {
            fun tagLines(
                exec: ExecOutput,
                command: String,
            ): List<String> {
                val exitValue =
                    try {
                        exec.result.get().exitValue
                    } catch (e: Exception) {
                        throw GradleException("Cannot run '$command' (${e.message ?: e.javaClass.simpleName}). $needsGit", e)
                    }
                if (exitValue != 0) {
                    throw GradleException("Cannot check the git tags: '$command' failed with exit code $exitValue. $needsGit")
                }
                return exec.standardOutput.asText
                    .get()
                    .lines()
                    .map { it.trim() }
            }
            if (releaseTag.isPresent) {
                if (releaseTag.get() != tag) {
                    throw GradleException(
                        "The release tag ${releaseTag.get()} does not match the version $releaseVersion of the build: " +
                            "the tag must be $tag.",
                    )
                }
                if (tag !in tagLines(gitTagsAtHead, "git tag --points-at HEAD")) {
                    throw GradleException(
                        "This build is not the release of $tag: the git tag $tag does not point at the checked-out commit. " +
                            "Build the release on the commit that the tag points at.",
                    )
                }
                return@doLast
            }
            if (tag in tagLines(gitTags, "git tag --list $tag")) {
                throw GradleException(
                    "Version $releaseVersion is already released: the git tag $tag exists. " +
                        "Raise the version in build.gradle.kts first. " +
                        "A released version must not be rebuilt under the same number.",
                )
            }
        }
    }

tasks.register<JavaExec>("buildPluginRepository") {
    group = "build"
    description = "Writes the plugin zip and an updatePlugins.xml that describes it to build/repository."
    dependsOn(tasks.buildPlugin, checkVersionIsNew)
    val pluginZip = tasks.buildPlugin.flatMap { it.archiveFile }
    // Local values only: the actions below must not capture the build script (configuration cache).
    val repositoryDir = layout.buildDirectory.dir("repository")
    inputs.file(pluginZip)
    outputs.dir(repositoryDir)
    classpath = repositoryTool.runtimeClasspath
    mainClass.set("tools.automatis.aiagentdashboard.repository.PluginRepositoryKt")
    argumentProviders.add(
        CommandLineArgumentProvider {
            listOf(pluginZip.get().asFile.path, repositoryDir.get().asFile.path)
        },
    )
    doFirst {
        repositoryDir.get().asFile.deleteRecursively()
    }
}

// With -PpublishArchive=<zip>, publishPlugin uploads that file and does not build the plugin again. The release
// workflow uses it to publish to JetBrains Marketplace the very zip that its build job made, verified and attached to
// the GitHub Release. Without the property, publishPlugin builds the plugin first, as usual.
providers.gradleProperty("publishArchive").orNull?.let { archive ->
    tasks.publishPlugin {
        archiveFiles.setFrom(file(archive))
    }
}

tasks.buildPlugin {
    // When both run in one build, run the guard first, so that a rejected version does not build the plugin zip.
    mustRunAfter(checkVersionIsNew)
}

// Makes a skipped test visible on a green run: Gradle prints the skipped tests only when a test fails, and a test
// that is skipped on CI (for example behind an Assume that is false there) would go unnoticed. Every test run now
// prints one line per skipped test (class and method) and one summary line at the end of the task, in the fixed
// form "Test summary: <tests> tests, <passed> passed, <failed> failed, <skipped> skipped" that a CI log can be
// searched for. The listener is a class of its own, not a closure of this script, so the test task stays safe for
// the configuration cache.
class TestSummaryListener : TestListener {
    private val logger = Logging.getLogger(TestSummaryListener::class.java)

    override fun beforeSuite(suite: TestDescriptor) = Unit

    override fun beforeTest(testDescriptor: TestDescriptor) = Unit

    override fun afterTest(
        testDescriptor: TestDescriptor,
        result: TestResult,
    ) = Unit

    override fun afterSuite(
        suite: TestDescriptor,
        result: TestResult,
    ) {
        // Only the root suite has no parent; it carries the totals of the whole run.
        if (suite.parent == null) {
            logger.lifecycle(
                "Test summary: ${result.testCount} tests, ${result.successfulTestCount} passed, " +
                    "${result.failedTestCount} failed, ${result.skippedTestCount} skipped",
            )
        }
    }
}

tasks.test {
    // The tests must give the same result in any parent environment. When Gradle runs from a terminal of an IDE that has this plugin installed, the
    // terminal holds the variables that the plugin sets for its agents (the plugin directories of Claude Code, the state files, the start file of the
    // shell); the test IDE would inherit them and the tests would see a value that they did not set.
    environment.keys.removeIf { name ->
        name == "CLAUDE_CODE_PLUGIN_DIRS" ||
            name.startsWith("AI_AGENT_DASHBOARD_") ||
            (name == "JEDITERM_SOURCE" && environment[name].toString().contains("ai-agent-dashboard"))
    }
    // Tells the tests whether this is the build of a release (-PreleaseTag), which has no version resource in the jar and shows no
    // version in the header of the tool window. The release workflow runs the tests with the property, so they must pass both ways.
    systemProperty("aiAgentDashboard.releaseBuild", isReleaseBuild.get().toString())
    // No test may read or write the files of the Kimi Code or the Antigravity of the person who runs it: the directories and the program below
    // do not exist, so neither is "installed" for any test, and the tests of the hooks use directories and programs of their own.
    systemProperty(
        "aiAgentDashboard.antigravityHome",
        layout.buildDirectory
            .dir("no-antigravity")
            .get()
            .asFile.path,
    )
    systemProperty(
        "aiAgentDashboard.agyExecutable",
        layout.buildDirectory
            .file("no-antigravity/agy")
            .get()
            .asFile.path,
    )
    // The search for the programs of the agents looks only in this directory, which does not exist, so no test finds an agent of the person who
    // runs it.
    systemProperty(
        "aiAgentDashboard.programDirectories",
        layout.buildDirectory
            .dir("no-agents")
            .get()
            .asFile.path,
    )
    // The same for the files of Grok and Codex that tell how a turn ended: the directories do not exist.
    systemProperty(
        "aiAgentDashboard.grokDirectory",
        layout.buildDirectory
            .dir("no-grok")
            .get()
            .asFile.path,
    )
    systemProperty(
        "aiAgentDashboard.codexDirectory",
        layout.buildDirectory
            .dir("no-codex")
            .get()
            .asFile.path,
    )
    systemProperty(
        "aiAgentDashboard.kimiCodeHome",
        layout.buildDirectory
            .dir("no-kimi-code")
            .get()
            .asFile.path,
    )
    // Nor may a test see the terminal of the IDE that runs Gradle: in a terminal of an IDE with this plugin installed,
    // the plugin of that IDE has set its own shell script and state files, and a shell that a test starts would take
    // them over (the customizer keeps a script that is already set as another plugin's).
    environment.keys.removeAll { it == "JEDITERM_SOURCE" || it.startsWith("AI_AGENT_DASHBOARD_") }
    testLogging {
        events(TestLogEvent.SKIPPED)
    }
    addTestListener(TestSummaryListener())
}
