package so.cap.mobile.baselineprofile

import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.Metric.CaptureInfo
import androidx.benchmark.macro.Metric.Measurement
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.traceprocessor.TraceProcessor

/**
 * Milliseconds from the last touch event the app received during [tap] to the end of the first
 * [slice] after it, or to the end of the frame that holds it.
 */
@OptIn(ExperimentalMetricApi::class)
internal class TapToMetric(
    private val name: String,
    private val slice: String,
    private val wholeFrame: Boolean = false,
    private val tap: String = Journeys.TAP,
) : TraceMetric() {
    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: TraceProcessor.Session,
    ): List<Measurement> {
        val app = slicesOf(captureInfo.targetPackageName)
        val touch = traceSession.touch(app, tap)
        val found =
            traceSession
                .query(
                    "SELECT ts, dur, track FROM ($app) WHERE name = '$slice' AND ts > $touch ORDER BY ts LIMIT 1"
                )
                .map { Triple(it.long("ts"), it.long("dur"), it.long("track")) }
                .firstOrNull() ?: return emptyList()
        val end =
            if (wholeFrame) {
                traceSession
                    .query(
                        "SELECT ts, dur FROM ($app) WHERE track = ${found.third} " +
                            "AND name GLOB 'Choreographer#doFrame*' AND ts <= ${found.first} " +
                            "AND ts + dur >= ${found.first} ORDER BY ts LIMIT 1"
                    )
                    .map { it.long("ts") + it.long("dur") }
                    .firstOrNull()
            } else {
                null
            } ?: (found.first + found.second)
        return listOf(Measurement(name, (end - touch) / 1_000_000.0))
    }
}

/**
 * Milliseconds from the touch to the last frame drawn for what it opened: the app draws nothing for
 * [QUIET] after it. [slice] marks the first frame that has it.
 */
@OptIn(ExperimentalMetricApi::class)
internal class TapToRestMetric(
    private val name: String,
    private val slice: String,
    private val tap: String = Journeys.TAP,
) : TraceMetric() {
    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: TraceProcessor.Session,
    ): List<Measurement> {
        val app = slicesOf(captureInfo.targetPackageName)
        val touch = traceSession.touch(app, tap)
        val shown =
            traceSession
                .query("SELECT ts FROM ($app) WHERE name = '$slice' AND ts > $touch LIMIT 1")
                .map { it.long("ts") }
                .firstOrNull() ?: return emptyList()
        var rest = shown
        traceSession
            .query(
                "SELECT ts, dur FROM ($app) WHERE name GLOB 'DrawFrames*' AND ts > $shown ORDER BY ts"
            )
            .map { it.long("ts") to it.long("ts") + it.long("dur") }
            .forEach { (start, end) -> if (start - rest < QUIET) rest = maxOf(rest, end) }
        return listOf(Measurement(name, (rest - touch) / 1_000_000.0))
    }

    private companion object {
        const val QUIET = 150_000_000L
    }
}

private fun slicesOf(app: String) =
    "SELECT slice.ts AS ts, slice.dur AS dur, slice.name AS name, slice.track_id AS track " +
        "FROM slice JOIN thread_track ON slice.track_id = thread_track.id " +
        "JOIN thread USING (utid) JOIN process USING (upid) " +
        "WHERE process.name = '$app'"

@OptIn(ExperimentalMetricApi::class)
private fun TraceProcessor.Session.touch(app: String, tap: String): Long {
    val pressed =
        query("SELECT ts, dur FROM slice WHERE name = '$tap' ORDER BY ts")
            .map { it.long("ts") to it.long("dur") }
            .last()
    return query(
            "SELECT ts FROM ($app) WHERE name GLOB 'deliverInputEvent*' " +
                "AND ts BETWEEN ${pressed.first} AND ${pressed.first + pressed.second} ORDER BY ts"
        )
        .map { it.long("ts") }
        .lastOrNull() ?: pressed.first
}
