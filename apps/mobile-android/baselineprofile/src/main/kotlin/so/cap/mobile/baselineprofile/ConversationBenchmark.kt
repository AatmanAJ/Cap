package so.cap.mobile.baselineprofile

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.Metric.CaptureInfo
import androidx.benchmark.macro.Metric.Measurement
import androidx.benchmark.macro.TraceMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.benchmark.traceprocessor.TraceProcessor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import so.cap.mobile.baselineprofile.Journeys.find
import so.cap.mobile.baselineprofile.Journeys.tap

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class ConversationBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test fun commentsScroll() = scroll(tab = null)

    @Test fun transcriptScroll() = scroll(tab = "Transcript")

    @Test
    fun taps() =
        rule.measureRepeated(
            packageName = Journeys.target,
            metrics =
                listOf(
                    TapWorkMetric("tab", listOf("tap:transcript", "tap:summary", "tap:comments")),
                    TapWorkMetric("share", listOf("tap:share")),
                    TapWorkMetric("send", listOf("tap:send")),
                ),
            compilationMode = CompilationMode.Partial(),
            iterations = Journeys.iterations(4),
            setupBlock = {
                killProcess()
                startActivityAndWait(
                    Intent(Intent.ACTION_VIEW, Uri.parse("cap://s/cap_london"))
                        .setClassName(Journeys.target, "so.cap.mobile.MainActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                find(listOf(By.textStartsWith("Transcript")))
                device.waitForIdle()
            },
        ) {
            timed("tap:share", By.desc("Share"), By.text("Share"))
            device.pressBack()
            SystemClock.sleep(WINDOW)
            timed("tap:transcript", By.textStartsWith("Transcript"))
            timed("tap:summary", By.textStartsWith("Summary"))
            timed("tap:comments", By.textStartsWith("Comments"))
            find(listOf(By.clazz("android.widget.EditText"))).text = "This part reads well"
            device.waitForIdle()
            timed("tap:send", By.desc("Send comment"))
        }

    private fun MacrobenchmarkScope.timed(mark: String, vararg what: BySelector) {
        tap(what.toList(), mark)
        SystemClock.sleep(WINDOW)
    }

    private fun scroll(tab: String?) =
        rule.measureRepeated(
            packageName = Journeys.target,
            metrics = listOf(FrameWorkMetric(), WorkOnceMetric()),
            compilationMode = CompilationMode.Partial(),
            iterations = Journeys.iterations(5),
            setupBlock = {
                killProcess()
                startActivityAndWait(
                    Intent(Intent.ACTION_VIEW, Uri.parse("cap://s/cap_stress"))
                        .setClassName(Journeys.target, "so.cap.mobile.MainActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                val section = find(listOf(By.textStartsWith("Transcript")))
                device.waitForIdle()
                if (tab != null) section.click()
                device.waitForIdle()
                flings(from = 84, to = 40)
                flings(from = 40, to = 84)
            },
        ) {
            flings(from = 84, to = 40)
        }

    private fun MacrobenchmarkScope.flings(from: Int, to: Int) {
        val x = device.displayWidth / 2
        val start = device.displayHeight * from / 100
        val end = device.displayHeight * to / 100
        repeat(6) {
            device.swipe(x, start, x, end, 8)
            device.waitForIdle()
        }
    }
}

private const val WINDOW = 1_200L

/** From the finger lifting to the end of the first frame after it, and the longest frame's work. */
@OptIn(ExperimentalMetricApi::class)
private class TapWorkMetric(private val name: String, private val marks: List<String>) :
    TraceMetric() {
    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: TraceProcessor.Session,
    ): List<Measurement> {
        fun spans(from: String) =
            traceSession.query(from).map { it.long("ts") to it.long("dur") }.toList()
        val app =
            "SELECT slice.ts AS ts, slice.dur AS dur, slice.name AS name " +
                "FROM slice JOIN thread_track ON slice.track_id = thread_track.id " +
                "JOIN thread USING (utid) JOIN process USING (upid) " +
                "WHERE process.name = '${captureInfo.targetPackageName}'"
        val first = mutableListOf<Double>()
        val longest = mutableListOf<Double>()
        marks.forEach { mark ->
            val tap = spans("SELECT ts, dur FROM slice WHERE name = '$mark'").single()
            val touch =
                spans(
                        "SELECT ts, dur FROM ($app) WHERE name GLOB 'deliverInputEvent*' " +
                            "AND ts BETWEEN ${tap.first} AND ${tap.first + tap.second} ORDER BY ts"
                    )
                    .lastOrNull()
                    ?.first ?: tap.first
            val within = "ts BETWEEN $touch AND ${touch + WINDOW * 1_000_000}"
            val draws =
                spans(
                    "SELECT ts, dur FROM ($app) WHERE name GLOB 'DrawFrames *' AND $within ORDER BY ts"
                )
            val waits = spans("SELECT ts, dur FROM ($app) WHERE name = 'postAndWait' AND $within")
            val mains =
                spans(
                        "SELECT ts, dur FROM ($app) WHERE name GLOB 'Choreographer#doFrame *' AND $within ORDER BY ts"
                    )
                    .map { (ts, dur) ->
                        ts to dur - waits.filter { it.first in ts..ts + dur }.sumOf { it.second }
                    }
            draws.firstOrNull()?.let { first += (it.first + it.second - touch) / 1_000_000.0 }
            mains.maxOfOrNull { it.second }?.let { longest += it / 1_000_000.0 }
        }
        if (first.isEmpty()) return emptyList()
        return listOf(
            Measurement("${name}ToFirstFrameMs", first.sorted()[first.size / 2]),
            Measurement("${name}LongestOwnWorkMs", longest.max()),
        )
    }
}

/** FrameWorkMetric without the main thread's wait for the render thread, which it counts twice. */
@OptIn(ExperimentalMetricApi::class)
private class WorkOnceMetric : TraceMetric() {
    private class Slice(val name: String, val ts: Long, val dur: Long)

    override fun getMeasurements(
        captureInfo: CaptureInfo,
        traceSession: TraceProcessor.Session,
    ): List<Measurement> {
        fun slices(glob: String) =
            traceSession
                .query(
                    "SELECT slice.name AS name, slice.ts AS ts, slice.dur AS dur " +
                        "FROM slice JOIN thread_track ON slice.track_id = thread_track.id " +
                        "JOIN thread USING (utid) JOIN process USING (upid) " +
                        "WHERE process.name = '${captureInfo.targetPackageName}' " +
                        "AND slice.name GLOB '$glob' AND slice.dur > 0 ORDER BY slice.ts"
                )
                .map { Slice(it.string("name"), it.long("ts"), it.long("dur")) }
                .toList()
        val frames = slices("Choreographer#doFrame *").associateBy { it.name.substringAfter(' ') }
        val buffers = slices("dequeueBuffer")
        val waits = slices("postAndWait")
        fun List<Slice>.within(slice: Slice) = filter {
            it.ts in slice.ts..slice.ts + slice.dur
        }
            .sumOf { it.dur }
        val work =
            slices("DrawFrames *").mapNotNull { draw ->
                val frame = frames[draw.name.substringAfter(' ')] ?: return@mapNotNull null
                (frame.dur - waits.within(frame) + draw.dur - buffers.within(draw)) / 1_000_000.0
            }
        return if (work.isEmpty()) emptyList() else listOf(Measurement("workOnceMs", work))
    }
}
