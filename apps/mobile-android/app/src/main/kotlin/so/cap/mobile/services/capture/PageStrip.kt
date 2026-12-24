package so.cap.mobile.services.capture

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.graphics.createBitmap
import kotlin.math.roundToInt
import so.cap.mobile.designsystem.CapTheme

/** Part of the page, small: [pixels] are [rows] rows from small row [top] down. */
internal class SmallRows(val top: Int, val rows: Int, val pixels: IntArray)

/** The page so far as a row of small screens, each one [tileRows] rows of [width] pixels. */
@Stable
internal class PageStrip(val width: Int, val tileRows: Int) {
    private val tiles = sortedMapOf<Int, Bitmap>()
    private var top = 0
    private var version by mutableIntStateOf(0)

    val screens: Int
        get() = version.let { tiles.size }

    fun tile(index: Int): Bitmap? = version.let { tiles[top.floorDiv(tileRows) + index] }

    fun clear() {
        tiles.clear()
        top = 0
        version++
    }

    fun put(rows: SmallRows) {
        var row = rows.top
        val last = rows.top + rows.rows
        while (row < last) {
            val index = row.floorDiv(tileRows)
            val within = row.mod(tileRows)
            val count = minOf(last - row, tileRows - within)
            tiles
                .getOrPut(index) { createBitmap(width, tileRows) }
                .setPixels(rows.pixels, (row - rows.top) * width, width, 0, within, width, count)
            row += count
        }
        top = minOf(top, rows.top)
        version++
    }
}

/**
 * [shift] is how far the strip has moved along to keep its newest screen in view. The oldest in
 * view [fades] when there is more of the page before it. Every screen has its whole frame from the
 * start and fills up in it.
 */
@Composable
internal fun PageStripView(
    strip: PageStrip,
    shift: () -> Float,
    fades: Boolean,
    modifier: Modifier = Modifier,
) {
    val edge = CapTheme.colors.onCanvas.copy(alpha = 0.24f)
    val empty = CapTheme.colors.quietFill
    Canvas(modifier) {
        val gap = TILE_GAP.toPx()
        val line = 1.dp.toPx()
        val tile = Size(size.height * strip.width / strip.tileRows, size.height)
        for (index in 0 until strip.screens) {
            val left = index * (tile.width + gap) - shift()
            if (left + tile.width < 0f || left > size.width) continue
            val picture = strip.tile(index) ?: continue
            val before = shift() / (tile.width + gap)
            val alpha =
                if (fades) (OLDEST + (index - before)).coerceIn(OLDEST, 1f).orWhole(before) else 1f
            val frame = Rect(Offset(left, 0f), tile).deflate(line / 2)
            val radius = CornerRadius(TILE_RADIUS.toPx())
            val shape = Path().apply { addRoundRect(RoundRect(frame, radius)) }
            clipPath(shape) {
                drawRect(empty, frame.topLeft, frame.size, alpha)
                drawImage(
                    picture.asImageBitmap(),
                    dstOffset = IntOffset(left.roundToInt(), 0),
                    dstSize = IntSize(tile.width.roundToInt(), tile.height.roundToInt()),
                    alpha = alpha,
                    filterQuality = FilterQuality.Medium,
                )
            }
            drawPath(shape, edge, alpha, Stroke(line))
        }
    }
}

/** Nothing fades while the whole page is in view, with nothing [before] it. */
private fun Float.orWhole(before: Float) = lerp(1f, this, before.coerceIn(0f, 1f))

private const val OLDEST = 0.35f
internal val TILE_GAP = 4.dp
internal val TILE_RADIUS = 4.dp
