package tools.automatis.aiagentdashboard.terminal

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.fileEditor.impl.FileEditorManagerImpl
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.options.advanced.AdvancedSettings
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.ActionCallback
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.ExpirableRunnable
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.wm.IdeFocusManager
import com.intellij.openapi.wm.IdeFrame
import com.intellij.serviceContainer.ComponentManagerImpl
import com.intellij.terminal.TerminalTitle
import com.intellij.terminal.frontend.view.TerminalView
import com.intellij.terminal.frontend.view.TerminalViewSessionState
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.PlatformTestUtil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.Component
import java.awt.Window
import java.beans.PropertyChangeListener
import java.lang.reflect.Proxy
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingConstants

/**
 * Focusing a terminal that sits in the editor area, with the platform's own file editor manager and editor windows.
 * The editor of the terminal file is a stand-in that gives the terminal view of a stand-in view, as the terminal
 * plugin's editor does; the file type has the name of the terminal plugin's file type.
 *
 * Not covered here, because a headless test has no window and no keyboard focus: that the window comes to the front,
 * that the keyboard focus lands in the terminal, and an editor window that is detached from the IDE frame.
 */
class IdeTerminalSourceEditorTest : HeavyPlatformTestCase() {
    private val editorsCreated = mutableListOf<VirtualFile>()
    private lateinit var sourceParent: Disposable
    private val focusManager = RecordingFocusManager()
    private lateinit var editors: FileEditorManagerEx

    override fun setUp() {
        super.setUp()
        sourceParent = Disposer.newDisposable(testRootDisposable, "source parent")
        (ApplicationManager.getApplication() as ComponentManagerImpl)
            .replaceServiceInstance(IdeFocusManager::class.java, focusManager, testRootDisposable)
        // The editor manager of a light test is a stand-in without editor windows, so the project gets the real one.
        val manager = FileEditorManagerImpl(project, (project as ComponentManagerImpl).getCoroutineScope())
        (project as ComponentManagerImpl).replaceServiceInstance(FileEditorManager::class.java, manager, testRootDisposable)
        manager.initDockableContentFactory()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        editors = manager
        // The headless data manager ignores the data providers of components, which the source asks for the view of an editor.
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        FileEditorProvider.EP_FILE_EDITOR_PROVIDER.point.registerExtension(StandInProvider(), testRootDisposable)
    }

    override fun tearDown() {
        try {
            editors.openFiles.forEach(editors::closeFile)
        } finally {
            super.tearDown()
        }
    }

    private fun theTerminal(): TerminalHandle {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        Disposer.register(testRootDisposable) { scope.cancel() }
        return IdeTerminalSource(project, scope, sourceParent).terminals().single()
    }

    private fun terminalFile(name: String) = LightVirtualFile(name, TerminalViewFileType, "")

    private fun otherFile(name: String) = LightVirtualFile(name, OtherFileType, "")

    // The terminal tab is in the first window, behind the tab of another file. The second window is the current one.
    private fun terminalInTheFirstWindowAndAnotherWindowCurrent(): Pair<VirtualFile, TerminalHandle> {
        val terminal = terminalFile("shell")
        editors.openFile(terminal, false)
        editors.openFile(otherFile("a"), false)
        editors.createSplitter(SwingConstants.VERTICAL, null)
        assertEquals(2, editors.windows.size)
        editors.windows.single { !it.isFileOpen(terminal) }.setAsCurrentWindow(false)
        return terminal to theTerminal()
    }

    private val terminalEditorsCreated get() = editorsCreated.count { it.fileType === TerminalViewFileType }

    fun testFocusSelectsTheTabInTheWindowThatHoldsItAndMakesThatWindowCurrent() {
        val (file, terminal) = terminalInTheFirstWindowAndAnotherWindowCurrent()
        val holder = editors.windows.single { it.isFileOpen(file) }
        assertEquals("a", holder.selectedComposite?.file?.name)
        assertNotSame(holder, editors.currentWindow)

        terminal.focus()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(file, holder.selectedComposite?.file)
        assertSame(holder, editors.currentWindow)
    }

    fun testATerminalInTheEditorAreaIsNoTabOfTheToolWindow() {
        val (_, terminal) = terminalInTheFirstWindowAndAnotherWindowCurrent()

        assertFalse(terminal.inToolWindow)
    }

    fun testFocusOpensNoFileAndCreatesNoSecondEditor() {
        val (file, terminal) = terminalInTheFirstWindowAndAnotherWindowCurrent()
        val openFiles = editors.openFiles.toList()
        assertEquals(1, terminalEditorsCreated)

        terminal.focus()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(openFiles, editors.openFiles.toList())
        assertEquals("the terminal has one editor, in one window", 1, FileEditorManager.getInstance(project).getAllEditors(file).size)
        assertEquals("no editor was created again", 1, terminalEditorsCreated)
        assertEquals(listOf(true, false), editors.windows.map { it.isFileOpen(file) }.sortedDescending())
    }

    // With this setting off the platform's own open call looks only at the current window, and opens a second editor.
    fun testFocusFindsTheTabWhenTheSettingToSearchInactiveWindowsIsOff() {
        val (file, terminal) = terminalInTheFirstWindowAndAnotherWindowCurrent()
        val setting = "editor.open.inactive.splitter"
        val before = AdvancedSettings.getBoolean(setting)
        AdvancedSettings.setBoolean(setting, false)
        Disposer.register(testRootDisposable) { AdvancedSettings.setBoolean(setting, before) }
        val holder = editors.windows.single { it.isFileOpen(file) }

        terminal.focus()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(file, holder.selectedComposite?.file)
        assertSame(holder, editors.currentWindow)
        assertEquals("no editor was created again", 1, terminalEditorsCreated)
    }

    // The window changes are made at once, the request for the keyboard focus follows when the event queue is dispatched.
    fun testTheKeyboardFocusIsRequestedForTheEditorAfterTheEventQueueRuns() {
        val (file, terminal) = terminalInTheFirstWindowAndAnotherWindowCurrent()
        val editor = editors.getSelectedEditor(file)!!

        terminal.focus()
        assertEquals("not before the event queue runs", emptyList<Any>(), focusManager.requests)

        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(listOf(editor.preferredFocusedComponent to project), focusManager.requests)
    }

    fun testNoFocusIsRequestedWhenTheTabIsClosedBeforeTheEventQueueRuns() {
        val (file, terminal) = terminalInTheFirstWindowAndAnotherWindowCurrent()

        terminal.focus()
        editors.closeFile(file)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(emptyList<Any>(), focusManager.requests)
    }

    fun testNoFocusIsRequestedWhenTheSourceEndsBeforeTheEventQueueRuns() {
        val (_, terminal) = terminalInTheFirstWindowAndAnotherWindowCurrent()

        terminal.focus()
        Disposer.dispose(sourceParent)
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals(emptyList<Any>(), focusManager.requests)
    }

    fun testFocusDoesNothingWhenTheTabIsClosedMeanwhile() {
        val (file, terminal) = terminalInTheFirstWindowAndAnotherWindowCurrent()
        val current = editors.currentWindow
        editors.closeFile(file)
        val openFiles = editors.openFiles.toList()

        terminal.focus()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()

        assertEquals("no file is opened again", openFiles, editors.openFiles.toList())
        assertSame(current, editors.currentWindow)
        assertEquals(1, terminalEditorsCreated)
    }

    // Binary file types, so that no text editor takes the files.
    private open class StandInFileType(
        private val name: String,
    ) : FileType {
        override fun getName() = name

        override fun getDescription() = name

        override fun getDefaultExtension() = ""

        override fun getIcon(): Icon? = null

        override fun isBinary() = true
    }

    // The name of the file type of a terminal in the editor area of the terminal plugin.
    private object TerminalViewFileType : StandInFileType("Terminal View")

    private object OtherFileType : StandInFileType("Other")

    // Dumb aware, or the provider waits for the smart mode that a test project does not reach.
    private inner class StandInProvider :
        FileEditorProvider,
        DumbAware {
        override fun accept(
            project: Project,
            file: VirtualFile,
        ) = file.fileType is StandInFileType

        override fun createEditor(
            project: Project,
            file: VirtualFile,
        ): FileEditor {
            editorsCreated += file
            return StandInEditor(file)
        }

        override fun getEditorTypeId() = "ai-agent-dashboard-test-editor"

        override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
    }

    // The preferred component of the editor gives the view of the terminal through the data key, as the terminal does.
    private class StandInEditor(
        private val file: VirtualFile,
    ) : UserDataHolderBase(),
        FileEditor {
        private val view = if (file.fileType === TerminalViewFileType) standInView() else null
        private val component =
            object : JPanel(), UiDataProvider {
                override fun uiDataSnapshot(sink: DataSink) {
                    sink[TerminalView.DATA_KEY] = view
                }
            }

        override fun getComponent(): JComponent = component

        override fun getPreferredFocusedComponent(): JComponent = component

        override fun getName() = file.name

        override fun getFile() = file

        override fun setState(state: FileEditorState) = Unit

        override fun isModified() = false

        override fun isValid() = true

        override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit

        override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit

        override fun dispose() = Unit
    }

    // The headless focus manager does nothing, so this one records the requests of the source: each is the component and
    // the project. Only what the source calls is implemented.
    private class RecordingFocusManager : IdeFocusManager() {
        val requests = mutableListOf<Pair<Component, Project?>>()

        override fun requestFocusInProject(
            componentToFocus: Component,
            project: Project?,
        ): ActionCallback {
            requests += componentToFocus to project
            return ActionCallback.DONE
        }

        override fun requestFocus(
            c: Component,
            forced: Boolean,
        ) = ActionCallback.DONE

        override fun getFocusTargetFor(comp: JComponent): JComponent? = null

        override fun doWhenFocusSettlesDown(runnable: Runnable) = Unit

        override fun doWhenFocusSettlesDown(
            runnable: Runnable,
            modality: ModalityState,
        ) = Unit

        override fun doWhenFocusSettlesDown(runnable: ExpirableRunnable) = Unit

        override fun getFocusedDescendantFor(comp: Component): Component? = null

        override fun isFocusTransferEnabled() = false

        override fun getFocusOwner(): Component? = null

        override fun runOnOwnContext(
            context: DataContext,
            runnable: Runnable,
        ) = Unit

        override fun getLastFocusedFor(ideWindow: Window?): Component? = null

        override fun getLastFocusedFrame(): IdeFrame? = null

        override fun getLastFocusedIdeWindow(): Window? = null

        override fun toFront(c: JComponent?) = Unit
    }

    private companion object {
        // What the source reads when it adopts a view: the title, the state, the process type and the shell integration,
        // which never come, and the scope whose end ends the terminal.
        fun standInView(): TerminalView {
            val scope = CoroutineScope(SupervisorJob())
            val terminalTitle = TerminalTitle().also { it.change { defaultTitle = "shell" } }
            return Proxy.newProxyInstance(TerminalView::class.java.classLoader, arrayOf(TerminalView::class.java)) { proxy, method, args ->
                when (method.name) {
                    "getTitle" -> terminalTitle
                    "getSessionState" -> MutableStateFlow(TerminalViewSessionState.Running)
                    "getStartupOptionsDeferred", "getShellIntegrationDeferred" -> CompletableDeferred<Nothing>()
                    "getCoroutineScope" -> scope
                    "getPreferredFocusableComponent", "getComponent" -> JPanel()
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args[0]
                    else -> throw UnsupportedOperationException(method.name)
                }
            } as TerminalView
        }
    }
}
