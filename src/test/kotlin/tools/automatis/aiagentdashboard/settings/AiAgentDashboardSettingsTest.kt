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
    fun `the highlight is on by default, and the default is not written to the file`() {
        val settings = AiAgentDashboardSettings()

        assertTrue(settings.highlight)
        assertTrue(XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.attributes.isEmpty())
    }

    @Test
    fun `a state without the attribute means on, and an off state is read back`() {
        val settings = AiAgentDashboardSettings()
        settings.highlight = false

        val element = XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!
        val read = XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java)

        assertEquals(false, read.highlight)
        assertTrue(XmlSerializer.deserialize(org.jdom.Element("State"), AiAgentDashboardSettings.State::class.java).highlight)
    }

    // The two options that the highlight replaced: a file of an earlier version is read once, and the highlight is on unless both were off.
    private fun loaded(
        frame: Boolean?,
        flashes: Boolean?,
    ): AiAgentDashboardSettings {
        val element = org.jdom.Element("State")
        frame?.let { element.setAttribute("frameFocusedTerminal", it.toString()) }
        flashes?.let { element.setAttribute("flashes", it.toString()) }
        val settings = AiAgentDashboardSettings()
        settings.loadState(XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java))
        return settings
    }

    private fun written(settings: AiAgentDashboardSettings) =
        XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.attributes.associate { it.name to it.value }

    @Test
    fun `a fresh install and a file of an earlier version with both options on have the highlight on, and write nothing`() {
        for (settings in listOf(loaded(null, null), loaded(true, true))) {
            assertTrue(settings.highlight)
            assertEquals(emptyMap<String, String>(), written(settings))
        }
    }

    @Test
    fun `a file of an earlier version with one of the two options off has the highlight on, and the old keys are not written again`() {
        for (settings in listOf(loaded(false, true), loaded(true, false))) {
            assertTrue(settings.highlight)
            assertEquals(emptyMap<String, String>(), written(settings))
        }
    }

    @Test
    fun `a file of an earlier version with both options off has the highlight off, written as the new key only`() {
        val settings = loaded(false, false)

        assertEquals(false, settings.highlight)
        assertEquals(mapOf("highlight" to "false"), written(settings))
        // The file that is written is read back as it is.
        val again = AiAgentDashboardSettings()
        again.loadState(
            XmlSerializer.deserialize(
                XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!,
                AiAgentDashboardSettings.State::class.java,
            ),
        )
        assertEquals(false, again.highlight)
    }

    @Test
    fun `a file of this version that turned the highlight off stays off`() {
        val element = org.jdom.Element("State").setAttribute("highlight", "false")
        val settings = AiAgentDashboardSettings()

        settings.loadState(XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java))

        assertEquals(false, settings.highlight)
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
    fun `the queue is on by default and written only when off, and a change is told once`() {
        val settings = AiAgentDashboardSettings()
        assertTrue(settings.showQueue)
        assertTrue(XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.attributes.isEmpty())
        val parent = Disposer.newDisposable()
        var told = 0
        settings.onChanged(parent) { told++ }

        settings.showQueue = false
        settings.showQueue = false

        assertEquals(1, told)
        val element = XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!
        assertEquals(false, XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java).showQueue)
        assertTrue(XmlSerializer.deserialize(org.jdom.Element("State"), AiAgentDashboardSettings.State::class.java).showQueue)
        Disposer.dispose(parent)
    }

    @Test
    fun `the page lists every on-off option in its order, and each one says whether the quick menu lists it`() {
        val toggles = AiAgentDashboardSettings().toggles

        assertEquals(
            listOf("settings.highlight", "settings.currentProjectColour", "settings.restoreLayout", "settings.panelInAllWindows"),
            toggles.map { it.textKey },
        )
        assertEquals(listOf(true, false, true, false), toggles.map { it.inQuickMenu })
        assertEquals(
            "the place in the menu: the restore of the layout, the highlight (which also switches the colour of the project); the queue has a button of its own and no option on the page",
            listOf(1, null, 0, null),
            toggles.map {
                it.quickMenuPlace
            },
        )
    }

    @Test
    fun `the colour of the current project is on by default, and the default is not written to the file`() {
        val settings = AiAgentDashboardSettings()

        assertTrue(settings.currentProjectColour)
        assertTrue(XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.attributes.isEmpty())
    }

    @Test
    fun `the colour of the current project off is written and read back, and a file without the attribute means on`() {
        val settings = AiAgentDashboardSettings()
        settings.currentProjectColour = false

        val element = XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!
        assertEquals(mapOf("currentProjectColour" to "false"), written(settings))
        val fresh = AiAgentDashboardSettings()
        fresh.loadState(XmlSerializer.deserialize(element, AiAgentDashboardSettings.State::class.java))
        assertEquals(false, fresh.currentProjectColour)
        assertTrue(fresh.highlight)

        val old = AiAgentDashboardSettings()
        old.loadState(
            XmlSerializer.deserialize(
                org.jdom.Element("State").setAttribute("highlight", "false"),
                AiAgentDashboardSettings.State::class.java,
            ),
        )
        assertTrue("a file of an earlier version has no such attribute", old.currentProjectColour)
        assertEquals(false, old.highlight)
    }

    @Test
    fun `the colour of the current project is told to the listeners in both directions and is independent of the highlight`() {
        val settings = AiAgentDashboardSettings()
        val parent = Disposer.newDisposable()
        var told = 0
        settings.onChanged(parent) { told++ }

        settings.currentProjectColour = false
        settings.currentProjectColour = false
        assertEquals(1, told)
        assertTrue("the highlight is another option", settings.highlight)
        settings.currentProjectColour = true
        assertEquals(2, told)
        settings.highlight = false
        assertTrue(settings.currentProjectColour)
        Disposer.dispose(parent)
    }

    @Test
    fun `a change is told to the listeners once, and a listener ends with its parent`() {
        val settings = AiAgentDashboardSettings()
        val parent = Disposer.newDisposable()
        var told = 0
        settings.onChanged(parent) { told++ }

        settings.highlight = false
        settings.highlight = false
        assertEquals(1, told)

        Disposer.dispose(parent)
        settings.highlight = true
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
