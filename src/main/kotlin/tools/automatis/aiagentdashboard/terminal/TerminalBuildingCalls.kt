package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.diagnostic.logger

/**
 * The one door for the calls of the layout of the panes that can make the platform build a terminal: the selection of a tab that is not built yet,
 * the actions that split a pane, and the moves of a tab between panes, which select a tab again when they remove the selected one. The platform
 * builds such a terminal on the stack of the caller, and it keeps what it finds there for the life of the tab, so each of these calls is a
 * [PlatformCall], which the event queue makes with no class of the plugin on the stack, and the code of the plugin must make no such call anywhere
 * else.
 *
 * [call] says with `what` what the call is, for the log. The door waits until the call was made, so each step of the layout waits for the one
 * before it; it runs on the event dispatch thread, and a failure of the call comes back as that failure. The result is the result of the call.
 * The interface lets a test see every call that goes through the door.
 */
internal interface BuildingCalls {
    suspend fun call(
        what: String,
        call: PlatformCall,
    ): Any?
}

internal object PlatformBuildingCalls : BuildingCalls {
    override suspend fun call(
        what: String,
        call: PlatformCall,
    ): Any? {
        LOG.debug("layout: platform call: $what")
        return call.await()
    }
}

private val LOG = logger<BuildingCalls>()
