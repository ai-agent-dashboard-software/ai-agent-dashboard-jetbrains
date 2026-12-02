package tools.automatis.aiagentdashboard.hooks

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.options.Configurable
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer
import tools.automatis.aiagentdashboard.agy.AgyExecutable
import tools.automatis.aiagentdashboard.agy.AgyHookInstaller
import tools.automatis.aiagentdashboard.agy.AgyStateEnvironment
import tools.automatis.aiagentdashboard.kimi.KimiHookInstaller
import tools.automatis.aiagentdashboard.kimi.KimiStateEnvironment
import tools.automatis.aiagentdashboard.settings.AiAgentDashboardConfigurable
import java.nio.file.Files
import java.nio.file.Path

/** What `plugin.xml` registers for the hooks of the agents, and that no test reaches the files of a real Kimi Code or Antigravity. */
class HookRegistrationTest : BasePlatformTestCase() {
    fun testTheCustomizersOfTheTerminalEnvironmentAreRegistered() {
        assertTrue(ShellExecOptionsCustomizer.EP_NAME.extensionList.any { it is KimiStateEnvironment })
        assertTrue(ShellExecOptionsCustomizer.EP_NAME.extensionList.any { it is AgyStateEnvironment })
    }

    fun testTheHooksAreManagedOnTheSettingsPageAndHaveNoMenuAction() {
        assertNull(ActionManager.getInstance().getAction("AiAgentDashboard.KimiHook"))
        val page = Configurable.APPLICATION_CONFIGURABLE.extensionList.single { it.id == "AiAgentDashboard.Settings" }
        assertEquals("tools", page.parentId)
        assertTrue(page.createConfigurable() is AiAgentDashboardConfigurable)
    }

    fun testTheTestsRunWithoutAKimiCodeOfTheirOwn() {
        val home = KimiHookInstaller.defaultHome()

        assertNotNull(home)
        assertFalse(Files.exists(home!!))
        assertEquals(HookStatus.NOT_INSTALLED, KimiHookInstaller().status())
        assertFalse(home == Path.of(System.getProperty("user.home"), ".kimi-code"))
    }

    fun testTheTestsRunWithoutAnAntigravityOfTheirOwn() {
        val home = AgyHookInstaller.defaultHome()

        assertNotNull(home)
        assertFalse(Files.exists(home!!))
        assertNull(AgyExecutable.find())
        assertEquals(HookStatus.NOT_INSTALLED, AgyHookInstaller().status())
        assertFalse(home == Path.of(System.getProperty("user.home"), ".gemini"))
    }
}
