package tools.automatis.aiagentdashboard.kimi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KimiConfigBlockTest {
    private val script = "/home/user/.kimi-code/ai-agent-dashboard/state-hook.sh"
    private val user = "default_model = \"kimi\"\n\n[[hooks]]\nevent = \"Notification\"\ncommand = \"say done\"\n"

    private fun added(text: String): String = (KimiConfigBlock.add(text, script) as KimiConfigBlock.Edit.Changed).text

    @Test
    fun theBlockHasOneHookForEachEventThatTheScriptReports() {
        val block = KimiConfigBlock.block(script, "\n")

        val events = Regex("""event = "(\w+)"""").findAll(block).map { it.groupValues[1] }.toList()
        assertEquals(KimiEvent.entries.map { it.name }.sorted(), events.distinct().sorted())
        assertTrue(block.startsWith(KimiConfigBlock.BEGIN))
        assertTrue(block.trimEnd().endsWith(KimiConfigBlock.END))
    }

    @Test
    fun theToolEventsAreLimitedToTheToolsThatAsk() {
        val block = KimiConfigBlock.block(script, "\n")

        for (event in listOf("PreToolUse", "PostToolUse", "PostToolUseFailure")) {
            assertTrue(event, block.contains("event = \"$event\"\nmatcher = \"^(AskUserQuestion|ExitPlanMode)$\"\n"))
        }
        assertEquals(3, Regex("matcher = ").findAll(block).count())
    }

    @Test
    fun everyHookRunsTheScriptWithExecAndOnlyUsesTheFieldsThatKimiAllows() {
        val block = KimiConfigBlock.block(script, "\n")

        for (hook in block.split("[[hooks]]\n").drop(1)) {
            val keys =
                hook
                    .lines()
                    .filter { it.isNotBlank() && !it.startsWith("#") }
                    .map { it.substringBefore(" =") }
            assertTrue(keys.toString(), keys.all { it in setOf("event", "matcher", "command", "timeout") })
            assertTrue(hook.contains("command = \"exec /bin/sh '$script'\"\n"))
        }
    }

    @Test
    fun aPathWithQuotesIsEscapedForTheShellAndForToml() {
        val block = KimiConfigBlock.block("/home/user/o'brien/\"x\"/a\\b/state-hook.sh", "\n")

        assertTrue(block.contains("""command = "exec /bin/sh '/home/user/o'\\''brien/\"x\"/a\\b/state-hook.sh'""""))
    }

    @Test
    fun addAppendsTheBlockAfterTheUserEntriesAndLeavesThemAsTheyAre() {
        val result = added(user)

        assertTrue(result.startsWith(user + "\n" + KimiConfigBlock.BEGIN))
        assertTrue(KimiConfigBlock.isPresent(result))
    }

    @Test
    fun addToAnEmptyFileMakesTheBlockAlone() {
        val result = added("")

        assertTrue(result.startsWith(KimiConfigBlock.BEGIN))
    }

    @Test
    fun addToAFileWithoutAFinalNewlineStartsTheBlockOnALineOfItsOwn() {
        val result = added("a = 1")

        assertTrue(result.startsWith("a = 1\n\n" + KimiConfigBlock.BEGIN))
    }

    @Test
    fun theBlockFollowsTheLineEndingsOfTheFile() {
        val result = added("a = 1\r\nb = 2\r\n")

        assertFalse(Regex("(?<!\r)\n").containsMatchIn(result))
    }

    @Test
    fun removeGivesBackWhatTheFileWasBeforeTheAdd() {
        for (original in listOf(user, "", "a = 1\n", user + "\n", "a = 1\r\n")) {
            val result = KimiConfigBlock.remove(added(original)) as KimiConfigBlock.Edit.Changed

            assertEquals(original, result.text)
        }
    }

    @Test
    fun removeKeepsWhatTheUserWroteAfterTheBlock() {
        val text = added(user) + "\n[extra]\nx = 1\n"

        val result = KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed

        assertEquals(user + "\n[extra]\nx = 1\n", result.text)
    }

    @Test
    fun addTwiceChangesNothingTheSecondTime() {
        assertEquals(KimiConfigBlock.Edit.Unchanged, KimiConfigBlock.add(added(user), script))
    }

    @Test
    fun removeWithoutABlockChangesNothing() {
        assertEquals(KimiConfigBlock.Edit.Unchanged, KimiConfigBlock.remove(user))
    }

    @Test
    fun aDamagedBlockIsNotTouched() {
        val damaged = user + "\n" + KimiConfigBlock.BEGIN + "\n[[hooks]]\n"
        assertEquals(KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.DAMAGED_BLOCK), KimiConfigBlock.add(damaged, script))
        assertEquals(KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.DAMAGED_BLOCK), KimiConfigBlock.remove(damaged))
        val endOnly = user + KimiConfigBlock.END + "\n"
        assertEquals(KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.DAMAGED_BLOCK), KimiConfigBlock.add(endOnly, script))
        val twice = added(user) + added(user).substring(user.length)
        assertEquals(KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.DAMAGED_BLOCK), KimiConfigBlock.remove(twice))
    }

    @Test
    fun anotherSpellingOfTheHooksIsNotMixedWith() {
        for (text in listOf("hooks = []\n", "  hooks=[{event='x'}]\n", "[hooks]\nx = 1\n", "[hooks.a]\n", "hooks.x = 1\n", "[ hooks ]\n")) {
            assertEquals(text, KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.OTHER_HOOKS), KimiConfigBlock.add(text, script))
        }
    }

    @Test
    fun theHooksArrayOfTablesOfTheUserIsFine() {
        assertTrue(KimiConfigBlock.add("[[hooks]]\nevent = \"Stop\"\ncommand = \"x\"\n", script) is KimiConfigBlock.Edit.Changed)
        assertTrue(KimiConfigBlock.add("my_hooks = 1\n[tools.hooks]\n", script) is KimiConfigBlock.Edit.Changed)
    }

    @Test
    fun aFileWithAControlCharacterIsNotTouched() {
        assertEquals(
            KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.NOT_TEXT),
            KimiConfigBlock.add("a = 1\u0000\n", script),
        )
    }

    @Test
    fun aScriptPathWithAControlCharacterIsRefused() {
        assertEquals(
            KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.BAD_PATH),
            KimiConfigBlock.add("", "/home/user/x\n/state-hook.sh"),
        )
    }
}
