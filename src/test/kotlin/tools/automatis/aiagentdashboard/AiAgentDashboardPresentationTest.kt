package tools.automatis.aiagentdashboard

import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.wm.ToolWindowEP
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.toolWindow.findIconFromBean
import org.w3c.dom.Element
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

class AiAgentDashboardPresentationTest : BasePlatformTestCase() {
    fun testPluginIconsExistAndAreFortyByForty() {
        for (path in PLUGIN_ICONS) {
            val svg = parseSvg(path)

            assertEquals("svg", svg.tagName)
            assertEquals("$path width", "40", svg.getAttribute("width"))
            assertEquals("$path height", "40", svg.getAttribute("height"))
        }
    }

    // The dot-matrix "AI" ligature: the capital A of the product's own letter grid without one dot, in the neutral colour, and its
    // right leg, the i, in amber. The colours are the brand colours of the project.
    fun testPluginIconsAreTheLigatureInTheNeutralColourWithTheAmberLeg() {
        val expected =
            mapOf(
                "/META-INF/pluginIcon.svg" to setOf("#565A66", "#EDA200"),
                "/META-INF/pluginIcon_dark.svg" to setOf("#CED0D6", "#F0A732"),
            )

        for ((path, colors) in expected) {
            assertEquals("$path colours", colors, paintedColors(parseSvg(path)))
        }
    }

    fun testToolWindowIconPathResolvesToClassPathResources() {
        // IconLoader returns a placeholder for a missing file, so the test checks the resources themselves.
        val path = AiAgentDashboardIcons.TOOL_WINDOW_ICON_PATH
        val base = path.removeSuffix(".svg")

        for (candidate in listOf(path, "${base}_dark.svg", "$base@20x20.svg", "$base@20x20_dark.svg")) {
            assertNotNull("class-path resource $candidate is missing", AiAgentDashboardIcons::class.java.getResource(candidate))
        }
    }

    // findIconFromBean is the function the platform uses to resolve the icon attribute of a tool window
    // registration. It belongs to a platform impl module, so a platform update may move it. It is used
    // because no public API resolves the attribute, and the test must prove that the fully qualified
    // field reference in plugin.xml yields the icon of AiAgentDashboardIcons.
    fun testToolWindowIconAttributeResolvesToIconHolderField() {
        val bean = ToolWindowEP.EP_NAME.extensionList.single { it.id == AI_AGENT_DASHBOARD_TOOL_WINDOW_ID }

        val icon = findIconFromBean(bean, AiAgentDashboardToolWindowFactory(), bean.pluginDescriptor)

        assertSame(AiAgentDashboardIcons.ToolWindow, icon)
    }

    fun testToolWindowIconFilesFollowNewUiRules() {
        val expected =
            mapOf(
                AiAgentDashboardIcons.TOOL_WINDOW_ICON_PATH to Pair("16", LIGHT_COLOR),
                "/icons/aiAgentDashboard_dark.svg" to Pair("16", DARK_COLOR),
                "/icons/aiAgentDashboard@20x20.svg" to Pair("20", LIGHT_COLOR),
                "/icons/aiAgentDashboard@20x20_dark.svg" to Pair("20", DARK_COLOR),
            )

        for ((path, rule) in expected) {
            val (size, color) = rule
            val svg = parseSvg(path)

            assertEquals("$path width", size, svg.getAttribute("width"))
            assertEquals("$path height", size, svg.getAttribute("height"))
            assertEquals("$path viewBox", "0 0 $size $size", svg.getAttribute("viewBox"))
            val colors = paintedColors(svg)
            assertEquals("$path colours", setOf(color), colors)
        }
    }

    fun testIconsHaveNoRasterOrExternalReferences() {
        for (path in PLUGIN_ICONS + TOOL_WINDOW_ICONS) {
            val text = readResource(path)

            assertFalse("$path embeds a raster", text.contains("<image"))
            assertFalse("$path has an external reference", text.contains("href"))
            assertFalse("$path has a data URI", text.contains("data:"))
        }
    }

    fun testPluginVersionIsOneFiveSeven() {
        val plugin = PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID))!!

        assertEquals("1.5.7", plugin.version)
    }

    private fun readResource(path: String): String {
        val stream = AiAgentDashboardPresentationTest::class.java.getResourceAsStream(path)
        assertNotNull("resource $path is missing", stream)
        return stream!!.use { it.readBytes().toString(Charsets.UTF_8) }
    }

    private fun parseSvg(path: String): Element {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val document = factory.newDocumentBuilder().parse(readResource(path).byteInputStream())
        return document.documentElement
    }

    private fun paintedColors(root: Element): Set<String> {
        val colors = mutableSetOf<String>()
        val nodes = root.getElementsByTagName("*")
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as Element
            for (attribute in listOf("fill", "stroke")) {
                val value = element.getAttribute(attribute)
                if (value.isNotEmpty() && value != "none") colors.add(value.uppercase())
            }
        }
        return colors
    }

    fun testVendorIsTheAuthorWithTheProfileLink() {
        val plugin = PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID))!!

        assertEquals("Mykola Maksymenko", plugin.vendor)
        assertEquals("https://www.linkedin.com/in/nick-maximenko/", plugin.vendorUrl)
        assertTrue("no vendor email is set", plugin.vendorEmail.isNullOrEmpty())
    }

    fun testLicenseFileIsTheApacheLicenseVersion2() {
        val license = projectFile("LICENSE").readText()

        assertTrue(license.lineSequence().map { it.trim() }.contains("Apache License"))
        assertTrue(license.contains("Version 2.0, January 2004"))
        assertTrue(license.contains("TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION"))
        assertTrue("the appendix template stays unfilled", license.contains("Copyright [yyyy] [name of copyright owner]"))
    }

    fun testNoticeNamesTheProductAndTheCopyrightHolder() {
        val lines = projectFile("NOTICE").readLines().filter { it.isNotBlank() }

        assertEquals(listOf("AI Agent Dashboard", "Copyright 2026 Mykola Maksymenko"), lines)
    }

    fun testReadmeEndsWithTheAuthorAndLicenseSections() {
        val readme = projectFile("README.md").readText()
        val tail = readme.substring(readme.lastIndexOf("## Author"))

        assertTrue(tail.contains("Created and maintained by [Mykola Maksymenko](https://www.linkedin.com/in/nick-maximenko/)."))
        assertTrue(tail.contains("## License"))
        assertTrue(tail.contains("Apache License 2.0"))
        assertTrue(tail.contains("[LICENSE](LICENSE)"))
        assertTrue(tail.contains("Copyright 2026 Mykola Maksymenko"))
    }

    // The front page of the README is the listing: under the title and the hero image, the opening paragraph of the description,
    // word for word, then its list of items, in order, and a second image. The images are files of the repository.
    fun testReadmeFrontPageCarriesTheDescriptionOfThePlugin() {
        val plugin = PluginManagerCore.getPlugin(PluginId.getId(PLUGIN_ID))!!
        val html = plugin.description!!
        val openingHtml = Regex("<p>(.*?)</p>", RegexOption.DOT_MATCHES_ALL).find(html)
        assertNotNull("the description has an opening paragraph", openingHtml)
        val opening = visibleText(openingHtml!!.groupValues[1])
        val items = Regex("<li>(.*?)</li>", RegexOption.DOT_MATCHES_ALL).findAll(html).map { visibleText(it.groupValues[1]) }.toList()
        assertFalse("the description has a list", items.isEmpty())
        val blocks = readmeBlocks(projectFile("README.md").readText())

        assertEquals(emptyList<String>(), frontPageProblems(blocks, opening, items))
        val images = frontPageImages(blocks)
        assertEquals("the front page has two images", 2, images.size)
        for (image in images) projectFile(image)
    }

    // The same README with any line endings and any run of blank lines gives the same blocks, so the check and the lookup of the images
    // cannot see different text.
    fun testTheBlocksOfTheReadmeDoNotDependOnLineEndingsOrOnTheNumberOfBlankLines() {
        val good = "# T\n\n![hero](a.gif)\n\nOpen.\n\n- One\n- Two\n\n![still](b.png)\n\n## Install\n"
        val expected = listOf("# T", "![hero](a.gif)", "Open.", "- One\n- Two", "![still](b.png)", "## Install")

        val variants =
            listOf(
                good,
                good.replace("\n", "\r\n"),
                good.replace("\n", "\r"),
                good.replace("\n\n", "\n\n\n\n"),
                good.replace("\n\n", "\n \t\n\n"),
                "\n\n$good",
                " \t\n$good",
                "  \n\t\n \n$good",
                " \t\n$good".replace("\n", "\r\n"),
                good.replace("\n", "\r\n").replace("\r\n\r\n", "\r\n\r\n\r\n\r\n"),
            )

        for (text in variants) {
            assertEquals(expected, readmeBlocks(text))
            assertEquals(listOf("a.gif", "b.png"), frontPageImages(readmeBlocks(text)))
        }
        assertEquals(emptyList<String>(), frontPageImages(readmeBlocks("")))
        assertEquals(listOf("a.gif"), frontPageImages(readmeBlocks("# T\n\n![hero](a.gif)\n")))
    }

    // A first line of spaces or tabs renders as nothing, so it is no part of the first block; the indentation of the first line that has text stays.
    fun testALeadingLineOfOnlySpacesOrTabsIsNotPartOfTheFirstBlock() {
        assertEquals(listOf("# T", "Open."), readmeBlocks("  \n# T\n\nOpen.\n"))
        assertEquals(listOf("# T", "Open."), readmeBlocks("\t \n \t\n# T\n\nOpen.\n"))
        assertEquals(listOf("    # T", "Open."), readmeBlocks("  \n    # T\n\nOpen.\n"))
        assertEquals(listOf(" # T"), readmeBlocks(" \n # T\n"))
        assertEquals(emptyList<String>(), readmeBlocks(" \t\n  \n"))

        val good = "# AI Agent Dashboard\n\n![hero](a.gif)\n\nOpen one. Open two.\n\n- One\n- Two\n\n![still](b.png)\n\n## Install\n"

        fun problems(readme: String) = frontPageProblems(readmeBlocks(readme), "Open one. Open two.", listOf("One", "Two"))

        assertEquals(emptyList<String>(), problems("  \n$good"))
        assertEquals(emptyList<String>(), problems(" \t\n \n$good"))
        assertTrue(problems("  \n $good").isNotEmpty())
    }

    fun testTheCheckOfTheReadmeFrontPageRejectsAnotherOpeningOrderOrPlace() {
        val good =
            "# AI Agent Dashboard\n\n![hero](a.gif)\n\nOpen one. Open two.\n\n- One\n- Two\n\n![still](b.png)\n\n## Install\n"

        fun problems(readme: String) = frontPageProblems(readmeBlocks(readme), "Open one. Open two.", listOf("One", "Two"))

        assertEquals(emptyList<String>(), problems(good))
        assertEquals(emptyList<String>(), problems(good.replace("\n", "\r\n")))
        assertEquals(emptyList<String>(), problems(good.replace("\n\n", "\n\n\n\n")))
        assertTrue(problems(good.replace("Open two.", "Open 2.")).isNotEmpty())
        assertTrue(problems(good.replace("- One\n- Two", "- Two\n- One")).isNotEmpty())
        assertTrue(problems(good.replace("- Two", "- Two\n- Three")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)\n\n", "")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)\n\n", "A line before the image.\n\n![hero](a.gif)\n\n")).isNotEmpty())
        assertTrue(problems(good.replace("![still](b.png)\n\n", "")).isNotEmpty())
        assertTrue(problems(good.replace("# AI Agent Dashboard", "# Another title")).isNotEmpty())

        // Four spaces make a code block on GitHub, and a line that does not start at the left edge is no title, image, paragraph or bullet.
        assertTrue(problems(good.replace("![hero](a.gif)", "    ![hero](a.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("![still](b.png)", "    ![still](b.png)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", " ![hero](a.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("Open one.", "  Open one.")).isNotEmpty())
        assertTrue(problems(good.replace("- One\n- Two", "  - One\n  - Two")).isNotEmpty())
        assertTrue(problems(good.replace("# AI Agent Dashboard", " # AI Agent Dashboard")).isNotEmpty())

        // Only the allowed characters make a plain image: an escaped bracket, a backslash, a non-ASCII letter or an entity is none.
        assertTrue(problems(good.replace("![hero](a.gif)", "![hero\\](a.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "![hero](dir\\a.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "![h\u00e9ro](a.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "![hero&#93;](a.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "![hero](../a.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "![hero](/a.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "![hero](a b.gif)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "![See [x](a.gif)](b.gif)")).isNotEmpty())

        // The hero image may be the text of a link to an https address, and nothing else may be.
        val linked = good.replace("![hero](a.gif)", "[![hero](a.gif)](https://example.invalid/demo/#add-demo)")
        assertEquals(emptyList<String>(), problems(linked))
        assertEquals(listOf("a.gif", "b.png"), frontPageImages(readmeBlocks(linked)))
        assertTrue(problems(good.replace("![hero](a.gif)", "[![hero](a.gif)](http://example.invalid/demo)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "[![hero](a.gif)](javascript:alert)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "[![hero](a.gif)](https://example.invalid/a b)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "[![hero](../a.gif)](https://example.invalid/demo)")).isNotEmpty())
        assertTrue(problems(good.replace("![hero](a.gif)", "[text ![hero](a.gif)](https://example.invalid/demo)")).isNotEmpty())
    }

    private fun visibleText(fragment: String): String = fragment.replace(Regex("<[^>]+>"), "").trim().replace(Regex("\\s+"), " ")

    // The forms of an image that the README may use: a plain image, or a plain image that is the text of a link to an https address
    // (the hero image links to the demo on the website). Allowed characters only, so that the path of the image is unambiguous (a backslash,
    // a bracket or an entity in the alt text, or a space or a bracket in the path, is no plain image). The same rule is in test_export.py.
    private fun imagePathOf(block: String): String? {
        val image = LINKED_IMAGE.matchEntire(block)?.groupValues?.get(1) ?: block
        val path = IMAGE.matchEntire(image)?.groupValues?.get(1) ?: return null
        return path.takeIf { !it.startsWith("/") && it.split("/").none { part -> part == ".." } }
    }

    private fun isPlainImage(block: String): Boolean = imagePathOf(block) != null

    // The one place where the README is split: the line endings are made one, leading lines of only spaces or tabs are dropped, and any run
    // of blank lines separates blocks. The start of a block keeps its indentation (four spaces make a code block on GitHub), the end is trimmed.
    private fun readmeBlocks(readme: String): List<String> =
        readme
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .replace(Regex("^(?:[ \\t]*\n)+"), "")
            .split(Regex("\n(?:[ \\t]*\n)+"))
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .map { it.trimStart('\n') }

    // The paths of the two images of the front page, the blocks at 1 and 4, when they are plain images.
    private fun frontPageImages(blocks: List<String>): List<String> =
        listOf(1, 4)
            .mapNotNull { blocks.getOrNull(it) }
            .mapNotNull(::imagePathOf)

    // The blocks of the front page, in order: the title, the hero image, the opening, the list, the second image.
    private fun frontPageProblems(
        blocks: List<String>,
        opening: String,
        items: List<String>,
    ): List<String> {
        val wanted =
            listOf(
                "the title" to (blocks.getOrNull(0) == "# AI Agent Dashboard"),
                "the hero image after the title" to (blocks.getOrNull(1)?.let(::isPlainImage) == true),
                "the opening of the description after the hero image" to
                    (blocks.getOrNull(2)?.replace(Regex("\\s+"), " ") == opening),
                "the list of the description after the opening" to (blocks.getOrNull(3)?.lines() == items.map { "- $it" }),
                "the second image after the list" to (blocks.getOrNull(4)?.let(::isPlainImage) == true),
            )
        return wanted.filter { !it.second }.map { "the front page lacks ${it.first}" }
    }

    // The build copies the two files of the repository root into META-INF of the main resources, so the plugin jar
    // carries them; the test class path has the same resources. Other jars on the class path have a META-INF/LICENSE
    // of their own, and a plain getResource returns the first one. So the test reads the files from the class-path
    // root that holds the main resources of this plugin, which an icon that only the main resources have identifies.
    fun testBuiltPluginCarriesTheLicenseAndNoticeInMetaInf() {
        val icon = "icons/aiAgentDashboard.svg"
        val root =
            AiAgentDashboardIcons::class.java.classLoader
                .getResources(icon)
                .toList()
                .single()
                .toString()
                .removeSuffix(icon)

        for (name in listOf("LICENSE", "NOTICE")) {
            val packed = java.net.URI("${root}META-INF/$name").toURL()
            assertEquals("META-INF/$name equals the file at the repository root", projectFile(name).readText(), packed.readText())
        }
    }

    // The tests run with the project directory as the working directory.
    private fun projectFile(name: String): java.io.File = java.io.File(name).also { assertTrue("$name is missing", it.isFile) }

    private companion object {
        val IMAGE = Regex("!\\[[A-Za-z0-9 ,.:'-]+]\\(([A-Za-z0-9._/-]+)\\)")
        val LINKED_IMAGE = Regex("\\[(!\\[[A-Za-z0-9 ,.:'-]+]\\([A-Za-z0-9._/-]+\\))]\\(https://[A-Za-z0-9._/#-]+\\)")
        const val PLUGIN_ID = "ai-agent-dashboard"
        const val LIGHT_COLOR = "#6C707E"
        const val DARK_COLOR = "#CED0D6"
        val PLUGIN_ICONS = listOf("/META-INF/pluginIcon.svg", "/META-INF/pluginIcon_dark.svg")
        val TOOL_WINDOW_ICONS =
            listOf(
                "/icons/aiAgentDashboard.svg",
                "/icons/aiAgentDashboard_dark.svg",
                "/icons/aiAgentDashboard@20x20.svg",
                "/icons/aiAgentDashboard@20x20_dark.svg",
            )
    }
}
