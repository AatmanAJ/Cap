package so.cap.mobile.app

import android.content.res.Resources
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import so.cap.mobile.services.message

internal class NoticeSlot {
    var owner: String? = null
        private set

    fun claim(jobId: String, capturing: Boolean): Boolean {
        if (capturing) {
            owner = null
            return false
        }
        if (owner == null) owner = jobId
        return owner == jobId
    }

    fun release(jobId: String): Boolean {
        if (owner != jobId) return false
        owner = null
        return true
    }
}

/**
 * What a recording's upload says in the shade. On the main thread, which is where [scope] has to
 * be.
 */
class RecordingNotices(
    private val scope: CoroutineScope,
    private val notifications: Notifications,
    private val capturing: () -> Boolean,
    private val onScreen: () -> Boolean,
    private val online: Flow<Boolean>,
    private val resources: Resources,
) {
    private val slot = NoticeSlot()
    private val lives = mutableMapOf<String, LiveUpdate>()
    private val latest = MutableStateFlow(emptyMap<String, RecordingUploadUpdate>())
    private val settling = mutableSetOf<String>()
    private val loud = mutableMapOf<String, TimeMark>()
    private var isOnline = true

    fun follow(feed: RecordingUploadFeed) {
        scope.launch {
            online.collect { now ->
                isOnline = now
                for (update in latest.value.values) {
                    update.state?.takeIf { it.isActive }?.let { showActive(update, it) }
                }
            }
        }
        scope.launch { feed.updates().collect { show(it) } }
    }

    /**
     * With no card on the screen to say how the recording went, its own notice drops down. A short
     * one is over at once, so that comes down as the finished notice and not twice.
     */
    fun announce(jobId: String) {
        scope.launch {
            settling += jobId
            withTimeoutOrNull(SETTLING) {
                latest.first { it[jobId]?.state?.isActive == false }
            }
            settling -= jobId
            val update = latest.value[jobId] ?: return@launch
            val state = update.state ?: return@launch
            if (onScreen()) return@launch
            loud[jobId] = TimeSource.Monotonic.markNow()
            state.artKey?.let { notifications.art.latest(it) }
            if (state.isActive) showActive(update, state, first = true)
            else finish(update, state, first = true)
        }
    }

    private suspend fun show(update: RecordingUploadUpdate) {
        val state = update.state
        val announced = update.jobId in settling
        latest.update { all ->
            (all - update.jobId + (update.jobId to update))
                .entries
                .toList()
                .takeLast(KEPT)
                .associate { it.toPair() }
        }
        if (state != null && state.isActive) {
            lives
                .getOrPut(update.jobId) {
                    LiveUpdate(scope) { latest, stale -> showActive(update, latest, stale) }
                }
                .update(state)
            return
        }
        lives.remove(update.jobId)?.stop()
        val finished = update.capId ?: update.jobId
        if (state == null) {
            notifications.cancel(finished)
            return release(update.jobId)
        }
        if (state.phase == LivePhase.Failed || !(onScreen() || announced)) {
            finish(update, state)
        }
        // Without a Cap the news stands where the progress did.
        if (finished != update.jobId || (state.phase != LivePhase.Failed && onScreen())) {
            notifications.cancel(update.jobId)
        }
        release(update.jobId)
    }

    private suspend fun finish(
        update: RecordingUploadUpdate,
        state: LiveState,
        first: Boolean = false,
    ) {
        val tag = update.capId ?: update.jobId
        if (state.phase == LivePhase.Done && state.artKey != null) {
            notifications.art.latest(state.artKey)
            withContext(Dispatchers.IO) { notifications.art.share(state.artKey, tag) }
        }
        val notice =
            notifications.upload(
                update.title,
                LiveKind.Recording,
                state,
                stale = false,
                failed =
                    FailedRecording(update.jobId, update.canRetry).takeIf {
                        state.phase == LivePhase.Failed
                    },
                ending = ending(update),
                loud = isLoud(update.jobId),
            )
        if (first) notifications.announce(tag, notice) else notifications.post(tag, notice)
    }

    // While it can still be on the screen it stays a loud one, or Android would take it away.
    private fun isLoud(jobId: String) = loud[jobId]?.let { it.elapsedNow() < READ } == true

    private fun ending(update: RecordingUploadUpdate): String? =
        update.cut?.message(resources, update.seconds)

    private fun release(jobId: String) {
        if (slot.release(jobId)) notifications.cancel(Notifications.CAPTURE)
    }

    private fun showActive(
        update: RecordingUploadUpdate,
        state: LiveState,
        stale: Boolean = false,
        first: Boolean = false,
    ) {
        val waits = !isOnline
        val notice =
            notifications.upload(
                update.title,
                LiveKind.Recording,
                if (waits) state.waiting() else state,
                stale,
                ending = ending(update),
                loud = isLoud(update.jobId),
            )
        // Without a network no work is there to hold the place of the one that uploads.
        if (!waits && slot.claim(update.jobId, capturing())) {
            if (first) notifications.announce(Notifications.CAPTURE, notice)
            else notifications.post(Notifications.CAPTURE, notice)
            notifications.cancel(update.jobId)
        } else {
            if (first) notifications.announce(update.jobId, notice)
            else notifications.post(update.jobId, notice)
            if (waits) release(update.jobId)
        }
    }

    private companion object {
        const val KEPT = 6
        val SETTLING = 700.milliseconds
        val READ = 8.seconds
    }
}
