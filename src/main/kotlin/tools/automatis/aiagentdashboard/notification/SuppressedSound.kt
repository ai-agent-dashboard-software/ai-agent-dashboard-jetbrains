package tools.automatis.aiagentdashboard.notification

import com.intellij.openapi.diagnostic.logger

/**
 * The sound that stands in for a balloon that the Queue holds back. The seam of the notifier, so that a test counts the calls and no sound is played.
 */
internal fun interface SuppressedSound {
    /** Plays the sound of the notification, once, for one terminal that would have notified. Never throws. */
    fun play()

    companion object {
        /** No sound. */
        val None = SuppressedSound {}
    }
}

/**
 * The sound that the IDE would play for the balloon of the group [groupId], when the user chose "Play sound" for it
 * (Settings | Appearance & Behavior | Notifications, see [GroupSound]); nothing when the choice is off or cannot be read.
 *
 * The IDE has no public call that plays the sound of a notification without showing it. The choice of the group only decides whether a sound plays;
 * which one plays is the sound of the running IDE for its balloon, see [QueueSoundPlayer].
 *
 * @param soundOn the choice of the group: true when "Play sound" is on, null when this IDE gives no such choice
 * @param beep plays the sound of the running IDE for its balloon
 */
internal class IdeSuppressedSound(
    private val soundOn: () -> Boolean?,
    private val beep: () -> Unit,
) : SuppressedSound {
    constructor(groupId: String, beep: () -> Unit) : this({ GroupSound.isOn(groupId) }, beep)

    override fun play() {
        try {
            if (soundOn() == true) beep()
        } catch (e: Exception) {
            LOG.warn("The sound of a notification that the Queue holds back failed", e)
        }
    }

    private companion object {
        val LOG = logger<IdeSuppressedSound>()
    }
}
