package tools.automatis.aiagentdashboard.window

import com.intellij.openapi.Disposable
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.GraphicsEnvironment
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.beans.PropertyChangeEvent
import java.beans.PropertyChangeListener
import javax.swing.JDialog
import javax.swing.JFrame

/** The watcher turns the active window of the focus manager into switches of the project, and leaves nothing behind when the plugin ends. */
class ProjectSwitchWatcherTest : BasePlatformTestCase() {
    private val focusManager get() = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    private val switched = mutableListOf<String>()
    private val before = mutableListOf<PropertyChangeListener>()

    override fun setUp() {
        super.setUp()
        before += focusManager.getPropertyChangeListeners("activeWindow")
    }

    // The window knows its project by its name, and a dialog by the window that owns it.
    private fun projectOf(window: Window?): String? {
        var current = window
        while (current != null) {
            (current as? JFrame)?.title?.takeIf { it.isNotEmpty() }?.let { return it }
            current = current.owner
        }
        return null
    }

    private fun watcher(life: Disposable = testRootDisposable) =
        ProjectSwitchWatcher(::projectOf) { switched += it }.also { Disposer.register(life, it) }

    private fun listener(): PropertyChangeListener = focusManager.getPropertyChangeListeners("activeWindow").single { it !in before }

    private fun becomesActive(window: Window?) = listener().propertyChange(PropertyChangeEvent(focusManager, "activeWindow", null, window))

    private fun frame(project: String) = JFrame(project)

    fun testAWindowOfAnotherProjectIsASwitchAndTheSameProjectAgainIsNot() {
        // A window needs a display; a CI runner has none.
        if (GraphicsEnvironment.isHeadless()) return
        watcher()
        val a = frame("a")
        val b = frame("b")

        becomesActive(a)
        becomesActive(null)
        becomesActive(a)
        assertEquals(emptyList<String>(), switched)
        becomesActive(null)
        becomesActive(b)

        assertEquals(listOf("b"), switched)
    }

    fun testADialogOfTheSameProjectIsNoSwitchAndADialogOfAnotherProjectBelongsToItsOwner() {
        // A window needs a display; a CI runner has none.
        if (GraphicsEnvironment.isHeadless()) return
        watcher()
        val a = frame("a")
        val b = frame("b")
        becomesActive(a)

        becomesActive(JDialog(a))
        becomesActive(a)
        assertEquals(emptyList<String>(), switched)
        becomesActive(JDialog(b))

        assertEquals(listOf("b"), switched)
    }

    fun testTheListenerIsAddedOnceAndRemovedWhenTheServiceIsDisposed() {
        val life = Disposer.newDisposable(testRootDisposable, "watcher")
        watcher(life)
        assertEquals(before.size + 1, focusManager.getPropertyChangeListeners("activeWindow").size)

        Disposer.dispose(life)

        assertEquals(before.size, focusManager.getPropertyChangeListeners("activeWindow").size)
    }
}
