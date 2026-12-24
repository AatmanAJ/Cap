package so.cap.mobile.features.studio

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.min
import kotlin.math.roundToInt
import so.cap.mobile.designsystem.CapMotion

/**
 * The gap that leaves the last item in [room] half shown, so that a row that goes on says so. A row
 * that fits keeps the [least].
 */
internal fun peekingGap(widths: List<Float>, room: Float, least: Float): Float {
    if (widths.sum() + least * (widths.size - 1) <= room) return least
    var gap = least
    var before = 0f
    for ((index, width) in widths.withIndex()) {
        if (index > 0) {
            val spare = room - before - width * SHOWN
            if (spare < least * index) break
            gap = spare / index
        }
        before += width
    }
    return gap
}

/**
 * How wide [count] equal cards are: at least [least], with the last one half shown if they go on.
 */
internal fun peekingWidth(count: Int, room: Dp, least: Dp, gap: Dp): Dp {
    if (least * count + gap * (count - 1) <= room) return least
    val whole = ((room - least * SHOWN) / (least + gap)).toInt().coerceAtLeast(1)
    return max(least, (room - gap * whole) / (whole + SHOWN))
}

/** How large the pictures of a strip are, and how far apart. */
internal class StripFit(val picture: Dp, val gap: Dp)

/**
 * The largest picture up to [most] with which the strip either fits [room] or ends on a half-shown
 * one, without tearing the others apart for it.
 */
internal fun fitStrip(room: Dp, most: Dp, gap: Dp, widths: (Dp) -> List<Dp>): StripFit {
    var picture = most
    while (picture >= most * SMALLEST_SHARE) {
        val found = peekingGap(widths(picture).map { it.value }, room.value, gap.value).dp
        if (found <= gap * WIDEST_GAP) return StripFit(picture, found)
        picture -= 2.dp
    }
    return StripFit(most, gap)
}

/** A grid of cards. When not [whole] it scrolls. */
internal class CardGrid(val columns: Int, val picture: Dp, val whole: Boolean)

/**
 * The columns that show all of [count] cards at once with the largest pictures, or, where that
 * makes them too small to tell apart, a grid that scrolls and ends on a half-shown row.
 */
internal fun cardGrid(
    count: Int,
    width: Dp,
    height: Dp,
    /** Width over height of a picture. */
    aspect: Float,
    /** What a card has beside its picture, across and down. */
    around: Dp,
    name: Dp,
    gap: Dp,
): CardGrid {
    val wide = aspect > WIDE_PICTURE
    val least = if (wide) 88.dp else 52.dp
    fun cell(columns: Int) = (width - gap * (columns - 1)) / columns - around
    var best: CardGrid? = null
    for (columns in 1..count) {
        val across = cell(columns)
        if (across < least) break
        val rows = (count + columns - 1) / columns
        val down = (height - gap * (rows - 1)) / rows - around - name
        val picture = min(min(across / aspect, down), LARGEST_PICTURE)
        if (picture * aspect >= least && picture > (best?.picture ?: 0.dp))
            best = CardGrid(columns, picture, true)
    }
    if (best != null) return best
    val target = if (wide) 150.dp else 84.dp
    val columns = ((width + gap) / (target + around + gap)).toInt().coerceIn(if (wide) 2 else 3, 8)
    val full = min(cell(columns) / aspect, LARGEST_PICTURE)
    var picture = full
    while (picture >= full * SMALLEST_SHARE) {
        val shown = (height + gap) / (picture + around + name + gap)
        if (shown < 1 || shown % 1 in HALF_SHOWN) return CardGrid(columns, picture, false)
        picture -= 2.dp
    }
    return CardGrid(columns, full, false)
}

/** Fades the ends of what [state] scrolls for as long as there is more behind them. */
@Composable
internal fun Modifier.fadingEnds(state: ScrollableState, vertical: Boolean = false): Modifier {
    val before by
        animateFloatAsState(
            if (state.canScrollBackward) 1f else 0f,
            CapMotion.fade(),
            label = "before",
        )
    val after by
        animateFloatAsState(
            if (state.canScrollForward) 1f else 0f,
            CapMotion.fade(),
            label = "after",
        )
    return graphicsLayer {
        compositingStrategy =
            if (before > 0f || after > 0f) CompositingStrategy.Offscreen
            else CompositingStrategy.Auto
    }
        .drawWithContent {
            drawContent()
            val reach = FADE.toPx()
            val length = if (vertical) size.height else size.width
            fun fade(share: Float, atEnd: Boolean) {
                if (share <= 0f) return
                val from = if (atEnd) length - reach else 0f
                val ends = listOf(Color.Black.copy(alpha = 1f - share * FADED), Color.Black)
                val colours = if (atEnd) ends.reversed() else ends
                drawRect(
                    if (vertical) Brush.verticalGradient(colours, from, from + reach)
                    else Brush.horizontalGradient(colours, from, from + reach),
                    if (vertical) Offset(0f, from) else Offset(from, 0f),
                    if (vertical) Size(size.width, reach) else Size(reach, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
            fade(before, atEnd = false)
            fade(after, atEnd = true)
        }
}

/**
 * A row for things of any width. When they fit, [spread] gives what is left to the gaps. When they
 * don't, it scrolls, fades and leaves the last one half shown.
 */
@Composable
internal fun PeekingRow(
    modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
    spread: Boolean = false,
    gap: Dp = 0.dp,
    margin: Dp = 8.dp,
    content: @Composable () -> Unit,
) {
    var room = 0
    Layout(
        content,
        modifier
            .layout { measurable, constraints ->
                room = constraints.maxWidth
                val placeable = measurable.measure(constraints)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .fadingEnds(scroll)
            .horizontalScroll(scroll),
    ) { measurables, constraints ->
        val placeables = measurables.map {
            it.measure(Constraints(maxHeight = constraints.maxHeight))
        }
        val side = margin.roundToPx()
        val widths = placeables.map { it.width.toFloat() }
        val spare = room - side * 2 - widths.sum()
        val fits = spare >= gap.toPx() * (widths.size - 1)
        val between =
            when {
                !fits -> peekingGap(widths, (room - side).toFloat(), gap.toPx())
                spread && widths.size > 1 -> spare / (widths.size - 1)
                else -> gap.toPx()
            }
        val whole = side * 2 + widths.sum() + between * (widths.size - 1).coerceAtLeast(0)
        val height =
            if (constraints.hasBoundedHeight) constraints.maxHeight
            else placeables.maxOfOrNull { it.height } ?: 0
        layout(if (fits) room else whole.roundToInt(), height) {
            var x = side.toFloat()
            for (placeable in placeables) {
                placeable.placeRelative(x.roundToInt(), (height - placeable.height) / 2)
                x += placeable.width + between
            }
        }
    }
}

/** A hairline round a picture, so a dark one keeps its shape on the dark page. */
internal fun Modifier.hairline(radius: Dp): Modifier = drawWithContent {
    drawContent()
    val line = HAIRLINE.toPx()
    drawRoundRect(
        Color.White.copy(alpha = 0.18f),
        Offset(line / 2, line / 2),
        Size(size.width - line, size.height - line),
        CornerRadius(radius.toPx() - line / 2),
        Stroke(line),
    )
}

internal const val WIDE_PICTURE = 1.2f
private const val SMALLEST_SHARE = 0.7f
private const val WIDEST_GAP = 1.7f
private val HALF_SHOWN = 0.4f..0.7f
private val LARGEST_PICTURE = 200.dp
private val FADE = 24.dp
/** So much of the last thing is still to be seen at the very edge. */
private const val FADED = 0.85f
internal const val SHOWN = 0.55f
private val HAIRLINE = 1.dp
