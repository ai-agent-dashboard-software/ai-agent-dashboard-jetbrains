package tools.automatis.aiagentdashboard.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory

class PluginRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val pluginXml =
        """
        <idea-plugin>
          <idea-version since-build="263" />
          <version>0.2.0</version>
          <id>ai-agent-dashboard</id>
          <name>AI Agent Dashboard</name>
          <description><![CDATA[<p>One panel for the terminal tabs.</p>]]></description>
          <change-notes><![CDATA[<ul><li>0.2.0 - List of open projects.</li></ul>]]></change-notes>
        </idea-plugin>
        """.trimIndent()

    @Test
    fun readsTheDescriptorFromThePluginXml() {
        val descriptor = readPluginDescriptor(ByteArrayInputStream(pluginXml.toByteArray()))

        assertEquals(
            PluginDescriptor(
                id = "ai-agent-dashboard",
                version = "0.2.0",
                name = "AI Agent Dashboard",
                description = "<p>One panel for the terminal tabs.</p>",
                changeNotes = "<ul><li>0.2.0 - List of open projects.</li></ul>",
                sinceBuild = "263",
                untilBuild = null,
            ),
            descriptor,
        )
    }

    @Test
    fun readsTheDescriptorFromTheJarInThePluginZip() {
        val zip = pluginZip()

        assertEquals("0.2.0", readPluginDescriptor(zip).version)
    }

    @Test
    fun rejectsAZipWithoutPluginXml() {
        val zip = pluginZip(pluginXmlEntry = null)

        val message = failureMessageOf { readPluginDescriptor(zip) }

        assertTrue(message, message.contains("META-INF/plugin.xml"))
    }

    @Test
    fun rejectsAPluginXmlWithoutId() {
        val message =
            failureMessageOf {
                readPluginDescriptor(ByteArrayInputStream("<idea-plugin><version>1</version></idea-plugin>".toByteArray()))
            }

        assertTrue(message, message.contains("<id>"))
    }

    @Test
    fun descriptorIsWellFormedAndHasTheIdVersionAndSinceBuildOfThePlugin() {
        val repository = folder.newFolder("repository").toPath()

        val descriptorFile = writePluginRepository(pluginZip(), repository)

        val plugin = onlyPluginElementOf(descriptorFile)
        assertEquals("ai-agent-dashboard", plugin.getAttribute("id"))
        assertEquals("0.2.0", plugin.getAttribute("version"))
        assertEquals("263", child(plugin, "idea-version").getAttribute("since-build"))
        assertEquals("AI Agent Dashboard", child(plugin, "name").textContent)
        assertEquals("<p>One panel for the terminal tabs.</p>", child(plugin, "description").textContent)
        assertEquals("<ul><li>0.2.0 - List of open projects.</li></ul>", child(plugin, "change-notes").textContent)
    }

    @Test
    fun descriptorHasNoUntilBuildWhenThePluginHasNone() {
        val repository = folder.newFolder("repository").toPath()

        val plugin = onlyPluginElementOf(writePluginRepository(pluginZip(), repository))

        assertFalse(child(plugin, "idea-version").hasAttribute("until-build"))
    }

    @Test
    fun descriptorHasTheUntilBuildOfThePlugin() {
        val repository = folder.newFolder("repository").toPath()
        val xml = pluginXml.replace("""since-build="263" """, """since-build="263" until-build="263.*" """)

        val plugin = onlyPluginElementOf(writePluginRepository(pluginZip(pluginXmlEntry = xml), repository))

        assertEquals("263.*", child(plugin, "idea-version").getAttribute("until-build"))
    }

    @Test
    fun urlIsRelativeAndPointsAtTheZipThatWasWritten() {
        val repository = folder.newFolder("repository").toPath()
        val zip = pluginZip()

        val descriptorFile = writePluginRepository(zip, repository)

        val url = onlyPluginElementOf(descriptorFile).getAttribute("url")
        assertNull(url, URI(url).scheme)
        assertFalse(url, url.startsWith("/"))
        val resolved = Path.of(descriptorFile.toUri().resolve(URI(url)))
        assertEquals(repository.resolve(zip.fileName), resolved)
        assertTrue(Files.exists(resolved))
        assertEquals(Files.readAllBytes(zip).toList(), Files.readAllBytes(resolved).toList())
    }

    @Test
    fun urlEncodesCharactersThatAreNotAllowedInAUrl() {
        val repository = folder.newFolder("repository").toPath()
        val zip = pluginZip(name = "ai agent dashboard 0.2.0.zip")

        val descriptorFile = writePluginRepository(zip, repository)

        val url = onlyPluginElementOf(descriptorFile).getAttribute("url")
        assertEquals("ai%20agent%20dashboard%200.2.0.zip", url)
        assertTrue(Files.exists(Path.of(descriptorFile.toUri().resolve(URI(url)))))
    }

    @Test
    fun specialCharactersInTheTextsAreEscaped() {
        val descriptor =
            PluginDescriptor(
                id = "a.b",
                version = "1.0",
                name = "A & B <dashboard>",
                description = "<p>if a < b && c > d, \"quote\" 'apostrophe' ]]> <script>x</script></p>",
                changeNotes = "<li>R&D &amp; more</li>",
                sinceBuild = "263",
                untilBuild = null,
            )

        val xml = renderUpdatePluginsXml(descriptor, "a.zip")

        assertFalse(xml, xml.contains("<script>"))
        assertTrue(xml, xml.contains("&lt;script&gt;"))
        assertTrue(xml, xml.contains("A &amp; B &lt;dashboard&gt;"))
        val plugin = pluginElementOf(xml)
        assertEquals(descriptor.name, child(plugin, "name").textContent)
        assertEquals(descriptor.description, child(plugin, "description").textContent)
        assertEquals(descriptor.changeNotes, child(plugin, "change-notes").textContent)
    }

    @Test
    fun specialCharactersInTheIdAndVersionAreEscapedInAttributes() {
        val descriptor =
            PluginDescriptor(
                id = "a\"b&c",
                version = "1.0<beta>",
                name = "n",
                description = "d",
                changeNotes = "c",
                sinceBuild = "263",
                untilBuild = null,
            )

        val plugin = pluginElementOf(renderUpdatePluginsXml(descriptor, "a.zip"))

        assertEquals("a\"b&c", plugin.getAttribute("id"))
        assertEquals("1.0<beta>", plugin.getAttribute("version"))
    }

    @Test
    fun descriptorDescribesExactlyOnePlugin() {
        val repository = folder.newFolder("repository").toPath()

        val descriptorFile = writePluginRepository(pluginZip(), repository)

        assertEquals("updatePlugins.xml", descriptorFile.fileName.toString())
        val root = parse(Files.readAllBytes(descriptorFile)).documentElement
        assertEquals("plugins", root.tagName)
        assertEquals(1, root.getElementsByTagName("plugin").length)
    }

    @Test
    fun aBlankUntilBuildCountsAsAbsent() {
        val repository = folder.newFolder("repository").toPath()
        val xml = pluginXml.replace("""since-build="263" """, """since-build="263" until-build=" " """)

        val descriptor = readPluginDescriptor(ByteArrayInputStream(xml.toByteArray()))
        val plugin = onlyPluginElementOf(writePluginRepository(pluginZip(pluginXmlEntry = xml), repository))

        assertNull(descriptor.untilBuild)
        assertFalse(child(plugin, "idea-version").hasAttribute("until-build"))
    }

    @Test
    fun rejectsAZipWithPluginXmlInMoreThanOneJarAndNamesTheJars() {
        val zip =
            zipWithJars(
                "ai-agent-dashboard-0.2.0.zip",
                mapOf("a-first.jar" to pluginXml, "b-second.jar" to pluginXml, "c-other.jar" to null),
            )

        val message = failureMessageOf { readPluginDescriptor(zip) }

        assertTrue(message, message.contains("a-first.jar"))
        assertTrue(message, message.contains("b-second.jar"))
        assertFalse(message, message.contains("c-other.jar"))
        assertTrue(message, message.contains(zip.fileName.toString()))
    }

    @Test
    fun aMalformedPluginXmlGivesAnErrorThatNamesTheZipAndTheJar() {
        val zip = pluginZip(pluginXmlEntry = "<idea-plugin><id>x</idea-plugin>")

        val message = failureMessageOf { readPluginDescriptor(zip) }

        assertTrue(message, message.contains("ai-agent-dashboard-0.2.0.zip"))
        assertTrue(message, message.contains("ai-agent-dashboard-0.2.0.jar"))
    }

    @Test
    fun aPluginXmlWithoutIdInTheZipGivesAnErrorThatNamesTheZipAndTheJar() {
        val zip = pluginZip(pluginXmlEntry = "<idea-plugin><version>1</version></idea-plugin>")

        val message = failureMessageOf { readPluginDescriptor(zip) }

        assertTrue(message, message.contains("<id>"))
        assertTrue(message, message.contains("ai-agent-dashboard-0.2.0.zip"))
        assertTrue(message, message.contains("ai-agent-dashboard-0.2.0.jar"))
    }

    private fun failureMessageOf(action: () -> Unit): String {
        try {
            action()
        } catch (e: IllegalStateException) {
            return e.message.orEmpty()
        }
        fail("Expected an IllegalStateException")
        return ""
    }

    private fun onlyPluginElementOf(descriptorFile: Path): Element = pluginElementOf(Files.readString(descriptorFile))

    private fun pluginElementOf(xml: String): Element {
        val plugins = parse(xml.toByteArray()).documentElement.getElementsByTagName("plugin")
        assertEquals(1, plugins.length)
        return plugins.item(0) as Element
    }

    private fun child(
        parent: Element,
        name: String,
    ): Element {
        val children = parent.getElementsByTagName(name)
        assertEquals("<$name> elements", 1, children.length)
        return children.item(0) as Element
    }

    private fun parse(bytes: ByteArray) = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(bytes))

    private fun pluginZip(
        name: String = "ai-agent-dashboard-0.2.0.zip",
        pluginXmlEntry: String? = pluginXml,
    ): Path = zipWithJars(name, mapOf("ai-agent-dashboard-0.2.0.jar" to pluginXmlEntry))

    /** Makes a plugin zip with one jar per map entry; a null value makes a jar without `plugin.xml`. */
    private fun zipWithJars(
        name: String,
        jars: Map<String, String?>,
    ): Path {
        val zip = folder.root.toPath().resolve(name)
        ZipOutputStream(Files.newOutputStream(zip)).use { out ->
            out.putNextEntry(ZipEntry("ai-agent-dashboard/lib/"))
            out.closeEntry()
            for ((jarName, pluginXmlEntry) in jars) {
                out.putNextEntry(ZipEntry("ai-agent-dashboard/lib/$jarName"))
                out.write(jarBytes(pluginXmlEntry))
                out.closeEntry()
            }
        }
        return zip
    }

    private fun jarBytes(pluginXmlEntry: String?): ByteArray {
        val jar = ByteArrayOutputStream()
        ZipOutputStream(jar).use { out ->
            out.putNextEntry(ZipEntry("tools/Other.class"))
            out.write(byteArrayOf(1, 2, 3))
            out.closeEntry()
            if (pluginXmlEntry != null) {
                out.putNextEntry(ZipEntry("META-INF/plugin.xml"))
                out.write(pluginXmlEntry.toByteArray())
                out.closeEntry()
            }
        }
        return jar.toByteArray()
    }
}
