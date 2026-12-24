package so.cap.mobile.app

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import so.cap.mobile.CapApplication

@RunWith(AndroidJUnit4::class)
class RecordingNoticesTest {
    private val app = ApplicationProvider.getApplicationContext<CapApplication>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val scope = CoroutineScope(Job() + Dispatchers.Main.immediate)
    private val updates = MutableSharedFlow<RecordingUploadUpdate>(extraBufferCapacity = 8)
    private val online = MutableStateFlow(true)

    private lateinit var notices: RecordingNotices

    @Before
    fun follow() {
        manager.cancelAll()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InstrumentationRegistry.getInstrumentation()
                .uiAutomation
                .grantRuntimePermission(app.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        notices =
            RecordingNotices(
                scope,
                app.services.notifications,
                capturing = { false },
                onScreen = { false },
                online = online,
                resources = app.resources,
            )
        runBlocking(Dispatchers.Main.immediate) { notices.follow { updates } }
    }

    @After
    fun stop() {
        scope.cancel()
        manager.cancelAll()
    }

    @Test
    fun withoutANetworkARecordingSaysThatItWaitsForOne() = runBlocking {
        send(LiveState(LivePhase.Uploading, 0.4))
        awaitNotice("40% uploaded")

        online.value = false
        awaitNotice("Waiting for a connection")

        online.value = true
        awaitNotice("40% uploaded")

        send(LiveState(LivePhase.Done, 1.0))
        awaitNotice("Ready to share")
    }

    @Test
    fun aShortRecordingDropsDownOnceWhenItIsOver() = runBlocking {
        send(LiveState(LivePhase.Uploading, 0.4))
        withContext(Dispatchers.Main) { notices.announce(JOB) }
        send(LiveState(LivePhase.Done, 1.0))

        assertEquals("captures", awaitNotice("Ready to share").channelId)
    }

    @Test
    fun aLongUploadDropsDownWhileItRuns() = runBlocking {
        send(LiveState(LivePhase.Uploading, 0.4))
        withContext(Dispatchers.Main) { notices.announce(JOB) }

        awaiting { shown().singleOrNull()?.channelId == "captures" }
        assertEquals("40% uploaded", shown().single().said())
    }

    private suspend fun send(state: LiveState) =
        withContext(Dispatchers.Main) {
            updates.emit(RecordingUploadUpdate(JOB, capId = null, "Demo", state))
        }

    private suspend fun awaitNotice(text: String): Notification {
        awaiting { shown().singleOrNull()?.said() == text }
        return shown().single()
    }

    // Android tells nobody when it lists a notice.
    private suspend fun awaiting(met: () -> Boolean) =
        withTimeout(10.seconds) { while (!met()) delay(50) }

    private fun shown() = manager.activeNotifications.map { it.notification }

    private fun Notification.said() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    private companion object {
        const val JOB = "job"
    }
}
