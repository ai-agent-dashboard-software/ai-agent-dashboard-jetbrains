import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask.FailureLevel
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
    id("org.jlleitschuh.gradle.ktlint") version "14.2.0"
}

version = "1.0.3"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

// Build-time tool that writes the local plugin repository. It is not part of the plugin; it has its own source
// set so that it does not need the IDE, and the unit tests of the test source set can call it.
val repositoryTool: SourceSet = sourceSets.create("repositoryTool")

dependencies {
    intellijPlatform {
        intellijIdea("2026.3.0.1")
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

// The IDEs that verifyPlugin checks the plugin against, with the version of each. The property verifyIdes limits the
// run to the named products by the product code of the platform type (IU, WS, PY, PS, GO; the case does not
// matter), separated by commas. A name that is not in this list fails the build, so a typo cannot end in a
// verification of nothing.
val verifierIdes: Map<IntelliJPlatformType, String> =
    linkedMapOf(
        IntelliJPlatformType.IntellijIdea to "2026.3.0.1",
        IntelliJPlatformType.WebStorm to "2026.3.0.1",
        IntelliJPlatformType.PyCharm to "2026.3.0.2",
        IntelliJPlatformType.PhpStorm to "2026.3.0.1",
        IntelliJPlatformType.GoLand to "2026.3.0.1",
    )

val selectedVerifierIdes: Map<IntelliJPlatformType, String> =
    providers.gradleProperty("verifyIdes").orNull.let { requested ->
        if (requested == null) {
            verifierIdes
        } else {
            val names = requested.split(',').map { it.trim().uppercase() }
            val known = verifierIdes.keys.map { it.code }
            val unknown = names.filter { it !in known }
            if (unknown.isNotEmpty()) {
                throw GradleException(
                    "Unknown product in -PverifyIdes=$requested: ${unknown.joinToString { "'$it'" }}. " +
                        "Use a comma-separated list of ${known.joinToString(", ")}, or leave the property out to verify all of them.",
                )
            }
            verifierIdes.filterKeys { it.code in names }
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
            sinceBuild = "263"
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        // Fail the release check on an incompatible build and on a build that would need an IDE restart.
        failureLevel =
            listOf(
                FailureLevel.COMPATIBILITY_PROBLEMS,
                FailureLevel.NOT_DYNAMIC,
            )
        // The 2026.3 release builds of the products that the plugin should work in, as close as the releases allow to
        // the IntelliJ IDEA build that the plugin is built against (263.7307.353): WebStorm 263.7307.348, PyCharm
        // 263.7307.351, PhpStorm 263.7307.352 and GoLand 263.7307.354. With no property set, all of them are verified.
        // -PverifyIdes=GO,WS limits the run to the named products (CI verifies one product per job).
        ides {
            selectedVerifierIdes.forEach { (type, version) -> create(type, version) }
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
    testLogging {
        events(TestLogEvent.SKIPPED)
    }
    addTestListener(TestSummaryListener())
}
