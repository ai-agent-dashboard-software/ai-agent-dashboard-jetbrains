package tools.automatis.aiagentdashboard.window

/**
 * The panel of one project window, as far as [PanelSync] needs it. Every member is called on the event dispatch thread.
 */
internal interface PanelView {
    /** Whether the panel is shown, or null while the tool window is not registered in the project yet. */
    val visible: Boolean?

    /** Whether the panel is docked and pinned. A floating, windowed, sliding or unpinned panel is the user's own business in that window. */
    val docked: Boolean

    /**
     * Whether "Hide All Tool Windows" is in effect in the project window, which is when the platform keeps the layout to restore later. The
     * platform sets it only after it hid every tool window, and takes it back when it restores the layout.
     */
    val hideAllActive: Boolean

    /** Whether the project is closing or disposed, or the IDE exits. The panel disappearing then says nothing about what the user wants. */
    val closing: Boolean

    /** Whether the window is in distraction-free mode or presentation mode, which hide the tool windows for their own reasons. */
    val specialMode: Boolean

    /** Shows the panel without taking the keyboard focus and without bringing the window to the front. */
    fun show()

    /** Hides the panel. */
    fun hide()
}

/**
 * Keeps the panel of all project windows of the IDE shown or hidden together: when the user shows or hides it in one window, the others follow.
 *
 * The platform tells only that something about the tool windows changed, not what the user did, so the class remembers for each window
 * whether the panel was shown when it last looked, and acts on a difference. That also makes the sync idempotent: a show or hide that the sync
 * does itself comes back as an event, finds the remembered state equal and ends there, so no window answers another in a loop.
 *
 * A change is not judged inside the event that reports it, but after it ([later]), because the platform sets some of the facts that tell the
 * user's choice apart from the platform's own after it has changed the tool windows. "Hide All Tool Windows" hides every tool window first and
 * sets [PanelView.hideAllActive] after the loop; so the check runs when the event is over. Such a hide and the restore that follows are the
 * user's wish for one window, and are not passed on, and nor is the panel that disappears with a closing project.
 *
 * Call everything on the event dispatch thread.
 *
 * @param enabled whether the user wants the sync, read at each decision, so a change on the settings page applies from the next one
 * @param later runs the check after the current event
 */
internal class PanelSync(
    private val enabled: () -> Boolean,
    private val later: (Runnable) -> Unit,
) {
    private class Entry {
        /** Whether the panel was shown when the sync last looked at the window. */
        var known = false

        /** Whether the last hide that the sync saw was part of "Hide All Tool Windows", so that the next show is its restore. */
        var hiddenByHideAll = false

        /** Whether a check is already waiting, so that a burst of events costs one check. */
        var pending = false
    }

    private val entries = LinkedHashMap<PanelView, Entry>()

    /**
     * Puts a window that has just opened under the sync. When the sync is on and other windows take part, the panel of the new window takes their
     * state, shown when any of them shows it, and the state that the IDE restored from the workspace of the project is dropped. The new window
     * is not told to the others: the sync listens to it only from here on. Alone, or with no other window that takes part, it keeps its
     * restored state. Does nothing when the tool window is not registered yet, or the window is already attached.
     */
    fun attach(view: PanelView) {
        if (entries.containsKey(view)) return
        val own = view.visible ?: return
        val entry = Entry().apply { known = own }
        if (enabled() && takesPart(view)) {
            val others = entries.keys.filter(::takesPart)
            if (others.isNotEmpty()) {
                val wanted = others.any { it.visible == true }
                entry.known = wanted
                if (wanted != own) apply(view, wanted)
            }
        }
        entries[view] = entry
    }

    /** Takes a window out of the sync, for example when its project has closed. */
    fun detach(view: PanelView) {
        entries.remove(view)
    }

    /** Tells that something changed in the tool windows of the window. The check follows after the current event, once for a burst of events. */
    fun changed(view: PanelView) {
        val entry = entries[view] ?: return
        if (entry.pending) return
        entry.pending = true
        later { check(view) }
    }

    private fun check(view: PanelView) {
        val entry = entries[view] ?: return
        entry.pending = false
        val now = view.visible ?: return
        if (now == entry.known) {
            // The hide-all state ended without the panel coming back, so a later show is the user's own.
            if (!now && !view.hideAllActive) entry.hiddenByHideAll = false
            return
        }
        entry.known = now
        val hideAll = !now && view.hideAllActive
        val restore = now && entry.hiddenByHideAll && !view.hideAllActive
        entry.hiddenByHideAll = hideAll
        if (hideAll || restore) return
        if (!enabled() || !takesPart(view) || view.specialMode) return
        broadcast(view, now)
    }

    // A window that is closing, not docked and pinned, or in "Hide All Tool Windows" is neither a source nor a target.
    private fun takesPart(view: PanelView): Boolean = view.visible != null && view.docked && !view.closing && !view.hideAllActive

    private fun broadcast(
        source: PanelView,
        shown: Boolean,
    ) {
        for ((target, entry) in entries.toList()) {
            if (target === source || !takesPart(target)) continue
            // Remembered first: the event of the change finds the state known and says nothing to the others.
            entry.known = shown
            if (target.visible != shown) apply(target, shown)
        }
    }

    private fun apply(
        view: PanelView,
        shown: Boolean,
    ) {
        if (shown) view.show() else view.hide()
    }
}
