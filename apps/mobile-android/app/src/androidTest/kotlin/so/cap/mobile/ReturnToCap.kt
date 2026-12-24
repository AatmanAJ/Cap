package so.cap.mobile

import android.content.Intent
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import so.cap.mobile.services.LiveRecordings
import so.cap.mobile.services.RecordingStage

private const val LONGEST_MILLIS = 30_000L

/** Cap leaves the screen for a film of it. Opens it again once the film has begun. */
fun returnToTheRecording(app: CapApplication) = runBlocking {
    withTimeout(LONGEST_MILLIS) {
        val live = checkNotNull(LiveRecordings.current.first { it != null })
        snapshotFlow { live.stage }.first { it == RecordingStage.RECORDING }
        app.startActivity(
            checkNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        app.window.inFront.first { it }
    }
}
