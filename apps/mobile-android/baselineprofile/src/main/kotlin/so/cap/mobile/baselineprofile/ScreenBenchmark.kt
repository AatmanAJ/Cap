package so.cap.mobile.baselineprofile

import android.os.SystemClock
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.Metric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import so.cap.mobile.baselineprofile.Journeys.awaitLibrary
import so.cap.mobile.baselineprofile.Journeys.awaitSignOut
import so.cap.mobile.baselineprofile.Journeys.closeCap
import so.cap.mobile.baselineprofile.Journeys.dragShareSheet
import so.cap.mobile.baselineprofile.Journeys.find
import so.cap.mobile.baselineprofile.Journeys.freshHome
import so.cap.mobile.baselineprofile.Journeys.holdFirstCap
import so.cap.mobile.baselineprofile.Journeys.openFirstCap
import so.cap.mobile.baselineprofile.Journeys.openStudioMode
import so.cap.mobile.baselineprofile.Journeys.scrollLibrary
import so.cap.mobile.baselineprofile.Journeys.scrollPage
import so.cap.mobile.baselineprofile.Journeys.switchModes
import so.cap.mobile.baselineprofile.Journeys.tapDelete
import so.cap.mobile.baselineprofile.Journeys.tapFirstCap
import so.cap.mobile.baselineprofile.Journeys.tapLibrary
import so.cap.mobile.baselineprofile.Journeys.tapResume
import so.cap.mobile.baselineprofile.Journeys.tapSettings
import so.cap.mobile.baselineprofile.Journeys.tapSettingsPage
import so.cap.mobile.baselineprofile.Journeys.tapShare
import so.cap.mobile.baselineprofile.Journeys.tapSignOut
import so.cap.mobile.baselineprofile.Journeys.tapViewOptions
import so.cap.mobile.baselineprofile.Journeys.turnPages
import so.cap.mobile.baselineprofile.Journeys.undoLastRound

@OptIn(ExperimentalMetricApi::class)
@RunWith(AndroidJUnit4::class)
class ScreenBenchmark {
    @get:Rule val rule = MacrobenchmarkRule()

    @Test
    fun libraryScroll() =
        measure(
            listOf(FrameWorkMetric(), FrameTimingMetric()),
            iterations = 8,
            setup = {
                freshHome()
                tapLibrary()
                awaitLibrary()
            },
        ) {
            scrollLibrary()
        }

    @Test
    fun homeModes() =
        measure(
            listOf(FrameWorkMetric(), FrameTimingMetric()),
            iterations = 8,
            setup = { freshHome() },
        ) {
            repeat(2) { switchModes() }
        }

    @Test
    fun libraryOpen() =
        measure(
            listOf(TapToMetric("tapToContent", "cap:library", wholeFrame = true)),
            iterations = 15,
            setup = { freshHome() },
        ) {
            tapLibrary()
            settle()
        }

    @Test
    fun viewerFirstFrame() =
        measure(
            listOf(TapToMetric("tapToVideo", FIRST_VIDEO_FRAME)),
            iterations = 15,
            setup = {
                freshHome()
                tapLibrary()
                awaitLibrary()
            },
        ) {
            tapFirstCap()
            settle()
        }

    @Test
    fun studioOpen() =
        measure(
            listOf(
                TapToMetric("tapToEditor", "cap:studio", wholeFrame = true),
                TapToMetric("tapToVideo", FIRST_VIDEO_FRAME),
            ),
            iterations = 15,
            setup = {
                freshHome()
                openStudioMode()
            },
        ) {
            tapResume()
            settle()
        }

    @Test
    fun settingsOpen() =
        measure(
            listOf(settled("tapToSettings", "cap:settings", "cap:tap-settings")) +
                SettingsPage.entries.map { settled(it.metric, it.content, it.tap) },
            iterations = 5,
            setup = { freshHome() },
        ) {
            tapSettings()
            SystemClock.sleep(PAGE_WINDOW)
            SettingsPage.entries.forEach {
                tapSettingsPage(it)
                SystemClock.sleep(PAGE_WINDOW)
                device.pressBack()
                SystemClock.sleep(PAGE_WINDOW)
            }
        }

    @Test
    fun settingsScroll() =
        measure(
            listOf(FrameWorkMetric(), FrameTimingMetric()),
            iterations = 5,
            setup = {
                freshHome()
                tapSettings()
                find(listOf(SettingsPage.Recording.row))
                device.waitForIdle()
            },
        ) {
            scrollPage()
            tapSettingsPage(SettingsPage.Recording)
            device.waitForIdle()
            scrollPage()
        }

    @Test
    fun sheetOpen() =
        answer(
            "cap:sheet",
            setup = {
                freshHome()
                awaitSignOut()
            },
        ) {
            tapSignOut()
        }

    @Test
    fun menuOpen() =
        answer(
            "cap:menu",
            setup = {
                freshHome()
                tapLibrary()
                awaitLibrary()
            },
        ) {
            tapViewOptions()
        }

    @Test
    fun toastShown() =
        answer(
            "cap:toast",
            setup = {
                undoLastRound()
                freshHome()
                tapLibrary()
                awaitLibrary()
                holdFirstCap()
            },
        ) {
            tapDelete()
        }

    @Test
    fun sheetDrag() =
        measure(
            listOf(FrameWorkMetric(), FrameTimingMetric()),
            iterations = 6,
            setup = {
                freshHome()
                tapLibrary()
                awaitLibrary()
                openFirstCap()
                tapShare()
                device.waitForIdle()
            },
        ) {
            dragShareSheet()
        }

    @Test
    fun pageTurns() =
        measure(
            listOf(FrameWorkMetric(), FrameTimingMetric()),
            iterations = 6,
            setup = {
                freshHome()
                tapSettings()
                device.waitForIdle()
            },
        ) {
            turnPages()
        }

    @Test
    fun capOpenAndBack() =
        measure(
            listOf(FrameWorkMetric(), FrameTimingMetric()),
            iterations = 6,
            setup = {
                freshHome()
                tapLibrary()
                awaitLibrary()
            },
        ) {
            repeat(2) {
                openFirstCap()
                closeCap()
            }
        }

    /** The time from a tap to the first frame of what it brings, and to its last. */
    private fun answer(
        mark: String,
        setup: MacrobenchmarkScope.() -> Unit,
        body: MacrobenchmarkScope.() -> Unit,
    ) =
        measure(
            listOf(
                TapToMetric("tapToFirstFrame", mark, wholeFrame = true),
                TapToRestMetric("tapToRest", mark),
                FrameWorkMetric(),
            ),
            iterations = 10,
            setup = setup,
        ) {
            body()
            SystemClock.sleep(ANSWER_WINDOW)
        }

    private fun settled(name: String, slice: String, tap: String) =
        TapToMetric(name, slice, wholeFrame = true, tap = tap)

    // The end of the span is read from the trace, so this only has to outlast it.
    private fun settle() = SystemClock.sleep(TRACE_WINDOW)

    private fun measure(
        metrics: List<Metric>,
        iterations: Int,
        setup: MacrobenchmarkScope.() -> Unit,
        body: MacrobenchmarkScope.() -> Unit,
    ) =
        rule.measureRepeated(
            packageName = Journeys.target,
            metrics = metrics,
            compilationMode = CompilationMode.Partial(),
            iterations = Journeys.iterations(iterations),
            setupBlock = setup,
            measureBlock = body,
        )

    private companion object {
        const val TRACE_WINDOW = 3_000L
        // Shorter than a toast stays.
        const val ANSWER_WINDOW = 1_500L
        const val PAGE_WINDOW = 1_000L
        const val FIRST_VIDEO_FRAME = "releaseOutputBuffer"
    }
}
