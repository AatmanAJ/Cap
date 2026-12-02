package so.cap.mobile.app

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import so.cap.kit.CapApi
import so.cap.kit.CapApiException
import so.cap.kit.CredentialSnapshot
import so.cap.kit.UploadPhase as ServerPhase

const val LOOM_IMPORT_CHECKS = 120
const val LOOM_IMPORT_FAILED = "The Loom import failed."

suspend fun followLoomImport(
    api: CapApi,
    capId: String,
    show: (LiveState, Boolean) -> Unit,
    clear: () -> Unit,
    timeSource: TimeSource = TimeSource.Monotonic,
) = coroutineScope {
    val live = LiveUpdate(this, timeSource) { state, stale -> show(state, stale) }
    live.update(LiveState(LivePhase.Importing, capId = capId), force = true)
    var wait = 5.seconds
    repeat(LOOM_IMPORT_CHECKS) {
        delay(wait)
        wait = minOf(wait + 3.seconds, 20.seconds)
        val status =
            try {
                api.capStatuses(listOf(capId)).firstOrNull { it.id == capId }
            } catch (_: CapApiException) {
                null
            } ?: return@repeat
        val upload = status.upload
        if (upload == null || upload.phase == ServerPhase.COMPLETE) {
            live.stop()
            show(LiveState(LivePhase.Done, 1.0, capId = capId), false)
            return@coroutineScope
        }
        if (upload.phase == ServerPhase.ERROR) {
            live.stop()
            show(LiveState(LivePhase.Failed, message = LOOM_IMPORT_FAILED, capId = capId), false)
            return@coroutineScope
        }
        live.update(LiveState(LivePhase.Importing, upload.fractionCompleted, capId = capId))
    }
    live.stop()
    clear()
}

class LoomImportWatches(
    private val scope: CoroutineScope,
    vault: CredentialVault,
    private val clear: (String) -> Unit,
) {
    private val watches = mutableMapOf<String, Job>()
    private var userId: String? = vault.credentials?.userId

    init {
        vault.observe(::credentialsChanged)
    }

    fun watch(capId: String, follow: suspend () -> Unit) {
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    follow()
                } finally {
                    val self = coroutineContext.job
                    synchronized(watches) { if (watches[capId] == self) watches.remove(capId) }
                }
            }
        synchronized(watches) { watches.put(capId, job) }?.cancel()
        job.start()
    }

    private fun credentialsChanged(credentials: CredentialSnapshot?) {
        val stopped =
            synchronized(watches) {
                if (credentials?.userId == userId) return
                userId = credentials?.userId
                watches.toMap().also { watches.clear() }
            }
        for ((capId, job) in stopped) {
            job.cancel()
            clear(capId)
        }
    }
}
