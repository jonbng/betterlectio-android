package dk.betterlectio.android.feature.notifications

/**
 * Which bottom tab a [NotificationTarget] lives in (the route of
 * [dk.betterlectio.android.ui.navigation.AppDestination]). Pure, so the mapping is tested.
 */
object NotificationRouting {
    fun destinationFor(target: NotificationTarget): String? = when (target) {
        is NotificationTarget.Lesson -> NotificationDiffWorker.DESTINATION_SCHEDULE
        is NotificationTarget.Thread, NotificationTarget.Messages -> NotificationDiffWorker.DESTINATION_MESSAGES
        is NotificationTarget.Assignment -> NotificationDiffWorker.DESTINATION_ASSIGNMENTS
        is NotificationTarget.Homework -> NotificationDiffWorker.DESTINATION_HOMEWORK
        NotificationTarget.Grades, is NotificationTarget.Absence, NotificationTarget.Centre ->
            NotificationDiffWorker.DESTINATION_MORE
        NotificationTarget.None -> null
    }
}
