package tools.automatis.aiagentdashboard.hooks

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * The number of the format of the hook files that a plugin writes into an agent, such as the hook script. Several IDEs, each with its own
 * version of the plugin, share the home of an agent, and every plugin brings the installed files to its own. A plugin that is older must not
 * take a feature away from a newer one, so each set of files carries a number that rises when the files change, in a comment line of the hook
 * script: `# hook-format: <number>`. A plugin writes files only over files with a lower number or with none (the versions that did not have
 * the number), and never over a higher one; equal files stay as they are. It is not the version of the plugin, so that local test builds and
 * releases of one set of files do not differ.
 */
internal object HookFormat {
    /** The place in the text of a resource script where [stamp] writes the number. */
    private const val PLACEHOLDER = "@HOOK_FORMAT@"
    private val LINE = Regex("(?m)^# hook-format: (\\d{1,9})[ \\t\\r]*$")
    private const val MAX_SIZE = 256L * 1024

    /** [resource] with the number [format] in place of the placeholder. */
    fun stamp(
        resource: String,
        format: Int,
    ): String = resource.replace(PLACEHOLDER, format.toString())

    /** The number that the script [text] carries, or 0 for a script without one: that is an older set. */
    fun of(text: String): Int =
        LINE
            .find(text)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull() ?: 0

    /** The number of the script file [script], or 0 when it has none, is missing, is not a plain file or cannot be read. */
    fun of(script: Path): Int =
        try {
            if (Files.isRegularFile(script) && Files.size(script) <= MAX_SIZE) of(Files.readString(script)) else 0
        } catch (_: IOException) {
            0
        } catch (_: java.nio.charset.CharacterCodingException) {
            0
        }
}
