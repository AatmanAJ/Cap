package so.cap.mobile.services.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect as PixelRect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.toAndroidRectF
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.Insets
import androidx.core.graphics.toRect
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import so.cap.mobile.designsystem.CapMotion
import so.cap.mobile.designsystem.MediaCapColors
import so.cap.mobile.features.screenshot.STAGE_MARGIN
import so.cap.mobile.features.screenshot.resting
import so.cap.mobile.features.screenshot.stageBehind

/**
 * The [picture] on its way from the card to the place it has in the editor, over the editor's own
 * dark, its [ground]. Cap opens underneath meanwhile, which keeps the main thread and the one that
 * draws busy for whole frames, so the picture is drawn before it is needed, on a thread of its own,
 * and is then only moved.
 */
internal class PictureFlight(
    private val context: Context,
    private val picture: Bitmap,
    small: Size,
    corner: Float,
) {
    private val thread =
        HandlerThread("picture-flight", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val work = Handler(thread.looper).asCoroutineDispatcher()
    private val windows = context.getSystemService(WindowManager::class.java)
    private val root = FrameLayout(context)
    private val surface = SurfaceView(context)
    private var closed = false

    private val layers =
        CoroutineScope(work).async {
            Layers(
                Layer("Cap flight ground", 8, 8) { it.drawColor(GROUND) },
                Layer(
                    "Cap flight card",
                    (small.width * SHARPER).roundToInt(),
                    (small.height * SHARPER).roundToInt(),
                ) {
                    it.drawRounded(picture, corner * SHARPER)
                },
                Layer("Cap flight picture", picture.width, picture.height) {
                    it.drawBitmap(picture, 0f, 0f, null)
                },
            )
        }

    /** Returns once the picture is there to be seen at [spot], just where the card has it. */
    suspend fun open(spot: Rect): Boolean {
        val ready = layers.await()
        val created = CompletableDeferred<Unit>()
        surface.setZOrderOnTop(true)
        surface.holder.setFormat(PixelFormat.TRANSLUCENT)
        surface.holder.addCallback(
            object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    ready.hang(surface.surfaceControl, spot)
                    created.complete(Unit)
                }

                override fun surfaceChanged(holder: SurfaceHolder, f: Int, w: Int, h: Int) = Unit

                override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
            }
        )
        root.addView(surface)
        try {
            windows.addView(root, overlayParams(TITLE).apply { cover(context) })
        } catch (_: RuntimeException) {
            return false
        }
        created.await()
        root.drawn()
        return true
    }

    /**
     * Takes the picture from [spot] to where the editor has it. What the editor has around it comes
     * up during the last of the way, or later if the editor isn't [there] by then.
     */
    suspend fun fly(spot: Rect, statusBar: Int, there: Deferred<*>) {
        val place = editorPlace(context, picture, statusBar)
        val screen = CapturedScreen.of(context, statusBar).size
        val whole = Rect(0f, 0f, screen.width.toFloat(), screen.height.toFloat())
        val ready = layers.await()
        withContext(work) {
            val way =
                TargetBasedAnimation(
                    CapMotion.snappy(SETTLED),
                    Float.VectorConverter,
                    initialValue = 0f,
                    targetValue = 1f,
                )
            val from = nextFrame()
            var shownFrom = 0L
            var shown = 0f
            var flown = 0f
            while (shown < 1f) {
                val now = nextFrame()
                flown = way.getValueFromNanos(now - from)
                if (shownFrom == 0L && flown > NEAR && there.isCompleted) shownFrom = now
                if (shownFrom != 0L) shown = ((now - shownFrom) / SHOWN_NANOS).coerceAtMost(1f)
                if (!way.isFinishedFromNanos(now - from)) shown = shown.coerceAtMost(0.99f)
                val dark = (flown * DARKENS).coerceIn(0f, 1f) * (1f - shown)
                ready.move(lerp(spot, place, flown), whole, flown, dark)
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        try {
            windows.removeViewImmediate(root)
        } catch (_: IllegalArgumentException) {}
        CoroutineScope(work).launch {
            layers.await().close()
            thread.quitSafely()
        }
    }

    private suspend fun nextFrame(): Long = suspendCancellableCoroutine { waiting ->
        val called = Choreographer.FrameCallback { if (waiting.isActive) waiting.resume(it) }
        Choreographer.getInstance().postFrameCallback(called)
    }

    /** [small] is the picture as the card has it. Shrunk from [large] at once, text breaks up. */
    private class Layers(val ground: Layer, val small: Layer, val large: Layer) {
        private val change = SurfaceControl.Transaction()

        fun hang(parent: SurfaceControl, spot: Rect) {
            listOf(ground, small, large).forEachIndexed { depth, layer ->
                change
                    .reparent(layer.control, parent)
                    .setLayer(layer.control, depth + 1)
                    .setVisibility(layer.control, true)
            }
            place(small, spot)
            place(large, spot)
            change.setAlpha(ground.control, 0f).setAlpha(large.control, 0f).apply()
        }

        fun move(to: Rect, whole: Rect, flown: Float, dark: Float) {
            place(ground, whole)
            place(small, to)
            place(large, to)
            val sharp = to.width / large.width
            val least = small.width / SHARPER / large.width
            change
                .setAlpha(ground.control, dark)
                .setAlpha(large.control, ((sharp - least) / (0.4f - least)).coerceIn(0f, 1f))
                .setVisibility(small.control, flown < 1f && sharp < 0.5f)
                .apply()
        }

        private fun place(layer: Layer, to: Rect) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                change
                    .setPosition(layer.control, to.left, to.top)
                    .setScale(layer.control, to.width / layer.width, to.height / layer.height)
                return
            }
            @Suppress("DEPRECATION")
            change.setGeometry(
                layer.control,
                PixelRect(0, 0, layer.width, layer.height),
                to.toAndroidRectF().toRect(),
                Surface.ROTATION_0,
            )
        }

        fun close() {
            listOf(ground, small, large).forEach { change.reparent(it.control, null) }
            change.apply()
            listOf(ground, small, large).forEach(Layer::close)
            change.close()
        }
    }

    private class Layer(name: String, val width: Int, val height: Int, draw: (Canvas) -> Unit) {
        val control: SurfaceControl =
            SurfaceControl.Builder()
                .setName(name)
                .setBufferSize(width, height)
                .setFormat(PixelFormat.RGBA_8888)
                .build()
        private val surface = Surface(control)

        init {
            val canvas = surface.lockHardwareCanvas()
            draw(canvas)
            surface.unlockCanvasAndPost(canvas)
        }

        fun close() {
            surface.release()
            control.release()
        }
    }

    private companion object {
        const val TITLE = "Cap capture opening"
        val GROUND = MediaCapColors.viewer.toArgb()
        const val SHARPER = 2f
        const val SETTLED = 0.0005f
        const val DARKENS = 2.5f
        const val NEAR = 0.6f
        const val SHOWN_NANOS = 110_000_000f
    }
}

private fun Canvas.drawRounded(picture: Bitmap, corner: Float) {
    val scale = width.toFloat() / picture.width
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    paint.shader =
        BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(scale, height.toFloat() / picture.height) })
        }
    drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), corner, corner, paint)
}

private fun editorPlace(context: Context, picture: Bitmap, statusBar: Int): Rect {
    val density = context.resources.displayMetrics.density
    val screen = CapturedScreen.of(context, statusBar)
    val area = screen.area
    val whole = Size(screen.size.width.toFloat(), screen.size.height.toFloat())
    val stage =
        stageBehind(
            whole,
            Insets.of(
                area.left,
                area.top,
                screen.size.width - area.right,
                screen.size.height - area.bottom,
            ),
            density,
        )
    val size = Size(picture.width.toFloat(), picture.height.toFloat())
    val view =
        resting(Rect(0f, 0f, size.width, size.height), stage.size, STAGE_MARGIN.value * density)
    return Rect(
        stage.left + view.x,
        stage.top + view.y,
        stage.left + view.x + size.width * view.scale,
        stage.top + view.y + size.height * view.scale,
    )
}
