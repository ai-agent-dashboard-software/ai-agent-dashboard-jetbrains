package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.XmlSerializer

class AiAgentDashboardHiddenProjectsTest : BasePlatformTestCase() {
    private fun pathsOf(hiddenProjects: AiAgentDashboardHiddenProjects): List<String?> =
        XmlSerializer.serialize(hiddenProjects.state).children.map { it.getAttributeValue("path") }

    private fun load(
        hiddenProjects: AiAgentDashboardHiddenProjects,
        xml: String,
    ) {
        hiddenProjects.loadState(XmlSerializer.deserialize(JDOMUtil.load(xml), AiAgentDashboardHiddenProjects.State::class.java))
    }

    fun testNothingIsHiddenAtFirst() {
        assertFalse(AiAgentDashboardHiddenProjects().isHidden("/a"))
    }

    fun testSetHiddenThenIsHidden() {
        val hiddenProjects = AiAgentDashboardHiddenProjects()

        hiddenProjects.setHidden("/a", true)

        assertTrue(hiddenProjects.isHidden("/a"))
        assertFalse(hiddenProjects.isHidden("/b"))
    }

    fun testShowingAProjectRemovesItsEntry() {
        val hiddenProjects = AiAgentDashboardHiddenProjects()
        hiddenProjects.setHidden("/a", true)
        hiddenProjects.setHidden("/b", true)

        hiddenProjects.setHidden("/a", false)

        assertFalse(hiddenProjects.isHidden("/a"))
        assertEquals(listOf<String?>("/b"), pathsOf(hiddenProjects))
    }

    fun testHidingAHiddenProjectAgainAndShowingAVisibleOneChangeNothing() {
        val hiddenProjects = AiAgentDashboardHiddenProjects()
        hiddenProjects.setHidden("/a", true)
        val count = hiddenProjects.stateModificationCount

        hiddenProjects.setHidden("/a", true)
        hiddenProjects.setHidden("/b", false)

        assertEquals(count, hiddenProjects.stateModificationCount)
        assertEquals(listOf<String?>("/a"), pathsOf(hiddenProjects))
    }

    fun testTheSerialisedStateHasOneEntryWithAPathAttributePerHiddenProject() {
        val hiddenProjects = AiAgentDashboardHiddenProjects()

        hiddenProjects.setHidden("/a", true)
        hiddenProjects.setHidden("/b", true)

        assertEquals(listOf<String?>("/a", "/b"), pathsOf(hiddenProjects))
    }

    fun testLoadingKeepsTheStoredEntries() {
        val hiddenProjects = AiAgentDashboardHiddenProjects()

        load(hiddenProjects, """<component><project path="/a" /><project path="/b" /></component>""")

        assertTrue(hiddenProjects.isHidden("/a"))
        assertTrue(hiddenProjects.isHidden("/b"))
        assertFalse(hiddenProjects.isHidden("/c"))
    }

    fun testEntriesWithAttributesAndElementsOfALaterVersionAreStillLoaded() {
        val hiddenProjects = AiAgentDashboardHiddenProjects()

        load(
            hiddenProjects,
            """<component><project path="/a" hiddenSince="2027-01-02"><note>kept</note></project><reason why="later" /><project path="/b" /></component>""",
        )

        assertTrue(hiddenProjects.isHidden("/a"))
        assertTrue(hiddenProjects.isHidden("/b"))
    }

    fun testAnEntryWithoutAPathIsDroppedAndTheValidEntriesAreKept() {
        val hiddenProjects = AiAgentDashboardHiddenProjects()

        load(hiddenProjects, """<component><project path="/a" /><project /><project note="no path" /><project path="/b" /></component>""")

        assertEquals(listOf<String?>("/a", "/b"), pathsOf(hiddenProjects))
    }
}
