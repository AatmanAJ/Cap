package so.cap.mobile.features.studio

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import so.cap.kit.BackgroundConfiguration
import so.cap.kit.BackgroundSource
import so.cap.kit.EditRange
import so.cap.kit.Rgb
import so.cap.kit.StudioProject
import so.cap.kit.StudioRecording
import so.cap.kit.StudioTrack
import so.cap.kit.ZoomSegment
import so.cap.mobile.CapApplication
import so.cap.mobile.LIST_HEIGHT
import so.cap.mobile.LIST_WIDTH
import so.cap.mobile.listVideo
import so.cap.mobile.withTone

@RunWith(AndroidJUnit4::class)
class ExportSizeTest {
    private val app = ApplicationProvider.getApplicationContext<CapApplication>()

    @Test
    fun aVideoIsAsLargeAsItWasSaidToBe() {
        val silent = File(app.cacheDir, "sizes-silent.mp4")
        listVideo(silent, rows = 200, SECONDS) { time ->
            if (time % 8 < 3) 900 else (900 + 700 * sin(time)).toInt()
        }
        val recording = withTone(app, silent, SECONDS.toDouble())
        val plain =
            StudioProject(
                id = "sizes",
                title = "Sizes",
                createdAt = 0,
                recording =
                    StudioRecording(SECONDS.toDouble(), StudioTrack(LIST_WIDTH, LIST_HEIGHT)),
            )
        val background =
            BackgroundConfiguration(
                BackgroundSource.Color(Rgb(20, 90, 200)),
                padding = 8.0,
                rounding = 12.0,
            )
        val zooms = listOf(ZoomSegment(4.0, 7.0), ZoomSegment(12.0, 15.0))
        val edits =
            mapOf(
                "plain" to plain,
                "trimmed" to plain.copy(clips = listOf(EditRange(1.3, 9.0), EditRange(11.0, 24.0))),
                "zoomed" to plain.copy(zoomSegments = zooms),
                "background" to plain.copy(background = background),
                "everything" to
                    plain.copy(
                        background = background,
                        zoomSegments = zooms,
                        clips = listOf(EditRange(0.0, 10.0), EditRange(10.0, 24.0, 2.0)),
                    ),
            )

        val wrong = edits.mapNotNull { (name, project) ->
            val said =
                checkNotNull(
                    ExportWork(project, ExportQuality.FULL_HD, null, recording, null).size()
                )
            val made = export(project, recording).length()
            "$name: ${said.shown} said, $made made"
                .takeIf { said.shown.toDouble() / made !in 0.85..1.15 }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private fun export(project: StudioProject, recording: File): File {
        val out = File(app.cacheDir, "sizes-made.mp4")
        val result = CompletableDeferred<StudioExportResult>()
        val scope = MainScope()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            startStudioExport(
                app,
                project,
                recording,
                null,
                ExportQuality.FULL_HD,
                motionBlur = false,
                captions = null,
                out,
                scope,
                onProgress = {},
                onFinished = { result.complete(it) },
            )
        }
        assertEquals(StudioExportResult.Done(out), runBlocking { result.await() })
        scope.cancel()
        return out
    }

    private companion object {
        const val SECONDS = 24
    }
}
