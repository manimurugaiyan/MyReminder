package com.example.myreminder

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Receives every posted notification (once the user grants Notification access)
 * and hands it to the rule engine. It also notices when one of this app's own reminder
 * alerts is removed (for example swiped away on the watch) so the repeats stop at once.
 */
class NotificationRuleService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        try {
            NotificationRuleEngine.handle(applicationContext, sbn)
        } catch (e: Exception) {
            // Keep the listener alive, but leave a trace in the rule activity log.
            RuleLog.record(
                applicationContext,
                "(listener)",
                sbn.packageName ?: "",
                "",
                RuleLog.ERROR,
                e.localizedMessage ?: "Unexpected error while reading a notification"
            )
        }
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: NotificationListenerService.RankingMap?,
        reason: Int
    ) {
        if (sbn == null || sbn.packageName != applicationContext.packageName) return
        val removedByPerson = reason == NotificationListenerService.REASON_CANCEL ||
            reason == NotificationListenerService.REASON_CANCEL_ALL ||
            reason == NotificationListenerService.REASON_LISTENER_CANCEL ||
            reason == NotificationListenerService.REASON_LISTENER_CANCEL_ALL
        if (!removedByPerson) return
        try {
            AlarmScheduler.handleAlertRemoved(
                applicationContext,
                AlarmScheduler.reminderIdFromNotificationId(sbn.id),
                reason
            )
        } catch (_: Exception) {
        }
    }
}
