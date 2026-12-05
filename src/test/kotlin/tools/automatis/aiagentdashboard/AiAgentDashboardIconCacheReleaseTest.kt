package tools.automatis.aiagentdashboard

import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.PluginManagerCore
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.extensions.PluginId
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.util.io.FileUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ref.GCWatcher
import java.awt.GraphicsEnvironment
import java.io.File
import java.net.URLClassLoader

/**
 * The platform keeps the disabled variant of an icon in a cache with strong keys, and the key of an icon that was loaded through a class
 * loader holds that loader. When the plugin is unloaded, the platform detaches the class loader from the icon cache of [IconLoader], but not
 * from this one, so the old class loader of the plugin stays in memory and the IDE reports that the plugin did not unload fully.
 * The test plays that with a class loader of its own: the same calls, then the same detach, then the release of the plugin.
 */
class AiAgentDashboardIconCacheReleaseTest : BasePlatformTestCase() {
    fun testTheCacheOfDisabledIconsLetsGoOfTheClassLoaderOfAnIconWhenThePluginReleasesIt() {
        // The platform keeps no disabled variant of an icon when it has no display (a CI runner), so there is no entry that holds the loader.
        if (GraphicsEnvironment.isHeadless()) return
        val directory = FileUtil.createTempDirectory("icon-cache-release", null)
        Disposer.register(testRootDisposable) { FileUtil.delete(directory) }
        val loader = loadDisabledIconThrough(directory)
        val watcher = GCWatcher.tracking(loader.get())
        loader.clear()

        assertFalse("without the release, the cache of disabled icons keeps the class loader", watcher.tryCollect(2000))

        IconCacheRelease().dispose()

        watcher.ensureCollectedWithinTimeout(30_000)
    }

    // The platform clears its caches at the end of the unload, and the toolbars that it updates then, or a component that is still painted
    // meanwhile, can ask for the disabled variant of an icon of the old version after the release of its service. The entry then stays until
    // the cache drops it. The new version loads within the time that the IDE waits for the old class loader, and it releases the cache again.
    fun testADisabledIconThatIsAskedForAfterTheReleaseIsReleasedWhenTheNewVersionIsLoaded() {
        // The platform keeps no disabled variant of an icon when it has no display (a CI runner), so there is no entry that holds the loader.
        if (GraphicsEnvironment.isHeadless()) return
        val directory = FileUtil.createTempDirectory("icon-cache-release", null)
        Disposer.register(testRootDisposable) { FileUtil.delete(directory) }
        val loader = loadDisabledIconThroughAfterTheRelease(directory)
        val watcher = GCWatcher.tracking(loader.get())
        loader.clear()

        assertFalse("an entry that is made after the release keeps the class loader", watcher.tryCollect(2000))

        IconCacheReleaseOnLoad().pluginLoaded(pluginDescriptor(PLUGIN_ID))

        watcher.ensureCollectedWithinTimeout(30_000)
    }

    fun testTheLoadOfAnotherPluginDoesNotReleaseTheCache() {
        // The platform keeps no disabled variant of an icon when it has no display (a CI runner), so there is no entry that holds the loader.
        if (GraphicsEnvironment.isHeadless()) return
        val directory = FileUtil.createTempDirectory("icon-cache-release", null)
        Disposer.register(testRootDisposable) { FileUtil.delete(directory) }
        val loader = loadDisabledIconThroughAfterTheRelease(directory)
        val watcher = GCWatcher.tracking(loader.get())
        loader.clear()

        IconCacheReleaseOnLoad().pluginLoaded(pluginDescriptor(TERMINAL_PLUGIN_ID))

        assertFalse("the icons of the IDE resolve again only for the load of this plugin", watcher.tryCollect(2000))
    }

    // The listener is declared in plugin.xml, and the platform tells it about the load of the plugin through the message bus.
    fun testTheListenerOfPluginXmlHearsTheLoadOfThePlugin() {
        val directory = FileUtil.createTempDirectory("icon-cache-release", null)
        Disposer.register(testRootDisposable) { FileUtil.delete(directory) }
        val loader = loadDisabledIconThroughAfterTheRelease(directory)
        val watcher = GCWatcher.tracking(loader.get())
        loader.clear()

        ApplicationManager
            .getApplication()
            .messageBus
            .syncPublisher(DynamicPluginListener.TOPIC)
            .pluginLoaded(pluginDescriptor(PLUGIN_ID))

        watcher.ensureCollectedWithinTimeout(30_000)
    }

    // The platform removes the entries of a detached class loader from its cache of icons, and the cache (Caffeine) finishes a removal in its
    // maintenance, which it runs on Dispatchers.Default. Until then the removed entry stays in the write buffer of the cache, with the icon
    // and its class loader, and a busy test JVM can run the maintenance late. The test does not test that cache, so it runs the maintenance.
    private fun finishIconCacheMaintenance() {
        val field = Class.forName("com.intellij.openapi.util.IconLoaderKt").getDeclaredField("iconCache")
        field.isAccessible = true
        val cache = field.get(null)
        Class.forName("com.github.benmanes.caffeine.cache.Cache").getMethod("cleanUp").invoke(cache)
    }

    private fun pluginDescriptor(id: String) = checkNotNull(PluginManagerCore.getPlugin(PluginId.getId(id)))

    private fun loadDisabledIconThroughAfterTheRelease(directory: File): LoaderHolder {
        File(directory, "icon.svg").writeText(
            """<svg width="16" height="16" viewBox="0 0 16 16" xmlns="http://www.w3.org/2000/svg"><rect width="16" height="16" fill="#000"/></svg>""",
        )
        val loader = URLClassLoader(arrayOf(directory.toURI().toURL()), ClassLoader.getPlatformClassLoader())
        val icon = IconLoader.getIcon("/icon.svg", loader)
        IconLoader.detachClassLoader(loader)
        finishIconCacheMaintenance()
        IconCacheRelease().dispose()
        IconLoader.getDisabledIcon(icon)
        return LoaderHolder(loader)
    }

    // The loader is only in the cache and in the returned holder, so that no local variable of the test keeps it. The holder is cleared by
    // the caller once the watcher tracks the loader.
    private fun loadDisabledIconThrough(directory: File): LoaderHolder {
        File(directory, "icon.svg").writeText(
            """<svg width="16" height="16" viewBox="0 0 16 16" xmlns="http://www.w3.org/2000/svg"><rect width="16" height="16" fill="#000"/></svg>""",
        )
        val loader = URLClassLoader(arrayOf(directory.toURI().toURL()), ClassLoader.getPlatformClassLoader())
        val icon = IconLoader.getIcon("/icon.svg", loader)
        IconLoader.getDisabledIcon(icon)
        // What the platform does for an unloaded plugin; the cache of disabled icons is not among what it clears.
        IconLoader.detachClassLoader(loader)
        finishIconCacheMaintenance()
        return LoaderHolder(loader)
    }

    private class LoaderHolder(
        private var loader: ClassLoader?,
    ) {
        fun get(): ClassLoader = loader!!

        fun clear() {
            loader = null
        }
    }

    private companion object {
        const val PLUGIN_ID = "ai-agent-dashboard"
        const val TERMINAL_PLUGIN_ID = "org.jetbrains.plugins.terminal"
    }
}
