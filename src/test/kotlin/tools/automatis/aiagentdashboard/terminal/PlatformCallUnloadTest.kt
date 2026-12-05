package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ref.GCWatcher
import tools.automatis.aiagentdashboard.unload.FakePlatformTerminal
import tools.automatis.aiagentdashboard.unload.PluginLikeClassLoader
import tools.automatis.aiagentdashboard.unload.ProbeBuilding
import tools.automatis.aiagentdashboard.unload.TerminalBuilding
import tools.automatis.aiagentdashboard.waitFor

/**
 * Whether a terminal that the platform builds for the plugin keeps the class loader of the plugin in memory after an update without a restart.
 * `cancelOnDispose` of the platform keeps a `Throwable` with the classes of the stack in the tree of disposables for the life of the tab, so a
 * class of the plugin on the stack holds its loader for as long as the tab lives, and the IDE asks for a restart. The tests play the old version
 * with a class loader of its own (see [PluginLikeClassLoader]) that also defines its own copy of [PlatformCall], and a tab that lives on.
 */
class PlatformCallUnloadTest : BasePlatformTestCase() {
    fun testTheClassLoaderOfAPluginThatBuildsTheTerminalInItsOwnCallIsHeldForAsLongAsTheTabLives() {
        val tab = Disposer.newDisposable(testRootDisposable, "tab")
        val watcher = watchLoaderOfBuilding { it.directly(FakePlatformTerminal(), tab) }

        assertFalse("the backtrace of the tab holds the class of the plugin on the stack", watcher.tryCollect(2000))

        Disposer.dispose(tab)
        watcher.ensureCollectedWithinTimeout(30_000)
    }

    fun testTheClassLoaderOfAPluginThatBuildsTheTerminalThroughThePlatformCallIsReleasedWhileTheTabLives() {
        val tab = Disposer.newDisposable(testRootDisposable, "tab")
        val watcher =
            watchLoaderOfBuilding { building ->
                val done = building.throughTheCall(FakePlatformTerminal(), tab)
                waitFor("the call to run") { done.isDone }
                done.get()
            }

        watcher.ensureCollectedWithinTimeout(30_000)
        assertFalse("the tab lives on", Disposer.isDisposed(tab))
    }

    // The tool window keeps the runnable of an activation, and the runnable must not keep the plugin after it ran.
    fun testTheClassLoaderIsReleasedWhileThePlatformStillHoldsTheRunnableThatRan() {
        val tab = Disposer.newDisposable(testRootDisposable, "tab")
        val platform = FakePlatformTerminal()
        val watcher = watchLoaderOfBuilding { it.throughTheRunnable(platform, tab) }
        assertFalse("the runnable that did not run holds the plugin", watcher.tryCollect(2000))

        platform.activation!!.run()

        assertNotNull("the platform holds the runnable", platform.activation)
        watcher.ensureCollectedWithinTimeout(30_000)
    }

    // The loader is only in the objects of the building and in what they made, and no local variable of the test holds it.
    private fun watchLoaderOfBuilding(use: (TerminalBuilding) -> Unit): GCWatcher {
        val loader = PluginLikeClassLoader.create(PlatformCall::class.java)
        use(loader.newInstanceOf<TerminalBuilding>(ProbeBuilding::class.java))
        return GCWatcher.tracking(loader)
    }
}
