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

    // ---- The hooks of the plugin are found by their command, with or without the marker comments, in any layout of a TOML writer.

    private val toolEvents = setOf(KimiEvent.PreToolUse, KimiEvent.PostToolUse, KimiEvent.PostToolUseFailure)
    private val matcher = "^(AskUserQuestion|ExitPlanMode)$"
    private val command = "exec /bin/sh '$script'"
    private val eventNames = KimiEvent.entries.map { it.name }

    private fun matcherOf(event: KimiEvent): String? = if (event in toolEvents) matcher else null

    /** The twelve entries of the plugin in the layout that [style] names, separated by one empty line, without a line ending after the last. */
    private fun entries(
        style: Int,
        eol: String = "\n",
    ): String =
        KimiEvent.entries
            .joinToString("") { event ->
                val m = matcherOf(event)
                val lines =
                    when (style) {
                        // Another order of the keys, the way a writer that sorts keys makes it.
                        0 -> {
                            listOfNotNull(
                                "[[hooks]]",
                                "command = \"$command\"",
                                "event = \"${event.name}\"",
                                m?.let { "matcher = \"$it\"" },
                                "timeout = 5",
                            )
                        }

                        // A quoted header and keys, literal strings, spaces, the quote of the shell written as an escape.
                        1 -> {
                            listOfNotNull(
                                "[[ \"hooks\" ]]",
                                "\"timeout\"  =  5",
                                "'event'= '${event.name}'",
                                "\"command\" =   \"exec /bin/sh \\u0027$script\\u0027\"",
                                m?.let { "matcher = '$it'" },
                            )
                        }

                        // A comment at the end of a line, and a multi-line literal string that ends with the quote.
                        2 -> {
                            listOfNotNull(
                                "[[hooks]] # ours",
                                "event = \"${event.name}\" # the event",
                                "command = '''$command'''",
                                "timeout = 5",
                                m?.let { "matcher = \"$it\"" },
                            )
                        }

                        else -> {
                            error("style")
                        }
                    }
                lines.joinToString(eol, postfix = eol + eol)
            }.removeSuffix(eol + eol)
            .plus(eol)

    private fun withoutMarkers(text: String) =
        text
            .lines()
            .filter {
                it != KimiConfigBlock.BEGIN && it != KimiConfigBlock.END
            }.joinToString("\n")
            .trimEnd('\n') + "\n"

    @Test
    fun theHooksAreFoundWithoutTheMarkerComments() {
        val text = user + "\n" + withoutMarkers(KimiConfigBlock.block(script, "\n"))

        assertTrue(KimiConfigBlock.isPresent(text))
        assertEquals(KimiConfigBlock.Edit.Unchanged, KimiConfigBlock.add(text, script))
        val removed = KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed
        assertEquals(user, removed.text)
    }

    @Test
    fun aCopyWithoutCommentsAndACopyWithThemLeaveOneCopyAfterAnAddAndNoneAfterARemove() {
        val before = "[[hooks]]\nevent = \"SessionStart\"\ncommand = \"other\"\ntimeout = 10\n\n"
        val after = "[providers]\ntype = \"kimi\"\n\n[models]\nx = 1\n\n"
        val marked = KimiConfigBlock.block(script, "\n")
        val text = before + entries(0) + "\n" + after + marked

        val repaired = (KimiConfigBlock.add(text, script) as KimiConfigBlock.Edit.Changed).text

        assertEquals(before + after + marked, repaired)
        assertEquals(KimiConfigBlock.Edit.Unchanged, KimiConfigBlock.add(repaired, script))
        val removed = (KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed).text
        assertEquals(before + after.removeSuffix("\n"), removed)
        assertFalse(removed.contains("state-hook"))
        assertFalse(KimiConfigBlock.isPresent(removed))
    }

    @Test
    fun twoCopiesWithoutCommentsBecomeOneBlock() {
        val text = user + "\n" + entries(0) + "\n" + entries(1)

        val repaired = (KimiConfigBlock.add(text, script) as KimiConfigBlock.Edit.Changed).text

        assertEquals(user + "\n" + KimiConfigBlock.block(script, "\n"), repaired)
    }

    @Test
    fun aCompleteCopyInAnotherLayoutIsRightAlreadyAndIsNotWritten() {
        for (style in 0..2) {
            val text = user + "\n" + entries(style)

            assertTrue("$style", KimiConfigBlock.isPresent(text))
            assertEquals("$style", KimiConfigBlock.Edit.Unchanged, KimiConfigBlock.add(text, script))
            val removed = (KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed).text
            assertEquals("$style", user, removed)
        }
    }

    @Test
    fun theLayoutOfAWriterWithCrLfIsRemovedWithoutTouchingTheLineEndings() {
        val crlfUser = user.replace("\n", "\r\n")
        val text = crlfUser + "\r\n" + entries(0, "\r\n") + "\r\n" + "[tail]\r\nx = 1\r\n"

        val removed = (KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed).text

        assertEquals(crlfUser + "\r\n" + "[tail]\r\nx = 1\r\n", removed)
    }

    @Test
    fun anIncompleteCopyIsCompletedAndTheOldEntriesAreNotKeptTwice() {
        val partial = entries(0).split("\n\n").take(4).joinToString("\n\n") + "\n"
        val text = user + "\n" + partial

        val repaired = (KimiConfigBlock.add(text, script) as KimiConfigBlock.Edit.Changed).text

        assertEquals(user + "\n" + KimiConfigBlock.block(script, "\n"), repaired)
    }

    @Test
    fun aCopyThatNamesAnotherHomeOfTheSameScriptIsOursAndIsReplaced() {
        val moved = "/Users/user/.kimi-code/ai-agent-dashboard/state-hook.sh"
        val text = user + "\n" + KimiConfigBlock.block(moved, "\n")

        assertTrue(KimiConfigBlock.isPresent(text))
        val repaired = (KimiConfigBlock.add(text, script) as KimiConfigBlock.Edit.Changed).text
        assertEquals(user + "\n" + KimiConfigBlock.block(script, "\n"), repaired)
        assertEquals(user, (KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed).text)
    }

    @Test
    fun entriesAndCommentsOfTheUserBetweenOursAreNeverTouched() {
        val parts = KimiConfigBlock.block(script, "\n").split("\n\n").toMutableList()
        val mine = "[[hooks]]\nevent = \"Notification\"\ncommand = \"say done\"\n"
        parts.add(3, "# keep this comment\n" + mine.trimEnd('\n'))
        val text = "a = 1\n\n" + parts.joinToString("\n\n") + "\n[tools]\nb = 2\n"

        val removed = (KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed).text

        assertEquals("a = 1\n\n# keep this comment\n$mine\n[tools]\nb = 2\n", removed)
    }

    @Test
    fun anEntryOfTheUserBetweenTheMarkersStaysWhenTheDuplicateIsRemoved() {
        val mine = "[[hooks]]\nevent = \"Notification\"\ncommand = \"say done\"\n\n"
        val inside = KimiConfigBlock.block(script, "\n").replaceFirst("[[hooks]]\nevent = \"Stop\"", mine + "[[hooks]]\nevent = \"Stop\"")
        val text = entries(0) + "\n" + inside

        val repaired = (KimiConfigBlock.add(text, script) as KimiConfigBlock.Edit.Changed).text

        assertEquals(inside, repaired)
    }

    @Test
    fun whatIsNotSurelyOursStays() {
        val others =
            listOf(
                // Another script with a similar name.
                "[[hooks]]\nevent = \"Stop\"\ncommand = \"exec /bin/sh '/x/other-state-hook.sh'\"\n",
                // More than the script runs.
                "[[hooks]]\nevent = \"Stop\"\ncommand = \"exec /bin/sh '$script' && say done\"\n",
                "[[hooks]]\nevent = \"Stop\"\ncommand = \"echo exec /bin/sh '$script'\"\n",
                // The command of ours with a key that the plugin does not write, and for an event that it does not report.
                "[[hooks]]\nevent = \"Stop\"\ncommand = \"$command\"\nenabled = false\n",
                "[[hooks]]\nevent = \"Notification\"\ncommand = \"$command\"\n",
                // The text of an entry inside a string or a comment is not an entry.
                "notes = \"\"\"\n[[hooks]]\nevent = \"Stop\"\ncommand = \"$command\"\n\"\"\"\n",
                "# [[hooks]]\n# command = \"$command\"\n",
            )
        for (other in others) {
            val text = "a = 1\n\n$other"

            assertFalse(other, KimiConfigBlock.isPresent(text))
            assertEquals(other, KimiConfigBlock.Edit.Unchanged, KimiConfigBlock.remove(text))
            val added = (KimiConfigBlock.add(text, script) as KimiConfigBlock.Edit.Changed).text
            assertTrue(other, added.startsWith(text))
            assertEquals(other, text, (KimiConfigBlock.remove(added) as KimiConfigBlock.Edit.Changed).text)
        }
    }

    @Test
    fun theInlineFormIsRemovedItemByItemAndTheItemsOfTheUserStay() {
        val ours = eventNames.take(3).map { """{ event = "$it", command = "$command", timeout = 5 }""" }
        val mine = """{ event = "Notification", command = "say done" }"""
        val oneLine = ours.joinToString(", ")
        val ownLines = ours.joinToString(",\n") { "  $it" }

        for ((text, expected) in listOf(
            "hooks = [$mine, $oneLine]\nb = 1\n" to "hooks = [$mine]\nb = 1\n",
            "hooks = [$oneLine, $mine]\n" to "hooks = [$mine]\n",
            "hooks = [\n  $mine,\n$ownLines,\n]\nb = 1\n" to "hooks = [\n  $mine,\n]\nb = 1\n",
            "a = 1\nhooks = [$oneLine]\nb = 1\n" to "a = 1\nb = 1\n",
        )) {
            assertTrue(text, KimiConfigBlock.isPresent(text))
            assertEquals(text, expected, (KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed).text)
        }
    }

    @Test
    fun aCompleteInlineCopyIsRightAlreadyAndAnIncompleteOneIsNotAppendedToAStaticArray() {
        val withoutMatchers = eventNames.joinToString(", ") { """{ event = "$it", command = "$command", timeout = 5 }""" }
        assertEquals(
            KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.OTHER_HOOKS),
            KimiConfigBlock.add("hooks = [$withoutMatchers]\n", script),
        )
        val exact =
            KimiEvent.entries.joinToString(", ") { e ->
                val m = matcherOf(e)?.let { """, matcher = "$it"""" } ?: ""
                """{ event = "${e.name}"$m, command = "$command", timeout = 5 }"""
            }
        assertEquals(KimiConfigBlock.Edit.Unchanged, KimiConfigBlock.add("hooks = [$exact]\n", script))
    }

    @Test
    fun aFileThatCannotBeReadAsTomlIsNotTouched() {
        for (text in listOf("a = \"open\n", "[[hooks\nx = 1\n", "a = [1, 2\n", "= 3\n", "a = 1 b = 2\n", "t = \"\"\"never closed\n")) {
            val withBlock = text + "\n" + KimiConfigBlock.block(script, "\n")
            assertEquals(text, KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.UNREADABLE), KimiConfigBlock.add(withBlock, script))
            assertEquals(text, KimiConfigBlock.Edit.Refused(KimiConfigBlock.Reason.UNREADABLE), KimiConfigBlock.remove(withBlock))
            assertFalse(text, KimiConfigBlock.isPresent(withBlock))
        }
    }

    @Test
    fun theTextOfTheUserSurvivesEvenWhenItLooksLikeOurs() {
        val tricky =
            "title = \"# BEGIN\"\nnote = \"\"\"\n${KimiConfigBlock.BEGIN}\n[[hooks]]\n\"\"\"\nlit = '''\n${KimiConfigBlock.END}\n'''\n" +
                "list = [\n  # ${KimiConfigBlock.END}\n  [1, 2],\n]\n[table]\nk = { a = [1, {b = 2}] } # c\n"
        val added = (KimiConfigBlock.add(tricky, script) as KimiConfigBlock.Edit.Changed).text

        assertTrue(added.startsWith(tricky))
        assertEquals(tricky, (KimiConfigBlock.remove(added) as KimiConfigBlock.Edit.Changed).text)
    }

    @Test
    fun aLoneMarkerCommentIsOursAndLeavesWithTheRemove() {
        val text = user + "\n" + KimiConfigBlock.BEGIN + "\n"

        assertFalse(KimiConfigBlock.isPresent(text))
        assertEquals(user, (KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed).text)
        val repaired = (KimiConfigBlock.add(text, script) as KimiConfigBlock.Edit.Changed).text
        assertEquals(user + "\n" + KimiConfigBlock.block(script, "\n"), repaired)
    }

    @Test
    fun theTextOutsideTheEntriesIsKeptByteForByte() {
        val text = "\uFEFF# top\r\n\ta = 1   # tab\r\n\r\n" + entries(1, "\r\n") + "\r\n   \r\n[x]\r\n  y = 2\r\n"

        val removed = (KimiConfigBlock.remove(text) as KimiConfigBlock.Edit.Changed).text

        assertEquals("\uFEFF# top\r\n\ta = 1   # tab\r\n\r\n   \r\n[x]\r\n  y = 2\r\n", removed)
    }
}
