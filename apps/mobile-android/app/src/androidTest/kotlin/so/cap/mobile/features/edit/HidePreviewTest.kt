package so.cap.mobile.features.edit

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.Image
import androidx.core.graphics.createBitmap
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import so.cap.kit.EditRange
import so.cap.kit.EditTimeline
import so.cap.kit.HiddenArea
import so.cap.kit.HideBox
import so.cap.kit.HideKey
import so.cap.kit.HideStyle
import so.cap.kit.Rgb
import so.cap.mobile.CapApplication
import so.cap.mobile.recordedVideo
import so.cap.mobile.solidVideo

@UnstableApi
@RunWith(AndroidJUnit4::class)
class HidePreviewTest {
    private val app = ApplicationProvider.getApplicationContext<CapApplication>()

    /** The private part of this recording is yellow and is covered in green, frame for frame. */
    private val area =
        HiddenArea(
            "a",
            1.0,
            2.0,
            listOf(HideKey(1.0, HideBox(0.0, 0.0, 1.0, 1.0), placed = true)),
            HideStyle.SOLID,
            Rgb(0, 255, 0),
        )

    @Test
    fun aPlayingPreviewNeverShowsWhatIsHiddenAndCoversNothingElse() {
        val seen = played(EditTimeline(4.0, listOf(EditRange(0.0, 4.0))))
        assertEquals(listOf("magenta", "green", "blue"), seen)
    }

    @Test
    fun cutsAndClipSpeedsKeepTheCoverOnItsFrames() {
        val seen =
            played(
                EditTimeline(
                    4.0,
                    listOf(
                        EditRange(0.0, 0.5),
                        EditRange(0.7, 1.3, 2.0),
                        EditRange(1.6, 2.4, 0.5),
                        EditRange(3.0, 3.4),
                    ),
                )
            )
        assertEquals(listOf("magenta", "green", "blue"), seen)
    }

    @Test
    fun aPlayingPreviewHasTheRecordingsOwnColours() {
        val colours =
            listOf(
                Color.rgb(71, 133, 255),
                Color.rgb(52, 199, 89),
                Color.rgb(102, 208, 97),
                Color.rgb(117, 197, 120),
                Color.rgb(65, 41, 128),
                Color.rgb(175, 82, 222),
            )
        val patches = createBitmap(360, 640)
        val canvas = Canvas(patches)
        colours.forEachIndexed { index, colour ->
            val top = index * 640f / colours.size
            val paint = Paint().apply { color = colour }
            canvas.drawRect(0f, top, 360f, top + 640f / colours.size + 1, paint)
        }
        val video = recordedVideo(app, "colours", 360, 640, listOf(patches to 3_000L))
        val corner = listOf(HideKey(0.0, HideBox(0.0, 0.0, 0.1, 0.04), placed = true))
        val seen = ConcurrentLinkedQueue<List<Int>>()

        playPreview(
            EditTimeline(3.0),
            video,
            area.copy(start = 0.0, end = 3.0, keys = corner),
            360,
            640,
        ) { image ->
            seen += colours.indices.map { image.at(180, (it * 2 + 1) * 640 / colours.size / 2) }
        }

        assertTrue("only ${seen.size} frames", seen.size > 20)
        for (frame in seen) for ((expected, actual) in colours.zip(frame)) {
            val away =
                listOf(Color::red, Color::green, Color::blue).maxOf {
                    abs(it(expected) - it(actual))
                }
            assertTrue(
                "${Integer.toHexString(actual)} for ${Integer.toHexString(expected)}",
                away <= COMPRESSED,
            )
        }
    }

    private fun played(timeline: EditTimeline): List<String> {
        val video =
            solidVideo(
                app,
                "private",
                360,
                640,
                listOf(Color.MAGENTA to 1_000L, Color.YELLOW to 1_000L, Color.BLUE to 2_000L),
            )
        val colours = ConcurrentLinkedQueue<String>()
        playPreview(timeline, video, area, 360, 640) {
            colours += name(it.at(it.width / 2, it.height / 2))
        }
        assertTrue("only ${colours.size} frames", colours.size > 20)
        return colours.fold(emptyList()) { runs, colour ->
            if (runs.lastOrNull() == colour) runs else runs + colour
        }
    }

    private fun Image.at(x: Int, y: Int): Int {
        val plane = planes[0]
        val at = y * plane.rowStride + x * plane.pixelStride
        fun channel(offset: Int) = plane.buffer.get(at + offset).toInt() and 255
        return Color.rgb(channel(0), channel(1), channel(2))
    }

    private fun name(seen: Int): String =
        listOf(
                "magenta" to listOf(255, 0, 255),
                "yellow" to listOf(255, 255, 0),
                "blue" to listOf(0, 0, 255),
                "green" to listOf(0, 255, 0),
            )
            .minBy { (_, colour) ->
                abs(colour[0] - Color.red(seen)) +
                    abs(colour[1] - Color.green(seen)) +
                    abs(colour[2] - Color.blue(seen))
            }
            .first

    private companion object {
        /** What compressing a flat colour can cost it. */
        const val COMPRESSED = 4
    }
}
