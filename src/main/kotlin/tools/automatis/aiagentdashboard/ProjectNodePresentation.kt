package tools.automatis.aiagentdashboard

import com.intellij.openapi.util.io.FileUtil
import tools.automatis.aiagentdashboard.model.ProjectEntry

/** What the project list shows for a project, apart from its name. */
object ProjectNodePresentation {
    /**
     * The text that tells apart projects with the same name: the full location of the project, with the user
     * home shortened to `~`, as the Project view shows it. Not only the parent directory, so that two projects
     * in one parent directory are still told apart. Returns null when no other entry has the same name
     * (case-sensitive) or when the project has no location.
     */
    fun locationHint(
        entry: ProjectEntry,
        all: List<ProjectEntry>,
    ): String? {
        if (all.none { it.id != entry.id && it.name == entry.name }) return null
        val location = entry.location
        if (location.isNullOrEmpty()) return null
        return FileUtil.getLocationRelativeToUserHome(location)
    }
}
