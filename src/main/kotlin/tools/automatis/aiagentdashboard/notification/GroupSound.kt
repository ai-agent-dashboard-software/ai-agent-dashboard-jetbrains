package tools.automatis.aiagentdashboard.notification

import com.intellij.notification.impl.NotificationsConfigurationImpl

/**
 * The "Play sound" choice of the IDE for one notification group (Settings | Appearance & Behavior | Notifications). The plugin keeps no copy
 * of it: it reads the IDE setting at each call and writes the IDE setting, so the page of the IDE and the menu of the panel always agree.
 *
 * The public [com.intellij.notification.NotificationsConfiguration] has no getter or setter of the sound (its `changeSettings` takes the
 * choice "read aloud" of the screen readers), so this uses the settings of the group from `NotificationsConfigurationImpl`, which are
 * not marked as internal API; the plugin verifier is the check of that. They are not documented API either, so an IDE that lacks a class or a method
 * of them (a [LinkageError]) makes [isOn] and [set] answer null and false instead of failing, and the menu hides its item.
 */
internal object GroupSound {
    /** The two calls of the IDE; the tests replace it to play an IDE that lacks them. */
    internal interface Access {
        fun isPlaySound(groupId: String): Boolean

        fun setPlaySound(
            groupId: String,
            on: Boolean,
        )
    }

    private object Ide : Access {
        override fun isPlaySound(groupId: String): Boolean = NotificationsConfigurationImpl.getSettings(groupId).isPlaySound

        override fun setPlaySound(
            groupId: String,
            on: Boolean,
        ) {
            val changed = NotificationsConfigurationImpl.getSettings(groupId).withPlaySound(on)
            NotificationsConfigurationImpl.getInstanceImpl().changeSettings(changed)
        }
    }

    internal var access: Access = Ide

    /** The sound of the group, or null when this IDE has no such setting that the plugin can read. */
    fun isOn(groupId: String): Boolean? =
        try {
            access.isPlaySound(groupId)
        } catch (_: LinkageError) {
            null
        }

    /** Sets the sound of the group and keeps its other choices (the type of the balloon, the log, the screen reader) as they are. */
    fun set(
        groupId: String,
        on: Boolean,
    ): Boolean =
        try {
            access.setPlaySound(groupId, on)
            true
        } catch (_: LinkageError) {
            false
        }
}
