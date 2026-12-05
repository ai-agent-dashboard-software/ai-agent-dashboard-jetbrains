package tools.automatis.aiagentdashboard.unload

import java.awt.Component
import java.awt.Graphics
import java.net.URL
import java.net.URLClassLoader
import javax.swing.Icon

/**
 * A class loader that plays the class loader of an old version of the plugin: it defines its own copy of every class whose name begins with
 * `Probe` in this package, and leaves all other classes to its parent, as the class loader of a plugin leaves the classes of the platform. An object of such a copy
 * keeps this loader in memory for as long as anything of the platform refers to it.
 */
internal class PluginLikeClassLoader(
    locations: List<URL>,
    parent: ClassLoader,
    private val copied: List<String> = listOf(PROBE_PACKAGE),
) : URLClassLoader(locations.toTypedArray(), parent) {
    override fun loadClass(
        name: String,
        resolve: Boolean,
    ): Class<*> {
        if (copied.none(name::startsWith)) return super.loadClass(name, resolve)
        synchronized(getClassLoadingLock(name)) {
            val loaded = findLoadedClass(name) ?: findClass(name)
            if (resolve) resolveClass(loaded)
            return loaded
        }
    }

    /** A new object of the copy of the class [probe] that this loader defines. */
    fun <T> newInstanceOf(probe: Class<out T>): T {
        val copy = loadClass(probe.name)
        check(copy.classLoader === this) { "the copy of ${probe.name} must be defined by the loader that plays the plugin" }
        @Suppress("UNCHECKED_CAST")
        return copy.getDeclaredConstructor().newInstance() as T
    }

    companion object {
        private const val PROBE_PACKAGE = "tools.automatis.aiagentdashboard.unload.Probe"

        /**
         * A loader that plays a plugin, with the classes of the test as the code that it would have loaded. It defines its own copy of each of
         * the [alsoCopied] classes, and of the classes whose names begin with their names, from the place where the class is found.
         */
        fun create(vararg alsoCopied: Class<*>): PluginLikeClassLoader {
            val locations = (listOf(ProbeIcon::class.java) + alsoCopied).map(::rootOf).distinct()
            return PluginLikeClassLoader(
                locations,
                ProbeIcon::class.java.classLoader,
                listOf(PROBE_PACKAGE) + alsoCopied.map { it.name },
            )
        }

        private fun rootOf(type: Class<*>): URL {
            val classFile = type.name.replace('.', '/') + ".class"
            val resource = checkNotNull(type.classLoader.getResource(classFile)).toString()
            val root = resource.removeSuffix(classFile)
            // A class in a jar is "jar:file:/x.jar!/pkg/Name.class": the loader takes the jar itself.
            return URL(if (root.startsWith("jar:")) root.removePrefix("jar:").removeSuffix("!/") else root)
        }
    }
}

/** What a plugin hands to the platform: an icon and a task. The copy that the loader defines is the object of the "old plugin". */
internal class ProbeIcon : Icon {
    override fun getIconWidth(): Int = 16

    override fun getIconHeight(): Int = 16

    override fun paintIcon(
        c: Component?,
        g: Graphics?,
        x: Int,
        y: Int,
    ) = Unit
}

internal class ProbeTask : Runnable {
    override fun run() = Unit
}
