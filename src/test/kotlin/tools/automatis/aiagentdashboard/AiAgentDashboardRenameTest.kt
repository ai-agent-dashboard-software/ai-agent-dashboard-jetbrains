package tools.automatis.aiagentdashboard

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.ide.ui.IdeUiService
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.TestActionEvent
import tools.automatis.aiagentdashboard.model.AgentState
import tools.automatis.aiagentdashboard.model.MAX_STORED_TERMINAL_NAME_LENGTH
import tools.automatis.aiagentdashboard.model.ProjectEntry
import tools.automatis.aiagentdashboard.model.TerminalEntry
import tools.automatis.aiagentdashboard.model.TerminalState
import java.awt.Component
import java.awt.Point
import java.awt.event.InputMethodEvent
import java.awt.event.MouseEvent
import java.text.AttributedString
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JRootPane
import javax.swing.JTextField
import javax.swing.MenuSelectionManager

/**
 * What the user sees and does while a terminal is renamed in place in the columns: the field is a child of the row, between its icon and
 * the room of its mark.
 */
internal class AiAgentDashboardRenameTest : RenameTestCase() {
    fun testStartPutsAFieldWithTheOfferedNameSelectedOverTheNameOfTheRowAndAsksForTheFocus() {
        val panel = showPanel()
        focusOwnerNow = terminalView
        val row = rowBounds(panel, idleTarget)!!

        val field = start(panel)

        assertEquals("bash", field.text)
        assertEquals("the whole name is selected", 0 to "bash".length, field.selectionStart to field.selectionEnd)
        assertEquals(idleTarget, panel.renaming.target.value)
        assertEquals(listOf<Component>(field), focusRequests)
        val bounds = fieldBounds(panel)
        assertEquals("the field has the top of the row", row.y, bounds.y)
        assertEquals("the field has the height of the row", row.height, bounds.height)
        assertTrue("the field is right of the start of the row, so it does not cover the icon: $bounds in $row", bounds.x > row.x)
        assertTrue("the field has a width: $bounds", bounds.width > 0)
        assertTrue("the field stays in the view: $bounds", bounds.x + bounds.width <= surfaceOf(panel).width)
    }

    fun testTheFieldChangesNeitherTheHeightOfTheRowNorTheLayoutOfTheView() {
        val panel = showPanel()
        val before = sizesOf(panel)

        start(panel)
        layOut(panel)

        assertEquals(before, sizesOf(panel))
    }

    fun testATerminalThatCannotBeRenamedStartsNothing() {
        val panel = showPanel()
        offered.remove("t1")

        assertFalse(panel.renaming.start(idleTarget))

        assertNull(fieldOf(panel))
        assertNull(panel.renaming.target.value)
        assertEquals(emptyList<Component>(), focusRequests)
    }

    fun testATerminalThatTheViewDoesNotListStartsNothing() {
        val panel = showPanel()

        assertFalse(panel.renaming.start(TerminalTarget("/work/alpha", "missing")))
        assertFalse(panel.renaming.start(TerminalTarget("/work/missing", "t1")))

        assertNull(fieldOf(panel))
    }

    fun testEnterSavesTheNameTrimmedAndEndsTheEdit() {
        val panel = showPanel()
        val field = start(panel)

        field.text = "  Deploy to production \t"
        enter(panel)

        assertEquals(listOf(idleTarget to "Deploy to production"), saved)
        assertNull(fieldOf(panel))
        assertNull(panel.renaming.target.value)
        assertNull("the field is not in the view any more", field.parent)
    }

    fun testSavingChangesNoRowByItselfAndTheRowFollowsTheTitleThatTheTerminalReports() {
        val panel = showPanel()
        val field = start(panel)

        field.text = "Deploy"
        enter(panel)
        settle()

        assertEquals("the plugin writes no text of a row", "bash", nameShown(panel, idleTarget))
        publish(projectA.copy(terminals = listOf(entryWithTitle(idle, "Deploy"), working)), projectB)
        assertEquals("Deploy", nameShown(panel, idleTarget))
    }

    fun testAnEmptyOrBlankNameIsNotSavedAndTheEditGoesOnWithAnErrorUntilTheTextChanges() {
        val panel = showPanel()
        val field = start(panel)

        field.text = ""
        enter(panel)
        assertEquals("error", field.getClientProperty("JComponent.outline"))
        field.text = " \t "
        enter(panel)

        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertSame("the edit goes on", field, fieldOf(panel))
        assertEquals(idleTarget, panel.renaming.target.value)
        assertEquals("error", field.getClientProperty("JComponent.outline"))

        field.text = "x"

        assertNull("typing takes the error away", field.getClientProperty("JComponent.outline"))
    }

    fun testANameThatIsTheOfferedOneSavesNothingAndEndsTheEditAlsoWhenItHasSpacesAround() {
        val panel = showPanel()
        start(panel)
        enter(panel)
        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(fieldOf(panel))

        val field = start(panel)
        field.text = "  bash "
        enter(panel)

        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(fieldOf(panel))
    }

    fun testEscapeEndsTheEditAndSavesNothing() {
        val panel = showPanel()
        val field = start(panel)
        field.text = "Deploy"

        escape(panel)

        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(fieldOf(panel))
        assertNull(panel.renaming.target.value)
        assertNull(field.parent)
    }

    fun testLosingTheKeyboardFocusEndsTheEditSavesNothingAndDoesNotTakeTheFocusBack() {
        val panel = showPanel()
        focusOwnerNow = terminalView
        val field = start(panel)
        field.text = "Deploy"

        loseFocus(panel)

        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(fieldOf(panel))
        assertNull(panel.renaming.target.value)
        assertEquals("the user went elsewhere: nothing asks for the focus again", listOf<Component>(field), focusRequests)
    }

    fun testTheFieldTakesNoMoreThanTheBoundAndNeverSplitsASurrogatePair() {
        val panel = showPanel()
        val field = start(panel)
        val pair = "😀"

        field.text = "a".repeat(MAX_STORED_TERMINAL_NAME_LENGTH + 40)
        assertEquals(MAX_STORED_TERMINAL_NAME_LENGTH, field.text.length)

        field.text = "a".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 1) + pair
        assertEquals("the pair does not fit and is not cut in two", "a".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 1), field.text)

        field.text = "a".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 2) + pair
        assertEquals("a pair that fits stays", MAX_STORED_TERMINAL_NAME_LENGTH, field.text.length)
        assertTrue(field.text.endsWith(pair))

        field.document.insertString(0, "z", null)
        assertEquals("a full field takes nothing more", MAX_STORED_TERMINAL_NAME_LENGTH, field.text.length)
        assertTrue(field.text.startsWith("a"))
    }

    fun testASavedNameIsBoundedAlsoWhenTheOfferedNameWasLonger() {
        offered["t1"] = "b".repeat(200) + "c".repeat(100)
        val panel = showPanel()
        val field = start(panel)
        assertEquals("the offered name is shown as it is", 300, field.text.length)

        // A field that is over the bound only shrinks; the text is changed, and the name that is written is cut at the bound.
        field.document.remove(0, 1)
        enter(panel)

        assertEquals(listOf(idleTarget to "b".repeat(199) + "c".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 199)), saved)
    }

    fun testASavedNameIsNotCutBetweenTheHalvesOfASurrogatePair() {
        val pair = "😀"
        offered["t1"] = "a".repeat(MAX_STORED_TERMINAL_NAME_LENGTH) + pair
        val panel = showPanel()
        val field = start(panel)

        field.document.remove(0, 1)
        enter(panel)

        // What is left is 255 units and a pair, which the bound of 256 units would cut in two: the pair goes, whole.
        assertEquals(listOf(idleTarget to "a".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 1)), saved)
    }

    fun testTheFocusReturnsToTheComponentThatHadItWhenEnterOrEscapeEndsTheEdit() {
        val panel = showPanel()
        focusOwnerNow = terminalView
        val field = start(panel)
        focusOwnerNow = field
        field.text = "Deploy"
        enter(panel)
        assertEquals(listOf<Component>(field, terminalView), focusRequests)

        focusRequests.clear()
        focusOwnerNow = terminalView
        val again = start(panel)
        focusOwnerNow = again
        escape(panel)

        assertEquals(listOf<Component>(again, terminalView), focusRequests)
    }

    fun testNoFocusIsRequestedWhenNothingHadTheFocusAtTheStart() {
        val panel = showPanel()
        focusOwnerNow = null
        val field = start(panel)
        focusOwnerNow = field

        escape(panel)

        assertEquals("the component that had the focus is gone: only the field asked", listOf<Component>(field), focusRequests)
    }

    fun testTheTerminalThatClosesEndsTheEditQuietlyAndTheFocusGoesBack() {
        val panel = showPanel()
        focusOwnerNow = terminalView
        val field = start(panel)
        focusOwnerNow = field
        field.text = "Deploy"

        publish(projectA.copy(terminals = listOf(working)), projectB)

        assertNull(fieldOf(panel))
        assertNull(panel.renaming.target.value)
        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(field.parent)
        assertEquals(listOf<Component>(field, terminalView), focusRequests)
    }

    fun testTheProjectThatIsHiddenOrClosedEndsTheEditQuietly() {
        val panel = showPanel()
        start(panel)
        publish(projectA.copy(hidden = true), projectB)
        assertNull("hidden", fieldOf(panel))
        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)

        publish(projectA, projectB)
        layOut(panel)
        start(panel)
        publish(projectB)
        assertNull("closed", fieldOf(panel))
        assertNull(panel.renaming.target.value)
        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
    }

    fun testATerminalOfAnotherProjectThatClosesLeavesTheEditAlone() {
        val panel = showPanel()
        val field = start(panel)

        publish(projectA, projectB.copy(terminals = emptyList()))

        assertSame(field, fieldOf(panel))
    }

    // The user-defined name wins over the title that the program sets, by the rule of the platform, so a title that changes while the
    // field is open is not read into it: the field keeps what the user typed, and saving overwrites the change.
    fun testARenameFromOutsideWhileEditingLeavesTheFieldAndSavingOverwritesIt() {
        val panel = showPanel()
        val field = start(panel)
        field.text = "Typed"

        offered["t1"] = "Outside"
        publish(projectA.copy(terminals = listOf(entryWithTitle(idle, "Outside"), working)), projectB)

        assertEquals("Typed", field.text)
        assertEquals("the row shows the new title", "Outside", nameShown(panel, idleTarget))
        assertSame("the edit goes on", field, fieldOf(panel))
        enter(panel)
        assertEquals(listOf(idleTarget to "Typed"), saved)
    }

    // The program sets the title that the user typed while the field is open. The name is still the user's choice, and it is written: it
    // becomes the user-defined title, which a later title of the program does not replace.
    fun testANameThatTheProgramSetAsItsOwnTitleWhileTheFieldWasOpenIsStillWritten() {
        val panel = showPanel()
        val field = start(panel)
        offered["t1"] = "Outside"

        field.text = "Outside"
        enter(panel)

        assertEquals(listOf(idleTarget to "Outside"), saved)
    }

    // The decision table of the save: the text that the field opened with, as it was, the text at Enter, and the name that it stands for.
    fun testAnOverlongTitleThatIsShortenedToItsExactPrefixAtTheBoundIsWritten() {
        offered["t1"] = "b".repeat(300)
        val panel = showPanel()
        val field = start(panel)

        field.text = "b".repeat(MAX_STORED_TERMINAL_NAME_LENGTH)
        enter(panel)

        assertEquals(listOf(idleTarget to "b".repeat(MAX_STORED_TERMINAL_NAME_LENGTH)), saved)
    }

    fun testAnOverlongTitleThatIsLeftAsItIsIsNotWrittenAndStaysWhole() {
        offered["t1"] = "b".repeat(300)
        val panel = showPanel()
        start(panel)

        enter(panel)

        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(fieldOf(panel))
    }

    fun testATitleWithSpacesAroundIsNotWrittenWhenLeftAsItIsAndIsWrittenWithoutThemWhenTheUserRemovesThem() {
        offered["t1"] = "  bash "
        val panel = showPanel()
        start(panel)
        enter(panel)
        assertEquals("left as it is", emptyList<Pair<TerminalTarget, String>>(), saved)

        val field = start(panel)
        field.text = "bash"
        enter(panel)

        assertEquals("the spaces removed", listOf(idleTarget to "bash"), saved)
    }

    // The automatic title stays automatic: a trailing space is only what the trim takes away.
    fun testATextThatDiffersFromTheOpeningTextOnlyByWhatTheTrimTakesAwayIsNotWritten() {
        offered["t1"] = "shell"
        val panel = showPanel()
        val field = start(panel)

        field.text = "shell "
        enter(panel)

        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(fieldOf(panel))
    }

    // The text that the user saw is what "unchanged" means, not the title that the field was given: Swing turns a line feed into a space.
    fun testATitleWithALineFeedShownWithASpaceAndLeftAsItIsIsNotWrittenAndIsWrittenWhenTheUserEditsIt() {
        offered["t1"] = "shell\n"
        val panel = showPanel()
        val field = start(panel)
        assertEquals("shell ", field.text)
        enter(panel)
        assertEquals("left as it is: the title stays automatic", emptyList<Pair<TerminalTarget, String>>(), saved)

        val again = start(panel)
        again.text = "shell"
        enter(panel)

        assertEquals("the user edited it", listOf(idleTarget to "shell"), saved)
    }

    // Every shape of a title, left as it is: what the field shows is what the user leaves, nothing is written, the title stays what it was.
    fun testNoShapeOfATitleThatIsLeftAsItIsIsWritten() {
        val titles =
            listOf(
                "",
                "   ",
                "shell\n",
                "shell\r\nzsh",
                "a\tb",
                "a\u0001b",
                "a\uD83Db",
                "  bash ",
                "b".repeat(300),
                "\uD83D\uDE00".repeat(150),
            )
        val panel = showPanel()
        for (title in titles) {
            offered["t1"] = title
            val field = start(panel)
            assertEquals(
                "the field shows the title as Swing keeps it, a line feed as a space: $title",
                title.replace('\n', ' '),
                field.text,
            )
            enter(panel)
            assertNull("the edit ended for ${title.length} units", fieldOf(panel))
        }

        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
    }

    // Every shape of a title and of what the user types over it: what is written, or null for nothing. The title that the program or the
    // platform changes on its side meanwhile is not looked at, and the platform may normalise the name that is written; the field shows
    // that name when it opens next time.
    fun testWhatIsWrittenForEveryShapeOfTitleAndTypedText() {
        val shapes =
            listOf(
                Triple("", "x", "x"),
                Triple("   ", "x", "x"),
                Triple("   ", "  ", "error"),
                Triple("   ", "", "error"),
                Triple("shell", "shell ", null),
                Triple("shell", " shell", null),
                Triple("shell", "Shell", "Shell"),
                Triple("  bash ", "bash", "bash"),
                Triple("  bash ", "  bash", "bash"),
                Triple("a\tb", "a\tb ", null),
                Triple("a\tb", "a b", "a b"),
                Triple("b".repeat(300), "b".repeat(256), "b".repeat(256)),
                Triple("b".repeat(300), "b".repeat(299), "b".repeat(256)),
                Triple("b".repeat(300), "", "error"),
            )
        val panel = showPanel()
        for ((title, typed, expected) in shapes) {
            saved.clear()
            offered["t1"] = title
            val field = start(panel)

            field.text = typed
            enter(panel)

            val what = "title '$title' typed '$typed'"
            when (expected) {
                "error" -> {
                    assertNotNull("$what: the edit goes on", fieldOf(panel))
                    assertEquals("$what: nothing written", emptyList<Pair<TerminalTarget, String>>(), saved)
                    panel.renaming.stop()
                }

                null -> {
                    assertEquals("$what: nothing written", emptyList<Pair<TerminalTarget, String>>(), saved)
                    assertNull("$what: the edit ended", fieldOf(panel))
                }

                else -> {
                    assertEquals("$what: written", listOf(idleTarget to expected), saved)
                    assertNull("$what: the edit ended", fieldOf(panel))
                }
            }
        }
    }

    fun testATextThatIsTypedBackToWhatTheFieldOpenedWithIsNotWritten() {
        val panel = showPanel()
        val field = start(panel)

        field.text = "Deploy"
        field.text = "bash"
        enter(panel)

        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(fieldOf(panel))
    }

    fun testAClickOrADragInsideTheFieldIsNoRowForTheViewAndStartsNoDragAndNoMenu() {
        val panel = showPanel()
        start(panel)
        val inField = centerOf(fieldBounds(panel))
        val row = rowBounds(panel, idleTarget)!!
        val onRowOutsideTheField = Point(row.x + 1, row.y + row.height / 2)

        assertNull("no terminal under the field, so no menu and no click", terminalAt(panel, inField))
        assertNull("no drag starts on the field", dragStartAt(panel, inField))
        assertEquals("the row outside the field is a row", idleTarget, terminalAt(panel, onRowOutsideTheField))
        assertNotNull("a drag starts on the row outside the field", dragStartAt(panel, onRowOutsideTheField))
    }

    fun testPressesReleasesAndClicksOnTheFieldNavigateToNothingAndKeepTheEdit() {
        val panel = showPanel()
        val field = start(panel)
        val point = Point(field.width / 2, field.height / 2)

        for (id in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED)) {
            field.dispatchEvent(mouse(field, id, point))
        }

        assertEquals(emptyList<Pair<String, String>>(), navigated)
        assertEquals(emptyList<String>(), raised)
        assertSame(field, fieldOf(panel))
    }

    fun testAPressOnAnotherRowEndsTheEditAndTheClickActsAsAlways() {
        val panel = showPanel()
        start(panel)
        val onOther = centerOf(rowBounds(panel, otherTarget)!!)

        press(panel, onOther)
        pointerOf(panel).clickListener.onClick(mouse(surfaceOf(panel), MouseEvent.MOUSE_RELEASED, onOther), 1)

        assertNull(fieldOf(panel))
        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertEquals("the click on the other row switched to its terminal", listOf(projectB.id to other.id), navigated)
    }

    fun testAPressOnTheRowThatIsRenamedOutsideTheFieldAlsoEndsTheEditAndSwitches() {
        val panel = showPanel()
        start(panel)
        val row = rowBounds(panel, idleTarget)!!
        val point = Point(row.x + 1, row.y + row.height / 2)

        press(panel, point)
        pointerOf(panel).clickListener.onClick(mouse(surfaceOf(panel), MouseEvent.MOUSE_RELEASED, point), 1)

        assertNull(fieldOf(panel))
        assertEquals(listOf(projectA.id to idle.id), navigated)
    }

    fun testStartingAnotherRenameEndsTheFirstOne() {
        val panel = showPanel()
        val first = start(panel)

        val second = start(panel, otherTarget)

        assertNull(first.parent)
        assertSame(second, fieldOf(panel))
        assertEquals(otherTarget, panel.renaming.target.value)
    }

    fun testOnlyTheWindowThatStartedTheEditHasTheFieldAndTheOtherPanelSeesTheNewName() {
        val first = showPanel()
        val second = showPanel()
        val field = start(first)

        assertNull(fieldOf(second))
        assertNull(second.renaming.target.value)
        field.text = "Deploy"
        enter(first)
        publish(projectA.copy(terminals = listOf(entryWithTitle(idle, "Deploy"), working)), projectB)

        assertEquals("Deploy", nameShown(first, idleTarget))
        assertEquals("Deploy", nameShown(second, idleTarget))
        assertNull(fieldOf(second))
    }

    fun testDisposingThePanelWhileEditingLeavesNothingRegisteredAndSavesNothing() {
        val parent = Disposer.newDisposable(testRootDisposable, "disposed panel parent")
        val panel = showPanelOn(parent)
        val field = start(panel)
        field.text = "Deploy"
        assertEquals(1, ActionUtil.getActions(field).size)
        assertEquals(1, renamingListeners().size)

        Disposer.dispose(parent)

        assertNull(fieldOf(panel))
        assertNull(panel.renaming.target.value)
        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertNull(field.parent)
        assertEquals("the field registers no action after the edit", 0, ActionUtil.getActions(field).size)
        assertEquals("the toolkit keeps no listener of the rename", 0, renamingListeners().size)
        assertEquals("the field keeps no focus listener", 0, field.focusListeners.count { it.javaClass.name.contains("RowRenaming") })
    }

    fun testAnEndedEditLeavesNothingRegisteredAndTheNextEditStartsClean() {
        val panel = showPanel()
        val surface = surfaceOf(panel)
        val children = surface.componentCount

        val field = start(panel)
        assertEquals(1, renamingListeners().size)
        escape(panel)

        assertEquals(0, renamingListeners().size)
        assertEquals(children, surface.componentCount)
        assertEquals(0, ActionUtil.getActions(field).size)
        assertNotNull(start(panel))
    }

    // Focus Mode lists a terminal while its agent does not work or while the terminal has the keyboard focus. The field takes the focus
    // from the terminal, so the terminal that was listed only because it had the focus keeps its row while it is renamed.
    private fun focusTheTerminalOf(target: TerminalTarget?) {
        model.terminalHeldBy = { component -> target.takeIf { component === terminalView } }
        model.focusOwnerChanged(terminalView)
        settle()
    }

    fun testFocusModeKeepsTheRowOfAWorkingTerminalThatWasListedForItsFocusWhileItIsRenamedAndDropsItWhenTheEditEnds() {
        model.setFocusMode(true)
        val panel = showPanel()
        assertEquals("a working terminal is not listed", listOf(idleTarget, otherTarget), listed(panel))
        focusTheTerminalOf(workingTarget)
        layOut(panel)
        assertEquals(listOf(idleTarget, workingTarget, otherTarget), listed(panel))
        val field = start(panel, workingTarget)

        // The field takes the focus from the terminal: the focus mark goes.
        model.focusOwnerChanged(field)
        settle()
        layOut(panel)

        assertNull(model.focusedTerminal.value)
        assertEquals("the row stays", listOf(idleTarget, workingTarget, otherTarget), listed(panel))
        assertNotNull(rowBounds(panel, workingTarget))
        assertSame("the field stays in the view", field, fieldOf(panel))
        assertNotNull(field.parent)

        escape(panel)
        // The focus goes where it was before the edit, which is not the terminal and not a panel: the editor.
        model.focusOwnerChanged(JPanel())
        settle()

        assertEquals("the focus is elsewhere, so the row goes", listOf(idleTarget, otherTarget), listed(panel))
    }

    fun testATerminalThatFocusModeDoesNotListHasNoRowToStartFrom() {
        model.setFocusMode(true)
        val panel = showPanel()
        assertEquals(listOf(idleTarget, otherTarget), listed(panel))

        assertFalse(panel.renaming.start(workingTarget))

        assertNull(fieldOf(panel))
        assertEquals(listOf(idleTarget, otherTarget), listed(panel))
    }

    fun testFocusModeListsTheRenamedRowOnlyInTheWindowOfTheEdit() {
        model.setFocusMode(true)
        val first = showPanel()
        val second = showPanel()
        model.focusOwnerChanged(JPanel())
        start(first, idleTarget)

        // The agent of the renamed terminal works, and the focus is not in a terminal or a panel: only the rename lists the row.
        publish(projectA.copy(terminals = listOf(idle.copy(agentState = AgentState.WORKING), working)), projectB)
        layOut(first)
        layOut(second)

        assertEquals(listOf(idleTarget, otherTarget), listed(first))
        assertEquals("the other window lists what the mode lists", listOf(otherTarget), listed(second))
    }

    fun testFocusModeStillListsTheRowWhenTheStateOfTheRenamedTerminalChangesWhileEditing() {
        model.setFocusMode(true)
        val panel = showPanel()
        start(panel, idleTarget)

        publish(projectA.copy(terminals = listOf(idle.copy(agentState = AgentState.WORKING), working)), projectB)
        layOut(panel)

        assertEquals(listOf(idleTarget, otherTarget), listed(panel))
        assertNotNull(fieldOf(panel)?.parent)
    }

    fun testTheEditorFollowsItsRowWhenARowAboveItGoes() {
        val panel = showPanel()
        start(panel, workingTarget)
        val before = fieldBounds(panel)

        publish(projectA.copy(terminals = listOf(working)), projectB)
        layOut(panel)

        val after = fieldBounds(panel)
        val row = rowBounds(panel, workingTarget)!!
        assertTrue("the row moved up: $before to $after", after.y < before.y)
        assertEquals(row.y, after.y)
        assertEquals(row.height, after.height)
    }

    fun testTheFieldTakingTheFocusIsNotLookingAtATerminal() {
        // No terminal holds the field: the model marks no terminal while the field has the focus, so the tracker, which learns the
        // focused terminal from the model, does not take the terminal for one that the user looked at, and Finished stays.
        val panel = showPanel()
        focusTheTerminalOf(otherTarget)
        val field = start(panel, otherTarget)

        model.focusOwnerChanged(field)
        settle()

        assertNull(model.focusedTerminal.value)
        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
    }

    // The menu of a row is built from the data of the pointer behaviour of the view and of the panel above it, which the headless data
    // manager does not read from components, so the production one is used.
    private fun renameItemFor(
        panel: AiAgentDashboardPanel,
        context: (RowPointerBehaviour) -> DataContext,
    ): Presentation {
        val action = ActionManager.getInstance().getAction("AiAgentDashboard.RenameTerminal")
        val data = context(pointerOf(panel))
        val event = TestActionEvent.createTestEvent(action, IdeUiService.getInstance().createAsyncDataContext(data))
        ActionUtil.updateAction(action, event)
        return event.presentation
    }

    fun testTheRenameItemIsInTheMenuOfATerminalRowAndNotInTheMenuOfAProjectRow() {
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val panel = showPanel()

        val terminalItem = renameItemFor(panel) { it.popupDataContextOf(idleTarget) }
        val projectItem = renameItemFor(panel) { it.popupDataContextOf(projectA) }
        val hiddenProjectItem = renameItemFor(panel) { it.popupDataContextOf(projectB.copy(hidden = true)) }

        assertTrue(terminalItem.isVisible)
        assertTrue(terminalItem.isEnabled)
        assertFalse("a project row has no Rename", projectItem.isVisible)
        assertFalse("a hidden project has no Rename", hiddenProjectItem.isVisible)
    }

    fun testTheRenameItemOfATerminalThatHasNoViewYetIsDisabled() {
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val panel = showPanel()
        publish(projectA.copy(terminals = listOf(idle.copy(state = TerminalState.NOT_STARTED), working)), projectB)

        val item = renameItemFor(panel) { it.popupDataContextOf(idleTarget) }

        assertTrue(item.isVisible)
        assertFalse(item.isEnabled)
    }

    fun testThePanelGivesItsRenameToTheMenuAndTheItemStartsTheEditInThatPanel() {
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val first = showPanel()
        val second = showPanel()
        val action = ActionManager.getInstance().getAction("AiAgentDashboard.RenameTerminal")
        val context = pointerOf(first).popupDataContextOf(idleTarget)

        assertSame(first.renaming, context.getData(AiAgentDashboardPanel.RENAMING))
        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, context))

        assertEquals(idleTarget, first.renaming.target.value)
        assertNull("the other window has no edit", second.renaming.target.value)
    }

    // The panels of two windows can edit the name of the same terminal: each has its own field, and the last saved name is the name.
    fun testTheEditsOfTheSameTerminalInTwoWindowsAreIndependentAndTheLastSavedNameWins() {
        val first = showPanel()
        val second = showPanel()
        val firstField = start(first)
        val secondField = start(second)

        firstField.text = "First"
        enter(first)
        assertEquals("the other edit goes on and keeps its text", "bash", secondField.text)
        assertSame(secondField, fieldOf(second))
        secondField.text = "Second"
        enter(second)

        assertEquals(listOf(idleTarget to "First", idleTarget to "Second"), saved)
        assertNull(fieldOf(first))
        assertNull(fieldOf(second))
    }

    // The platform can fail while it sets the name. The edit ends all the same, so that no field is left in the view, and the failure is
    // not hidden.
    fun testAFailureOfThePlatformEndsTheEditAndIsNotHidden() {
        platformFails = true
        val panel = showPanel()
        val field = start(panel)
        field.text = "Deploy"

        val failure = runCatching { enter(panel) }.exceptionOrNull()

        assertEquals("the platform failed", failure?.message)
        assertNull(fieldOf(panel))
        assertNull(panel.renaming.target.value)
        assertNull(field.parent)
    }

    // The views take no text input, so that the platform of macOS does not keep one of them as its client of input. The field takes
    // input while it is edited, and gives it up when the edit ends.
    fun testTheFieldGivesUpItsInputMethodsWhenTheEditEnds() {
        val panel = showPanel()
        val field = start(panel)
        assertTrue("the field takes text input while it is edited", inputMethodsOf(field))

        escape(panel)

        assertFalse(inputMethodsOf(field))
    }

    private fun inputMethodsOf(field: JTextField): Boolean {
        val mask =
            Component::class.java
                .getDeclaredField("eventMask")
                .apply { isAccessible = true }
                .getLong(field)
        // AWTEvent.INPUT_METHODS_ENABLED_MASK, which is not public.
        return mask and 0x1000L != 0L
    }

    // An input method composes text in the document, and Swing records where it stands by its length: the filter must not cut it, or
    // the range would take in text that was there before, and the next change of the composition would remove it. The committed text
    // replaces the composed text and is cut at the bound, as every committed text.
    fun testComposedTextNearTheBoundIsNotCutAndDeletesNothingThatWasThereAndTheCommittedTextIsCut() {
        val panel = showPanel()
        val field = start(panel)
        field.text = "a".repeat(MAX_STORED_TERMINAL_NAME_LENGTH - 1)
        field.caretPosition = 100

        fun inputMethodText(
            composed: String,
            committed: String = "",
        ) = field.dispatchEvent(
            InputMethodEvent(
                field,
                InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                AttributedString(committed + composed).iterator,
                committed.length,
                null,
                null,
            ),
        )

        inputMethodText("\u3042\u3044")
        assertEquals("the composition is in the field, uncut", MAX_STORED_TERMINAL_NAME_LENGTH + 1, field.text.length)
        inputMethodText("\u3042\u3044\u3046")
        assertEquals("a longer composition replaces the composed text only", MAX_STORED_TERMINAL_NAME_LENGTH + 2, field.text.length)
        assertEquals("nothing that was there is gone", MAX_STORED_TERMINAL_NAME_LENGTH - 1, field.text.count { it == 'a' })

        inputMethodText("", committed = "\u3042\u3044")

        assertEquals("the committed text is cut at the bound", MAX_STORED_TERMINAL_NAME_LENGTH, field.text.length)
        assertEquals(MAX_STORED_TERMINAL_NAME_LENGTH - 1, field.text.count { it == 'a' })
        assertEquals('\u3042', field.text[100])
    }

    // The edit ends at once when a mouse button is pressed anywhere outside of the field, also on a control that takes no keyboard
    // focus, which no focus listener sees. The press is not consumed.
    fun testAPressOnAControlOutsideThePanelEndsTheEditAndIsNotConsumed() {
        val panel = showPanel()
        val field = start(panel)
        field.text = "Deploy"
        val outside = JPanel()
        val press = mouse(outside, MouseEvent.MOUSE_PRESSED, Point(3, 3))

        pressInTheIde(press)

        assertNull(fieldOf(panel))
        assertEquals(emptyList<Pair<TerminalTarget, String>>(), saved)
        assertFalse("the press goes on", press.isConsumed)
    }

    fun testAPressOnTheFieldOrInsideItDoesNotEndTheEditWhateverComponentTheToolkitNamesAsTheSource() {
        val panel = showPanel()
        val field = start(panel)
        val inField = centerOf(fieldBounds(panel))

        // The toolkit reports a press for the surface that the pointer is over, with its point, and for the field.
        pressInTheIde(mouse(field, MouseEvent.MOUSE_PRESSED, Point(field.width / 2, field.height / 2)))
        pressInTheIde(mouse(surfaceOf(panel), MouseEvent.MOUSE_PRESSED, inField))
        // A release or a move is not a press.
        pressInTheIde(mouse(JPanel(), MouseEvent.MOUSE_RELEASED, Point(3, 3)))

        assertSame(field, fieldOf(panel))
    }

    fun testEveryEndOfTheEditRemovesTheListenerOfThePresses() {
        val panel = showPanel()
        assertEquals(0, renamingListeners().size)

        start(panel)
        assertEquals(1, renamingListeners().size)
        enter(panel)
        assertEquals("Enter", 0, renamingListeners().size)

        start(panel)
        escape(panel)
        assertEquals("Escape", 0, renamingListeners().size)

        start(panel)
        pressInTheIde(mouse(JPanel(), MouseEvent.MOUSE_PRESSED, Point(1, 1)))
        assertEquals("a press outside", 0, renamingListeners().size)

        start(panel)
        loseFocus(panel)
        assertEquals("the loss of the focus", 0, renamingListeners().size)

        start(panel)
        publish(projectA.copy(terminals = listOf(working)), projectB)
        assertEquals("the terminal closed", 0, renamingListeners().size)
        publish(projectA, projectB)
        layOut(panel)

        start(panel)
        publish(projectA.copy(hidden = true), projectB)
        assertEquals("the project is hidden", 0, renamingListeners().size)
        publish(projectA, projectB)
        layOut(panel)

        val second = showPanel()
        start(second)
        start(second, otherTarget)
        assertEquals("a new edit replaces the one that was open", 1, renamingListeners().size)
        stopAll()
        assertEquals(0, renamingListeners().size)
    }

    private fun stopAll() = panels.forEach { it.renaming.stop() }

    // The popup of a row is a JPopupMenu with the panel as its invoker; the selected path of the menu selection manager is set directly, as
    // JPopupMenu.setVisible does, and nothing is shown.
    private fun openMenuOf(panel: AiAgentDashboardPanel) {
        val invoker = surfaceOf(panel)
        val menu =
            object : JPopupMenu() {
                override fun getInvoker(): Component = invoker
            }
        Disposer.register(testRootDisposable) { MenuSelectionManager.defaultManager().clearSelectedPath() }
        MenuSelectionManager.defaultManager().setSelectedPath(arrayOf(menu))
    }

    private fun focusOwnerIs(owner: Component?) {
        model.focusOwnerChanged(owner)
        settle()
    }

    // The case of a user with Focus Mode on who sees the tab where work goes on and right-clicks it at once. The focus owners that the
    // platform reports one after the other, from the focus of the terminal to the focus of the field and back, with a null between two
    // owners: the press opens the menu, the menu moves the focus to the root pane of the window, the item closes the menu, and the focus
    // returns to the terminal that had it when the menu opened, where the action finds it and starts the field.
    fun testRenameOfAWorkingTerminalThatWasListedForItsFocusSurvivesEveryFocusOwnerFromTheRightClickToTheEndOfTheEdit() {
        HeadlessDataManager.fallbackToProductionDataManager(testRootDisposable)
        val workingView = JPanel()
        model.terminalHeldBy = { component -> workingTarget.takeIf { component === workingView } }
        model.setFocusMode(true)
        val panel = showPanel()
        // The window of the panel: the root pane that the menu keyboard helper of Swing gives the focus to while the menu is open.
        val rootPane = JRootPane().also { it.contentPane.add(panel) }
        focusOwnerIs(workingView)
        layOut(panel)
        val all = listOf(idleTarget, workingTarget, otherTarget)
        assertEquals(all, listed(panel))
        val row = rowObjectOf(panel, workingTarget)
        val changes = countStructureChanges(panel)

        fun assertTheRowStays(step: String) {
            layOut(panel)
            assertEquals(step, all, listed(panel))
            assertSame("$step: the same row", row, rowObjectOf(panel, workingTarget))
            assertEquals("$step: nothing was added, removed or moved", 0, changes())
        }

        // The press: the menu opens, and the focus leaves the terminal through null to the panel and to the root pane of the window.
        openMenuOf(panel)
        focusOwnerIs(null)
        assertTheRowStays("the focus left the terminal")
        focusOwnerIs(surfaceOf(panel))
        assertTheRowStays("the focus is in the panel")
        focusOwnerIs(rootPane)
        assertTheRowStays("the focus is on the root pane of the window while the menu is open")

        // The item: the menu closes, and the helper of Swing gives the focus back to the terminal that had it when the menu opened.
        MenuSelectionManager.defaultManager().clearSelectedPath()
        focusOwnerIs(null)
        assertTheRowStays("the menu is closed and the focus is on its way back")
        focusOwnerIs(workingView)
        assertTheRowStays("the focus is in the terminal again")

        // The action runs when the focus has settled: it finds the terminal as the focus owner, and the field takes the focus through null.
        focusOwnerNow = workingView
        val action = ActionManager.getInstance().getAction("AiAgentDashboard.RenameTerminal")
        ActionUtil.performAction(action, TestActionEvent.createTestEvent(action, pointerOf(panel).popupDataContextOf(workingTarget)))
        layOutPanel(panel)
        val field = fieldOf(panel)!!
        assertEquals(workingTarget, panel.renaming.target.value)
        focusOwnerNow = field
        focusOwnerIs(null)
        assertTheRowStays("the focus is on its way to the field")
        focusOwnerIs(field)
        assertTheRowStays("the field has the focus")
        field.text = "Deploy"
        field.postActionEvent()
        settle()

        assertEquals(listOf(workingTarget to "Deploy"), saved)
        assertEquals("the focus is asked for the terminal that had it", workingView, focusRequests.last())
        focusOwnerIs(null)
        focusOwnerIs(workingView)
        assertTheRowStays("the focus is back in the terminal")
        assertEquals(workingTarget, model.focusedTerminal.value)
        focusOwnerIs(JPanel())
        layOut(panel)
        assertEquals("the focus goes to the editor", listOf(idleTarget, otherTarget), listed(panel))
    }

    fun testTheFieldStartsWhereTheRowPaintsTheNameAndEndsWhereTheRoomOfTheMarkStarts() {
        val panel = showPanel()
        val row = rowOf(panel, idleTarget)!!
        assertNotNull("the row has a mark", row.markIcon())

        val field = start(panel)

        assertSame(row, field.parent)
        assertEquals(row.textLeft(), field.x)
        assertEquals("the field ends where the room of the mark starts", row.width - row.ipad.right, field.x + field.width)
        assertTrue("the mark is not under the field", row.markLeft() >= field.x + field.width)
        assertEquals(0, field.y)
        assertEquals(row.height, field.height)
        assertEquals(row.font, field.font)
    }

    fun testTheFieldFollowsItsRowWhenTheColumnsAreLaidOutAgainAtAnotherWidth() {
        val panel = showPanel()
        val row = rowOf(panel, idleTarget)!!
        val field = start(panel)
        val widthBefore = row.width

        layOutAtWidth(panel, 250)

        assertTrue("the row is narrower now: $widthBefore to ${row.width}", row.width < widthBefore)
        assertEquals(row.width - row.ipad.right, field.x + field.width)
        assertEquals(row.height, field.height)
    }

    fun testAHoverOverTheFieldFindsNoRowAndTheRowOutsideTheFieldStaysARow() {
        val panel = showPanel()
        start(panel)
        val columns = panel.columns
        val inField = centerOf(fieldBounds(panel))
        val row = rowBounds(panel, idleTarget)!!

        assertNull(columns.rowAt(inField.x, inField.y))
        assertNotNull(columns.rowAt(row.x + 1, row.y + row.height / 2))
    }

    private fun rowOf(
        panel: AiAgentDashboardPanel,
        target: TerminalTarget,
    ): ColumnRow? =
        panel.columns.blocks.firstNotNullOfOrNull { block ->
            block.rows.firstOrNull {
                val entry = it.item as? TerminalEntry
                entry != null && target.matches((block.header.item as ProjectEntry).id, entry.id)
            }
        }
}
