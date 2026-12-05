package tools.automatis.aiagentdashboard.unload

import tools.automatis.aiagentdashboard.terminal.PlatformCall

/**
 * The frames of the code of the plugin on a stack, which are the frames of the classes that the build of the plugin made, as against the
 * classes of the platform, of the JDK and of the tests. A stack trace has no hidden frames: the JVM leaves out the frames of the method
 * handles and of the lambda classes that it generates, and the backtrace of a `Throwable` that the platform keeps has none either.
 */
internal object PluginFrames {
    private val loader = PlatformCall::class.java.classLoader
    private val pluginRoot: String =
        classFile(PlatformCall::class.java.name)!!.removeSuffix(PlatformCall::class.java.name.replace('.', '/') + ".class")

    /** The frames of [stack] that belong to the plugin, as `class.method`. */
    fun of(stack: Array<StackTraceElement>): List<String> =
        stack.filter { belongsToPlugin(it.className) }.map { "${it.className}.${it.methodName}" }

    // The place where the build put the class, or null for a class that has no file, as the proxies of the JDK have none.
    private fun classFile(className: String): String? = loader.getResource(className.replace('.', '/') + ".class")?.toString()

    private fun belongsToPlugin(className: String): Boolean = classFile(className)?.startsWith(pluginRoot) == true
}

/** The stacks at the moments when a double of the platform was called. */
internal class StackRecorder {
    val stacks = mutableListOf<Array<StackTraceElement>>()

    fun record() {
        stacks += Throwable("the call of the platform").stackTrace
    }

    /** The frames of the plugin on the stack of each call. */
    fun pluginFrames(): List<List<String>> = stacks.map(PluginFrames::of)
}
