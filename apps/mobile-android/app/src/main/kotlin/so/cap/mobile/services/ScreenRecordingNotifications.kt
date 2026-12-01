package so.cap.mobile.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import so.cap.mobile.R

class ScreenRecordingNotifications(private val context: Context) {
    init {
        context
            .getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    context.getString(R.string.notification_channel_screen_recording),
                    NotificationManager.IMPORTANCE_LOW,
                )
            )
    }

    fun recording(startedAt: Long): Notification =
        Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_radio_button_checked)
            .setContentTitle(context.getString(R.string.screen_recording_active))
            .setWhen(startedAt)
            .setShowWhen(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private companion object {
        const val CHANNEL = "screen-recording"
    }
}
