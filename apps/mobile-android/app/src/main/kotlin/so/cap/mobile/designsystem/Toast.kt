package so.cap.mobile.designsystem

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.Ref
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import so.cap.mobile.R
import so.cap.mobile.app.ContentMark
import so.cap.mobile.app.Toast
import so.cap.mobile.app.ToastCenter

/**
 * Shows a message where it covers no title and no control: on the bar at the bottom of the screen,
 * or above the gesture bar. A screen with a bar says so once with [toastsStandHere].
 */
@Composable
fun ToastHost(center: ToastCenter, modifier: Modifier = Modifier) {
    val current by center.current.collectAsState()
    val toast = latest(current)
    val floor = LocalToastFloor.current
    val isHere = current != null && floor?.hasSheet != true
    SideEffect {
        floor?.center = center
        floor?.isTaken = isHere
    }
    val haptics = rememberCapHaptics()
    LaunchedEffect(current?.id) {
        val shown = current ?: return@LaunchedEffect
        when (shown.style) {
            Toast.Style.Error -> haptics.reject()
            Toast.Style.Success -> haptics.confirm()
            Toast.Style.Info -> haptics.tick()
        }
    }

    val stand = remember { MutableTransitionState(false) }
    stand.targetState = isHere && !waitsForKeyboard(current?.id, isHere, stand.targetState)
    val coming = rememberTransition(stand, label = "toast")
    val alpha by coming.animateFloat({ CapMotion.fade() }) { if (it) 1f else 0f }
    val low by
        coming.animateFloat({
            if (targetState) CapMotion.bouncy(ONE_PIXEL) else CapMotion.snappy(ONE_PIXEL)
        }) {
            if (it) 0f else 1f
        }
    BoxWithConstraints(modifier.fillMaxSize()) {
        if (isHere || stand.currentState) {
            val density = LocalDensity.current
            val safe = WindowInsets.safeDrawing
            val direction = LocalLayoutDirection.current
            val edge = floor?.highest(limit = constraints.maxHeight * HIGHEST_BAR)
            val bar = edge?.place
            val gap = edge?.gap ?: ToastGap
            val ground = constraints.maxHeight - safe.getBottom(density).toFloat()
            val bottom = minOf(ground, bar?.top ?: ground)
            val stands by
                animateFloatAsState(
                    bottom,
                    if (stand.currentState && stand.targetState) CapMotion.snappy() else snap(),
                    label = "toast floor",
                )
            val left = maxOf(bar?.left ?: 0f, safe.getLeft(density, direction).toFloat())
            val right =
                minOf(
                    bar?.right ?: Float.MAX_VALUE,
                    constraints.maxWidth - safe.getRight(density, direction).toFloat(),
                )
            Box(
                Modifier.graphicsLayer {
                        this.alpha = alpha.coerceIn(UNSEEN, 1f)
                        translationY = low * SLIDE.toPx()
                    }
                    .layout { measurable, room ->
                        val margin = 20.dp.toPx()
                        val width = (right - left - margin * 2).roundToInt().coerceAtLeast(0)
                        val placeable = measurable.measure(Constraints(maxWidth = width))
                        layout(room.maxWidth, room.maxHeight) {
                            placeable.place(
                                ((left + right - placeable.width) / 2).roundToInt(),
                                ((stands - gap.toPx()).roundToInt() - placeable.height)
                                    .coerceAtLeast(safe.getTop(density)),
                            )
                        }
                    }
            ) {
                if (toast != null) SaidToast(toast, center)
            }
        }
    }
}

/** The toast while its sheet is open. The sheet makes room for it, so it covers nothing there. */
@Composable
internal fun SheetToast() {
    val floor = LocalToastFloor.current ?: return
    val center = floor.center ?: return
    val sheet = remember { Any() }
    DisposableEffect(floor) {
        floor.open(sheet)
        onDispose { floor.close(sheet) }
    }
    val current by center.current.collectAsState()
    val toast = latest(current)
    AnimatedVisibility(
        visible = current != null && floor.isTop(sheet),
        enter = expandVertically(CapMotion.snappy(), clip = false) + fadeIn(CapMotion.fade()),
        exit = shrinkVertically(CapMotion.snappy(), clip = false) + fadeOut(CapMotion.fade()),
    ) {
        Box(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = ToastGap),
            contentAlignment = Alignment.Center,
        ) {
            if (toast != null) SaidToast(toast, center)
        }
    }
}

/**
 * A toast that comes while the keyboard is leaving waits until it has gone, so it stands still from
 * the start.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun waitsForKeyboard(toast: UUID?, isHere: Boolean, stands: Boolean): Boolean {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime
    val goal = WindowInsets.imeAnimationTarget
    val gone = WindowInsets.navigationBars
    fun isUp() = keyboard.getBottom(density) > gone.getBottom(density)
    var waits by
        remember(toast, isHere) {
            mutableStateOf(isHere && !stands && Snapshot.withoutReadObservation { isUp() })
        }
    LaunchedEffect(toast, isHere) {
        if (!waits) return@LaunchedEffect
        untilKeyboardIsDecided(
            isUp = ::isUp,
            isLeaving = { goal.getBottom(density) < keyboard.getBottom(density) },
        )
        waits = false
    }
    return waits
}

/** Returns once the keyboard has gone, or soon if nothing sends it away. */
internal suspend fun untilKeyboardIsDecided(isUp: () -> Boolean, isLeaving: () -> Boolean) {
    withTimeoutOrNull(KEYBOARD_DECIDES) { snapshotFlow { isLeaving() || !isUp() }.first { it } }
        ?: return
    withTimeoutOrNull(KEYBOARD_LEAVES) { snapshotFlow(isUp).first { !it } }
}

/** A new one for each toast, so a screen reader also says the same words a second time. */
@Composable
private fun SaidToast(toast: Toast, center: ToastCenter) =
    key(toast.id) { CapToast(toast, onDismiss = { center.dismiss(toast.id) }) }

/** Keeps what a toast said until it has left the screen. */
@Composable
private fun latest(current: Toast?): Toast? {
    val last = remember { Ref<Toast>() }
    if (current != null) last.value = current
    return last.value
}

/**
 * TalkBack passes over a live region that comes together with its words, and one whose words can be
 * pressed. What it says at once, without moving its cursor, is the title of a new pane.
 */
@Composable
fun CapToast(toast: Toast, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    ContentMark("toast")
    val dark = CapTheme.isDark
    val pull = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val dismissAt = with(LocalDensity.current) { 20.dp.toPx() }
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier =
            modifier
                .offset { IntOffset(0, pull.value.roundToInt()) }
                .draggable(
                    orientation = Orientation.Vertical,
                    state =
                        rememberDraggableState { delta ->
                            val resisted = if (pull.value + delta < 0f) delta / 4 else delta
                            scope.launch { pull.snapTo(pull.value + resisted) }
                        },
                    onDragStopped = { velocity ->
                        if (pull.value > dismissAt || velocity > FLING) onDismiss()
                        else pull.animateTo(0f, CapMotion.bouncy(), velocity)
                    },
                )
                .widthIn(max = 520.dp)
                .capFloatingShadow(shape)
                .background(if (dark) ToastNight else CapColorTokens.Midnight, shape)
                .border(CapTheme.hairline, Color.White.copy(alpha = 0.12f), shape)
                .clickable(
                    onClickLabel = stringResource(R.string.toast_dismiss),
                    onClick = onDismiss,
                )
                .semantics { paneTitle = toast.message }
                .defaultMinSize(minHeight = CapTheme.touchTarget),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier =
                Modifier.weight(1f, fill = false)
                    .padding(
                        start = 16.dp,
                        top = 12.dp,
                        end = if (toast.action == null) 20.dp else 4.dp,
                        bottom = 12.dp,
                    ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(toast.icon),
                contentDescription = null,
                modifier = Modifier.size(capIconSize(20.dp)),
                tint =
                    when (toast.style) {
                        Toast.Style.Info -> DarkCapColors.link
                        Toast.Style.Success -> DarkCapColors.success
                        Toast.Style.Error -> DarkCapColors.warning
                    },
            )
            Text(
                text = toast.message,
                color = Color.White,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                style = CapType.secondary.copy(fontWeight = FontWeight.Medium),
            )
        }
        toast.action?.let { action ->
            Box(
                modifier =
                    Modifier.clickable(role = Role.Button) {
                            onDismiss()
                            action.run()
                        }
                        .defaultMinSize(
                            minWidth = CapTheme.touchTarget,
                            minHeight = CapTheme.touchTarget,
                        )
                        .padding(start = 12.dp, end = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = action.label,
                    color = DarkCapColors.link,
                    style = CapType.secondary.copy(fontWeight = FontWeight.Medium),
                )
            }
        }
    }
}

// A screen reader passes over what has no alpha at all. This much is read out and not seen.
private const val UNSEEN = 0.001f
private val SLIDE = 24.dp
private const val ONE_PIXEL = 0.015f
private val KEYBOARD_DECIDES = 150.milliseconds
private val KEYBOARD_LEAVES = 2.seconds
private const val HIGHEST_BAR = 0.3f
private val ToastNight = Color(0xFF242D3C)
private const val FLING = 800f
