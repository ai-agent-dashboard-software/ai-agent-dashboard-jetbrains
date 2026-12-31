package tools.automatis.aiagentdashboard.terminal

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.impl.content.ToolWindowContentUi
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.content.Content
import com.intellij.util.ui.EmptyIcon
import java.awt.Color

/** What a tab of the plugin does with the content of the platform: the label of a tab reads the content when a property of it changes. */
class ContentTabTest : BasePlatformTestCase() {
    private val window by lazy { SimulatedToolWindow(project, testRootDisposable) }

    private fun tabOf(content: Content) = ContentTab(project, content)

    fun testTheUserDataThatTheLabelReadsIsThereWhenTheIconChanges() {
        val content = window.add("agent")
        val seen = mutableListOf<Triple<String, Boolean?, Boolean?>>()
        content.addPropertyChangeListener {
            seen +=
                Triple(
                    it.propertyName,
                    content.getUserData(ToolWindow.SHOW_CONTENT_ICON),
                    content.getUserData(ToolWindowContentUi.NOT_SELECTED_TAB_ICON_TRANSPARENT),
                )
        }

        tabOf(content).look = TabLook(EmptyIcon.ICON_16, shown = true, faded = false)
        tabOf(content).look = TabLook(null, null, null)

        assertEquals(listOf(Triple(Content.PROP_ICON, true, false), Triple(Content.PROP_ICON, null, null)), seen)
    }

    // The label reads the user data at a change of a property, and an icon that stays is no change.
    fun testTheLabelReadsTheUserDataAgainWhenOnlyTheyChangeAndNothingIsSetForTheSameLook() {
        val content = window.add("agent")
        val tab = tabOf(content)
        tab.look = TabLook(EmptyIcon.ICON_16, shown = true, faded = false)
        val seen = mutableListOf<TabLook>()
        content.addPropertyChangeListener { seen += tab.look }

        for ((shown, faded) in listOf(true to null, false to null)) {
            val look = TabLook(EmptyIcon.ICON_16, shown, faded)
            seen.clear()
            tab.look = look

            assertEquals("the label ends with the new look", look, seen.lastOrNull())
            assertSame(EmptyIcon.ICON_16, content.icon)
        }
        seen.clear()
        tab.look = tab.look
        assertEquals(emptyList<TabLook>(), seen)
    }

    fun testTheLabelReadsTheUserDataAgainOnceForATabWithoutAnIcon() {
        val content = window.add("agent")
        val tab = tabOf(content)
        val seen = mutableListOf<TabLook>()
        content.addPropertyChangeListener { seen += tab.look }

        tab.look = TabLook(null, shown = true, faded = false)

        assertEquals(listOf(TabLook(null, shown = true, faded = false)), seen)
    }

    fun testOnlyAChangeOfTheIconIsReportedUntilTheListenerIsRemoved() {
        val content = window.add("agent")
        val tab = tabOf(content)
        var changes = 0
        val listening = tab.onIconChanged { changes++ }

        content.displayName = "another name"
        tab.colour = Color.RED
        assertEquals(0, changes)
        content.icon = EmptyIcon.ICON_16
        assertEquals(1, changes)

        listening.close()
        listening.close()
        content.icon = null
        assertEquals(1, changes)
    }

    // The registry key is of the platform: it is off by default in 2026.1 and 2026.2, and on in 2026.3, where it does not matter.
    fun testTheIconCanBeCopiedOnlyBefore263AndWhenTheActionIsOn() {
        for (baseline in listOf(261, 262)) {
            assertTrue("$baseline", ContentTab.iconCanBeCopied(baseline) { true })
            assertFalse("$baseline", ContentTab.iconCanBeCopied(baseline) { false })
        }
        assertFalse(ContentTab.iconCanBeCopied(263) { true })
        assertFalse("the IDE of the tests as it is installed", ContentTab.iconCanBeCopied())
        setOpenInEditor(false, testRootDisposable)
        assertFalse("the key is off", ContentTab.iconCanBeCopied(261))
        setOpenInEditor(true, testRootDisposable)
        assertTrue("the key is on", ContentTab.iconCanBeCopied(261))
    }

    fun testAChangeOfTheKeyIsReportedWithItsNewValueOnlyBefore263UntilTheEndOfTheParent() {
        setOpenInEditor(false, testRootDisposable)
        val life = Disposer.newDisposable(testRootDisposable, "listening")
        val seen = mutableListOf<Boolean>()
        var later = 0
        ContentTab.onIconCanBeCopiedChanged(life, 261) { seen += ContentTab.iconCanBeCopied(261) }
        ContentTab.onIconCanBeCopiedChanged(life, 263) { later++ }

        setOpenInEditor(true, testRootDisposable)
        setOpenInEditor(false, testRootDisposable)
        assertEquals(listOf(true, false), seen)
        assertEquals(0, later)

        Disposer.dispose(life)
        setOpenInEditor(true, testRootDisposable)
        assertEquals(listOf(true, false), seen)
    }

    fun testTheLookAndTheColourAreTheOnesOfTheContent() {
        val content = window.add("agent")
        val tab = tabOf(content)
        assertEquals(TabLook(null, null, null), tab.look)
        assertNull(tab.colour)

        content.putUserData(ToolWindow.SHOW_CONTENT_ICON, true)
        content.icon = EmptyIcon.ICON_16
        tab.colour = Color.RED

        assertEquals(TabLook(EmptyIcon.ICON_16, true, null), tab.look)
        assertEquals(Color.RED, content.tabColor)
    }

    fun testTheTabOfAContentIsTheSameInEveryPaneAndIsSelectedInItsOwn() {
        val first = window.add("first")
        val second = window.add("second")
        val before = tabOf(second)
        assertTrue(tabOf(first).isSelected)
        assertFalse(before.isSelected)

        window.splitOff(second, vertical = false)

        assertEquals(before, tabOf(second))
        assertFalse(before == tabOf(first))
        assertTrue("each pane has a selected tab", tabOf(first).isSelected && tabOf(second).isSelected)
    }

    fun testATabIsGoneWhenItsContentIsDisposedAndTheQuestionLeavesNothingInTheContent() {
        val content = window.add("agent")
        val tab = tabOf(content)

        assertFalse(tab.isGone)
        val children = mutableListOf<Any>()
        Disposer.disposeChildren(content) {
            children += it
            false
        }
        assertEquals(emptyList<Any>(), children)

        content.manager!!.removeContent(content, true)
        assertTrue(tab.isGone)
    }
}
