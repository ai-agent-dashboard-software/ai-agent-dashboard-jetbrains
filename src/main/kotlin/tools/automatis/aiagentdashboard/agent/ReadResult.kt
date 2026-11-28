package tools.automatis.aiagentdashboard.agent

import java.util.concurrent.atomic.AtomicLong

/**
 * What one attempt to read a session file gave, and the [marker] that puts it in order with every other attempt: the [status], or
 * null when there is none, because the file was not usable or because no read gave a result in time, and the [sessionId] of a usable
 * file, or null when the file has no valid one. A result without a status has no id. Every outcome has a marker, and a later marker
 * means a later attempt: the worker takes it when it begins the read, and a caller that gives up takes it at the moment it gives up.
 */
class ReadResult(
    val marker: Long,
    val status: SessionStatus?,
    val sessionId: String? = null,
)

/**
 * The one source of the markers of the attempts, for all the readers of the application, so that two markers are never equal and never
 * cross.
 */
internal object ReadMarkers {
    private val last = AtomicLong()

    /** The marker of an attempt that begins, or ends in vain, now. */
    fun next(): Long = last.incrementAndGet()

    /** The marker of the last attempt: an attempt that begins after this call has a greater marker. */
    fun latest(): Long = last.get()
}
