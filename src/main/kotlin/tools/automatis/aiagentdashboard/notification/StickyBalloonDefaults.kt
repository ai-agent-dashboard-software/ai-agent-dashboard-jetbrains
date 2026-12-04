package tools.automatis.aiagentdashboard.notification

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationDisplayType
import com.intellij.notification.NotificationsConfiguration

/**
 * The groups whose balloon waits for the user: the notification that an agent asks or has finished, and the offer to restore the agents. They are
 * declared in `plugin.xml` as `STICKY_BALLOON`, which the platform does not fade out after 10 seconds but after 300 seconds of use of the IDE.
 */
internal val STICKY_GROUP_IDS = listOf(NOTIFICATION_GROUP_ID, RESTORE_NOTIFICATION_GROUP_ID)

/**
 * Brings the saved settings of the groups in [STICKY_GROUP_IDS] to the sticky balloon, once for each group.
 *
 * The platform saves the settings of a group only when they differ from the default of the group, and it does not save the type `BALLOON`
 * at all, so a saved entry that was made while the default was `BALLOON` (the user turned on "Play sound", or turned off the log) loads as
 * `BALLOON`, and the new default of `plugin.xml` does not reach it. The user did not choose that type: at that time it was the default.
 * Such an entry gets the type `STICKY_BALLOON` here, with its other choices (log, sound) unchanged. A type that the user chose, which is
 * "No popup", "Tool window" or the sticky balloon, is kept, and so is a balloon that the user chooses after this ran: the group is marked,
 * and it is not changed again.
 */
internal object StickyBalloonDefaults {
    /** The key of the mark that tells that the saved settings of the group [groupId] were looked at. */
    fun migratedKey(groupId: String) = "aiAgentDashboard.stickyBalloon.migrated.$groupId"

    fun migrate(
        configuration: NotificationsConfiguration = NotificationsConfiguration.getNotificationsConfiguration(),
        properties: PropertiesComponent = PropertiesComponent.getInstance(),
    ) {
        for (id in STICKY_GROUP_IDS) {
            if (properties.getBoolean(migratedKey(id), false)) continue
            if (configuration.getDisplayType(id) == NotificationDisplayType.BALLOON) {
                // setDisplayType changes only the type: the log and the sound stay as the user set them.
                configuration.setDisplayType(id, NotificationDisplayType.STICKY_BALLOON)
            }
            properties.setValue(migratedKey(id), true, false)
        }
    }
}
