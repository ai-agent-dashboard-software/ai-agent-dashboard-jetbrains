package tools.automatis.aiagentdashboard.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.agy.AgyHookPlugin
import tools.automatis.aiagentdashboard.agy.AgyHookScript
import tools.automatis.aiagentdashboard.kimi.KimiConfigBlock
import tools.automatis.aiagentdashboard.kimi.KimiHookScript
import java.nio.file.Files
import java.security.MessageDigest

class HookFormatTest {
    @Test
    fun theNumberIsReadFromItsLineAndAScriptWithoutOneIsOlder() {
        assertEquals(7, HookFormat.of("#!/bin/sh\n# hook-format: 7\necho\n"))
        assertEquals(7, HookFormat.of("#!/bin/sh\r\n# hook-format: 7\r\necho\r\n"))
        assertEquals(0, HookFormat.of("#!/bin/sh\necho\n"))
        assertEquals(0, HookFormat.of("#!/bin/sh\n# hook-format: x\n"))
        assertEquals(0, HookFormat.of("#!/bin/sh\n  # hook-format: 7\n"))
        assertEquals(0, HookFormat.of(""))
    }

    @Test
    fun theNumberOfAFileThatIsMissingOrNotTextIsZero() {
        val dir = Files.createTempDirectory("tmp_hook_format")
        try {
            assertEquals(0, HookFormat.of(dir.resolve("missing.sh")))
            assertEquals(0, HookFormat.of(dir))
            val binary = dir.resolve("binary.sh")
            Files.write(binary, byteArrayOf(0x23, 0x20, 0xC3.toByte(), 0x28))
            assertEquals(0, HookFormat.of(binary))
            val script = dir.resolve("state-hook.sh")
            Files.writeString(script, "#!/bin/sh\n# hook-format: 3\n")
            assertEquals(3, HookFormat.of(script))
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun theScriptsOfThePluginCarryTheirNumber() {
        assertEquals(AgyHookPlugin.FORMAT, HookFormat.of(AgyHookScript.text))
        assertEquals(KimiHookScript.FORMAT, HookFormat.of(KimiHookScript.text))
        assertEquals(AgyHookPlugin.FORMAT, HookFormat.of(AgyHookPlugin.files.getValue("scripts/state-hook.sh")))
        assertTrue(!AgyHookScript.text.contains("@HOOK_FORMAT@") && !KimiHookScript.text.contains("@HOOK_FORMAT@"))
    }

    // The number must rise whenever the files change, or an older plugin and a newer one with the same number would write in turns. This test
    // fails when a file changed and says what to do.
    @Test
    fun theNumberRisesWheneverTheFilesChange() {
        assertEquals(
            "The files of the Antigravity plugin changed: raise AgyHookPlugin.FORMAT and set this fingerprint.",
            AGY_FINGERPRINT[AgyHookPlugin.FORMAT],
            fingerprint(AgyHookPlugin.files.toSortedMap().map { "${it.key}\n${it.value}" }),
        )
        assertEquals(
            "The script or the events of Kimi Code changed: raise KimiHookScript.FORMAT and set this fingerprint.",
            KIMI_FINGERPRINT[KimiHookScript.FORMAT],
            fingerprint(listOf(KimiHookScript.text, KimiConfigBlock.block("/home/user/ai-agent-dashboard/state-hook.sh", "\n"))),
        )
    }

    private fun fingerprint(parts: List<String>): String =
        MessageDigest
            .getInstance("SHA-256")
            .digest(parts.joinToString("\u0000").toByteArray())
            .joinToString("") { "%02x".format(it) }

    private companion object {
        val AGY_FINGERPRINT = mapOf(2 to "d5f9468dd5be3754484c48a15576ac5608248032d07bc8ad09bcfd2d374a7003")
        val KIMI_FINGERPRINT = mapOf(2 to "e1bfb357eea5ba0a7b5499b8d2d704eb71528e224f6c721715d7208d825e2675")
    }
}
