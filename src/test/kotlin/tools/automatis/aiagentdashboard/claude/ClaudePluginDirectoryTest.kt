package tools.automatis.aiagentdashboard.claude

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.file.Files
import java.nio.file.Path

/** The directory that the plugin writes for Claude Code: a plugin of one hook, which the IDE terminals load through an environment variable. */
class ClaudePluginDirectoryTest {
    private lateinit var parent: Path
    private lateinit var path: Path

    @Before
    fun setUp() {
        parent = Files.createTempDirectory("tmp_claude_plugin")
        path = parent.resolve("claude-plugin")
    }

    @After
    fun tearDown() {
        parent.toFile().deleteRecursively()
    }

    private fun read(relative: String) = Files.readString(path.resolve(relative))

    @Test
    fun writesTheThreeFilesOfAPluginWithTheOneHook() {
        assertTrue(ClaudePluginDirectory(path).ensure())

        assertEquals(ClaudeHookScript.pluginManifest, read(".claude-plugin/plugin.json"))
        assertEquals(ClaudeHookScript.hooks, read("hooks/hooks.json"))
        assertEquals(ClaudeHookScript.text, read("hooks/state-hook.sh"))
    }

    @Test
    fun theManifestNamesThePluginAndTheHooksOnlyRegisterTheFailureOfATurn() {
        val manifest = ClaudeHookScript.pluginManifest
        val hooks = ClaudeHookScript.hooks

        assertTrue(manifest.contains("\"name\""))
        assertTrue(hooks.contains("\"StopFailure\""))
        assertFalse(hooks.contains("\"Stop\""))
        assertFalse(hooks.contains("UserPromptSubmit"))
        assertTrue(hooks.contains("\${CLAUDE_PLUGIN_ROOT}/hooks/state-hook.sh"))
        assertEquals(1, Regex("\"command\":").findAll(hooks).count())
    }

    @Test
    fun theJsonFilesAreWellFormed() {
        for (text in listOf(ClaudeHookScript.pluginManifest, ClaudeHookScript.hooks)) {
            val parsed =
                com.google.gson.JsonParser
                    .parseString(text)
            assertTrue(parsed.isJsonObject)
        }
    }

    @Test
    fun aSecondCallLeavesTheFilesAsTheyAre() {
        val directory = ClaudePluginDirectory(path)
        directory.ensure()
        val before = Files.getLastModifiedTime(path.resolve("hooks/hooks.json"))
        Thread.sleep(20)

        assertTrue(directory.ensure())

        assertEquals(before, Files.getLastModifiedTime(path.resolve("hooks/hooks.json")))
    }

    @Test
    fun aFileThatDiffersIsWrittenAgain() {
        val directory = ClaudePluginDirectory(path)
        directory.ensure()
        Files.writeString(path.resolve("hooks/state-hook.sh"), "#!/bin/sh\necho changed\n")
        Files.delete(path.resolve(".claude-plugin/plugin.json"))

        assertTrue(directory.ensure())

        assertEquals(ClaudeHookScript.text, read("hooks/state-hook.sh"))
        assertEquals(ClaudeHookScript.pluginManifest, read(".claude-plugin/plugin.json"))
    }

    @Test
    fun aDirectoryThatCannotBeMadeIsNotReady() {
        Files.writeString(parent.resolve("blocker"), "file")

        assertFalse(ClaudePluginDirectory(parent.resolve("blocker").resolve("claude-plugin")).ensure())
    }
}
