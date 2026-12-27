package tools.automatis.aiagentdashboard

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.extensions.PluginId
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.SAXException
import java.io.File
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The texts of the Marketplace page that `plugin.xml` carries: the name, the description and the change notes. The limits are the listing
 * rules of the project (the rule ids are in the messages): the card shows the first sentence, so it is
 * short and has the words that a search matches; the body is one opening of two sentences and one list of short plain bullets; the whole
 * text is short (B-1 to B-9); the text makes no promise that the product does not keep.
 *
 * Each text is read once by [read] into a [Listing]: the opening paragraph, the items of the one list, and every problem of the shape. The
 * walk accepts only a paragraph and then one list of items, and inside them only text and bold; it rejects everything else, and it does not
 * look at attributes, so an element with attributes is read like one without. The reader sees only text and CDATA: a comment is neither
 * text nor structure. The rules are plain checks on the [Listing].
 */
class AiAgentDashboardListingTest : BasePlatformTestCase() {
    private val plugin by lazy { PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID))!! }
    private val description by lazy { read(plugin.description!!) }
    private val notes by lazy { read(plugin.changeNotes!!) }

    // The listing as it is.

    fun testTheNameIsTheDisplayNameOfTheProduct() {
        assertEquals("AI Agent Dashboard", plugin.name)
    }

    fun testTheDescriptionIsTheOpeningParagraphOfTwoSentencesAndOneListOfFiveToSevenItems() {
        assertEquals("C-1, O-2", emptyList<String>(), description.problems)
        assertEquals("B-3", emptyList<String>(), openingProblems(description))
        assertEquals("F-1", emptyList<String>(), itemCountProblems(description, 5..7))
    }

    fun testTheItemOfTheNotificationNamesEveryStateThatNotifies() {
        val item = "A notification when an agent asks, finishes or fails"

        assertEquals(listOf(item), description.items.map { it.text }.filter { it.contains("notification") })
        assertTrue("the README says the same", File("README.md").readLines().contains("- $item"))
    }

    fun testTheFirstSentenceIsShortAndStandsAlone() {
        assertEquals("C-2, C-3, C-5", emptyList<String>(), firstSentenceProblems(description.text))
    }

    fun testTheSixAgentsAreNamedInOneSentenceAfterTheFirst() {
        assertEquals("C-5", emptyList<String>(), agentsProblems(description.text))
    }

    fun testThePlainTextIsInsideTheBudget() {
        assertEquals("B-1", emptyList<String>(), budgetProblems(description.text))
    }

    fun testEveryItemIsOnePlainShortClause() {
        for (item in description.items) assertEquals("B-4, F-2: ${item.text}", emptyList<String>(), itemProblems(item))
    }

    fun testTheSearchWordsStandWhereTheDesignPutsThem() {
        assertEquals("B-8", emptyList<String>(), keywordProblems(description))
    }

    fun testTheTextSpeaksToTheReaderAndHasNoShoutingOrEmoji() {
        assertEquals("W-1, W-2", emptyList<String>(), toneProblems(description.text))
    }

    fun testTheTextUsesNoForbiddenWord() {
        for (word in FORBIDDEN_WORDS) {
            assertEquals("the description has '$word'", emptyList<String>(), wordProblems(description.text, word))
            assertEquals("the change notes have '$word'", emptyList<String>(), wordProblems(notes.text, word))
        }
    }

    fun testTheTextHasNoLimitsSectionAndNoDisclaimer() {
        assertEquals("the description has a limits or a disclaimer text", emptyList<String>(), limitsProblems(description.text))
    }

    // The opening says where the agents run: a reader of "Claude Code, Codex, ..." cannot tell otherwise whether the terminal of the IDE is meant.
    fun testTheOpeningSaysThatTheAgentsRunInTheIdeTerminal() {
        assertEquals("C-5", emptyList<String>(), whereProblems(description))
    }

    // S-3, S-4, S-5, S-7, C-5: the whole visible text of the description and of the change notes makes none of the promises that the design
    // forbids, claims no state for an agent that has none, and names an agent only in the opening of the description, by its full name.
    fun testTheDescriptionAndTheChangeNotesMakeNoUnsupportedClaim() {
        assertEquals("the description", emptyList<String>(), claimProblems(description))
        assertEquals("the change notes", emptyList<String>(), claimProblems(notes, notes = true))
    }

    // S-11, K-4: Focus Mode is a headline feature, the second item, under its own name.
    fun testFocusModeIsTheSecondItem() {
        assertEquals("S-11, K-4", emptyList<String>(), focusProblems(description))
    }

    fun testTheChangeNotesAreOneShortListOfTheChangesOfTheRelease() {
        assertEquals("CN-2", emptyList<String>(), notesProblems(notes))
    }

    // The reading of a fragment: what it accepts, and what it reports.

    fun testTheReadingAcceptsAParagraphAndOneListAlsoWithAttributesAndBlanks() {
        for (html in listOf(
            "<p>Open.</p><ul><li>One</li></ul>",
            "\n<p class=\"x\">Open.</p>\n<ul id=\"y\">\n<li data-z=\"1\">One</li>\n</ul>\n",
        )) {
            val listing = read(html)

            assertEquals(html, emptyList<String>(), listing.problems)
            assertEquals(html, "Open.", listing.opening)
            assertEquals(html, listOf("One"), listing.items.map { it.text })
        }
    }

    fun testTheReadingRejectsEveryOtherShape() {
        val item = "<li><b>Item</b> - text</li>"
        val html =
            mapOf(
                "a heading first" to "<h2>Open.</h2><ul>$item</ul>",
                "a heading beside the paragraph" to "<h2>Title</h2><p>Open.</p><ul>$item</ul>",
                "a bold title first" to "<b>Title</b><p>Open.</p><ul>$item</ul>",
                "text before the paragraph" to "Title <p>Open.</p><ul>$item</ul>",
                "an extra paragraph before the list" to "<p>Open.</p><p>More.</p><ul>$item</ul>",
                "an extra paragraph after the list" to "<p>Open.</p><ul>$item</ul><p>More.</p>",
                "text after the list" to "<p>Open.</p><ul>$item</ul>More.",
                "a list first" to "<ul>$item</ul><p>Open.</p>",
                "no list" to "<p>Open.</p>",
                "nothing" to "",
                "two lists" to "<p>Open.</p><ul>$item</ul><ul>$item</ul>",
                "an ordered list" to "<p>Open.</p><ol>$item</ol>",
                "an image" to "<p>Open.</p><img src=\"a.png\"/><ul>$item</ul>",
                "a stray item before the list" to "<li>stray</li><p>Open.</p><ul>$item</ul>",
                "a stray item after the list" to "<p>Open.</p><ul>$item</ul><li>stray</li>",
                "an item in the paragraph" to "<p>Open. <li>stray</li></p><ul>$item</ul>",
                "text beside the items" to "<p>Open.</p><ul>Extra text$item$item$item$item</ul>",
                "an element beside the items" to "<p>Open.</p><ul>$item<p>Extra</p>$item</ul>",
                "a nested ordered list" to "<p>Open.</p><ul><li>one<ol>$item</ol></li></ul>",
                "a nested list" to "<p>Open.</p><ul><li>one<ul>$item</ul></li></ul>",
                "a list in the paragraph" to "<p>Open.<ul>$item</ul></p><ul>$item</ul>",
                "an element that the listing does not use" to "<p>Open <blink>now</blink>.</p><ul>$item</ul>",
                "bold in bold" to "<p>Open <b>a <b>b</b></b>.</p><ul>$item</ul>",
                "not well formed" to "<p>Open.<ul>$item</ul>",
            )

        val shapes = html.mapValues { read(it.value) }

        for ((name, listing) in shapes) assertTrue("$name: ${html.getValue(name)}", listing.problems.isNotEmpty())
    }

    fun testTheTextOfAListingKeepsInlineWordsTogetherAndSeparatesBlocks() {
        assertEquals("a word split by bold", "A simple tool. One", read("<p>A sim<b>ple</b> tool.</p><ul><li>One</li></ul>").text)
        assertEquals(
            "the end of a paragraph and the next block",
            "A simple Find it.",
            read("<p>A sim<b>ple</b></p><ul><li>Find it.</li></ul>").text,
        )
        assertEquals("two blocks that only touch", "sim ple", read("<p>sim</p><ul><li>ple</li></ul>").text)
        assertEquals("the items of the list", "Open. one two", read("<p>Open.</p><ul><li>one</li><li>two</li></ul>").text)
        assertEquals(
            "an attribute is not text",
            "A tool. x",
            read("<p class=\"simple\">A <b title=\"best\">tool</b>.</p><ul><li>x</li></ul>").text,
        )
    }

    fun testTheReaderSeesOnlyTextAndCdataAndACommentIsNeitherTextNorStructure() {
        val commented =
            read("<!-- a --><p>Open <!-- hidden words --> now.<!-- b --></p>\n<!-- c --><ul><!-- d --><li>a<!-- e --></li></ul><!-- f -->")

        assertEquals(emptyList<String>(), commented.problems)
        assertEquals("Open now.", commented.opening)
        assertEquals(listOf("a"), commented.items.map { it.text })
        assertEquals("Open now. a", commented.text)
        assertEquals("a CDATA section is text", "Open <now>. a", read("<p>Open <![CDATA[<now>]]>.</p><ul><li>a</li></ul>").text)
    }

    fun testACommentInTheDescriptionDoesNotSatisfyOrBreakAnyRule() {
        val filler = "<p>Open.</p>"

        fun list(item: String) = read("$filler<ul>$item</ul>")

        // Not satisfy: the words, the lead-in-free item and the budget see no comment.
        assertTrue("a search word in a comment", keywordProblems(list("<li>x<!-- terminal tabs projects --></li>")).isNotEmpty())
        assertTrue(
            "an item that only a comment fills is empty",
            list("<li><!-- text --></li>")
                .items
                .single()
                .text
                .isEmpty(),
        )
        assertEquals("a comment adds no character", "x", list("<li>x<!-- yyyy --></li>").items.single().text)
        assertEquals(
            "a comment is no sentence",
            listOf("no agent is named"),
            agentsProblems(list("<li>x<!-- Claude Code, Codex. --></li>").text),
        )
        // Not break: a forbidden word, a long item, a dash and an exclamation mark in a comment are not read.
        assertTrue("a forbidden word", wordProblems(list("<li>x<!-- simple --></li>").text, "simple").isEmpty())
        assertTrue("a long item", itemProblems(list("<li>x<!-- ${"w ".repeat(20)} --></li>").items.single()).isEmpty())
        assertTrue("a dash", itemProblems(list("<li>x<!-- a — b --></li>").items.single()).isEmpty())
        assertTrue("an exclamation mark", toneProblems("You, your ${list("<li>x<!-- ! --></li>").text}").isEmpty())
        assertTrue("a limits word", limitsProblems(list("<li>x<!-- Privacy --></li>").text).isEmpty())
        // A comment does not hide a bold lead-in either.
        assertEquals(
            listOf("a bold lead-in"),
            itemProblems(list("<li><!-- c --><b>Lead</b> text</li>").items.single()),
        )
    }

    fun testTheCountOfItemsIsTheCountOfTheItemsOfTheOneList() {
        fun listing(count: Int) = read("<p>Open.</p><ul>${"<li>Item</li>".repeat(count)}</ul>")

        assertEquals(emptyList<String>(), itemCountProblems(listing(5), 5..7))
        assertEquals(emptyList<String>(), itemCountProblems(listing(7), 5..7))
        assertEquals(listOf("4 items"), itemCountProblems(listing(4), 5..7))
        assertEquals(listOf("8 items"), itemCountProblems(listing(8), 5..7))
        val nested = read("<p>Open.</p><ul><li>one<ul>${"<li>x</li>".repeat(6)}</ul></li></ul>")
        assertEquals("six nested items do not make six items", listOf("1 items"), itemCountProblems(nested, 5..7))
    }

    fun testTheCheckOfAnItemRejectsALeadInADashAndALongClauseAlsoWhenItHasAttributes() {
        val long = (1..11).joinToString(" ") { "word$it" }

        fun item(html: String) = read("<p>Open.</p><ul>$html</ul>").items.single()

        assertEquals(emptyList<String>(), itemProblems(item("<li>One click to the right terminal</li>")))
        assertEquals(emptyList<String>(), itemProblems(item("<li class=\"x\">Eight words in one plain clause, no more</li>")))
        assertEquals("a bold lead-in", listOf("a bold lead-in"), itemProblems(item("<li><b>Lead</b> text</li>")))
        assertEquals("a bold lead-in, attribute", listOf("a bold lead-in"), itemProblems(item("<li class=\"x\"><b>Lead</b> text</li>")))
        assertEquals("a dash", listOf("a dash"), itemProblems(item("<li>Lead — text</li>")))
        assertEquals("a hyphen with blanks", listOf("a dash"), itemProblems(item("<li>Lead - text</li>")))
        assertEquals("a colon is no dash", emptyList<String>(), itemProblems(item("<li>Nothing to set up: no hooks</li>")))
        assertEquals("eleven words", listOf("11 words"), itemProblems(item("<li>$long</li>")))
        assertEquals("eleven words, attribute", listOf("11 words"), itemProblems(item("<li data-x=\"1\">$long</li>")))
    }

    fun testTheCheckOfTheFirstSentenceRejectsALongSentenceAndMissingWords() {
        val good = "Stop hunting terminal tabs for the AI coding agents that need you. Next."

        assertEquals(emptyList<String>(), firstSentenceProblems(good))
        assertEquals("13 words", listOf("13 words"), firstSentenceProblems(good.replace("need you", "really need you")))
        val longWord = firstSentenceProblems(good.replace("hunting", "x".repeat(100)))
        assertEquals("151 characters or more", 1, longWord.size)
        assertTrue(longWord.single(), longWord.single().endsWith(" characters"))
        assertEquals(
            "not English at the start",
            listOf("the first 40 characters are not English"),
            firstSentenceProblems(good.replace("Stop", "Стоп")),
        )
        for (phrase in listOf("AI coding agents", "terminal tabs")) {
            assertEquals("without '$phrase'", listOf("no '$phrase'"), firstSentenceProblems(good.replace(phrase, "things")))
        }
        assertEquals(
            "an agent",
            listOf("an agent is named in the first sentence"),
            firstSentenceProblems(good.replace("need you.", "need Codex.")),
        )
    }

    fun testTheCheckOfTheOpeningRejectsAnOpeningOfOneOrThreeSentences() {
        fun problems(opening: String) = openingProblems(read("<p>$opening</p><ul><li>x</li></ul>"))

        assertEquals(emptyList<String>(), problems("One two. Three four."))
        assertEquals(listOf("1 sentences"), problems("One two."))
        assertEquals(listOf("3 sentences"), problems("One two. Three four. Five six."))
    }

    fun testTheCheckOfTheWhereRejectsAnOpeningThatDoesNotSayWhereTheAgentsRun() {
        fun problems(opening: String) = whereProblems(read("<p>$opening</p><ul><li>x</li></ul>"))

        assertEquals(emptyList<String>(), problems("Open. Watches the agents you run in the IDE terminal: Codex."))
        assertEquals(listOf("the opening does not say 'IDE terminal'"), problems("Open. Watches the agents you run: Codex."))
        assertEquals(listOf("the opening does not say 'IDE terminal'"), problems("Open. Watches the agents you run in a terminal: Codex."))
        assertEquals(
            listOf("the opening does not say 'IDE terminal'"),
            problems("Open. Watches the agents you run in the terminal: Codex."),
        )
        assertEquals(listOf("the opening does not say 'IDE terminal'"), problems("Open. Works with Codex."))
        // The words stand in the opening: an item that has them does not count.
        val inItem = read("<p>Open. Works with Codex.</p><ul><li>An IDE terminal</li></ul>")
        assertEquals(listOf("the opening does not say 'IDE terminal'"), whereProblems(inItem))
    }

    fun testTheCheckOfTheAgentsRejectsAMissingOrMisorderedName() {
        val names = "Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity"

        assertEquals("Watches the agents you run in the IDE terminal: $names.", AGENTS_SENTENCE)
        assertEquals(emptyList<String>(), agentsProblems("Open. Watches the agents you run in the IDE terminal: $names. Then."))
        assertTrue("another lead", agentsProblems("Open. The tool recognises $names. Then.").isNotEmpty())
        assertTrue(
            "a missing name",
            agentsProblems(
                "Open. Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok and Antigravity. Then.",
            ).isNotEmpty(),
        )
        assertTrue(
            "another order",
            agentsProblems(
                "Open. Watches the agents you run in the IDE terminal: Codex, Claude Code, Gemini CLI, Grok, Kimi Code and Antigravity. Then.",
            ).isNotEmpty(),
        )
        assertTrue("no agent", agentsProblems("Open. Nothing here. Then.").isNotEmpty())
        assertTrue(
            "two sentences",
            agentsProblems(
                "Open. Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI. And Grok, Kimi Code and Antigravity.",
            ).isNotEmpty(),
        )
        assertTrue(
            "a clause after the last name",
            agentsProblems(
                "Open. Watches the agents you run in the IDE terminal: $names, reports when Antigravity AI starts. Then.",
            ).isNotEmpty(),
        )
        assertTrue(
            "an alias inside the list",
            agentsProblems(
                "Open. Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Gemini Pro, Grok, Kimi Code and Antigravity. Then.",
            ).isNotEmpty(),
        )
    }

    fun testTheCheckOfTheBudgetRejectsATextThatIsTooShortOrTooLong() {
        assertEquals(emptyList<String>(), budgetProblems("x".repeat(300)))
        assertEquals(emptyList<String>(), budgetProblems("x".repeat(750)))
        assertEquals(listOf("299 characters"), budgetProblems("x".repeat(299)))
        assertEquals(listOf("751 characters"), budgetProblems("x".repeat(751)))
    }

    fun testTheCheckOfTheSearchWordsRejectsAWordThatIsNotInItsItem() {
        val items =
            listOf(
                "Queue of sessions needing attention, longest wait first",
                "Focus Mode hides busy agents",
                "Terminal tabs of all projects in one panel",
                "A notification when an agent asks",
                "Restore Previous Sessions after an IDE restart",
                "One click",
            )

        fun problems(items: List<String>) = keywordProblems(read("<p>Open.</p><ul>${items.joinToString("") { "<li>$it</li>" }}</ul>"))

        assertEquals(emptyList<String>(), problems(items))
        for ((index, word) in listOf(
            0 to "Queue",
            0 to "longest wait first",
            1 to "Focus Mode",
            2 to "terminal tabs",
            2 to "projects",
            3 to "notification",
            4 to "Restore Previous Sessions",
            4 to "restart",
        )) {
            val broken = items.toMutableList().also { it[index] = it[index].replace(word, "things", ignoreCase = true) }
            assertEquals("without '$word'", listOf("item ${index + 1} lacks '$word'"), problems(broken))
        }
        assertEquals(
            "words in the wrong items",
            listOf("item 2 lacks 'Focus Mode'", "item 3 lacks 'terminal tabs'", "item 3 lacks 'projects'"),
            problems(listOf(items[0], items[2], items[1]) + items.drop(3)),
        )
        assertEquals("too few items", listOf("item 5 lacks 'Restore Previous Sessions'", "item 5 lacks 'restart'"), problems(items.take(4)))
    }

    fun testTheCheckOfTheItemsRejectsABulletThatNamesAnAgentAndSoClaimsAStateForIt() {
        fun problems(vararg items: String) = itemNamesProblems(read("<p>Open.</p><ul>${items.joinToString("") { "<li>$it</li>" }}</ul>"))

        assertEquals(emptyList<String>(), problems("One click", "A notification when an agent asks"))
        assertEquals(listOf("item 2 names Gemini CLI"), problems("One click", "Shows whether Gemini CLI is working"))
        assertEquals(listOf("item 1 names Claude Code"), problems("Claude Code shows whether it works"))
        assertEquals(listOf("item 1 names Antigravity"), problems("Antigravity <b>asks</b> you"))
        assertEquals("a word that only contains a name", emptyList<String>(), problems("An example of a campaign"))
        assertEquals("a name in a comment", emptyList<String>(), problems("One click<!-- Grok -->"))
    }

    // The fixtures change the real texts, so that every other rule still has what it needs; the real texts are the baseline.
    fun testTheChecksRejectAnUnsupportedClaimInEveryPartOfTheListing() {
        val real = plugin.description!!
        val realNotes = plugin.changeNotes!!
        val agentsClaim = AGENTS_SENTENCE

        fun problems(listing: Listing) =
            openingProblems(listing) + agentsProblems(listing.text) + claimProblems(listing) + listing.items.flatMap(::itemProblems)

        fun inDescription(
            old: String,
            new: String,
        ): List<String> {
            assertTrue("the fixture changes the text: $old", real.contains(old))
            return problems(read(real.replace(old, new)))
        }

        fun inNotes(
            old: String,
            new: String,
        ): List<String> {
            assertTrue("the fixture changes the notes: $old", realNotes.contains(old))
            return claimProblems(read(realNotes.replace(old, new)), notes = true)
        }

        assertEquals("the real description is the baseline", emptyList<String>(), problems(read(real)))
        val bullet = "One click to the right terminal across projects"
        // (a) a bullet that claims a state without the full name of an agent
        for (claim in listOf(
            "Shows whether every agent is working",
            "Shows the state of all six agents",
            "Shows what each agent does",
            "States for all your agents",
            "States for Gemini and Kimi",
            "Always see what agents do",
        )) {
            assertTrue("a bullet: $claim", inDescription(bullet, claim).isNotEmpty())
        }
        // (b) the second sentence of the opening claims states for more than Claude Code, Codex and Grok
        for (claim in listOf(
            "Watches the agents you run in the IDE terminal: all agents.",
            "Shows the state of all agents.",
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity and every agent.",
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code, Antigravity and Gemini.",
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity, and shows the state of Gemini CLI.",
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity, and shows what each agent does.",
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok and Antigravity.",
        )) {
            assertTrue("the second sentence: $claim", inDescription(agentsClaim, claim).isNotEmpty())
        }
        // The sentence of the agents is a pure list: an alias or a clause after or inside it is a claim of its own.
        for (changed in listOf(
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity, reports when Antigravity AI is working.",
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity, reports when Antigravity AI starts.",
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Gemini Pro, Grok, Kimi Code and Antigravity.",
            "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity and Claude Opus.",
        )) {
            assertTrue("an insertion: $changed", inDescription(agentsClaim, changed).isNotEmpty())
            val onlyTheClaimCheck = claimProblems(read(real.replace(agentsClaim, changed)))
            assertTrue("the claim check alone: $changed", onlyTheClaimCheck.isNotEmpty())
        }
        // (c) a third sentence
        assertTrue("a third sentence", inDescription(agentsClaim, "$agentsClaim Nothing is missed.").isNotEmpty())
        assertTrue("a third sentence with a promise", inDescription(agentsClaim, "$agentsClaim It shows every agent.").isNotEmpty())
        assertTrue("a third sentence with a state", inDescription(agentsClaim, "$agentsClaim Antigravity shows its state.").isNotEmpty())
        // (d) the change notes
        for (claim in listOf("States for all agents", "States for Gemini CLI", "Never miss an agent", "Fewer interruptions from agents")) {
            assertTrue("the change notes: $claim", inNotes(NOTES_ITEM, claim).isNotEmpty())
        }
        assertEquals("a full name in an item of the notes", emptyList<String>(), inNotes(NOTES_ITEM, "Shows when Antigravity asks"))
        // (e) a short name or another spelling of an agent, in each part
        for (name in listOf("Gemini", "Kimi", "Claude", "Claude-Code", "GeminiCLI", "ClaudeCode", "Antigravity AI", "grok", "codex")) {
            assertTrue("a bullet: $name", inDescription(bullet, "States for $name").isNotEmpty())
            assertTrue("the opening: $name", inDescription("that need you.", "that need $name.").isNotEmpty())
            // "Antigravity AI" is left after the full name is taken out of the notes, so only the description tells it from the name.
            if (name != "Antigravity AI") assertTrue("the change notes: $name", inNotes(NOTES_ITEM, "States for $name").isNotEmpty())
        }
        assertEquals("a plain bullet is fine", emptyList<String>(), inDescription(bullet, "One click to the terminal"))
    }

    fun testTheCheckOfFocusModeRejectsAnotherPlaceAndAMissingDefault() {
        fun problems(vararg items: String) = focusProblems(read("<p>Open.</p><ul>${items.joinToString("") { "<li>$it</li>" }}</ul>"))

        assertEquals(emptyList<String>(), problems("One", "Focus Mode hides busy agents", "Three"))
        assertEquals(listOf("the second item is not about Focus Mode"), problems("Focus Mode hides busy agents", "Two"))
        assertEquals(listOf("the second item is not about Focus Mode"), problems("One", "Busy agents are hidden"))
        assertEquals(listOf("the second item is not about Focus Mode"), problems("One"))
    }

    fun testTheCheckOfTheToneRejectsATextThatDoesNotSpeakToTheReaderOrShouts() {
        assertEquals(emptyList<String>(), toneProblems("It shows your agents."))
        assertEquals(listOf("no you or your"), toneProblems("It shows the agents."))
        assertEquals(listOf("an exclamation mark"), toneProblems("It shows you the agents!"))
        assertEquals(listOf("an emoji"), toneProblems("It shows you the agents 😀"))
    }

    fun testTheCheckOfTheForbiddenWordsSeesAWordThatMarkupSplitsOrThatABlockBoundaryEnds() {
        fun problems(html: String) = wordProblems(read(html).text, "simple")

        assertTrue("a plain word", problems("<p>A simple tool.</p><ul><li>x</li></ul>").isNotEmpty())
        assertTrue("a word split by bold", problems("<p>A sim<b>ple</b> tool.</p><ul><li>x</li></ul>").isNotEmpty())
        assertTrue(
            "a word split by bold at the end of the paragraph",
            problems("<p>A sim<b>ple</b></p><ul><li>Find it.</li></ul>").isNotEmpty(),
        )
        assertTrue("a word in an item", problems("<p>Open.</p><ul><li>A <b class=\"x\">simple</b> tool.</li></ul>").isNotEmpty())
        assertTrue("a capital letter", problems("<p>Simple.</p><ul><li>x</li></ul>").isNotEmpty())
        assertTrue("two blocks are not run together", problems("<p>sim</p><ul><li>ple</li></ul>").isEmpty())
        assertTrue("an attribute is not text", problems("<p>A <b class=\"simple\">plain</b> tool.</p><ul><li>x</li></ul>").isEmpty())
        assertTrue("a longer word is another word", problems("<p>Simplest.</p><ul><li>x</li></ul>").isEmpty())
    }

    fun testTheCheckOfTheLimitsRejectsALimitsSectionAndADisclaimer() {
        assertEquals(emptyList<String>(), limitsProblems("It shows your agents."))
        for (phrase in listOf("The limits", "not affiliated", "Requirements", "Privacy")) {
            assertEquals(phrase, listOf(phrase), limitsProblems("Open. $phrase of this are here."))
        }
        assertEquals("split by bold", listOf("Privacy"), limitsProblems(read("<p>Pri<b>vacy</b></p><ul><li>x</li></ul>").text))
    }

    fun testTheCheckOfTheStatesRejectsAStateClaimedForAnAgentThatHasNone() {
        fun problems(
            opening: String,
            vararg items: String,
        ) = stateProblems(read("<p>$opening</p><ul>${items.joinToString("") { "<li>$it</li>" }}</ul>"))

        assertEquals(
            emptyList<String>(),
            problems(
                "Watches the agents you run in the IDE terminal: Claude Code, Codex, Gemini CLI, Grok, Kimi Code and Antigravity.",
                "x",
            ),
        )
        assertEquals(
            emptyList<String>(),
            problems("Open.", "Shows what Claude Code, Codex and Grok do", "A notification when an agent asks"),
        )
        for (agent in listOf("Gemini CLI", "Kimi Code", "Antigravity")) {
            assertEquals(
                "in the opening",
                1,
                problems("Watches the agents you run in the IDE terminal: $agent and shows its state.", "x").size,
            )
            assertEquals("in an item", 1, problems("Open.", "Shows whether $agent is working").size)
            assertEquals("in an item with the others", 1, problems("Open.", "Claude Code, Codex, Grok and $agent ask you").size)
            assertEquals(
                "the same sentence of an item with an agent that has a state",
                1,
                problems("Open.", "Claude Code and $agent finished").size,
            )
        }
    }

    fun testTheCheckOfTheChangeNotesRejectsAHeadingAnExtraParagraphAndOtherForms() {
        fun items(count: Int) = (1..count).joinToString("") { "<li>Item $it</li>" }

        fun problems(html: String) = notesProblems(read(html))

        assertEquals(emptyList<String>(), problems("<p>New in this version.</p><ul>${items(3)}</ul>"))
        assertEquals(emptyList<String>(), problems("<p>New in this version.</p><ul>${items(1)}</ul>"))
        assertEquals(emptyList<String>(), problems("<p>New in this version.</p>\n<ul>${items(3)}</ul>\n"))
        assertTrue("a heading with the same text", problems("<h3>New in this version.</h3><ul>${items(3)}</ul>").isNotEmpty())
        assertTrue(
            "an extra paragraph before the list",
            problems("<p>New in this version.</p><p>More.</p><ul>${items(3)}</ul>").isNotEmpty(),
        )
        assertTrue(
            "an extra paragraph before the first",
            problems("<p>More.</p><p>New in this version.</p><ul>${items(3)}</ul>").isNotEmpty(),
        )
        assertTrue("text beside the items", problems("<p>New in this version.</p><ul>Extra text${items(3)}</ul>").isNotEmpty())
        assertEquals(
            "another text",
            listOf("the opening is not 'New in this version.'"),
            problems("<p>Second release.</p><ul>${items(3)}</ul>"),
        )
        assertEquals("no items", listOf("0 items"), problems("<p>New in this version.</p><ul></ul>"))
        assertEquals("four items", listOf("4 items"), problems("<p>New in this version.</p><ul>${items(4)}</ul>"))
        assertTrue("an ordered list", problems("<p>New in this version.</p><ol>${items(3)}</ol>").isNotEmpty())
        assertEquals(
            "a version",
            listOf("a version number"),
            problems("<p>New in this version.</p><ul>${items(2)}<li>0.13.5 - old.</li></ul>"),
        )
        val long = "<li>${"x".repeat(210)}</li>".repeat(3)
        val longNotes = "<p>New in this version.</p><ul>$long</ul>"
        assertEquals("too long", listOf("${read(longNotes).text.length} characters"), problems(longNotes))
        assertTrue("more than 600", read(longNotes).text.length > 600)
        assertTrue(
            "a comment is not a line",
            problems("<p>New in this version.</p><ul>${items(3)}<!-- ${"x".repeat(700)} --></ul>").isEmpty(),
        )
    }

    // The rules.

    private fun itemCountProblems(
        listing: Listing,
        count: IntRange,
    ): List<String> = if (listing.items.size in count) emptyList() else listOf("${listing.items.size} items")

    /** What is wrong with the opening of [listing]: at most two sentences (B-3). */
    private fun openingProblems(listing: Listing): List<String> {
        val sentences = sentences(listing.opening).size
        return if (sentences == 2) emptyList() else listOf("$sentences sentences")
    }

    /** What is wrong with the first sentence of [text]: at most 12 words and 150 characters, English at the start, the search words, no agent. */
    private fun firstSentenceProblems(text: String): List<String> {
        val sentence = text.substringBefore(". ").trim() + "."
        val problems = mutableListOf<String>()
        val words = sentence.split(" ").size
        if (words > 12) problems += "$words words"
        if (sentence.length > 150) problems += "${sentence.length} characters"
        if (!sentence.take(40).all { it.code < 128 }) problems += "the first 40 characters are not English"
        for (phrase in listOf("AI coding agents", "terminal tabs")) {
            if (!sentence.contains(phrase)) problems += "no '$phrase'"
        }
        if (AGENTS.any { sentence.contains(it) }) problems += "an agent is named in the first sentence"
        return problems
    }

    /** What is wrong with the place of the agents in [listing]: the opening says "IDE terminal". */
    private fun whereProblems(listing: Listing): List<String> =
        if (listing.opening.contains("IDE terminal")) emptyList() else listOf("the opening does not say 'IDE terminal'")

    /** The first sentence of [text] that names an agent, if there is one. */
    private fun agentsSentence(text: String): String? = sentences(text).firstOrNull { s -> AGENTS.any { s.contains(it) } }

    /**
     * What is wrong with the naming of the six agents in [text]: the first sentence that names an agent is the list and nothing else,
     * [AGENTS_SENTENCE], so an alias, a clause or a claim in it is a difference (C-5).
     */
    private fun agentsProblems(text: String): List<String> {
        val sentence = agentsSentence(text) ?: return listOf("no agent is named")
        return if (sentence ==
            AGENTS_SENTENCE
        ) {
            emptyList()
        } else {
            listOf("the first sentence with an agent is not '$AGENTS_SENTENCE': $sentence")
        }
    }

    /** What is wrong with the length of [text]: 300 to 750 characters of plain text (B-1). */
    private fun budgetProblems(text: String): List<String> =
        if (text.length in
            300..750
        ) {
            emptyList()
        } else {
            listOf("${text.length} characters")
        }

    /** What is wrong with the places of the search words: the table of B-8, for the items that the product keeps (bullet 6 is not in it). */
    private fun keywordProblems(listing: Listing): List<String> =
        KEYWORDS.flatMap { (index, word) ->
            if (listing.items
                    .getOrNull(index)
                    ?.text
                    ?.contains(word, ignoreCase = true) ==
                true
            ) {
                emptyList()
            } else {
                listOf("item ${index + 1} lacks '$word'")
            }
        }

    /**
     * What is wrong with the claims in the whole visible text of [listing] (the description or the change notes): none of the promises that
     * the design forbids (S-3, S-5, S-7: "every", "always", "never", "all your", all, each or every agent, fewer interruptions), no short name
     * or other spelling of an agent anywhere but in the one sentence that lists the agents, [AGENTS_SENTENCE] (an alias that stands in it
     * makes it another sentence, which is not taken out), and no agent named in an item (C-5). The change notes ([notes]) are the one place
     * where an item names an agent by its full name, so that the reader knows which one the change is about; the state of Antigravity and of
     * Kimi Code (with its hook) may be claimed there, and a short name or another spelling is still a problem.
     */
    private fun claimProblems(
        listing: Listing,
        notes: Boolean = false,
    ): List<String> {
        val problems = mutableListOf<String>()
        for (promise in PROMISES) promise.findAll(listing.text).forEach { problems += "a promise: '${it.value}'" }
        var rest = listing.text.replace(AGENTS_SENTENCE, " ")
        if (notes) for (name in AGENTS) rest = rest.replace(Regex("(?<![\\w-])${Regex.escape(name)}(?![\\w-])"), " ")
        for (name in AGENT_STEMS) if (rest.contains(name, ignoreCase = true)) problems += "'$name' is not the full name of an agent"
        return if (notes) {
            problems + stateProblems(listing, NOTES_STATE_AGENTS)
        } else {
            problems + stateProblems(listing) + itemNamesProblems(listing)
        }
    }

    /** What is wrong with the items of [listing]: none names an agent, because the names stand once, in the opening (C-5). */
    private fun itemNamesProblems(listing: Listing): List<String> =
        listing.items.withIndex().flatMap { (index, item) ->
            AGENTS.filter { Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(item.text) }.map { "item ${index + 1} names $it" }
        }

    /** What is wrong with Focus Mode in [listing]: the second item names it. */
    private fun focusProblems(listing: Listing): List<String> {
        val second =
            listing.items
                .getOrNull(1)
                ?.text
                .orEmpty()
        return when {
            !second.contains("Focus Mode") -> listOf("the second item is not about Focus Mode")
            else -> emptyList()
        }
    }

    /** The sentences of [text]: they end with a full stop, a question mark or an exclamation mark and a blank. */
    private fun sentences(text: String): List<String> = text.split(Regex("(?<=[.!?])\\s+")).filter { it.isNotBlank() }

    /** What is wrong with the tone of [text]: it says you or your, has no exclamation mark and no emoji. */
    private fun toneProblems(text: String): List<String> {
        val problems = mutableListOf<String>()
        if (!text.contains(Regex("\\b(you|your)\\b", RegexOption.IGNORE_CASE))) problems += "no you or your"
        if (text.contains("!")) problems += "an exclamation mark"
        if (text.codePoints().anyMatch { it >= EMOJI_START }) problems += "an emoji"
        return problems
    }

    private fun wordProblems(
        text: String,
        word: String,
    ): List<String> = if (Regex("\\b$word\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)) listOf("the word '$word'") else emptyList()

    private fun limitsProblems(text: String): List<String> =
        listOf("The limits", "not affiliated", "Requirements", "Privacy").filter { text.contains(it, ignoreCase = true) }

    /**
     * What is wrong with the states in [listing]: no sentence of the opening and no item that speaks of a state (what the agent does, asks,
     * waits for, has finished) names an agent that has none: Gemini CLI, Kimi Code or Antigravity (S-4, S-5).
     */
    private fun stateProblems(
        listing: Listing,
        stateAgents: List<String> = STATE_AGENTS,
    ): List<String> =
        (sentences(listing.opening) + listing.items.map { it.text })
            .filter { it.contains(STATE_WORDS) }
            .flatMap { block -> AGENTS.filter { it !in stateAgents && block.contains(it) }.map { "a state is claimed for $it: $block" } }

    /** What is wrong with the item: one plain clause of at most 10 words, with no bold lead-in and no dash (B-4). */
    private fun itemProblems(item: Item): List<String> {
        val problems = mutableListOf<String>()
        if (item.leadIn != null) problems += "a bold lead-in"
        if (item.text.contains(Regex("\\s[—–-]\\s"))) problems += "a dash"
        val words = item.text.split(" ").size
        if (words > 10) problems += "$words words"
        return problems
    }

    /** What is wrong with the change notes: the shape, the opening "New in this version.", 1 to 3 items, 600 characters, no version (CN-2). */
    private fun notesProblems(listing: Listing): List<String> {
        val problems = listing.problems.toMutableList()
        if (listing.opening != NOTES_OPENING) problems += "the opening is not '$NOTES_OPENING'"
        problems += itemCountProblems(listing, 1..3)
        if (listing.text.length > 600) problems += "${listing.text.length} characters"
        if (listing.text.contains(Regex("\\b\\d+\\.\\d+\\.\\d+\\b"))) problems += "a version number"
        return problems
    }

    // The reading.

    /** An item of the list: its text, and the text of its bold lead-in when the item begins with one. */
    private class Item(
        val text: String,
        val leadIn: String?,
    )

    /**
     * A text of the listing: the opening paragraph, the items, the one text that the reader sees ([text]: the opening and the items, one
     * space between the blocks, and inline words kept together), and every [problems] that the reading found in its shape.
     */
    private class Listing(
        val opening: String,
        val items: List<Item>,
        val problems: List<String>,
    ) {
        val text = fold((listOf(opening) + items.map { it.text }).joinToString(" "))
    }

    /** One walk of the fragment [html]: a paragraph, then one list of items, and in them only text and bold; everything else is a problem. */
    private fun read(html: String): Listing {
        val root =
            try {
                parse(html)
            } catch (error: SAXException) {
                return Listing("", emptyList(), listOf("not well formed: ${error.message}"))
            }
        val problems = mutableListOf<String>()
        val top = meaningful(root)
        val shape = top.map { if (it is Element) it.tagName else "text" }
        if (shape != listOf("p", "ul")) problems += "the top level must be a p and a ul, found $shape"
        val opening =
            top
                .filterIsInstance<Element>()
                .firstOrNull { it.tagName == "p" }
                ?.let { inline(it, problems) }
                .orEmpty()
        val list = top.filterIsInstance<Element>().firstOrNull { it.tagName == "ul" }
        val items =
            list?.let { meaningful(it) }.orEmpty().mapNotNull { child ->
                if (child is Element && child.tagName == "li") {
                    Item(
                        inline(child, problems),
                        (meaningful(child).firstOrNull() as? Element)?.takeIf { it.tagName == "b" }?.let { visible(it) },
                    )
                } else {
                    problems += "in the list, ${(child as? Element)?.tagName ?: "text"} is not an item"
                    null
                }
            }
        return Listing(opening, items, problems)
    }

    /** The text of [element] with its bold; a child that is not bold, or a bold that holds an element, is a problem. */
    private fun inline(
        element: Element,
        problems: MutableList<String>,
    ): String =
        fold(
            children(element).joinToString("") { child ->
                when {
                    child is Element && child.tagName == "b" && children(child).none { it is Element } -> visible(child)
                    child is Element -> "".also { problems += "in <${element.tagName}>, <${child.tagName}> is not allowed here" }
                    else -> text(child)
                }
            },
        )

    /** The children of [parent] that are an element or a text with something in it; the blanks between elements and every comment are skipped. */
    private fun meaningful(parent: Element): List<Node> = children(parent).filter { it is Element || text(it).isNotBlank() }

    /** The text of [node] when it is a text or a CDATA section; a comment, an instruction and the like are not text. */
    private fun text(node: Node): String =
        if (node.nodeType == Node.TEXT_NODE ||
            node.nodeType == Node.CDATA_SECTION_NODE
        ) {
            node.nodeValue
        } else {
            ""
        }

    /** The text of the text and CDATA nodes below [node]; the text of a comment is not in it. */
    private fun visible(node: Node): String = children(node).joinToString("") { if (it is Element) visible(it) else text(it) }

    private fun children(parent: Node): List<Node> = (0 until parent.childNodes.length).map { parent.childNodes.item(it) }

    /** The fragment as a tree, under an element of its own. */
    private fun parse(html: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        return factory.newDocumentBuilder().parse("<fragment>$html</fragment>".byteInputStream()).documentElement
    }

    private companion object {
        const val PLUGIN_ID = "ai-agent-dashboard"
        const val EMOJI_START = 0x1F000
        const val NOTES_ITEM = "The blue frame in split terminals no longer blinks when you switch between IDE windows"
        const val NOTES_OPENING = "New in this version."
        val AGENTS = listOf("Claude Code", "Codex", "Gemini CLI", "Grok", "Kimi Code", "Antigravity")
        val STATE_AGENTS = listOf("Claude Code", "Codex", "Grok")
        val NOTES_STATE_AGENTS = STATE_AGENTS + listOf("Antigravity", "Kimi Code")

        // The one sentence that names the agents: nothing but the six names, in this order (C-5).
        val AGENTS_SENTENCE = "Watches the agents you run in the IDE terminal: ${AGENTS.dropLast(
            1,
        ).joinToString(", ")} and ${AGENTS.last()}."
        val STATE_WORDS =
            Regex(
                "\\b(state|states|status|working|ask|asks|asking|wait|waits|waiting|finish|finishes|finished)\\b",
                RegexOption.IGNORE_CASE,
            )

        // What is left of an agent name after the full names are taken out: a short name, a joined name, a name in another case.
        val AGENT_STEMS = listOf("claude", "codex", "gemini", "grok", "kimi", "antigravity")

        // The promises of S-3 and S-7 that the text never makes, in any part of the description and of the change notes.
        val PROMISES =
            listOf(
                "\\b(every|always|never|instantly)\\b",
                "\\ball your\\b",
                "\\b(all|each)(\\s+(of|your|the|six))*\\s+(six|agents?)\\b",
                "\\b(fewer (interruptions|prompts)|approve faster)\\b",
            ).map { Regex(it, RegexOption.IGNORE_CASE) }

        // The listing leads with the Queue. The positions keep each search word with its feature.
        val KEYWORDS =
            listOf(
                0 to "Queue",
                0 to "longest wait first",
                1 to "Focus Mode",
                2 to "terminal tabs",
                2 to "projects",
                3 to "notification",
                4 to "Restore Previous Sessions",
                4 to "restart",
            )

        fun fold(text: String): String = text.trim().replace(Regex("\\s+"), " ")

        // The words that the rules forbid: what makes the product small or unfinished, and the praising adjectives (F-3).
        val FORBIDDEN_WORDS =
            listOf(
                "prototype",
                "concept",
                "experiment",
                "experimental",
                "preview",
                "powerful",
                "seamless",
                "simple",
                "lightweight",
                "professional",
                "best",
                "ACC",
            )
    }
}
