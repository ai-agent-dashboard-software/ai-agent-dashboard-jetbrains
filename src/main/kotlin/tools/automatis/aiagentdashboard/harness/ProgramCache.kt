package tools.automatis.aiagentdashboard.harness

import com.intellij.openapi.diagnostic.logger
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Which agents are installed and where their programs are, as a picture that is kept in memory. The search reads files and can wait for the
 * shell of the IDE to tell its path, so it never runs in a call that needs an answer: [refresh] runs it in the background, [refreshNow] runs
 * it in the calling thread (never the event dispatch thread), and every other function answers from the last picture at once, with nothing
 * known before the first search ends.
 *
 * An agent is installed when the search finds its program, or when the user chose a program for it that [ProgramPath.check] accepts. A choice that is
 * not usable neither hides an agent that the search finds nor makes one up. A new installation is noticed by the next search: the callers ask
 * for one when a menu opens and when the settings change.
 *
 * @param configured the text that the user chose for the harness with that id, or null
 * @param search finds the program of a command by the rules of the platform, see [ProgramSearch.find]
 * @param background runs a task off the event dispatch thread
 * @param signatures the agents that are looked for, in the order in which [installed] lists them
 */
internal class ProgramCache(
    private val configured: (harnessId: String) -> String?,
    private val search: (command: String) -> Path?,
    private val background: (Runnable) -> Unit,
    private val signatures: List<HarnessSignature> = harnessCatalogue,
) {
    private class Entry(
        val harness: Harness,
        val automatic: Path?,
        // Whether the user chose a program, and the program when it is usable.
        val hasChoice: Boolean,
        val chosen: Path?,
    )

    private class Picture(
        val entries: List<Entry>,
        val recognised: Map<String, Harness>,
    )

    @Volatile private var picture: Picture? = null
    private val running = AtomicBoolean()
    private val again = AtomicBoolean()
    private val firstSearchListeners = CopyOnWriteArrayList<() -> Unit>()

    /** Whether a search has ended, so that what the other functions say is a result and not a lack of knowledge. */
    val isSearched: Boolean get() = picture != null

    /**
     * Calls [listener], once and on the thread that ends the search, when the first search has ended: one that found agents, found none, or
     * failed. It is called at once, on the calling thread, when the first search has ended already.
     */
    fun afterFirstSearch(listener: () -> Unit) {
        firstSearchListeners.add(listener)
        if (picture != null) fireFirstSearch()
    }

    private fun fireFirstSearch() {
        if (picture == null) return
        // A listener that was removed by another thread was called by it.
        for (listener in firstSearchListeners.toList()) {
            if (!firstSearchListeners.remove(listener)) continue
            try {
                listener()
            } catch (e: RuntimeException) {
                LOG.warn("A listener of the first search for the programs of the agents failed", e)
            }
        }
    }

    /** The agents that are installed, in the order of the catalogue; empty before the first search ends. */
    fun installed(): List<Harness> =
        picture
            ?.entries
            ?.filter { it.automatic != null || it.chosen != null }
            ?.map { it.harness }
            .orEmpty()

    /** What the search alone found for the agent, without the choice of the user, or null. */
    fun automatic(harnessId: String): Path? = entryOf(harnessId)?.automatic

    /**
     * The program that the agent runs now: the one that the user chose, or null when that one is not usable; when the user chose none, the one that
     * the search found, or null.
     */
    fun programOf(harnessId: String): Path? = entryOf(harnessId)?.let { if (it.hasChoice) it.chosen else it.automatic }

    /**
     * The programs that the user chose and that are usable, as the path and also its real path (a link resolved), each with its harness: what a
     * process of that program is named by, see [HarnessDetector]. The real path is there because a system reports the file that a link points to.
     */
    fun recognised(): Map<String, Harness> = picture?.recognised.orEmpty()

    private fun entryOf(harnessId: String) = picture?.entries?.firstOrNull { it.harness.id == harnessId }

    /**
     * Starts a search in the background. A request that comes while a search waits to start is answered by that search; one that comes while a
     * search runs makes one more search after it, because what the request is about (a program that was installed just now) may be missing
     * from the search that runs. Any number of such requests make one more search.
     */
    fun refresh() {
        again.set(true)
        if (!running.compareAndSet(false, true)) return
        try {
            background(
                Runnable {
                    try {
                        // The flag is taken before the search: a request that comes during it sets it again.
                        while (again.getAndSet(false)) {
                            try {
                                refreshNow()
                            } catch (e: RuntimeException) {
                                LOG.warn("The search for the programs of the agents failed", e)
                                // A search that fails before any other has ended is a search that found nothing, not one that is awaited for good.
                                if (picture == null) picture = Picture(emptyList(), emptyMap())
                            }
                        }
                    } finally {
                        running.set(false)
                        fireFirstSearch()
                        // A request that came after the last look at the flag and before [running] was cleared is not lost.
                        if (again.get()) refresh()
                    }
                },
            )
        } catch (e: Throwable) {
            running.set(false)
            throw e
        }
    }

    /** Searches in the calling thread and replaces the picture. A search that fails leaves the previous picture. */
    fun refreshNow() {
        val entries =
            signatures.map { signature ->
                val text = configured(signature.harness.id)?.takeIf { it.isNotBlank() }
                val chosen = text?.let { (ProgramPath.check(it) as? ProgramCheck.Usable)?.path }
                Entry(signature.harness, search(signature.command), text != null, chosen)
            }
        // The real path of a program that the user chose names the process that runs it, when the program is a link. It is registered only when
        // it names this agent and no other process: a link to a launcher that other agents or tools run through (Volta, mise) has a real path
        // that is the launcher itself, which every one of them would be taken for the agent by. So a real path that another agent's program
        // (chosen or found) resolves to as well, or that is the file of a launcher or an interpreter, is left out; the path of the link stays.
        val owners = HashMap<String, MutableSet<String>>()
        val realOf = HashMap<Path, String>()
        for (entry in entries) {
            for (path in listOfNotNull(entry.chosen, entry.automatic)) {
                val real = realOf.getOrPut(path) { runCatching { path.toRealPath().toString() }.getOrNull().orEmpty() }
                if (real.isNotEmpty()) owners.getOrPut(real) { HashSet() }.add(entry.harness.id)
            }
        }
        val recognised = linkedMapOf<String, Harness>()
        for (entry in entries) {
            val chosen = entry.chosen ?: continue
            recognised[chosen.toString()] = entry.harness
            val real = realOf[chosen].orEmpty()
            if (real.isNotEmpty() && owners[real] == setOf(entry.harness.id) && !isGeneric(real)) recognised[real] = entry.harness
        }
        picture = Picture(entries, recognised)
        fireFirstSearch()
    }

    // The file is a launcher or an interpreter that runs other programs too: a process of it is not known to be this agent.
    private fun isGeneric(real: String): Boolean {
        val name =
            real
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .lowercase()
                .substringBeforeLast('.')
        return name in GENERIC_NAMES || "shim" in name
    }

    private companion object {
        val LOG = logger<ProgramCache>()
        val GENERIC_NAMES =
            setOf(
                "node",
                "nodejs",
                "bun",
                "deno",
                "python",
                "python3",
                "ruby",
                "perl",
                "sh",
                "bash",
                "zsh",
                "dash",
                "fish",
                "env",
                "java",
                "npx",
                "npm",
                "volta",
            )
    }
}
