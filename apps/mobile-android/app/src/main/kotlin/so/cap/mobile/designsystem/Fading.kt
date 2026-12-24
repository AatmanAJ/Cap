package so.cap.mobile.designsystem

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

internal fun Modifier.fadingSides(scroll: ScrollState): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.Offscreen
}
    .drawWithContent {
        drawContent()
        val reach = 40.dp.toPx()
        val shown = listOf(Color.Transparent, Color.Black)
        if (scroll.canScrollBackward) {
            drawRect(
                Brush.horizontalGradient(shown, 0f, reach),
                size = Size(reach, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
        if (scroll.canScrollForward) {
            val start = size.width - reach
            drawRect(
                Brush.horizontalGradient(shown.reversed(), start, size.width),
                topLeft = Offset(start, 0f),
                size = Size(reach, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
    }

/**
 * What scrolls under a heading or behind buttons fades before it gets there, and is gone while it
 * would still touch.
 */
internal fun Modifier.fadingEnds(scroll: ScrollState): Modifier =
    fadingEnds(
        { scroll.value },
        { if (scroll.maxValue == Int.MAX_VALUE) 0 else scroll.maxValue - scroll.value },
    )

internal fun Modifier.fadingEnds(list: LazyListState): Modifier =
    fadingEnds(
        {
            if (list.firstVisibleItemIndex > 0) Int.MAX_VALUE else list.firstVisibleItemScrollOffset
        },
        { if (list.canScrollForward) Int.MAX_VALUE else 0 },
    )

private fun Modifier.fadingEnds(above: () -> Int, below: () -> Int): Modifier = graphicsLayer {
    compositingStrategy =
        if (above() > 0 || below() > 0) CompositingStrategy.Offscreen else CompositingStrategy.Auto
}
    .drawWithContent {
        drawContent()
        val reach = 24.dp.toPx()
        fun fade(hidden: Int, from: Float, to: Float) {
            val gone = (hidden / reach).coerceIn(0f, 1f)
            if (gone == 0f) return
            val edge = Color.Black.copy(alpha = 1f - gone)
            drawRect(
                Brush.verticalGradient(
                    0f to edge,
                    CLEAR to edge,
                    1f to Color.Black,
                    startY = from,
                    endY = to,
                ),
                topLeft = Offset(0f, minOf(from, to)),
                size = Size(size.width, reach),
                blendMode = BlendMode.DstIn,
            )
        }
        fade(above(), 0f, reach)
        fade(below(), size.height, size.height - reach)
    }

private const val CLEAR = 0.3f
