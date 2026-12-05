package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.util.Disposer
import com.intellij.util.xmlb.SkipDefaultsSerializationFilter
import com.intellij.util.xmlb.XmlSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tools.automatis.aiagentdashboard.hooks.HookStatus

class AiAgentDashboardSettingsTest {
    @Test
    fun `the frame is on by default, and the default is not written to the file`() {
        val settings = AiAgentDashboardSettings()

        assertTrue(settings.frameFocusedTerminal)
        assertTrue(XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.attributes.isEmpty())
    }

    @Test
    fun `a state without the attribute means on, and an off state is read back`() {
        val settings = AiAgentDashboardSettings()
        settings.frameFocusedTerminal = false

        val element = XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!
        val read = XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java)

        assertEquals(false, read.frameFocusedTerminal)
        assertTrue(XmlSerializer.deserialize(org.jdom.Element("State"), AiAgentDashboardSettings.State::class.java).frameFocusedTerminal)
    }

    @Test
    fun `the panel in all windows is on by default and written only when off, and a change is told once`() {
        val settings = AiAgentDashboardSettings()
        assertTrue(settings.panelInAllWindows)
        assertTrue(XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.attributes.isEmpty())
        val parent = Disposer.newDisposable()
        var told = 0
        settings.onChanged(parent) { told++ }

        settings.panelInAllWindows = false
        settings.panelInAllWindows = false

        assertEquals(1, told)
        val element = XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!
        assertEquals(false, XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java).panelInAllWindows)
        assertTrue(XmlSerializer.deserialize(org.jdom.Element("State"), AiAgentDashboardSettings.State::class.java).panelInAllWindows)
        Disposer.dispose(parent)
    }

    @Test
    fun `the flashes are on by default and written only when off, and a change is told once`() {
        val settings = AiAgentDashboardSettings()
        assertTrue(settings.flashes)
        assertTrue(XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.attributes.isEmpty())
        val parent = Disposer.newDisposable()
        var told = 0
        settings.onChanged(parent) { told++ }

        settings.flashes = false
        settings.flashes = false

        assertEquals(1, told)
        val element = XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!
        assertEquals(false, XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java).flashes)
        assertTrue(XmlSerializer.deserialize(org.jdom.Element("State"), AiAgentDashboardSettings.State::class.java).flashes)
        Disposer.dispose(parent)
    }

    @Test
    fun `the restore of the terminal layout is on by default and written only when off, and a change is told once`() {
        val settings = AiAgentDashboardSettings()
        assertTrue(settings.restoreTerminalLayout)
        assertTrue(XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.attributes.isEmpty())
        val parent = Disposer.newDisposable()
        var told = 0
        settings.onChanged(parent) { told++ }

        settings.restoreTerminalLayout = false
        settings.restoreTerminalLayout = false

        assertEquals(1, told)
        val element = XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!
        assertEquals(false, XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java).restoreTerminalLayout)
        assertTrue(XmlSerializer.deserialize(org.jdom.Element("State"), AiAgentDashboardSettings.State::class.java).restoreTerminalLayout)
        Disposer.dispose(parent)
    }

    @Test
    fun `the page lists every on-off option in its order, and each one says whether the quick menu lists it`() {
        val toggles = AiAgentDashboardSettings().toggles

        assertEquals(
            listOf("settings.frame", "settings.flash", "settings.restoreLayout", "settings.panelInAllWindows"),
            toggles.map { it.textKey },
        )
        assertEquals(listOf(true, true, true, false), toggles.map { it.inQuickMenu })
        assertEquals(
            "the place in the menu: the restore of the layout, the frames, the flashes",
            listOf(1, 2, 0, null),
            toggles.map {
                it.quickMenuPlace
            },
        )
    }

    @Test
    fun `a change is told to the listeners once, and a listener ends with its parent`() {
        val settings = AiAgentDashboardSettings()
        val parent = Disposer.newDisposable()
        var told = 0
        settings.onChanged(parent) { told++ }

        settings.frameFocusedTerminal = false
        settings.frameFocusedTerminal = false
        assertEquals(1, told)

        Disposer.dispose(parent)
        settings.frameFocusedTerminal = true
        assertEquals(1, told)
    }

    @Test
    fun `the page shows the status of the hook and offers the matching button, and none when the agent is not usable`() {
        assertEquals(HookView("settings.hooks.status.ADDED", "settings.hooks.remove"), hookView(HookStatus.ADDED))
        assertEquals(HookView("settings.hooks.status.NOT_ADDED", "settings.hooks.add"), hookView(HookStatus.NOT_ADDED))
        assertNull(hookView(HookStatus.NOT_INSTALLED).buttonKey)
        assertNull(hookView(HookStatus.UNKNOWN).buttonKey)
    }
}
