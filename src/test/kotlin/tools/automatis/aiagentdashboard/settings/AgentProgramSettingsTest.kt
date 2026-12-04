package tools.automatis.aiagentdashboard.settings

import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.State
import com.intellij.openapi.util.Disposer
import com.intellij.util.xmlb.SkipDefaultsSerializationFilter
import com.intellij.util.xmlb.XmlSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The programs that the user chose for the agents: kept for this computer, in a file of their own. */
class AgentProgramSettingsTest {
    @Test
    fun nothingIsChosenByDefaultAndNothingIsWritten() {
        val settings = AgentProgramSettings()

        assertNull(settings.path("claude-code"))
        assertTrue(XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!.children.isEmpty())
    }

    @Test
    fun aPathIsKeptForItsAgentWithoutTheSpacesAroundIt() {
        val settings = AgentProgramSettings()

        settings.setPath("codex", "  /opt/tools/codex \n")

        assertEquals("/opt/tools/codex", settings.path("codex"))
        assertNull(settings.path("grok"))
    }

    @Test
    fun anEmptyPathRemovesTheChoice() {
        val settings = AgentProgramSettings()
        settings.setPath("codex", "/opt/tools/codex")

        settings.setPath("codex", "  ")

        assertNull(settings.path("codex"))
        settings.setPath("codex", "/opt/tools/codex")
        settings.setPath("codex", null)
        assertNull(settings.path("codex"))
    }

    @Test
    fun theChoicesAreWrittenAndReadBack() {
        val settings = AgentProgramSettings()
        settings.setPath("claude-code", "/Users/a b/bin/claude")
        settings.setPath("kimi-code", "/opt/kimi")

        val element = XmlSerializer.serialize(settings.state, SkipDefaultsSerializationFilter())!!
        val read = AgentProgramSettings()
        read.loadState(XmlSerializer.deserialize(element, AgentProgramSettings.State::class.java))

        assertEquals("/Users/a b/bin/claude", read.path("claude-code"))
        assertEquals("/opt/kimi", read.path("kimi-code"))
        assertNull(read.path("codex"))
    }

    @Test
    fun aFileWithoutTheListMeansNoChoice() {
        val read = XmlSerializer.deserialize(org.jdom.Element("State"), AgentProgramSettings.State::class.java)

        assertEquals(emptyMap<String, String>(), read.paths)
    }

    @Test
    fun aChangeIsToldOnceAndAnUnchangedValueIsNot() {
        val settings = AgentProgramSettings()
        val parent = Disposer.newDisposable()
        var told = 0
        settings.onChanged(parent) { told++ }

        settings.setPath("grok", "/opt/grok")
        settings.setPath("grok", "/opt/grok")
        settings.setPath("grok", null)
        settings.setPath("grok", null)

        assertEquals(2, told)
        Disposer.dispose(parent)
        settings.setPath("grok", "/opt/grok")
        assertEquals(2, told)
    }

    @Test
    fun theFileIsNotSharedThroughTheSyncOfSettings() {
        val state = AgentProgramSettings::class.java.getAnnotation(State::class.java)
        val storage = state.storages.single()

        assertEquals(RoamingType.DISABLED, storage.roamingType)
        assertEquals("aiAgentDashboardPrograms.xml", storage.value)
        assertTrue("the other settings keep their own file", storage.value != "aiAgentDashboardSettings.xml")
    }
}
