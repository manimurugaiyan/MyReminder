package com.example.myreminder

object WearAlertProtocol {
    const val PATH_ALERT_TRIGGER = "/myreminder/alert/trigger"
    const val PATH_ALERT_DISMISS = "/myreminder/alert/dismiss"
    const val PATH_ALERT_COMPLETE = "/myreminder/alert/complete"
    const val PATH_ALERT_SNOOZE = "/myreminder/alert/snooze"
    const val PATH_ALERT_DELETE = "/myreminder/alert/delete"

    const val KEY_ALERT_ID = "alert_id"
    const val KEY_TITLE = "title"
    const val KEY_REPEAT_MS = "repeat_ms"
    const val KEY_SNOOZE_MS = "snooze_ms"
}
