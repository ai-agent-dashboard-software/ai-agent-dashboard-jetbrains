package tools.automatis.aiagentdashboard.kimi

import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import tools.automatis.aiagentdashboard.hooks.HookStateDirectory
import java.nio.file.Path

/**
 * The state files of Kimi Code for this IDE, one for the IDE: the directory that the hook script writes to and the reader of its files.
 * The directory is in the system directory of the IDE, only the user can use it, and it is cleared when the service is made, which is
 * once for each run of the IDE: the terminals of an earlier run are gone, and so are their files.
 */
@Service(Service.Level.APP)
internal class KimiHookState {
    private val directory = HookStateDirectory(PathManager.getSystemDir().resolve("ai-agent-dashboard").resolve("kimi-state"))

    /** The reader of the files, for the terminal trackers of all projects. */
    val files = KimiStateFiles(directory.path, hookInstalled = KimiHookInstaller::isDefaultScriptInPlace)

    init {
        files.clear()
    }

    /** The path of a state file that is new, which the IDE gives to one terminal shell; see [HookStateDirectory.newStateFile]. */
    fun newStateFile(): Path? = directory.newStateFile()
}
