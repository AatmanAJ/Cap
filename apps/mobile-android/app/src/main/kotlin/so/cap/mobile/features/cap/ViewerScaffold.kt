package so.cap.mobile.features.cap

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import so.cap.mobile.designsystem.CapTheme
import so.cap.mobile.designsystem.toastsStandHere

internal object ViewerSizes {
    val bar = 52.dp
    val timeline = 56.dp
    val strip = 64.dp
    val stripInset = 52.dp
    val stripPictureWidth = 80.dp
    val stripPictureHeight = 46.dp
    val smallestStage = 132.dp
    val smallestVideo = 112.dp
    val fullTimelineInset = 20.dp
}

/**
 * The Cap page. Scrolling the conversation, going full screen and picture in picture all move the
 * same video, so it never has to be handed to another surface and never blinks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ViewerScaffold(
    viewer: ViewerState,
    aspect: () -> Float,
    inPane: Boolean,
    hasTimeline: Boolean,
    room: Density.(width: Int) -> Float,
    bar: @Composable () -> Unit,
    stage: @Composable () -> Unit,
    timeline: @Composable () -> Unit,
    strip: @Composable () -> Unit,
    feed: @Composable () -> Unit,
    composer: @Composable () -> Unit,
    wordsHeight: () -> Int?,
    words: () -> Float,
    modifier: Modifier = Modifier,
) {
    val window = LocalWindowInfo.current.containerSize
    val bars = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
    val cutout = WindowInsets.displayCutout
    val keyboard = WindowInsets.ime
    val keyboardToBe = WindowInsets.imeAnimationTarget
    val navy = CapTheme.colors.viewer
    val canvas = CapTheme.colors.canvas
    var origin by remember { mutableStateOf(Offset.Zero) }
    Layout(
        contents =
            listOf(
                { Box(Modifier.read(0f)) { feed() } },
                { Box(Modifier.read(1f).toastsStandHere()) { composer() } },
                { Box(Modifier.background(canvas)) },
                { Box(Modifier.background(navy)) },
                { Box(Modifier.background(navy)) },
                { Box(Modifier.read(-4f)) { bar() } },
                { Box(Modifier.read(-3f)) { strip() } },
                { Box(Modifier.background(Color.Black)) },
                { Box(Modifier.read(-2f)) { stage() } },
                { Box(Modifier.read(-1f)) { timeline() } },
            ),
        modifier =
            modifier.background(canvas).onGloballyPositioned { origin = it.positionInWindow() },
    ) { slots, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val top = if (inPane) 0 else bars.getTop(this)
        val bottom = if (inPane) 0 else bars.getBottom(this)
        val typing = keyboard.getBottom(this)
        val covered = if (inPane) 0 else max(typing, bottom)
        val ratio = aspect()
        val feedWidth = ViewerGeometry.besideWidth(width.toFloat(), height.toFloat(), density)
        val geometry =
            geometry(
                width,
                height + if (inPane) typing else 0,
                top,
                bottom,
                ratio,
                feedWidth,
                hasTimeline,
                room(width),
                viewer.given,
            )
        val uncut = geometry.copy(given = 0f)
        viewer.openWidth = geometry.openPicture().width
        viewer.openBeside = viewer.openWidth < geometry.stageWidth - 1f
        viewer.openTop = (bars.getTop(this) + ViewerSizes.bar.roundToPx()).toFloat()
        val feedLeft = (width - geometry.feedWidth).roundToInt().takeIf { geometry.isBeside } ?: 0
        // Under an open video the list ends at the composer, so nothing hides behind it. Once the
        // video moves the list takes the most height it can get, and shrinking never measures it
        // again.
        val feedTop =
            when {
                geometry.isBeside -> top
                viewer.isOpen -> uncut.openHeight.roundToInt()
                viewer.way is Yielding.Video -> (uncut.openHeight - uncut.canGive).roundToInt()
                else -> geometry.shrunkHeight.roundToInt()
            }
        val column = Constraints(maxWidth = width - feedLeft)
        val field = slots[1].one().measure(column)
        val feedHeight = (height - feedTop - field.height - covered).coerceAtLeast(0)
        val floor =
            slots[2].one().measure(Constraints.fixed(width - feedLeft, field.height + covered))
        val talk = slots[0].one().measure(Constraints.fixed(width - feedLeft, feedHeight))
        // The keyboard is on its way for a while, and the video should make that room only once.
        val under = if (inPane) 0 else max(keyboardToBe.getBottom(this), bottom)
        val has = height - uncut.openHeight - field.height - under
        viewer.measured(
            geometry.range,
            uncut.canGive,
            uncut.yieldTo(wordsHeight()?.let { it - has }),
        )
        val headerWidth = geometry.stageWidth.roundToInt()
        val header =
            slots[3].one().measure(Constraints.fixed(headerWidth, uncut.openHeight.roundToInt()))
        // One window has one colour of status icons, so what is behind them is navy all along.
        val statusBar = slots[4].one().measure(Constraints.fixed(width, top))
        val barRow =
            slots[5].one().measure(Constraints.fixed(headerWidth, ViewerSizes.bar.roundToPx()))
        val stripRow =
            slots[6].one().measure(Constraints.fixed(headerWidth, ViewerSizes.strip.roundToPx()))
        val full = viewer.isFull
        val stageWidth = if (full) window.width else headerWidth
        val stageHeight = if (full) window.height else geometry.stageHeight.roundToInt()
        val backdrop = slots[7].one().measure(Constraints.fixed(window.width, window.height))
        val picture = slots[8].one().measure(Constraints.fixed(stageWidth, stageHeight))
        val inset =
            if (full) {
                ViewerSizes.fullTimelineInset.roundToPx() +
                    max(
                        cutout.getLeft(this, LayoutDirection.Ltr),
                        cutout.getRight(this, LayoutDirection.Ltr),
                    )
            } else 0
        val fullBottom = max(bars.getBottom(this), ViewerSizes.fullTimelineInset.roundToPx() / 2)
        val track =
            slots[9]
                .one()
                .measure(Constraints.fixedWidth((stageWidth - inset * 2).coerceAtLeast(0)))
        viewer.screenHeight = window.height.toFloat()
        viewer.room =
            Rect(
                0f,
                (cutout.getTop(this) + ViewerSizes.bar.roundToPx()).toFloat(),
                window.width.toFloat(),
                (window.height - track.height - fullBottom).toFloat(),
            )
        val own = ViewerGeometry.fitted(ratio, stageWidth.toFloat(), stageHeight.toFloat())
        val open = geometry.openPicture()
        val small = geometry.stripPicture(layoutDirection == LayoutDirection.Rtl)
        val whole = ViewerGeometry.fitted(ratio, window.width.toFloat(), window.height.toFloat())
        layout(width, height) {
            val headerBottom = geometry.headerHeight(viewer.shrunk).roundToInt()
            talk.placeRelativeWithLayer(
                feedLeft,
                if (geometry.isBeside) feedTop else headerBottom,
            ) {
                alpha = words()
            }
            floor.placeRelative(feedLeft, height - floor.height)
            field.placeRelativeWithLayer(feedLeft, height - covered - field.height) {
                alpha = words()
            }
            header.placeRelative(0, headerBottom - header.height)
            statusBar.place(0, 0)
            barRow.placeRelativeWithLayer(0, top) {
                translationY = (ViewerSizes.strip - ViewerSizes.bar).toPx() / 2f * viewer.shrunk
                alpha = (1f - viewer.fullness * 4f).coerceIn(0f, 1f) * words()
            }
            if (viewer.showsStrip) {
                stripRow.placeRelativeWithLayer(0, top) {
                    alpha = ((viewer.shrunk - 0.6f) / 0.4f).coerceIn(0f, 1f) * words()
                }
            }
            val shift = -origin
            backdrop.placeWithLayer(0, 0) {
                translationX = shift.x
                translationY = shift.y
                alpha = viewer.fullness
            }
            // Placed where it rests, not moved there by the layer: a shared element is only told
            // about placement, and would fly to the wrong spot.
            val rest = (open.topLeft - own.topLeft).round()
            picture.placeWithLayer(rest) {
                val inline = lerp(open, small, viewer.shrunk)
                val target = lerp(inline, whole.translate(shift), viewer.fullness)
                move(own, target.translate(-rest.toOffset()))
            }
            val timelineTop =
                if (full) {
                    window.height - track.height - fullBottom
                } else if (geometry.isBeside) {
                    (geometry.stageTop + geometry.stageHeight).roundToInt()
                } else {
                    headerBottom - track.height
                }
            // Seen or not, a placed timeline takes the taps meant for the strip under it.
            if (viewer.showsTimeline)
                track.placeWithLayer(inset, timelineTop) {
                    if (full) {
                        translationX = shift.x
                        translationY = shift.y
                        alpha =
                            viewer.controlsAlpha *
                                viewer.clear *
                                ((viewer.fullness - 0.7f) / 0.3f).coerceIn(0f, 1f)
                    } else {
                        alpha =
                            words() *
                                (1f - viewer.shrunk / TIMELINE_GONE).coerceIn(0f, 1f) *
                                (1f - viewer.fullness * 4f).coerceIn(0f, 1f)
                    }
                }
        }
    }
}

private fun List<Measurable>.one() = single()

private fun GraphicsLayerScope.move(from: Rect, to: Rect) {
    val factor = if (from.width > 0f) to.width / from.width else 1f
    transformOrigin = TransformOrigin(0f, 0f)
    if (abs(factor - 1f) < 0.001f) {
        translationX = (to.left - from.left).roundToInt().toFloat()
        translationY = (to.top - from.top).roundToInt().toFloat()
    } else {
        scaleX = factor
        scaleY = factor
        translationX = to.left - from.left * factor
        translationY = to.top - from.top * factor
    }
}

private fun Density.geometry(
    width: Int,
    height: Int,
    top: Int,
    bottom: Int,
    aspect: Float,
    feedWidth: Float,
    hasTimeline: Boolean,
    room: Float,
    given: Float,
) =
    ViewerGeometry(
        width = width.toFloat(),
        height = height.toFloat(),
        top = top.toFloat(),
        bottom = bottom.toFloat(),
        aspect = aspect,
        bar = ViewerSizes.bar.toPx(),
        timeline = if (hasTimeline) ViewerSizes.timeline.toPx() else 0f,
        strip = ViewerSizes.strip.toPx(),
        stripInset = ViewerSizes.stripInset.toPx(),
        stripPictureWidth = ViewerSizes.stripPictureWidth.toPx(),
        stripPictureHeight = ViewerSizes.stripPictureHeight.toPx(),
        room = room,
        smallestStage = ViewerSizes.smallestStage.toPx(),
        smallestVideo = ViewerSizes.smallestVideo.toPx(),
        feedWidth = feedWidth,
        given = given,
    )

/** The words are measured first and the video is drawn last, but a page is read from its top. */
private fun Modifier.read(order: Float): Modifier = semantics {
    isTraversalGroup = true
    traversalIndex = order
}
