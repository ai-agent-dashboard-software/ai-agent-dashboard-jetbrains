package tools.automatis.aiagentdashboard.kimi

import tools.automatis.aiagentdashboard.hooks.HookAgent
import tools.automatis.aiagentdashboard.hooks.HookFormat
import tools.automatis.aiagentdashboard.hooks.HookInstalling
import tools.automatis.aiagentdashboard.hooks.HookOutcome
import tools.automatis.aiagentdashboard.hooks.HookRefusal
import tools.automatis.aiagentdashboard.hooks.HookStatus
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.util.UUID

/**
 * Adds the hooks of the plugin to the settings of Kimi Code, and removes them again. Both are done only on the explicit request of the user.
 *
 * What is written, and only that:
 * - the hook script, `ai-agent-dashboard/state-hook.sh` in the home directory of Kimi Code;
 * - one block of `[[hooks]]` entries at the end of `config.toml` there, between two marker comments, see [KimiConfigBlock].
 * Nothing is written when Kimi Code is not installed, which is when its home directory does not exist: the directory is never created.
 * The file `config.toml` is created only when the directory exists and the file does not.
 *
 * The file is changed by writing a copy next to it and moving that over it, so a crash cannot leave half a file. The copy has the mode of
 * the file, the symbolic link of a file is followed so that the link stays, and a file that the user cannot write is left alone. The
 * file is read again just before the move: when it changed meanwhile (Kimi Code writes it too), nothing is moved. The edit that does not
 * verify the text of the file is refused and the file stays as it was; see [KimiConfigBlock].
 *
 * Several IDEs can share one home of Kimi Code: the block is the same for all of them, so an add that finds it does nothing.
 * An unload of the plugin in one IDE removes the hook for the others too; an IDE where Kimi Code runs puts it back, see `HookOffer`.
 *
 * @param home the home directory of Kimi Code, or null where the plugin does not support it
 */
internal class KimiHookInstaller(
    private val home: () -> Path? = ::defaultHome,
) : HookInstalling {
    override val agent = HookAgent.KIMI_CODE

    private class Settings(
        val file: Path,
        val text: String,
        val exists: Boolean,
    )

    /** The path of the settings of Kimi Code that the hooks go to, or null when Kimi Code is not installed. */
    fun configFile(): Path? = homeDirectory()?.resolve(CONFIG)

    override fun status(): HookStatus {
        val directory = homeDirectory() ?: return HookStatus.NOT_INSTALLED
        return try {
            val settings = readSettings(directory) ?: return HookStatus.UNKNOWN
            when {
                !KimiConfigBlock.isReadable(settings.text) -> HookStatus.UNKNOWN
                KimiConfigBlock.isPresent(settings.text) -> HookStatus.ADDED
                else -> HookStatus.NOT_ADDED
            }
        } catch (_: IOException) {
            HookStatus.UNKNOWN
        }
    }

    override fun add(): HookOutcome = change(adding = true)

    override fun isOutdated(): Boolean {
        val directory = homeDirectory() ?: return false
        return HookFormat.of(scriptFile(directory)) < KimiHookScript.FORMAT
    }

    override fun remove(): HookOutcome = change(adding = false)

    private fun change(adding: Boolean): HookOutcome {
        val directory = homeDirectory() ?: return HookOutcome.NotInstalled
        // A script with a higher number comes from a newer plugin, which an older one never replaces, and neither its list of events.
        if (adding && HookFormat.of(scriptFile(directory)) > KimiHookScript.FORMAT) return HookOutcome.Nothing
        return try {
            val settings = readSettings(directory) ?: return HookOutcome.Refused(HookRefusal.NOT_TEXT)
            val scriptFile = scriptFile(directory)
            val edit = if (adding) KimiConfigBlock.add(settings.text, scriptFile.toString()) else KimiConfigBlock.remove(settings.text)
            when (edit) {
                is KimiConfigBlock.Edit.Refused -> HookOutcome.Refused(refusalOf(edit.reason))
                KimiConfigBlock.Edit.Unchanged -> unchanged(adding, scriptFile)
                is KimiConfigBlock.Edit.Changed -> apply(adding, settings, edit.text, scriptFile)
            }
        } catch (_: TooLarge) {
            HookOutcome.Refused(HookRefusal.TOO_LARGE)
        } catch (_: IOException) {
            HookOutcome.Refused(HookRefusal.IO_ERROR)
        }
    }

    // The block is there already: the script is still put back if it was deleted. The block is not there on a remove: the script goes
    // all the same, because a block that the user deleted by hand leaves it behind.
    private fun unchanged(
        adding: Boolean,
        scriptFile: Path,
    ): HookOutcome {
        if (adding) {
            val current = Files.exists(scriptFile) && Files.readString(scriptFile) == KimiHookScript.text
            writeScript(scriptFile)
            return if (current) HookOutcome.Nothing else HookOutcome.Done
        }
        val had = Files.exists(scriptFile)
        deleteScript(scriptFile)
        return if (had) HookOutcome.Done else HookOutcome.Nothing
    }

    private fun apply(
        adding: Boolean,
        settings: Settings,
        newText: String,
        scriptFile: Path,
    ): HookOutcome {
        if (settings.exists && !Files.isWritable(settings.file)) return HookOutcome.Refused(HookRefusal.READ_ONLY)
        // The script comes first, so that no hook ever names a script that is not there; and it goes last on a remove, for the same reason.
        if (adding) writeScript(scriptFile)
        val outcome = replace(settings, newText)
        if (outcome != HookOutcome.Done) {
            if (adding) deleteScript(scriptFile)
            return outcome
        }
        if (!adding) deleteScript(scriptFile)
        return HookOutcome.Done
    }

    private fun replace(
        settings: Settings,
        newText: String,
    ): HookOutcome {
        val target = settings.file
        val temporary = target.resolveSibling("${target.fileName}.tmp-${UUID.randomUUID()}")
        try {
            Files.writeString(temporary, newText)
            if (settings.exists) {
                runCatching { Files.setPosixFilePermissions(temporary, Files.getPosixFilePermissions(target)) }
            } else {
                runCatching {
                    Files.setPosixFilePermissions(
                        temporary,
                        setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
                    )
                }
            }
            // Kimi Code writes this file too: a change between the read and the move is not overwritten.
            val now = if (Files.exists(target)) Files.readString(target) else null
            if (now != (if (settings.exists) settings.text else null)) return HookOutcome.Refused(HookRefusal.CHANGED_MEANWHILE)
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
            }
            return HookOutcome.Done
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun writeScript(scriptFile: Path) {
        Files.createDirectories(scriptFile.parent)
        if (Files.exists(scriptFile) && Files.readString(scriptFile) == KimiHookScript.text) return
        Files.writeString(scriptFile, KimiHookScript.text)
    }

    private fun deleteScript(scriptFile: Path) {
        try {
            Files.deleteIfExists(scriptFile)
            // The directory goes only when it is empty: a file of the user in it is not ours.
            Files.deleteIfExists(scriptFile.parent)
        } catch (_: java.nio.file.DirectoryNotEmptyException) {
            // Other files in the directory.
        } catch (_: NoSuchFileException) {
            // Nothing to delete.
        }
    }

    private fun homeDirectory(): Path? = home()?.takeIf { Files.isDirectory(it) }

    private fun scriptFile(directory: Path): Path = directory.toAbsolutePath().resolve(SCRIPT_DIRECTORY).resolve(SCRIPT)

    // The text of the settings, which is empty for a file that does not exist yet, or null when the file is not text. The target of a link is the file.
    private fun readSettings(directory: Path): Settings? {
        val file = directory.resolve(CONFIG)
        if (!Files.exists(file)) return Settings(file, "", exists = false)
        val real = file.toRealPath()
        if (!Files.isRegularFile(real)) return null
        if (Files.size(real) > MAX_SIZE) throw TooLarge()
        val decoder =
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text =
            try {
                decoder.decode(ByteBuffer.wrap(Files.readAllBytes(real))).toString()
            } catch (_: CharacterCodingException) {
                return null
            }
        return Settings(real, text, exists = true)
    }

    private fun refusalOf(reason: KimiConfigBlock.Reason): HookRefusal =
        when (reason) {
            KimiConfigBlock.Reason.UNREADABLE -> HookRefusal.UNREADABLE
            KimiConfigBlock.Reason.OTHER_HOOKS -> HookRefusal.OTHER_HOOKS
            KimiConfigBlock.Reason.NOT_TEXT -> HookRefusal.NOT_TEXT
            KimiConfigBlock.Reason.BAD_PATH -> HookRefusal.BAD_PATH
        }

    private class TooLarge : RuntimeException()

    internal companion object {
        const val HOME_PROPERTY = "aiAgentDashboard.kimiCodeHome"
        const val CONFIG = "config.toml"
        const val SCRIPT_DIRECTORY = "ai-agent-dashboard"
        const val SCRIPT = "state-hook.sh"
        private const val MAX_SIZE = 1L shl 20

        /**
         * The home directory of Kimi Code: the directory that the variable `KIMI_CODE_HOME` names, else `.kimi-code` in the home of the user.
         * Null on Windows, where the hook script does not run. The system property [HOME_PROPERTY] stands before both: the tests of the
         * plugin set it, so that no test reads or writes the settings of the Kimi Code of the person who runs them.
         */
        fun defaultHome(): Path? {
            if (System.getProperty("os.name").startsWith("Windows")) return null
            val named = (System.getProperty(HOME_PROPERTY) ?: System.getenv("KIMI_CODE_HOME"))?.takeIf { it.isNotBlank() }
            return named?.let { Path.of(it) } ?: System.getProperty("user.home")?.let { Path.of(it, ".kimi-code") }
        }

        /** Whether the hook script is in the home of Kimi Code that [defaultHome] gives; false when Kimi Code is not installed. */
        fun isDefaultScriptInPlace(): Boolean {
            val directory = defaultHome()?.takeIf { Files.isDirectory(it) } ?: return false
            return Files.isRegularFile(directory.resolve(SCRIPT_DIRECTORY).resolve(SCRIPT))
        }
    }
}
