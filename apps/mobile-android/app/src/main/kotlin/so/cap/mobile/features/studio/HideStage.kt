package so.cap.mobile.features.studio

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import so.cap.kit.HiddenArea
import so.cap.kit.HideBox
import so.cap.kit.HideGrip
import so.cap.kit.HideInsets
import so.cap.kit.HideSnapping
import so.cap.kit.StudioFrame
import so.cap.kit.StudioRect
import so.cap.mobile.R
import so.cap.mobile.designsystem.CapMotion
import so.cap.mobile.designsystem.CapTheme
import so.cap.mobile.designsystem.rememberCapHaptics

/**
 * A finger on a hidden area. The box follows the finger exactly, and a spring pulls it the last bit
 * to the text or edge it is about to line up with.
 */
private class HideDrag(
    private val hide: HideModel,
    private val scope: CoroutineScope,
    private val reach: Offset,
    private val onSnap: () -> Unit,
) {
    private var id: String? = null
    private var grip: HideGrip? = null
    private var from = HideBox(0.0, 0.0, 0.0, 0.0)
    private var pull = Animatable(HideInsets(0.0, 0.0, 0.0, 0.0), InsetsConverter)
    private var settling: Job? = null
    private var following: Job? = null
    private var raw by mutableStateOf<HideBox?>(null)
    private var target: HideBox? = null

    private val box: HideBox?
        get() = raw?.grown(pull.value)

    fun begin(area: HiddenArea?, held: HideGrip?, start: HideBox) {
        finish()
        id = area?.id
        grip = held
        from = start
        pull = Animatable(HideInsets(0.0, 0.0, 0.0, 0.0), InsetsConverter)
        raw = start
        target = start
        following = scope.launch { snapshotFlow { box }.collect { it?.let(::apply) } }
    }

    fun moveBy(dx: Double, dy: Double) {
        val held = grip
        val next =
            held?.dragged(from, dx, dy)
                ?: HideBox.between(from.x, from.y, from.x + dx, from.y + dy).clipped()
        val snapped =
            HideSnapping.snap(
                if (held == null) HideSnapping.swiped(next, hide.lines, reach.y * THINNEST)
                else next,
                hide.lines,
                reach.x.toDouble(),
                reach.y.toDouble(),
                moving = held == HideGrip.INSIDE,
            )
        val before = target
        val was = raw
        if (before != null && was != null && caught(was, before) < caught(next, snapped)) onSnap()
        raw = next
        target = snapped
        val wanted =
            HideInsets(
                next.x - snapped.x,
                next.y - snapped.y,
                snapped.right - next.right,
                snapped.bottom - next.bottom,
            )
        scope.launch { pull.animateTo(wanted, CapMotion.snappy()) }
    }

    private fun caught(free: HideBox, snapped: HideBox): Int =
        listOf(
                free.x != snapped.x,
                free.y != snapped.y,
                free.right != snapped.right,
                free.bottom != snapped.bottom,
            )
            .count { it }

    fun release() {
        val free = raw ?: return
        val end = target ?: return
        val wanted =
            HideInsets(
                free.x - end.x,
                free.y - end.y,
                end.right - free.right,
                end.bottom - free.bottom,
            )
        settling = scope.launch {
            pull.animateTo(wanted, CapMotion.snappy())
            finish()
        }
    }

    /** Leaves the box exactly where it was headed. */
    fun finish() {
        val end = target ?: return
        target = null
        following?.cancel()
        apply(end)
        raw = null
        hide.finish()
        settling?.cancel()
    }

    private fun apply(box: HideBox) {
        val area = id
        when {
            area == null -> hide.draw(box)
            grip == HideGrip.INSIDE -> hide.move(area, box)
            else -> hide.resize(area, box)
        }
    }

    private companion object {
        // Times the snapping distance: 24 dp, about a line of body text.
        const val THINNEST = 3.0

        val InsetsConverter =
            TwoWayConverter<HideInsets, AnimationVector4D>(
                {
                    AnimationVector4D(
                        it.left.toFloat(),
                        it.top.toFloat(),
                        it.right.toFloat(),
                        it.bottom.toFloat(),
                    )
                },
                {
                    HideInsets(
                        it.v1.toDouble(),
                        it.v2.toDouble(),
                        it.v3.toDouble(),
                        it.v4.toDouble(),
                    )
                },
            )
    }
}

/** The hidden areas on the video itself, for drawing, moving, resizing and removing them. */
@Composable
internal fun HideStage(
    editor: StudioEditorModel,
    hide: HideModel,
    stills: HideStills,
    frame: StudioFrame,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val haptics = rememberCapHaptics()
    val scope = rememberCoroutineScope()
    val display = frame.display
    val snap = with(density) { SNAP.toPx() }
    val drag =
        remember(hide, display) {
            HideDrag(
                hide,
                scope,
                Offset((snap / display.width).toFloat(), (snap / display.height).toFloat()),
            ) {
                haptics.detent()
            }
        }
    LaunchedEffect(hide, hide.time) { hide.prepare() }
    DisposableEffect(hide) { onDispose { hide.rest() } }
    val visible = hide.areas.mapNotNull { area -> hide.shown(area)?.let { area to it } }
    val latest by rememberUpdatedState(visible)
    val middle = stringResource(R.string.hide_middle)
    Box(
        modifier
            .fillMaxSize()
            .testTag("hide-stage")
            .semantics {
                onClick(middle) {
                    hide.hide(MIDDLE)
                    true
                }
            }
            .pointerInput(drag, display) {
                val reach = GRIP.toPx().toDouble()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (editor.isPlaying) editor.pause()
                    drag.finish()
                    val point = down.position
                    val x = (point.x - display.x) / display.width
                    val y = (point.y - display.y) / display.height
                    fun grip(box: HideBox): HideGrip? =
                        display.placed(box).let {
                            HideGrip.at(
                                point.x.toDouble(),
                                point.y.toDouble(),
                                it.left.toDouble(),
                                it.top.toDouble(),
                                it.right.toDouble(),
                                it.bottom.toDouble(),
                                reach,
                            )
                        }
                    val held =
                        latest
                            .sortedByDescending { (area, _) -> area.id == hide.selected }
                            .firstNotNullOfOrNull { (area, box) ->
                                grip(box)?.let { Triple(area, box, it) }
                            }
                    val moved =
                        awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (moved == null) {
                        if (currentEvent.changes.any { it.pressed }) return@awaitEachGesture
                        haptics.detent()
                        val slack = TAP.toPx()
                        val tapped = held?.takeIf { (_, box) ->
                            display.placed(box).inflate(slack).contains(point)
                        }
                        val line = HideSnapping.line(x, y, hide.lines, slack / display.height)
                        when {
                            tapped != null -> hide.select(tapped.first.id)
                            hide.selected != null -> hide.select(null)
                            line != null -> hide.hide(line)
                        }
                        return@awaitEachGesture
                    }
                    if (held == null) {
                        val start = HideBox(x.coerceIn(0.0, 1.0), y.coerceIn(0.0, 1.0), 0.0, 0.0)
                        drag.begin(null, null, start)
                    } else {
                        hide.select(held.first.id)
                        drag.begin(held.first, held.third, held.second)
                    }
                    fun follow(position: Offset) =
                        drag.moveBy(
                            (position.x - point.x) / display.width,
                            (position.y - point.y) / display.height,
                        )
                    follow(moved.position)
                    drag(moved.id) {
                        it.consume()
                        follow(it.position)
                    }
                    drag.release()
                }
            }
    ) {
        TextHints(hide, display, visible.isEmpty() && !editor.isPlaying)
        visible.forEachIndexed { index, (area, box) ->
            // The picture is painted a moment after the finger moves. The outline waits for it.
            val painted = stills.painted.firstOrNull { it.area.id == area.id }?.box
            HiddenOutline(
                hide = hide,
                area = area,
                place = display.placed(painted ?: box),
                selected = area.id == hide.selected && !editor.isPlaying,
                quiet = editor.isPlaying,
                number = index + 1,
            )
        }
    }
    LaunchedEffect(editor.isPlaying) { if (editor.isPlaying) drag.finish() }
}

private fun StudioRect.placed(box: HideBox): Rect =
    Rect(
        (x + box.x * width).toFloat(),
        (y + box.y * height).toFloat(),
        (x + box.right * width).toFloat(),
        (y + box.bottom * height).toFloat(),
    )

/** Until something is hidden, the text that one tap would hide is faintly marked. */
@Composable
private fun TextHints(hide: HideModel, display: StudioRect, shown: Boolean) {
    val strength by
        animateFloatAsState(
            if (shown) 1f else 0f,
            CapMotion.fade(),
            label = "text that can be hidden",
        )
    val colour = CapTheme.colors.focus
    Canvas(Modifier.fillMaxSize()) {
        if (strength == 0f) return@Canvas
        for (line in hide.lines) {
            val place = display.placed(line)
            drawRoundRect(
                colour.copy(alpha = 0.2f * strength),
                place.topLeft,
                place.size,
                CornerRadius(4.dp.toPx()),
            )
        }
    }
}

/** Drawn around the box and not over it, so a hidden line and the words beside it stay readable. */
@Composable
private fun HiddenOutline(
    hide: HideModel,
    area: HiddenArea,
    place: Rect,
    selected: Boolean,
    quiet: Boolean,
    number: Int,
) {
    val handles by
        animateFloatAsState(
            if (selected) 1f else 0f,
            CapMotion.bouncy(),
            label = "corner handles",
        )
    val line by
        animateFloatAsState(
            if (quiet) 0f else if (selected) 1f else 0.6f,
            CapMotion.fade(),
            label = "outline",
        )
    val colour = CapTheme.colors.focus
    Canvas(Modifier.fillMaxSize()) {
        val stroke = if (selected) 1.5.dp.toPx() else 1.dp.toPx()
        val around = place.inflate(stroke / 2)
        if (line > 0f)
            drawRoundRect(
                colour.copy(alpha = line),
                around.topLeft,
                around.size,
                CornerRadius(3.dp.toPx()),
                Stroke(stroke),
            )
        if (handles <= 0f) return@Canvas
        val radius = HANDLE.toPx()
        val ring = 1.dp.toPx()
        // Beside the box and level with its corners. Above or below are the next lines of text.
        val left = around.left - APART.toPx() - radius - ring
        val right = around.right + APART.toPx() + radius + ring
        val inset = around.height / 2 - radius - ring
        val rows =
            if (inset < radius + 2 * ring) listOf(around.center.y)
            else listOf(around.center.y - inset, around.center.y + inset)
        for (x in listOf(left, right)) for (y in rows) {
            drawCircle(Color.White, (radius + ring) * handles, Offset(x, y))
            drawCircle(colour, radius * handles, Offset(x, y))
        }
    }
    HiddenSemantics(hide, area, place, selected, number)
}

@Composable
private fun HiddenSemantics(
    hide: HideModel,
    area: HiddenArea,
    place: Rect,
    chosen: Boolean,
    number: Int,
) {
    val density = LocalDensity.current
    val label = stringResource(R.string.hide_area_label, number, hideStyleLabel(area.style))
    val nudges =
        listOf(
            stringResource(R.string.hide_move_up) to HideInsets(0.0, NUDGE, 0.0, -NUDGE),
            stringResource(R.string.hide_move_down) to HideInsets(0.0, -NUDGE, 0.0, NUDGE),
            stringResource(R.string.hide_move_left) to HideInsets(NUDGE, 0.0, -NUDGE, 0.0),
            stringResource(R.string.hide_move_right) to HideInsets(-NUDGE, 0.0, NUDGE, 0.0),
        )
    val larger = stringResource(R.string.hide_larger)
    val smaller = stringResource(R.string.hide_smaller)
    val remove = stringResource(R.string.hide_remove)
    fun box() = hide.shown(area)
    val actions = buildList {
        for ((name, by) in nudges) add(
            CustomAccessibilityAction(name) {
                box()?.let {
                    hide.move(area.id, it.grown(by).inside())
                    hide.finish()
                }
                true
            }
        )
        for ((name, by) in listOf(larger to NUDGE / 2, smaller to -NUDGE / 2)) add(
            CustomAccessibilityAction(name) {
                box()
                    ?.grown(HideInsets(by, by, by, by))
                    ?.takeIf {
                        it.width > 0.02 && it.height > 0.02
                    }
                    ?.let {
                        hide.resize(area.id, it)
                        hide.finish()
                    }
                true
            }
        )
        add(
            CustomAccessibilityAction(remove) {
                hide.remove(area.id)
                true
            }
        )
    }
    Box(
        Modifier.offset { IntOffset(place.left.roundToInt(), place.top.roundToInt()) }
            .requiredSize(
                with(density) { place.width.toDp() },
                with(density) { place.height.toDp() },
            )
            .testTag("hidden-area-$number")
            .semantics {
                contentDescription = label
                selected = chosen
                customActions = actions
                onClick {
                    hide.select(area.id)
                    true
                }
            }
    )
}

private val SNAP = 8.dp
private val GRIP = 28.dp
private val TAP = 10.dp
private val HANDLE = 4.dp
private val APART = 2.dp
private const val NUDGE = 0.02
private val MIDDLE = HideBox(0.25, 0.45, 0.5, 0.1)
