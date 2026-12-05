package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Key
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The mark that a run of the IDE decided the layout of a project. It sits on the project object, so it ends with the project, and it is found again
 * by a mark that a later load of the plugin makes, because the key is found by its name, which the class loader of the plugin does not change.
 */
class ProjectLayoutRunTest : BasePlatformTestCase() {
    override fun tearDown() {
        try {
            ProjectLayoutRun(project).clear()
        } finally {
            super.tearDown()
        }
    }

    fun testAMarkIsSeenByAnotherMarkOfTheSameProject() {
        assertFalse(ProjectLayoutRun(project).started())

        ProjectLayoutRun(project).start()

        assertTrue(ProjectLayoutRun(project).started())
    }

    fun testAMarkThatIsClearedIsNotSeenAnymore() {
        ProjectLayoutRun(project).start()

        ProjectLayoutRun(project).clear()

        assertFalse(ProjectLayoutRun(project).started())
    }

    fun testTheKeyOfAnEarlierLoadOfThePluginIsFoundByItsNameAndNotMadeAgain() {
        ProjectLayoutRun(project).start()
        val key = Key.findKeyByName(ProjectLayoutRun.KEY_NAME)

        assertNotNull(key)
        // A second load of the plugin makes its mark with the key that the first one made: the value is the platform's own class, a flag.
        assertSame(key, Key.findKeyByName(ProjectLayoutRun.KEY_NAME))
        assertEquals(java.lang.Boolean.TRUE, project.getUserData(key!!))
    }
}
