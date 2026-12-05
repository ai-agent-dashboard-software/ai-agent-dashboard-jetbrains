package tools.automatis.aiagentdashboard

import com.intellij.ide.plugins.DynamicPluginListener
import com.intellij.ide.plugins.IdeaPluginDescriptor
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.util.IconLoader

/**
 * Lets the platform let go of the icons of the plugin when the plugin is unloaded without a restart.
 *
 * The platform keeps the disabled variant of an icon in a cache with strong keys that expires ten minutes after the last access. The key of
 * an icon of the plugin holds the class loader of the plugin, and the platform does not clear this cache when it detaches the class loader from
 * the other icon caches, so the IDE would report that the plugin did not unload fully.
 *
 * The platform disposes the services of the plugin in the write action that removes the tool window and the actions of the plugin, before
 * it detaches the class loader and clears its caches, so nothing of the plugin can paint and ask for a disabled icon between this release
 * and the end of the unload. A release before the unload starts could not promise that. [IconLoader.clearCache] is the one public call
 * that empties the cache; the icons of the IDE resolve again once, on their next paint. A service is disposed only if it was created, so the
 * activity of the project creates this one.
 *
 * A release at the disposal cannot see an entry that is made after it. The IDE checks the old class loader again a good while after
 * the unload, and the new version of the plugin is loaded within that time, so [IconCacheReleaseOnLoad] releases once more then.
 */
@Service(Service.Level.APP)
class IconCacheRelease : Disposable {
    override fun dispose() {
        // When the IDE shuts down, the application is disposed before its services and there is nothing to release.
        if (ApplicationManager.getApplication().isDisposed) return
        IconLoader.clearCache()
    }
}

/**
 * Releases the disabled-icon cache of the platform once more when this plugin is loaded in a running IDE, which is when a new version
 * replaces the old one without a restart. An entry that was made for an icon of the old version after its [IconCacheRelease] was disposed
 * would otherwise stay until the cache drops it ten minutes after its last use, and the IDE, which checks the old class loader about
 * a quarter of a minute after the unload, would advise a restart. The plugin does not know what asks for such an icon, and it may do
 * so also after this call, which is why it is only the second chance, not a proof that the old version is gone.
 *
 * The platform registers the listeners of a plugin before it tells the listeners that the plugin is loaded, so the plugin hears about its own
 * load. At the start of the IDE nothing is loaded dynamically and this does nothing.
 */
class IconCacheReleaseOnLoad : DynamicPluginListener {
    override fun pluginLoaded(pluginDescriptor: IdeaPluginDescriptor) {
        if (pluginDescriptor.pluginId.idString != PLUGIN_ID) return
        IconLoader.clearCache()
    }

    private companion object {
        const val PLUGIN_ID = "ai-agent-dashboard"
    }
}
