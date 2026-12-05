package tools.automatis.aiagentdashboard.harness

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * The working directory of a process of this machine, as the system tells it, or null when it cannot be told: on Linux the link `/proc/<id>/cwd`, on
 * macOS the answer of `lsof -a -p <id> -d cwd -Fn` (the program of the system, started with a fixed argument list that holds only the number, with
 * [TIMEOUT_SECONDS] to answer). The JDK does not give the directory of a process. It starts a program on macOS, so call it off the event dispatch
 * thread; it never throws.
 */
internal object ProcessCwd {
    private const val TIMEOUT_SECONDS = 1L
    private const val LSOF = "/usr/sbin/lsof"

    fun of(process: ProcessId): Path? =
        try {
            val link = Path.of("/proc", process.pid.toString(), "cwd")
            when {
                Files.isSymbolicLink(link) -> Files.readSymbolicLink(link).toRealPath()
                Files.isExecutable(Path.of(LSOF)) -> lsof(process.pid)
                else -> null
            }
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }

    private fun lsof(pid: Long): Path? {
        val program =
            ProcessBuilder(LSOF, "-a", "-p", pid.toString(), "-d", "cwd", "-Fn")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
        val finished =
            try {
                program.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                // The read is abandoned (the project closes): the program is ended, and the caller sees the interrupt.
                program.destroyForcibly()
                Thread.currentThread().interrupt()
                return null
            }
        if (!finished) {
            program.destroyForcibly()
            return null
        }
        val answer = program.inputStream.use { String(it.readNBytes(MAX_ANSWER), Charsets.UTF_8) }
        // The fields of lsof: `p<pid>`, `fcwd`, `n<path>`.
        val path =
            answer
                .lineSequence()
                .firstOrNull { it.startsWith("n") }
                ?.substring(1)
                ?.takeIf { it.startsWith("/") } ?: return null
        return Path.of(path).toRealPath()
    }

    private const val MAX_ANSWER = 8192
}
