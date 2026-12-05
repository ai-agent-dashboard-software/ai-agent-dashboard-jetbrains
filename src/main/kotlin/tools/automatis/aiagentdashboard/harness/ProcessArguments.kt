package tools.automatis.aiagentdashboard.harness

/**
 * The arguments of a process of this machine as the JDK reports them (the ones after the name of the program), for the process that [ProcessId] names:
 * an id that another process uses now has none. Empty when they cannot be read, as for a process of another user and for some Windows runtimes. It
 * reads no file and starts no program, and it never throws.
 */
internal object ProcessArguments {
    fun of(process: ProcessId): List<String> =
        try {
            ProcessHandle
                .of(process.pid)
                .filter { handle ->
                    process.startInstant == null ||
                        handle
                            .info()
                            .startInstant()
                            .map { it == process.startInstant }
                            .orElse(false)
                }.map { handle ->
                    handle
                        .info()
                        .arguments()
                        .map { it.toList() }
                        .orElse(emptyList())
                }.orElse(emptyList())
        } catch (_: RuntimeException) {
            emptyList()
        }
}
