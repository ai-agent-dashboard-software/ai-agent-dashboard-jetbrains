package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters
import com.intellij.util.xmlb.XmlSerializer
import org.jdom.Element
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.util.Random

/**
 * The state file with a project path that XML 1.0 cannot hold. The platform writes such a character without a complaint and then
 * cannot load the file, which loses every stored choice of the panel, so each test writes both components of the file as the
 * platform does, reads the text back as the next start of the IDE does, and looks at what the components give back.
 */
class AiAgentDashboardXmlSafePathsTest : BasePlatformTestCase() {
    // A path with a unit that XML cannot hold, with a unit that a filename can hold on some systems, and with half a surrogate pair.
    private val unsafePaths = listOf("/p\u0001x", "/p\uFFFEx", "/p\uD83Dx", "/p\uDE00x", "/p\u0000x", "/p\uFFFFx")

    private fun componentElement(
        name: String,
        serialized: Element,
    ): Element = serialized.clone().setName("component").setAttribute("name", name)

    private fun filter() = SkipDefaultValuesSerializationFilters(AiAgentDashboardExpansionState.State())

    // The file of the two components, written as the platform does: the states are serialised, the default values are skipped, and
    // the element is written as text.
    private fun file(
        expansion: AiAgentDashboardExpansionState,
        hidden: AiAgentDashboardHiddenProjects,
    ): String {
        val root = Element("application")
        root.addContent(componentElement("AiAgentDashboardHiddenProjects", XmlSerializer.serialize(hidden.state)))
        root.addContent(componentElement("AiAgentDashboardExpansion", XmlSerializer.serialize(expansion.state, filter())))
        return JDOMUtil.write(root)
    }

    // The text is read as the next start of the IDE does: parsed, and deserialised into the state that the components load.
    private fun loadFile(
        xml: String,
        expansion: AiAgentDashboardExpansionState,
        hidden: AiAgentDashboardHiddenProjects,
    ) {
        val components = JDOMUtil.load(xml).getChildren("component").associateBy { it.getAttributeValue("name") }
        hidden.loadState(
            XmlSerializer.deserialize(
                components.getValue("AiAgentDashboardHiddenProjects"),
                AiAgentDashboardHiddenProjects.State::class.java,
            ),
        )
        expansion.loadState(
            XmlSerializer.deserialize(
                components.getValue("AiAgentDashboardExpansion"),
                AiAgentDashboardExpansionState.State::class.java,
            ),
        )
    }

    private class Components(
        val expansion: AiAgentDashboardExpansionState = AiAgentDashboardExpansionState(),
        val hidden: AiAgentDashboardHiddenProjects = AiAgentDashboardHiddenProjects(),
    )

    // The components after a restart: what the file gives back.
    private fun restarted(written: Components): Components {
        val xml = file(written.expansion, written.hidden)
        return Components().also { loadFile(xml, it.expansion, it.hidden) }
    }

    fun testTheOrderOfProjectsWithAPathThatXmlCannotHoldIsWrittenReadableAndEveryProjectKeepsItsPlace() {
        for (path in unsafePaths) {
            val written = Components()
            written.expansion.setProjectOrder(listOf("/o1", path, "/o2"))
            written.expansion.setFocusMode(true)

            val loaded = restarted(written)

            assertEquals(path, listOf("/o1", path, "/o2"), loaded.expansion.projectOrder)
            assertTrue(path, loaded.expansion.focusMode)
        }
    }

    fun testTheCollapsedProjectsWithAPathThatXmlCannotHoldAreWrittenReadableAndEveryProjectStaysCollapsed() {
        for (path in unsafePaths) {
            val written = Components()
            written.expansion.setProjectCollapsed("/o1", true)
            written.expansion.setProjectCollapsed(path, true)
            written.expansion.setProjectCollapsed("/o2", true)
            written.expansion.setHiddenGroupExpanded(true)

            val loaded = restarted(written)

            assertEquals(path, setOf("/o1", path, "/o2"), loaded.expansion.collapsedProjects)
            assertTrue(path, loaded.expansion.hiddenGroupExpanded)
            loaded.expansion.setProjectCollapsed(path, false)
            assertEquals(path, setOf("/o1", "/o2"), loaded.expansion.collapsedProjects)
        }
    }

    fun testTheHiddenProjectsWithAPathThatXmlCannotHoldAreWrittenReadableAndEveryProjectStaysHidden() {
        for (path in unsafePaths) {
            val written = Components()
            written.hidden.setHidden("/o1", true)
            written.hidden.setHidden(path, true)
            written.hidden.setHidden("/o2", true)
            written.expansion.setFocusMode(true)

            val loaded = restarted(written)

            assertTrue(path, loaded.hidden.isHidden("/o1"))
            assertTrue(path, loaded.hidden.isHidden(path))
            assertTrue(path, loaded.hidden.isHidden("/o2"))
            assertFalse(path, loaded.hidden.isHidden("/p"))
            assertTrue(path, loaded.expansion.focusMode)
            loaded.hidden.setHidden(path, false)
            assertFalse(path, loaded.hidden.isHidden(path))
            assertTrue(path, loaded.hidden.isHidden("/o1"))
        }
    }

    fun testTheTerminalOrderOfAProjectWithAPathThatXmlCannotHoldIsStoredReadableUnderThePathAndTheOtherProjectsKeepTheirs() {
        for (path in unsafePaths) {
            val written = Components()
            written.expansion.setTerminalOrder("/o1", listOf("a", "b"))
            written.expansion.setTerminalOrder(path, listOf("x", "y\u0001", "z"))
            written.expansion.setTerminalOrder("/o2", listOf("c"))

            val loaded = restarted(written)

            assertEquals(path, listOf("a", "b"), loaded.expansion.terminalOrder("/o1"))
            assertEquals(path, listOf("x", "y\uFFFD", "z"), loaded.expansion.terminalOrder(path))
            assertEquals(path, listOf("c"), loaded.expansion.terminalOrder("/o2"))
            assertEquals(path, emptyList<String>(), loaded.expansion.terminalOrder(path.replace(path[2], '\uFFFD')))
        }
    }

    // The ids that the first version of the fix gave the same key: the files of both stay apart in every element.
    fun testPathsThatDifferOnlyInCharactersThatXmlCannotHoldKeepTheirOwnEntries() {
        val control = "/p\u0001x"
        val replacement = "/p\uFFFDx"
        val written = Components()
        written.expansion.setProjectOrder(listOf(replacement, "/o", control))
        written.expansion.setProjectCollapsed(control, true)
        written.hidden.setHidden(replacement, true)
        written.expansion.setTerminalOrder(control, listOf("one"))
        written.expansion.setTerminalOrder(replacement, listOf("two"))

        val loaded = restarted(written)

        assertEquals(listOf(replacement, "/o", control), loaded.expansion.projectOrder)
        assertEquals(setOf(control), loaded.expansion.collapsedProjects)
        assertTrue(loaded.hidden.isHidden(replacement))
        assertFalse(loaded.hidden.isHidden(control))
        assertEquals(listOf("one"), loaded.expansion.terminalOrder(control))
        assertEquals(listOf("two"), loaded.expansion.terminalOrder(replacement))
    }

    fun testIdsThatTheFileCanHoldAreWrittenAsTheyAre() {
        val ids =
            listOf(
                "/t\tx",
                "/l\nx",
                "/c\rx",
                "/e\uD83D\uDE00x",
                "/\u0434\u0456\u043C",
                "/b\uFFFDx",
                "/\u007Fx\u0085",
                "C:\\Users\\x y",
                "a\\u0001",
            )
        val written = Components()
        written.expansion.setProjectOrder(ids)
        ids.forEach {
            written.expansion.setProjectCollapsed(it, true)
            written.hidden.setHidden(it, true)
            written.expansion.setTerminalOrder(it, listOf(it))
        }

        val element = XmlSerializer.serialize(written.expansion.state, filter())
        assertEquals(ids, element.getChildren("ordered").map { it.getAttributeValue("path") })
        assertEquals(ids, XmlSerializer.serialize(written.hidden.state).children.map { it.getAttributeValue("path") })
        val loaded = restarted(written)

        assertEquals(ids, loaded.expansion.projectOrder)
        assertEquals(ids.toSet(), loaded.expansion.collapsedProjects)
        ids.forEach {
            assertTrue(it, loaded.hidden.isHidden(it))
            assertEquals(it, listOf(it), loaded.expansion.terminalOrder(it))
        }
    }

    fun testAFileOfAnEarlierVersionLoadsAsItDid() {
        val xml =
            """
            <application>
              <component name="AiAgentDashboardHiddenProjects"><project path="/h/${"\u0434"}" /></component>
              <component name="AiAgentDashboardExpansion" hiddenGroupExpanded="true" columnView="true" focusMode="true">
                <collapsed path="/c/a b" /><ordered path="/o/two" /><ordered path="/o/one" />
                <terminals path="/o/one"><terminal name="zsh" /><terminal name="build" /></terminals>
              </component>
            </application>
            """.trimIndent()
        val loaded = Components()

        loadFile(xml, loaded.expansion, loaded.hidden)

        assertTrue(loaded.hidden.isHidden("/h/\u0434"))
        assertEquals(setOf("/c/a b"), loaded.expansion.collapsedProjects)
        assertEquals(listOf("/o/two", "/o/one"), loaded.expansion.projectOrder)
        assertEquals(listOf("zsh", "build"), loaded.expansion.terminalOrder("/o/one"))
        assertTrue(loaded.expansion.hiddenGroupExpanded && loaded.expansion.focusMode)
    }

    private fun escapedAttributeOf(element: Element) = element.getAttributeValue("escapedPath")

    // The attribute that every earlier version wrote holds the id as it is, whatever the id looks like: a literal id that starts like
    // an old marker, that has a backslash, or that looks like an escape is not decoded, and it is written back as it was.
    fun testAFileOfAnEarlierVersionKeepsEveryLiteralIdAlsoOneThatLooksLikeAnEscape() {
        val ids = listOf("tct1:/work/app", "C:\\Users\\x", "/a\\u0041", "/b\\\\c", "tct1:\\u0001")
        val xml =
            "<application><component name=\"AiAgentDashboardHiddenProjects\">" +
                ids.joinToString("") { "<project path=\"$it\" />" } + "</component>" +
                "<component name=\"AiAgentDashboardExpansion\">" +
                ids.joinToString(
                    "",
                ) { "<collapsed path=\"$it\" /><ordered path=\"$it\" /><terminals path=\"$it\"><terminal name=\"n\" /></terminals>" } +
                "</component></application>"
        val loaded = Components()

        loadFile(xml, loaded.expansion, loaded.hidden)

        ids.forEach {
            assertTrue(it, loaded.hidden.isHidden(it))
            assertEquals(it, listOf("n"), loaded.expansion.terminalOrder(it))
        }
        assertEquals(ids.toSet(), loaded.expansion.collapsedProjects)
        assertEquals(ids, loaded.expansion.projectOrder)
        val written = XmlSerializer.serialize(loaded.expansion.state, filter())
        assertEquals(ids, written.getChildren("ordered").map { it.getAttributeValue("path") })
        assertEquals(ids, written.getChildren("terminals").map { it.getAttributeValue("path") })
        assertEquals(ids, XmlSerializer.serialize(loaded.hidden.state).children.map { it.getAttributeValue("path") })
        assertTrue((written.children + XmlSerializer.serialize(loaded.hidden.state).children).all { escapedAttributeOf(it) == null })
    }

    fun testAnIdThatXmlCannotHoldIsWrittenInTheEscapedAttributeOnlyAndAnOrdinaryIdInTheLiteralAttributeOnly() {
        val written = Components()
        written.expansion.setProjectOrder(listOf("/a\u0001b\\c", "/plain", "C:\\x"))
        written.expansion.setProjectCollapsed("/a\uD83Db", true)
        written.expansion.setTerminalOrder("/a\uFFFFb", listOf("n"))
        written.hidden.setHidden("/a\u0000b", true)

        val expansion = XmlSerializer.serialize(written.expansion.state, filter())
        val hidden = XmlSerializer.serialize(written.hidden.state)

        val ordered = expansion.getChildren("ordered")
        assertEquals(listOf(null, "/plain", "C:\\x"), ordered.map { it.getAttributeValue("path") })
        assertEquals(listOf("/a\\u0001b\\\\c", null, null), ordered.map(::escapedAttributeOf))
        assertEquals(listOf(null), expansion.getChildren("collapsed").map { it.getAttributeValue("path") })
        assertEquals(listOf("/a\\uD83Db"), expansion.getChildren("collapsed").map(::escapedAttributeOf))
        assertEquals(listOf(null), expansion.getChildren("terminals").map { it.getAttributeValue("path") })
        assertEquals(listOf("/a\\uFFFFb"), expansion.getChildren("terminals").map(::escapedAttributeOf))
        assertEquals(listOf(null), hidden.children.map { it.getAttributeValue("path") })
        assertEquals(listOf("/a\\u0000b"), hidden.children.map(::escapedAttributeOf))
    }

    // The written form of ordinary ids is the form of main, byte for byte: the attribute is `path`, and nothing else is written.
    fun testTheFileOfOrdinaryIdsIsWrittenAsItWasBefore() {
        val written = Components()
        written.expansion.setProjectCollapsed("/a", true)
        written.expansion.setProjectOrder(listOf("/b", "/a"))
        written.expansion.setTerminalOrder("/a", listOf("zsh", "build"))
        written.hidden.setHidden("/h", true)

        assertEquals(
            "<State>\n  <collapsed path=\"/a\" />\n  <ordered path=\"/b\" />\n  <ordered path=\"/a\" />\n" +
                "  <terminals path=\"/a\">\n    <terminal name=\"zsh\" />\n    <terminal name=\"build\" />\n  </terminals>\n</State>",
            JDOMUtil.write(XmlSerializer.serialize(written.expansion.state, filter())),
        )
        assertEquals("<State>\n  <project path=\"/h\" />\n</State>", JDOMUtil.write(XmlSerializer.serialize(written.hidden.state)))
    }

    // Only a hand edited or damaged file has both attributes, or an escaped form that is not well formed.
    fun testTheCornerCasesOfTheTwoAttributes() {
        val loaded = Components()
        val elements =
            listOf(
                // Both: the escaped form wins when it is well formed, in either order of the attributes.
                "<collapsed path=\"/lit1\" escapedPath=\"/esc1\\u0001\" />",
                "<collapsed escapedPath=\"/esc2\\u0001\" path=\"/lit2\" />",
                // Both, with an escaped form that is not well formed: the literal id.
                "<collapsed path=\"/lit3\" escapedPath=\"/bad3\\q\" />",
                "<collapsed escapedPath=\"/bad4\\q\" path=\"/lit4\" />",
                // Only an escaped form that is not well formed: the text as the id, so that nothing is dropped silently.
                "<collapsed escapedPath=\"/bad5\\q\" />",
                // A well formed escaped form of an id that the file could hold is that id.
                "<collapsed escapedPath=\"/plain6\\\\z\" />",
                "<collapsed escapedPath=\"/plain7\" />",
            )

        loadFile(
            "<application><component name=\"AiAgentDashboardHiddenProjects\">" +
                "<project path=\"/lit1\" escapedPath=\"/esc1\\u0001\" /><project escapedPath=\"/bad5\\q\" /></component>" +
                "<component name=\"AiAgentDashboardExpansion\">${elements.joinToString("")}</component></application>",
            loaded.expansion,
            loaded.hidden,
        )

        assertEquals(
            setOf("/esc1\u0001", "/esc2\u0001", "/lit3", "/lit4", "/bad5\\q", "/plain6\\z", "/plain7"),
            loaded.expansion.collapsedProjects,
        )
        assertTrue(loaded.hidden.isHidden("/esc1\u0001"))
        assertFalse(loaded.hidden.isHidden("/lit1"))
        assertTrue(loaded.hidden.isHidden("/bad5\\q"))
        val again = restarted(loaded)
        assertEquals(loaded.expansion.collapsedProjects, again.expansion.collapsedProjects)
    }

    fun testAnEscapedFormIsDecodedOnlyWhenItIsWellFormedAndNeverFails() {
        assertEquals("A", projectIdOfEscaped("\\u0041"))
        assertEquals("\u00E9", projectIdOfEscaped("\\u00e9"))
        assertEquals("a\\b", projectIdOfEscaped("a\\\\b"))
        assertEquals("/p\u0001\uD83D", projectIdOfEscaped("/p\\u0001\\uD83D"))
        assertEquals("", projectIdOfEscaped(""))
        for (malformed in listOf("\\u+123", "\\u-123", "\\u12G4", "\\u12", "\\u", "\\", "a\\", "\\x", "\\u 123", "ab\\u123", "\\U0041")) {
            assertNull(malformed, projectIdOfEscaped(malformed))
        }
    }

    // The platform hands over only what it read from a readable file, but the state holds ids as they are, whatever they hold.
    fun testAStateWithAnyIdsLoadsAndIsWrittenReadableAndGivesTheIdsBack() {
        val long = "/l" + "\u0001".repeat(100_000)
        val ids = listOf("/c\u0001", "/o\uD83D", "tct1:", "tct1:\\u12", "a\\b", long, "\uDE00\uD83D")
        val state =
            AiAgentDashboardExpansionState.State(
                collapsed = ids.map(AiAgentDashboardExpansionState::CollapsedProject),
                order = ids.map(AiAgentDashboardExpansionState::OrderedProject),
                terminalOrders =
                    ids.map {
                        AiAgentDashboardExpansionState.OrderedTerminals(
                            it,
                            listOf(AiAgentDashboardExpansionState.TerminalName("n\u0002")),
                        )
                    },
            )
        val loaded = Components()

        loaded.expansion.loadState(state)
        loaded.hidden.loadState(AiAgentDashboardHiddenProjects.State(ids.map(AiAgentDashboardHiddenProjects::HiddenProject)))
        val again = restarted(loaded)

        assertEquals(ids.toSet(), loaded.expansion.collapsedProjects)
        assertEquals(ids, again.expansion.projectOrder)
        assertEquals(ids.toSet(), again.expansion.collapsedProjects)
        ids.forEach {
            assertTrue(again.hidden.isHidden(it))
            assertEquals(listOf("n\uFFFD"), again.expansion.terminalOrder(it))
        }
    }

    // Every id goes through the real file and comes back as it was, and two different ids never have the same attributes.
    fun testEveryIdIsWrittenReadableReadBackAndTwoIdsNeverShareTheirAttributes() {
        val random = Random(20261126)
        val pieces =
            listOf(
                "tct1:",
                ":",
                "\\",
                "\\\\",
                "\\u0001",
                "\\u",
                "\\uD83D",
                "u",
                "0",
                "A",
                "/",
                "C:",
                "x y",
                "\t",
                "\n",
                "\r",
                "\u0000",
                "\u0001",
                "\u001F",
                "\uFFFD",
                "\uFFFE",
                "\uFFFF",
                "\uD83D",
                "\uDE00",
                "\uD83D\uDE00",
                "\uD83D\uD83D",
                "\uDE00\uD83D",
                "\uE000",
                "\u007F",
                "\u0434",
                "",
            )
        val ids = LinkedHashSet<String>()
        for (unit in 0..0xFFFF) {
            ids.add(unit.toChar().toString())
            ids.add("a" + unit.toChar() + "b")
            ids.add("tct1:" + unit.toChar())
        }
        repeat(30_000) { ids.add((0..random.nextInt(8)).joinToString("") { pieces[random.nextInt(pieces.size)] }) }
        ids.remove("")
        val list = ids.toList()
        val written = Components()
        written.expansion.setProjectOrder(list)

        val attributes =
            XmlSerializer
                .serialize(written.expansion.state, filter())
                .getChildren("ordered")
                .map { it.getAttributeValue("path") to escapedAttributeOf(it) }
        assertEquals("two ids with the same attributes", list.size, attributes.toSet().size)
        assertTrue("each id has exactly one attribute", attributes.all { (literal, escaped) -> (literal == null) != (escaped == null) })
        assertEquals(list, restarted(written).expansion.projectOrder)
        assertNull("an ordinary id is written as it is", escapedProjectIdOf("/Users/a b/c"))
    }

    fun testTheTextOfANameIsCheckedAndCutByCodePoint() {
        assertTrue(isXmlText("a\tb\nc\rd\uD83D\uDE00\uFFFD\uE000"))
        assertFalse(isXmlText("a\u0001"))
        assertFalse(isXmlText("a\uFFFE"))
        assertFalse(isXmlText("a\uFFFF"))
        assertFalse(isXmlText("a\uD83D"))
        assertFalse(isXmlText("\uDE00\uD83D"))
        assertTrue(isXmlText(""))
        val pair = "\uD83D\uDE00"
        assertEquals("a\uFFFD" + pair + "\uFFFD", storedNameOf("a\u0001" + pair + "\uDE00"))
        assertEquals("b".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 1), storedNameOf("b".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 1) + pair))
        assertEquals(
            "b".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 2) + pair,
            storedNameOf("b".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 2) + pair + "x"),
        )
    }

    // Two projects whose paths differ only in a character that XML cannot hold, both open: two rows, each one moved, hidden and
    // collapsed on its own, and each one restored on its own after a restart.
    fun testTwoOpenProjectsWhosePathsDifferOnlyInACharacterThatXmlCannotHoldStayTwoProjectsAcrossARestart() {
        TestTerminalService.install(project, testRootDisposable)
        val expansion = service<AiAgentDashboardExpansionState>()
        val hidden = service<AiAgentDashboardHiddenProjects>()
        Disposer.register(testRootDisposable) { hidden.loadState(AiAgentDashboardHiddenProjects.State()) }
        val control = NamedProject(project, "/m/dir\u0001x")
        val replacement = NamedProject(project, "/m/dir\uFFFDx")
        val last = NamedProject(project, "/m/zzz")
        val controlId = AiAgentDashboardModel.idOf(control)
        val replacementId = AiAgentDashboardModel.idOf(replacement)
        assertEquals("/m/dir\u0001x", controlId)
        assertEquals("/m/dir\uFFFDx", replacementId)
        val model = newTestModel(testRootDisposable)
        model.projectClosed(project)
        listOf(control, replacement, last).forEach(model::projectOpened)
        model.setTerminals(
            control,
            listOf(TerminalEntry("c1", "a", TerminalState.RUNNING, null), TerminalEntry("c2", "b", TerminalState.RUNNING, null)),
        )

        assertEquals(
            setOf(controlId, replacementId, "/m/zzz"),
            model.projects.value
                .map { it.id }
                .toSet(),
        )
        model.moveProject("/m/zzz", controlId)
        model.setProjectCollapsed(controlId, true)
        model.setHidden(replacementId, true)
        model.moveTerminal(controlId, "c2", "c1")

        assertEquals(setOf(controlId), model.collapsedProjects.value)
        assertEquals(
            listOf(replacementId),
            model.projects.value
                .filter { it.hidden }
                .map { it.id },
        )
        assertEquals(
            listOf("c2", "c1"),
            model.projects.value
                .first { it.id == controlId }
                .terminals
                .map { it.id },
        )

        val xml = file(expansion, hidden)
        loadFile(xml, expansion, hidden)
        val restarted = newTestModel(testRootDisposable)
        restarted.projectClosed(project)
        listOf(control, replacement, last).forEach(restarted::projectOpened)
        restarted.setTerminals(
            control,
            listOf(TerminalEntry("n1", "a", TerminalState.RUNNING, null), TerminalEntry("n2", "b", TerminalState.RUNNING, null)),
        )

        assertEquals(setOf(controlId), restarted.collapsedProjects.value)
        val rows = restarted.projects.value
        assertEquals(3, rows.size)
        assertEquals(listOf("/m/zzz", controlId), rows.filterNot { it.hidden }.map { it.id })
        assertEquals(listOf(replacementId), rows.filter { it.hidden }.map { it.id })
        assertEquals(listOf("n2", "n1"), rows.first { it.id == controlId }.terminals.map { it.id })
    }
}
