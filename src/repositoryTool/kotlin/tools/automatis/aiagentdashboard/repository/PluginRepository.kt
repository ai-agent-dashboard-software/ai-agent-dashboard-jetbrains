package tools.automatis.aiagentdashboard.repository

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.ErrorHandler
import org.xml.sax.SAXParseException
import java.io.InputStream
import java.io.StringWriter
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult
import kotlin.io.path.name

// Writes a local plugin repository for the IDE: the plugin zip and an `updatePlugins.xml` that describes it.
// The IDE reads the elements and attributes written here in `RepositoryContentHandler`.

/** The fields of `META-INF/plugin.xml` that the IDE reads from a plugin repository. */
data class PluginDescriptor(
    val id: String,
    val version: String,
    val name: String,
    val description: String,
    val changeNotes: String,
    val sinceBuild: String?,
    val untilBuild: String?,
)

const val DESCRIPTOR_FILE_NAME = "updatePlugins.xml"

private const val PLUGIN_XML_PATH = "META-INF/plugin.xml"

/** Reads the descriptor from the `plugin.xml` of the built plugin, the one the IDE reads after the install. */
fun readPluginDescriptor(pluginXml: InputStream): PluginDescriptor {
    val root = newDocumentBuilder().parse(pluginXml).documentElement
    val ideaVersion = root.children("idea-version").firstOrNull()
    return PluginDescriptor(
        id = root.requiredText("id"),
        version = root.requiredText("version"),
        name = root.requiredText("name"),
        description = root.text("description"),
        changeNotes = root.text("change-notes"),
        sinceBuild = ideaVersion?.attribute("since-build"),
        untilBuild = ideaVersion?.attribute("until-build")?.takeIf { it.isNotBlank() },
    )
}

/**
 * Reads the descriptor from the plugin zip, so that the repository describes exactly the zip it contains.
 * Fails when no jar in `lib/` has a `plugin.xml`, when more than one has, and when the `plugin.xml` is not valid.
 */
fun readPluginDescriptor(pluginZip: Path): PluginDescriptor {
    val zipName = pluginZip.name
    val descriptors = mutableListOf<Pair<String, PluginDescriptor>>()
    ZipFile(pluginZip.toFile()).use { zip ->
        for (entry in zip.entries()) {
            if (entry.isDirectory || !entry.name.matches(Regex("[^/]+/lib/[^/]+\\.jar"))) continue
            val jarName = entry.name.substringAfterLast('/')
            ZipInputStream(zip.getInputStream(entry)).use { jar ->
                while (true) {
                    val jarEntry = jar.nextEntry ?: break
                    if (jarEntry.name != PLUGIN_XML_PATH) continue
                    val descriptor =
                        try {
                            readPluginDescriptor(jar)
                        } catch (e: Exception) {
                            throw IllegalStateException("Cannot read $PLUGIN_XML_PATH in $jarName of $zipName: ${e.message}", e)
                        }
                    descriptors += jarName to descriptor
                    break // The parser closed the stream.
                }
            }
        }
    }
    check(descriptors.size <= 1) {
        "More than one jar of $zipName has a $PLUGIN_XML_PATH: ${descriptors.joinToString { it.first }}. " +
            "The repository cannot tell which one describes the plugin."
    }
    return descriptors.singleOrNull()?.second
        ?: error("No $PLUGIN_XML_PATH in a jar of $zipName. Is it a plugin zip made by buildPlugin?")
}

/** Returns the `updatePlugins.xml` text. [zipFileName] is resolved by the IDE against the URL of the descriptor. */
fun renderUpdatePluginsXml(
    descriptor: PluginDescriptor,
    zipFileName: String,
): String {
    val document = newDocumentBuilder().newDocument()
    val plugins = document.createElement("plugins")
    document.appendChild(plugins)
    val plugin = document.element(plugins, "plugin")
    plugin.setAttribute("id", descriptor.id)
    plugin.setAttribute("url", URI(null, null, zipFileName, null).rawPath)
    plugin.setAttribute("version", descriptor.version)
    if (descriptor.sinceBuild != null || descriptor.untilBuild != null) {
        val ideaVersion = document.element(plugin, "idea-version")
        descriptor.sinceBuild?.let { ideaVersion.setAttribute("since-build", it) }
        descriptor.untilBuild?.let { ideaVersion.setAttribute("until-build", it) }
    }
    document.element(plugin, "name").textContent = descriptor.name
    document.element(plugin, "description").textContent = descriptor.description
    document.element(plugin, "change-notes").textContent = descriptor.changeNotes
    return document.toIndentedString()
}

/** Copies [pluginZip] into [outputDir], writes `updatePlugins.xml` next to it and returns the path of that file. */
fun writePluginRepository(
    pluginZip: Path,
    outputDir: Path,
): Path {
    val descriptor = readPluginDescriptor(pluginZip)
    Files.createDirectories(outputDir)
    Files.copy(pluginZip, outputDir.resolve(pluginZip.name), StandardCopyOption.REPLACE_EXISTING)
    val descriptorFile = outputDir.resolve(DESCRIPTOR_FILE_NAME)
    Files.writeString(descriptorFile, renderUpdatePluginsXml(descriptor, pluginZip.name))
    return descriptorFile
}

fun main(args: Array<String>) {
    require(args.size == 2) { "Usage: <plugin zip> <output directory>" }
    println("Wrote ${writePluginRepository(Path.of(args[0]), Path.of(args[1]))}")
}

// The error handler rethrows every problem, so that the parser prints nothing to stderr and the caller gets the error.
private fun newDocumentBuilder(): DocumentBuilder =
    DocumentBuilderFactory
        .newInstance()
        .apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        }.newDocumentBuilder()
        .apply {
            setErrorHandler(
                object : ErrorHandler {
                    override fun warning(exception: SAXParseException) = throw exception

                    override fun error(exception: SAXParseException) = throw exception

                    override fun fatalError(exception: SAXParseException) = throw exception
                },
            )
        }

private fun Element.children(name: String): List<Element> =
    (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }.filter { it.tagName == name }

private fun Element.attribute(name: String): String? = if (hasAttribute(name)) getAttribute(name) else null

private fun Element.text(name: String): String =
    children(name)
        .firstOrNull()
        ?.textContent
        ?.trim()
        .orEmpty()

private fun Element.requiredText(name: String): String =
    text(name).ifEmpty { error("The plugin.xml has no <$name> element or it is empty.") }

private fun Document.element(
    parent: Element,
    name: String,
): Element = createElement(name).also { parent.appendChild(it) }

private fun Document.toIndentedString(): String {
    val transformer =
        TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(OutputKeys.INDENT, "yes")
            setOutputProperty(OutputKeys.ENCODING, "UTF-8")
            setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2")
        }
    val writer = StringWriter()
    transformer.transform(DOMSource(this), StreamResult(writer))
    return writer.toString()
}
