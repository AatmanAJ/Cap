package so.cap.mobile.services

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.core.net.toUri
import so.cap.kit.DeepLink
import so.cap.mobile.MainActivity
import so.cap.mobile.R

class ScreenRecordingNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.notification_channel_screen_recording),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
    }

    fun recording(startedAt: Long, stopping: Boolean): Notification {
        val builder =
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(
                    if (stopping) R.drawable.ic_hourglass else R.drawable.ic_radio_button_checked
                )
                .setContentTitle(
                    context.getString(
                        if (stopping) R.string.screen_recording_saving
                        else R.string.screen_recording_active
                    )
                )
                .setWhen(startedAt)
                .setUsesChronometer(!stopping)
                .setShowWhen(!stopping)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        context,
                        0,
                        Intent(
                            Intent.ACTION_VIEW,
                            DeepLink.STOP_SCREEN_RECORDING_URL.toUri(),
                            context,
                            MainActivity::class.java,
                        ),
                        PendingIntent.FLAG_IMMUTABLE,
                    )
                )
        if (!stopping) {
            builder.addAction(
                Notification.Action.Builder(
                        Icon.createWithResource(context, R.drawable.ic_stop),
                        context.getString(R.string.screen_recording_stop),
                        PendingIntent.getService(
                            context,
                            0,
                            ScreenRecordingService.stopIntent(context),
                            PendingIntent.FLAG_IMMUTABLE,
                        ),
                    )
                    .build()
            )
        }
        return builder.build()
    }

    fun saved(capId: String?, text: String): Notification =
        Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_check_circle)
            .setContentTitle(context.getString(R.string.screen_recording_saved))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(open(capId?.let { "cap://s/$it" }))
            .build()

    fun failed(message: String): Notification =
        Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_error)
            .setContentTitle(message)
            .setAutoCancel(true)
            .setContentIntent(open(null))
            .build()

    private fun open(link: String?): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                if (link != null) {
                    action = Intent.ACTION_VIEW
                    data = link.toUri()
                }
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun show(id: Int, notification: Notification) {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        manager.notify(id, notification)
    }

    private companion object {
        const val CHANNEL = "screen-recording"
    }
}
