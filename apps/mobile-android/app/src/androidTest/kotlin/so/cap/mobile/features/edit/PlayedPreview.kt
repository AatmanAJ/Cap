package so.cap.mobile.features.edit

import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import so.cap.kit.EditTimeline
import so.cap.kit.HiddenArea
import so.cap.mobile.CapApplication

/** Plays [video] with [area] covered onto a screen of its own, and hands over every picture. */
@UnstableApi
internal fun playPreview(
    timeline: EditTimeline,
    video: File,
    area: HiddenArea,
    width: Int,
    height: Int,
    shown: (Image) -> Unit,
) {
    val app = ApplicationProvider.getApplicationContext<CapApplication>()
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val finished = CompletableDeferred<Unit>()
    val thread = HandlerThread("frames").apply { start() }
    val screen = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 4)
    screen.setOnImageAvailableListener(
        { reader ->
            reader.acquireNextImage()?.use(shown)
        },
        Handler(thread.looper),
    )
    lateinit var preview: EditorPreview
    instrumentation.runOnMainSync {
        preview =
            EditorPreview(
                app,
                OkHttpClient(),
                video.toURI().toString(),
                object : PreviewListener {
                    override fun played(output: Double) = Unit

                    override fun ended() {
                        finished.complete(Unit)
                    }

                    override fun previewFailed() {
                        finished.completeExceptionally(IllegalStateException("Preview failed"))
                    }

                    override fun previewShown() = Unit
                },
            )
        preview.player.setVideoSurface(screen.surface)
        // A bare surface has no size for effects to draw at, where the app's views have one.
        for (index in 0 until preview.player.rendererCount) {
            if (preview.player.getRendererType(index) == C.TRACK_TYPE_VIDEO)
                preview.player
                    .createMessage(preview.player.getRenderer(index))
                    .setType(Renderer.MSG_SET_VIDEO_OUTPUT_RESOLUTION)
                    .setPayload(Size(width, height))
                    .send()
        }
        preview.hidden = listOf(area)
        preview.show(timeline, 0.0)
        preview.play()
    }
    try {
        runBlocking { withTimeout(60_000) { finished.await() } }
    } finally {
        instrumentation.runOnMainSync { preview.release() }
        thread.quitSafely()
        thread.join()
        screen.close()
    }
}
