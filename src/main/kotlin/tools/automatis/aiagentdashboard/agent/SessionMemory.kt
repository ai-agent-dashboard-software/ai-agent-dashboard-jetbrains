package tools.automatis.aiagentdashboard.agent

/**
 * What the tracker knows of the session file of one Claude Code process: the newest usable result of a read, and the attempts that
 * failed after it. It belongs to the process and is dropped with it. It is not thread-safe: the tracker uses it under its lock.
 *
 * Two things are kept apart. The ORDER of usable results is by marker, see [ReadMarkers]: the newest usable result wins, whatever the
 * order in which the results arrive, and a failed attempt never moves the marker that usable results are compared with, so it cannot
 * discard a usable result that began before it. The COUNT of failed attempts is of those later than the newest usable result: after
 * [UNCONFIRMED_READS_THAT_EXPIRE_SHELL] of them the status `shell` is no longer shown, because nothing confirms any more that the
 * shell runs, and one failed attempt, as when the file is being rewritten, keeps it. The statuses that ask, and the one that
 * [fallBackToAsking] sets, are not dropped by this.
 *
 * - A decision that only a read after some moment may make (the end of a turn, which waits for the settling delay) asks
 *   [statusSince] for the status of a read that began after that moment, and a status that is older does not answer it, however
 *   fresh the cache is otherwise. The failures hide the clock and do not change how a turn ended: [statusSince] answers with the
 *   usable result as it is, and only [status], which chooses between the clock and the plain idle icon, applies the expiry.
 * - [forget] and [fallBackToAsking] set a floor under every marker that has been taken: an outcome at or below it is dropped. The first
 *   because the harness works again and an earlier read says nothing about the end of that work, the second because the end is decided
 *   and an earlier read cannot undo it.
 *
 * Whether the status is UNAVAILABLE is told apart from the status itself: a session that gave a usable result once and whose last
 * [UNAVAILABLE_AFTER_FAILED_READS] attempts since the newest usable result all failed, see [statusUnavailable]. The count is of the
 * attempts later than the newest usable result, by marker, and the floor of [forget] and [fallBackToAsking] does not touch it: a harness
 * that works again, or an end that fell back to a question, says nothing of whether the file can be read. Only a usable result clears it.
 * The status that is kept does not change by it: the row keeps what it shows, and only says that nothing confirms it.
 *
 * The [sessionId] is kept apart from all of this: it is the id in the newest usable result, ordered by marker alone, and neither the
 * floor nor [forget] touch it, because the id says nothing of a turn. A usable result replaces it, also with no id, so the last value
 * that a read gave wins, and a failed attempt changes nothing.
 *
 * The id says nothing of a conversation either. Claude Code names its session when it starts and keeps no transcript before the first
 * message, so `claude --resume <id>` of a session that never had a turn says that it found no conversation. [markTurn] notes that the
 * harness worked in the session that the memory holds, and [hasConversation] tells whether the present id is the one of such a session. The
 * id that a read gives after another one (`/clear`, `/resume`) is not, until the harness works in it.
 */
internal class SessionMemory {
    /** A status and the marker of the read that gave it, or of the moment that the fallback set it. */
    private class Known(
        val status: SessionStatus,
        val marker: Long,
    )

    private var known: Known? = null
    private var floor = 0L
    private var sessionIdMarker = 0L

    // The id of the session in which the harness worked, and whether it worked before any id was read, so that the first id read after it is
    // the one of that session.
    private var conversationId: String? = null
    private var workedBeforeAnId = false

    /** The session id that the newest usable result gave, or null when that result had none or no read was usable yet. */
    var sessionId: String? = null
        private set

    /** Whether the harness worked in the session that [sessionId] names, which is whether the session has a conversation to resume. */
    val hasConversation: Boolean get() = sessionId != null && sessionId == conversationId

    /** The harness works now: the session that the memory holds has a conversation, or the first id that is read next names it. */
    fun markTurn() {
        val id = sessionId
        if (id != null) conversationId = id else workedBeforeAnId = true
    }

    // The markers of the latest failed attempts that are later than the newest usable result, oldest first; two are enough.
    private val failed = ArrayDeque<Long>()

    // The markers of the failed attempts that are later than the newest usable result, oldest first, at most the limit of the warning.
    // Unlike [failed], neither the floor nor a new turn drops them.
    private val unusable = ArrayDeque<Long>()
    private var usableSeen = false

    /**
     * Whether the status of the session is unavailable: a usable result was read once, and the last [UNAVAILABLE_AFTER_FAILED_READS]
     * attempts after the newest one all failed. A session that never gave a usable result is not unavailable: a file that is not there
     * yet is not a lost status.
     */
    val statusUnavailable: Boolean get() = usableSeen && unusable.size >= UNAVAILABLE_AFTER_FAILED_READS

    /** The status that the newest usable result gave, unless it is a `shell` that later attempts have failed to confirm. */
    val status: SessionStatus?
        get() = known?.status?.takeUnless { it == SessionStatus.SHELL && failed.size >= UNCONFIRMED_READS_THAT_EXPIRE_SHELL }

    /** Applies the [outcome] of an attempt: a usable result if it is newer than the newest one, a failed attempt if it is newer too. */
    fun finishRead(outcome: ReadResult) {
        if (outcome.status != null && outcome.marker > sessionIdMarker) {
            sessionIdMarker = outcome.marker
            sessionId = outcome.sessionId
            if (workedBeforeAnId && outcome.sessionId != null) {
                conversationId = outcome.sessionId
                workedBeforeAnId = false
            }
        }
        countForUnavailable(outcome)
        val newest = known?.marker ?: 0L
        if (outcome.marker <= maxOf(floor, newest)) return
        val status = outcome.status
        if (status != null) {
            known = Known(status, outcome.marker)
            failed.removeAll { it < outcome.marker }
        } else {
            val at = failed.indexOfFirst { it > outcome.marker }.let { if (it < 0) failed.size else it }
            failed.add(at, outcome.marker)
            while (failed.size > UNCONFIRMED_READS_THAT_EXPIRE_SHELL) failed.removeFirst()
        }
    }

    // A usable result clears the failed attempts that are older than it; a failed attempt counts only if it is newer than the newest usable result.
    private fun countForUnavailable(outcome: ReadResult) {
        if (outcome.status != null) {
            usableSeen = true
            unusable.removeAll { it < outcome.marker }
            return
        }
        if (outcome.marker <= sessionIdMarker) return
        val at = unusable.indexOfFirst { it > outcome.marker }.let { if (it < 0) unusable.size else it }
        unusable.add(at, outcome.marker)
        while (unusable.size > UNAVAILABLE_AFTER_FAILED_READS) unusable.removeFirst()
    }

    /**
     * The status that a read that began after [floor], a marker that [ReadMarkers.latest] gave, or later gave, or null when none did. A
     * pending end is decided only by it: a status that a read gave before the settling delay says nothing about whether the turn
     * ended in a question.
     */
    fun statusSince(floor: Long): SessionStatus? = known?.takeIf { it.marker > floor }?.status

    /** The end of a turn without a usable settled read is a question, so far as anything can tell: see the rule of the tracker. */
    fun fallBackToAsking() {
        floor = ReadMarkers.latest()
        failed.clear()
        known = Known(SessionStatus.ASKS, floor)
    }

    /** Drops what is known and every attempt that has begun, because the harness works again. */
    fun forget() {
        floor = ReadMarkers.latest()
        failed.clear()
        known = null
    }

    companion object {
        /** How many failed attempts after the newest usable result it takes to drop the status `shell`. */
        const val UNCONFIRMED_READS_THAT_EXPIRE_SHELL = 2

        /**
         * How many failed attempts in a row after a usable result make the status unavailable. The tracker reads the file every detection
         * period (3 seconds) while the agent does not work, so it is about 9 seconds after the last usable read.
         */
        const val UNAVAILABLE_AFTER_FAILED_READS = 3
    }
}
