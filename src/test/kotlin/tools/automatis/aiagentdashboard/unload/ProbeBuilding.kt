package tools.automatis.aiagentdashboard.unload

import com.intellij.openapi.Disposable
import com.intellij.util.cancelOnDispose
import kotlinx.coroutines.Job
import tools.automatis.aiagentdashboard.terminal.PlatformCall
import java.util.concurrent.CompletableFuture

/**
 * The part of the platform that builds a terminal: `cancelOnDispose` ties the job of the view to the tab, and keeps a `Throwable` made at that
 * moment, with the classes of all frames in its backtrace, in the tree of disposables for as long as the tab lives. The class is the platform's:
 * the loader that plays the plugin does not define it.
 */
class FakePlatformTerminal {
    /** What the tool window got to run later, which it keeps, as the platform can keep what it was given. */
    var activation: Runnable? = null

    fun build(parent: Disposable) {
        Job().cancelOnDispose(parent)
    }

    fun activate(runnable: Runnable) {
        activation = runnable
    }
}

/** What the plugin does with the platform, seen from the test that does not load the plugin's classes itself. */
interface TerminalBuilding {
    /** The call that the plugin makes now: the frames of its classes are on the stack when the platform builds the terminal. */
    fun directly(
        platform: FakePlatformTerminal,
        parent: Disposable,
    )

    /** The call through [PlatformCall], with a check of the plugin before it. The test pumps the events until the future is done. */
    fun throughTheCall(
        platform: FakePlatformTerminal,
        parent: Disposable,
    ): CompletableFuture<Any?>

    /** The call as the runnable that the platform keeps and runs later, see [FakePlatformTerminal.activation]. */
    fun throughTheRunnable(
        platform: FakePlatformTerminal,
        parent: Disposable,
    )
}

/** The copy of this class that the loader of the "old plugin" defines is the plugin's code, with its own copy of [PlatformCall]. */
internal class ProbeBuilding : TerminalBuilding {
    override fun directly(
        platform: FakePlatformTerminal,
        parent: Disposable,
    ) = platform.build(parent)

    override fun throughTheCall(
        platform: FakePlatformTerminal,
        parent: Disposable,
    ): CompletableFuture<Any?> =
        PlatformCall
            .of(
                FakePlatformTerminal::class.java,
                platform,
                "build",
                parent,
            ).onlyIf { parent.toString().isNotEmpty() }
            .inEventQueue()

    override fun throughTheRunnable(
        platform: FakePlatformTerminal,
        parent: Disposable,
    ) = platform.activate(PlatformCall.of(FakePlatformTerminal::class.java, platform, "build", parent).onlyIf { true }.asRunnable())
}
