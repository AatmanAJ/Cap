package so.cap.mobile.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import so.cap.kit.RecordingUploads
import so.cap.mobile.CapApplication
import so.cap.mobile.R

class RecordingUploadWorker(context: Context, parameters: WorkerParameters) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val uploads = (applicationContext as CapApplication).services.recordingUploads
        setForeground(getForegroundInfo())
        uploads.resumeAll()
        uploads.awaitNoUnfinishedJobs()
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val context = applicationContext
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.recording_upload_channel),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        val notification =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_upload_file)
                .setContentTitle(context.getString(R.string.recording_upload_title))
                .setProgress(0, 0, true)
                .setOngoing(true)
                .setSilent(true)
                .build()
        return ForegroundInfo(
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    companion object {
        private const val WORK_NAME = "recording-uploads"
        private const val CHANNEL = "recording-uploads"
        private const val NOTIFICATION_ID = 2

        fun enqueue(context: Context) {
            val request =
                OneTimeWorkRequestBuilder<RecordingUploadWorker>()
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                    )
                    .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }

        fun enqueueIfUnfinished(context: Context, uploads: RecordingUploads) {
            if (uploads.jobs.any { !it.isFinished }) enqueue(context)
        }
    }
}
