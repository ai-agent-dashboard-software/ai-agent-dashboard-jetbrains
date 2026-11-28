package tools.automatis.aiagentdashboard.model

import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.JDOMUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.xmlb.SkipDefaultValuesSerializationFilters
import com.intellij.util.xmlb.XmlSerializer
import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.util.xmlb.annotations.Property
import com.intellij.util.xmlb.annotations.XCollection
import org.jdom.Element
import tools.automatis.aiagentdashboard.terminal.TestTerminalService
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The stored choices of the panel are kept for at most [MAX_STORED_PROJECTS] projects. The tests use the model, the two state
 * components of the application, and the text of the file that they write.
 */
class AiAgentDashboardStoredChoicesLimitTest : BasePlatformTestCase() {
    private val expansion get() = service<AiAgentDashboardExpansionState>()
    private val hidden get() = service<AiAgentDashboardHiddenProjects>()
    private val anchorPath = "/limit/anchor"

    override fun setUp() {
        super.setUp()
        TestTerminalService.install(project, testRootDisposable)
        // The two components of the application are reset when the test ends, whether it passed or not.
        Disposer.register(testRootDisposable) {
            hidden.loadState(AiAgentDashboardHiddenProjects.State())
            expansion.loadState(AiAgentDashboardExpansionState.State())
        }
        hidden.loadState(AiAgentDashboardHiddenProjects.State())
        expansion.loadState(AiAgentDashboardExpansionState.State())
    }

    // The threads of a test, in a pool of daemon threads. However the test ends, [finish] sets the flag of the cancellation first,
    // then interrupts every thread that still works and drops the tasks that have not started (`shutdownNow`), releases the latches
    // and waits for the pool to end, so no thread, no waiting operation of the model and no write to the application-level state
    // outlives the test. The interruption stays set on a thread until it blocks, so a task that is late ends at its next wait too,
    // and every wait of a task is bounded. An exception of a task that the cancellation did not cause is a failure of the test.
    private class Workers {
        private val pool = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
        private val latches = ArrayList<CountDownLatch>()
        private val cancelled = AtomicBoolean(false)
        private val failures = ConcurrentLinkedQueue<Throwable>()

        fun releasedAtEnd(latch: CountDownLatch) = latch.also { latches.add(it) }

        fun start(action: () -> Unit): Future<*> =
            pool.submit {
                try {
                    action()
                } catch (e: Throwable) {
                    if (!(cancelled.get() && e is InterruptedException)) failures.add(e)
                    throw e
                }
            }

        fun finish(): List<String> {
            cancelled.set(true)
            pool.shutdownNow()
            latches.forEach { it.countDown() }
            val ended = pool.awaitTermination(30, TimeUnit.SECONDS)
            return listOfNotNull("a thread did not end".takeUnless { ended }) + failures.map { "failed: $it" }
        }
    }

    // Waits for the task for at most [millis], and returns whether it ended. The exception of the task is thrown.
    private fun Future<*>.endsWithin(millis: Long): Boolean =
        try {
            get(millis, TimeUnit.MILLISECONDS)
            true
        } catch (e: TimeoutException) {
            false
        }

    private fun withWorkers(body: (Workers) -> Unit) {
        val workers = Workers()
        var thrown: Throwable? = null
        try {
            body(workers)
        } catch (e: Throwable) {
            thrown = e
            throw e
        } finally {
            val left = workers.finish()
            // The exception of the test is the one that is reported, and it is not hidden by what is left.
            val failed = thrown
            if (failed == null) {
                assertEquals(emptyList<String>(), left)
            } else if (left.isNotEmpty()) {
                failed.addSuppressed(AssertionError(left.toString()))
            }
        }
    }

    private fun pathOf(index: Int) = "/limit/p%03d".format(index)

    private fun terminalsOf(id: String) =
        listOf(TerminalEntry("$id-1", "a", TerminalState.RUNNING, null), TerminalEntry("$id-2", "b", TerminalState.RUNNING, null))

    // The projects that have a choice in any of the stored lists.
    private fun projectsWithChoices(): Set<String> =
        buildSet {
            addAll(expansion.projectOrder)
            addAll(expansion.collapsedProjects)
            addAll(expansion.state.terminalOrders.map { it.path })
            addAll(hidden.hiddenIds)
        }

    private fun choicesOf(id: String): List<Boolean> =
        listOf(
            id in expansion.projectOrder,
            id in expansion.collapsedProjects,
            expansion.terminalOrder(id).isNotEmpty(),
            hidden.isHidden(id),
        )

    // Opens the project and makes every kind of choice for it: its place in the order, collapsed, the order of its two terminals,
    // and hidden when [hide].
    private fun openAndChoose(
        model: AiAgentDashboardModel,
        path: String,
        hide: Boolean,
    ): NamedProject {
        val opened = NamedProject(project, path)
        model.projectOpened(opened)
        model.setTerminals(opened, terminalsOf(path))
        model.moveTerminal(path, "$path-2", "$path-1")
        model.moveProject(path, anchorPath)
        model.setProjectCollapsed(path, true)
        if (hide) model.setHidden(path, true)
        return opened
    }

    // The project that stays open and gives the others a project to be moved before. The real project of the test is not listed, so
    // that it takes no place in the order.
    private fun model(): AiAgentDashboardModel {
        val model = newTestModel(testRootDisposable)
        model.projectClosed(project)
        model.projectOpened(NamedProject(project, anchorPath))
        return model
    }

    private fun filter() = SkipDefaultValuesSerializationFilters(AiAgentDashboardExpansionState.State())

    private fun file(): String {
        val root = Element("application")
        root.addContent(
            XmlSerializer
                .serialize(hidden.state)
                .clone()
                .setName("component")
                .setAttribute("name", "AiAgentDashboardHiddenProjects"),
        )
        root.addContent(
            XmlSerializer
                .serialize(expansion.state, filter())
                .clone()
                .setName("component")
                .setAttribute("name", "AiAgentDashboardExpansion"),
        )
        return JDOMUtil.write(root)
    }

    private fun loadFile(xml: String) {
        val components = JDOMUtil.load(xml).getChildren("component").associateBy { it.getAttributeValue("name") }
        components["AiAgentDashboardHiddenProjects"]?.let {
            hidden.loadState(XmlSerializer.deserialize(it, AiAgentDashboardHiddenProjects.State::class.java))
        }
        components["AiAgentDashboardExpansion"]?.let {
            expansion.loadState(XmlSerializer.deserialize(it, AiAgentDashboardExpansionState.State::class.java))
        }
    }

    fun testTheNumberOfProjectsWithChoicesHoldsTheLimitAfterManyProjectsWereOpenedAndClosed() {
        val model = model()

        for (index in 0 until MAX_STORED_PROJECTS + 30) {
            model.projectClosed(openAndChoose(model, pathOf(index), hide = index % 3 == 0))
            assertTrue("after project $index", projectsWithChoices().size <= MAX_STORED_PROJECTS)
        }

        // The anchor is open, so it stays, and the 199 projects that were used last keep every choice.
        assertEquals(MAX_STORED_PROJECTS, projectsWithChoices().size)
        val kept = (31 until MAX_STORED_PROJECTS + 30).map(::pathOf)
        assertEquals(kept.toSet() + anchorPath, projectsWithChoices())
        for ((index, id) in kept.withIndex()) {
            assertEquals(id, listOf(true, true, true, (index + 31) % 3 == 0), choicesOf(id))
        }
    }

    fun testAllTheChoicesOfAForgottenProjectGoTogether() {
        val model = model()
        for (index in 0 until MAX_STORED_PROJECTS + 5) model.projectClosed(openAndChoose(model, pathOf(index), hide = true))

        for (index in 0 until 6) assertEquals(pathOf(index), listOf(false, false, false, false), choicesOf(pathOf(index)))
        assertEquals(listOf(true, true, true, true), choicesOf(pathOf(6)))
        assertEquals(1, expansion.state.recent.count { it.path == pathOf(6) })
        assertTrue(expansion.state.recent.none { it.path == pathOf(0) })
    }

    fun testTheProjectThatWasOpenedLeastRecentlyGoesFirstAndOpeningAProjectAgainKeepsIt() {
        val model = model()
        for (index in 0 until MAX_STORED_PROJECTS - 1) model.projectClosed(openAndChoose(model, pathOf(index), hide = false))
        assertEquals(MAX_STORED_PROJECTS, projectsWithChoices().size)

        model.projectClosed(NamedProject(project, pathOf(0)).also(model::projectOpened))
        model.projectClosed(openAndChoose(model, pathOf(MAX_STORED_PROJECTS), hide = false))

        assertEquals(MAX_STORED_PROJECTS, projectsWithChoices().size)
        assertEquals(listOf(true, true, true, false), choicesOf(pathOf(0)))
        assertEquals(listOf(false, false, false, false), choicesOf(pathOf(1)))
        assertEquals(listOf(true, true, true, false), choicesOf(pathOf(2)))
    }

    fun testAnOpenProjectIsNeverForgottenWhateverTheCount() {
        val model = model()
        val first = openAndChoose(model, pathOf(0), hide = true)
        val others = (1 until MAX_STORED_PROJECTS + 20).map { openAndChoose(model, pathOf(it), hide = false) }

        // Every one of them is open: none is forgotten, though the count is above the limit.
        assertEquals(MAX_STORED_PROJECTS + 21, projectsWithChoices().size)
        assertEquals(listOf(true, true, true, true), choicesOf(pathOf(0)))

        // The first one is the oldest, and it is the first that goes when it is closed and another project opens. Only the two
        // that are closed can go, so the count stays above the limit.
        model.projectClosed(first)
        model.projectClosed(others[0])
        openAndChoose(model, pathOf(MAX_STORED_PROJECTS + 20), hide = false)
        assertEquals(listOf(false, false, false, false), choicesOf(pathOf(0)))
        assertEquals(listOf(false, false, false, false), choicesOf(pathOf(1)))
        assertEquals(MAX_STORED_PROJECTS + 20, projectsWithChoices().size)
    }

    fun testAProjectThatIsOpenInTheIdeButNotListedYetIsNotForgotten() {
        // The real project of the test is open in the platform and not yet in the model when the model is made.
        val id = AiAgentDashboardModel.idOf(project)
        expansion.setProjectCollapsed(id, true)
        for (index in 0 until MAX_STORED_PROJECTS + 10) expansion.setProjectCollapsed(pathOf(index), true)

        newTestModel(testRootDisposable)

        assertEquals(MAX_STORED_PROJECTS, projectsWithChoices().size)
        assertTrue(id in expansion.collapsedProjects)
    }

    fun testTheVisibleOrderOfProjectsAndTerminalsIsNotChangedByForgettingProjects() {
        val model = model()
        val a = openAndChoose(model, "/limit/a", hide = false)
        openAndChoose(model, "/limit/b", hide = false)
        openAndChoose(model, "/limit/c", hide = true)
        model.moveProject("/limit/b", "/limit/a")
        model.setTerminals(
            a,
            terminalsOf("/limit/a") + TerminalEntry("/limit/a-3", "c", TerminalState.RUNNING, null),
        )
        model.moveTerminal("/limit/a", "/limit/a-3", "/limit/a-2")
        val before = model.projects.value
        val orderBefore = expansion.projectOrder.filter { it in setOf("/limit/a", "/limit/b", "/limit/anchor") }

        for (index in 0 until MAX_STORED_PROJECTS + 40) model.projectClosed(openAndChoose(model, pathOf(index), hide = index % 2 == 0))

        assertEquals(before, model.projects.value)
        assertEquals(orderBefore, expansion.projectOrder.filter { it in setOf("/limit/a", "/limit/b", "/limit/anchor") })
        assertEquals(
            setOf("/limit/a", "/limit/b", "/limit/c"),
            model.projects.value
                .map { it.id }
                .toSet() - anchorPath - AiAgentDashboardModel.idOf(project),
        )
        assertEquals(listOf(true, true, true, false), choicesOf("/limit/b"))
        assertEquals(listOf(true, true, true, true), choicesOf("/limit/c"))
    }

    fun testTheChoicesOfTheProjectsThatAreUsedKeepAcrossASaveAndALoad() {
        val model = model()
        for (index in 0 until MAX_STORED_PROJECTS + 15) model.projectClosed(openAndChoose(model, pathOf(index), hide = index % 4 == 0))
        val storedBefore = projectsWithChoices()
        val orderBefore = expansion.projectOrder
        val namesBefore = (16 until MAX_STORED_PROJECTS + 15).associate { pathOf(it) to expansion.terminalOrder(pathOf(it)) }
        val xml = file()

        hidden.loadState(AiAgentDashboardHiddenProjects.State())
        expansion.loadState(AiAgentDashboardExpansionState.State())
        loadFile(xml)

        assertEquals(storedBefore, projectsWithChoices())
        assertEquals(orderBefore, expansion.projectOrder)
        assertEquals(namesBefore, namesBefore.keys.associateWith { expansion.terminalOrder(it) })
        assertEquals(setOf(anchorPath) + (16 until MAX_STORED_PROJECTS + 15).map(::pathOf), storedBefore)
        val restarted = newTestModel(testRootDisposable)
        assertEquals(storedBefore, projectsWithChoices())
        assertEquals(orderBefore, expansion.projectOrder)
        assertNotNull(restarted)
    }

    fun testTheRecencySurvivesARestartSoTheProjectUsedLeastRecentlyGoesFirstAfterIt() {
        val model = model()
        for (index in 0 until MAX_STORED_PROJECTS - 1) model.projectClosed(openAndChoose(model, pathOf(index), hide = false))
        model.projectClosed(NamedProject(project, pathOf(0)).also(model::projectOpened))
        val xml = file()

        hidden.loadState(AiAgentDashboardHiddenProjects.State())
        expansion.loadState(AiAgentDashboardExpansionState.State())
        loadFile(xml)
        val restarted = model()
        restarted.projectClosed(openAndChoose(restarted, pathOf(MAX_STORED_PROJECTS), hide = false))

        assertEquals(listOf(true, true, true, false), choicesOf(pathOf(0)))
        assertEquals(listOf(false, false, false, false), choicesOf(pathOf(1)))
    }

    fun testAFileOfAnEarlierVersionAboveTheLimitLoadsAndIsCutToTheLastProjectsOfItsListsWithoutLosingAnOpenProject() {
        val openId = AiAgentDashboardModel.idOf(project)
        val orderedIds = listOf(openId) + (0 until 300).map(::pathOf)
        val hiddenIds = (0 until 20).map { "/limit/h%02d".format(it) }
        val collapsedIds = (0 until 20).map { "/limit/c%02d".format(it) }
        val terminalIds = (0 until 10).map { "/limit/t%02d".format(it) }
        val xml =
            "<application><component name=\"AiAgentDashboardHiddenProjects\">" +
                hiddenIds.joinToString("") { "<project path=\"$it\" />" } +
                "<project escapedPath=\"/limit/h\\u0001x\" /></component>" +
                "<component name=\"AiAgentDashboardExpansion\" focusMode=\"true\">" +
                orderedIds.joinToString("") { "<ordered path=\"$it\" />" } +
                collapsedIds.joinToString("") { "<collapsed path=\"$it\" />" } +
                terminalIds.joinToString("") { "<terminals path=\"$it\"><terminal name=\"zsh\" /></terminals>" } +
                "<terminals escapedPath=\"/limit/t\\u0001x\"><terminal name=\"zsh\" /></terminals>" +
                "</component></application>"

        loadFile(xml)
        assertEquals(1 + 300 + 21 + 20 + 11, projectsWithChoices().size)
        newTestModel(testRootDisposable)

        // The open project, then the last ones of the sequence: the order, the hidden, the collapsed, the terminals.
        val sequence =
            (orderedIds + hiddenIds + "/limit/h\u0001x" + collapsedIds + terminalIds + "/limit/t\u0001x").filterNot { it == openId }
        assertEquals(setOf(openId) + sequence.takeLast(MAX_STORED_PROJECTS - 1), projectsWithChoices())
        assertTrue(hidden.isHidden("/limit/h\u0001x"))
        assertEquals(listOf("zsh"), expansion.terminalOrder("/limit/t\u0001x"))
        assertTrue(expansion.focusMode)
        assertEquals(orderedIds.filter { it in projectsWithChoices() }, expansion.projectOrder)
    }

    fun testAFileOfAnEarlierVersionAtOrBelowTheLimitIsNotChanged() {
        val xml =
            "<application><component name=\"AiAgentDashboardHiddenProjects\"><project path=\"/h\" /></component>" +
                "<component name=\"AiAgentDashboardExpansion\"><collapsed path=\"/c\" />" +
                "<ordered path=\"/o2\" /><ordered path=\"/o1\" />" +
                "<terminals path=\"/o1\"><terminal name=\"zsh\" /></terminals></component></application>"
        loadFile(xml)

        newTestModel(testRootDisposable)

        assertEquals(setOf("/h", "/c", "/o1", "/o2"), projectsWithChoices())
        assertEquals(listOf("/o2", "/o1"), expansion.projectOrder)
        assertEquals(
            setOf("/h", "/c", "/o1", "/o2"),
            projectsWithChoices() + expansion.state.recent.map { it.path } - AiAgentDashboardModel.idOf(project),
        )
    }

    fun testAProjectWithAnIdThatXmlCannotHoldKeepsItsChoicesAndItsRecencyAcrossASaveAndALoad() {
        val model = model()
        val id = "/limit/x\u0001y"
        model.projectClosed(openAndChoose(model, id, hide = true))
        model.projectClosed(openAndChoose(model, "/limit/plain", hide = false))
        val xml = file()

        hidden.loadState(AiAgentDashboardHiddenProjects.State())
        expansion.loadState(AiAgentDashboardExpansionState.State())
        loadFile(xml)

        assertEquals(listOf(true, true, true, true), choicesOf(id))
        assertEquals(
            listOf(id, "/limit/plain"),
            expansion.state.recent
                .map { it.path }
                .filter { it == id || it == "/limit/plain" },
        )
        assertTrue(xml.contains("<recent escapedPath=\"/limit/x\\u0001y\" />"))
        assertTrue(xml.contains("<recent path=\"/limit/plain\" />"))
    }

    // The stand-in of the state of the previous version: the same lists, without the recency.
    private data class PreviousState(
        @get:Attribute
        var hiddenGroupExpanded: Boolean = false,
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var collapsed: List<AiAgentDashboardExpansionState.CollapsedProject> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var order: List<AiAgentDashboardExpansionState.OrderedProject> = emptyList(),
        @get:Property(surroundWithTag = false)
        @get:XCollection
        var terminalOrders: List<AiAgentDashboardExpansionState.OrderedTerminals> = emptyList(),
    )

    fun testAFileOfThisVersionLoadsInThePreviousVersionWithEveryChoiceItKnows() {
        val model = model()
        model.projectClosed(openAndChoose(model, "/limit/one", hide = false))
        model.projectClosed(openAndChoose(model, "/limit/two", hide = false))
        val element = XmlSerializer.serialize(expansion.state, filter())
        assertTrue(element.getChildren("recent").isNotEmpty())

        val previous = XmlSerializer.deserialize(element, PreviousState::class.java)

        assertEquals(listOf("/limit/one", "/limit/two"), previous.collapsed.map { it.path })
        assertEquals(expansion.projectOrder, previous.order.map { it.path })
        assertEquals(listOf("/limit/one", "/limit/two"), previous.terminalOrders.map { it.path })
    }

    fun testTheRecencyOfAClosedProjectWithoutChoicesIsDropped() {
        val model = model()
        val plain = NamedProject(project, "/limit/plain")
        model.projectOpened(plain)
        model.projectClosed(plain)
        model.projectClosed(openAndChoose(model, "/limit/chosen", hide = false))
        model.projectOpened(NamedProject(project, "/limit/other"))

        // The opening of the next project drops the closed project that has no choice, and keeps the one that has.
        assertTrue(expansion.state.recent.none { it.path == "/limit/plain" })
        assertTrue(expansion.state.recent.any { it.path == "/limit/chosen" })
    }

    // A project of the test whose name blocks until it is released: the model asks for the name before it takes its lock, so the
    // project is being opened, and is not listed.
    private class SlowProject(
        private val delegate: Project,
        private val path: String,
        private val asked: CountDownLatch,
        private val release: CountDownLatch,
    ) : Project by delegate {
        override fun getBasePath(): String = path

        override fun getName(): String {
            asked.countDown()
            release.await(30, TimeUnit.SECONDS)
            return path.substringAfterLast('/')
        }

        override fun isOpen(): Boolean = true

        override fun isDisposed(): Boolean = false
    }

    fun testAProjectThatIsBeingOpenedIsNotForgottenByTheLimitThatAnotherThreadRuns() =
        withWorkers { workers ->
            val opening = "/limit/opening"
            expansion.setProjectCollapsed(opening, true)
            hidden.setHidden(opening, true)
            val model = model()
            for (index in 0 until MAX_STORED_PROJECTS - 2) model.projectClosed(openAndChoose(model, pathOf(index), hide = false))
            assertEquals(MAX_STORED_PROJECTS, projectsWithChoices().size)
            val asked = CountDownLatch(1)
            val release = workers.releasedAtEnd(CountDownLatch(1))
            val opener = workers.start { model.projectOpened(SlowProject(project, opening, asked, release)) }
            assertTrue(asked.await(30, TimeUnit.SECONDS))

            // The opening project has the oldest choices and is listed nowhere yet: the project that goes is the next oldest.
            model.projectClosed(openAndChoose(model, "/limit/new", hide = false))
            release.countDown()
            assertTrue(opener.endsWithin(30_000))

            assertEquals(listOf(false, true, false, true), choicesOf(opening))
            assertEquals(listOf(false, false, false, false), choicesOf(pathOf(0)))
            assertEquals(MAX_STORED_PROJECTS, projectsWithChoices().size)
            assertTrue(model.projects.value.any { it.id == opening && it.hidden })
        }

    // The operations that read a stored list, change it, and publish it take the lock of the limit for the whole step. One thread
    // holds the lock inside a move of a terminal, and each of the others must wait for it.
    fun testEveryOperationThatPublishesAStoredChoiceWaitsForTheLockOfTheLimit() =
        withWorkers { workers ->
            val model = model()
            val shown = openAndChoose(model, "/limit/shown", hide = false)
            model.setTerminals(shown, terminalsOf("/limit/shown") + TerminalEntry("/limit/shown-3", "c", TerminalState.RUNNING, null))
            val inside = CountDownLatch(1)
            val release = workers.releasedAtEnd(CountDownLatch(1))
            model.storeTerminalOrder = { _, _ ->
                inside.countDown()
                release.await(30, TimeUnit.SECONDS)
            }
            val holder = workers.start { model.moveTerminal("/limit/shown", "/limit/shown-3", "/limit/shown-1") }
            assertTrue(inside.await(30, TimeUnit.SECONDS))
            val waiting =
                listOf(
                    workers.start { model.setProjectCollapsed("/limit/shown", false) },
                    workers.start { model.setProjectCollapsed("/limit/other", true) },
                    workers.start { model.setHidden("/limit/other", true) },
                    workers.start { model.moveProject("/limit/shown", "/limit/anchor") },
                    workers.start { model.projectOpened(NamedProject(project, "/limit/late")) },
                )

            assertTrue(waiting.none { it.endsWithin(300) })
            assertTrue(expansion.collapsedProjects.contains("/limit/shown"))
            release.countDown()
            assertTrue((waiting + holder).all { it.endsWithin(30_000) })

            assertEquals(
                setOf("/limit/other"),
                model.collapsedProjects.value
                    .filter { it == "/limit/other" || it == "/limit/shown" }
                    .toSet(),
            )
        }

    // A project that was forgotten never comes back in the published collapsed ids, whatever a collapse that runs at the same time
    // had read before. In each round the thread of the project activity opens a project, which forgets one, while the threads of the
    // panel collapse and expand their own projects: every thread does one call, all start together, and the published ids must be the
    // stored ones when the round is over, so no call published a snapshot that it read before the project was forgotten.
    fun testACollapseThatRunsWhileAProjectIsForgottenNeverPublishesTheForgottenProjectAgain() =
        withWorkers { workers ->
            val model = model()
            val togglers = 4
            repeat(togglers) { openAndChoose(model, "/limit/toggled$it", hide = false) }
            (0 until 120).forEach { openAndChoose(model, "/limit/open%03d".format(it), hide = false) }
            (0 until MAX_STORED_PROJECTS).forEach { expansion.setProjectCollapsed("/limit/seed%03d".format(it), true) }
            val rounds = 2500
            val mismatches = ArrayList<Int>()

            // In each round the tasks wait for the same latch, which opens when the test thread starts to open a project.
            for (round in 0 until rounds) {
                val go = CountDownLatch(1)
                val calls =
                    (0 until togglers).map { index ->
                        workers.start {
                            assertTrue(go.await(30, TimeUnit.SECONDS))
                            model.setProjectCollapsed("/limit/toggled$index", round % 2 == 0)
                        }
                    }
                go.countDown()
                val opened = openAndChoose(model, "/limit/z%04d".format(round), hide = false)
                calls.forEach { it.get(30, TimeUnit.SECONDS) }
                if (model.collapsedProjects.value != expansion.collapsedProjects) mismatches.add(round)
                model.projectClosed(opened)
            }

            assertEquals(emptyList<Int>(), mismatches)
        }

    fun testTheRecencyListDoesNotGrowWithProjectsThatHaveNoChoices() {
        val model = model()

        for (index in 0 until 300) {
            val plain = NamedProject(project, pathOf(index))
            model.projectOpened(plain)
            model.projectClosed(plain)
        }

        // The projects that are open (the anchor and the real project of the test) and the last closed project, which stays until
        // the next one opens.
        assertEquals(
            setOf(anchorPath, AiAgentDashboardModel.idOf(project), pathOf(299)),
            expansion.state.recent
                .map { it.path }
                .toSet(),
        )
        assertEquals(3, expansion.state.recent.size)
    }

    fun testTheLimitWritesNothingWhenNothingHasToChangeAlsoForAFileOfAnEarlierVersion() {
        loadFile(
            "<application><component name=\"AiAgentDashboardHiddenProjects\"><project path=\"/h\" /></component>" +
                "<component name=\"AiAgentDashboardExpansion\"><collapsed path=\"/c\" /><ordered path=\"/o\" /></component></application>",
        )
        val before = expansion.stateModificationCount
        val hiddenBefore = hidden.stateModificationCount

        assertEquals(emptySet<String>(), expansion.limitProjects(emptySet(), hidden.hiddenIds))
        hidden.forget(emptySet())

        assertEquals(before, expansion.stateModificationCount)
        assertEquals(hiddenBefore, hidden.stateModificationCount)
    }
}
